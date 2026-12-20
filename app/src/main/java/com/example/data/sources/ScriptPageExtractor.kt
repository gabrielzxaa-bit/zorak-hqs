package com.example.data.sources

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.jsoup.nodes.Document
import java.util.Locale

/**
 * Extrator puro (sem dependências Android) para páginas de capítulos carregadas via JavaScript
 * inline (`ts_reader.run(...)`, `__NEXT_DATA__`, `chapter_preloaded_images`, arrays/objetos JS
 * `images`/`pages` e blocos JSON em `<script>`).
 */
object ScriptPageExtractor {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val TS_READER_REGEX = Regex(
        """ts_reader\s*\.\s*run\s*\(""",
        RegexOption.IGNORE_CASE
    )

    private val NAMED_JS_ARRAY_OR_OBJ_REGEX = Regex(
        """(?:(?:var|let|const|window\.)\s*|["']?)(?:chapter_preloaded_images|chapter_images|chapterImages|chapter_pages|chapterPages|page_images|pageImages|page_list|pageList|img_list|imgList|manga_pages|mangaPages|pages_list|chapter_data_images|images|pages|pictures)["']?\s*(?:=|:)\s*([\[{])""",
        RegexOption.IGNORE_CASE
    )

    private val JSON_PARSE_REGEX = Regex(
        """JSON\s*\.\s*parse\s*\(\s*(['"])([\s\S]*?)\1\s*\)"""
    )

    private val IMAGE_ARRAY_KEYS = setOf(
        "images",
        "pages",
        "chapterimages",
        "chapter_images",
        "chapterpages",
        "chapter_pages",
        "pageimages",
        "page_images",
        "chapter_preloaded_images",
        "slides",
        "files",
        "imgs",
        "pictures",
        "page_list",
        "pagelist",
        "img_list",
        "imglist",
        "media",
        "list"
    )

    private val IMAGE_OBJECT_URL_KEYS = listOf(
        "url",
        "src",
        "image",
        "imageUrl",
        "image_url",
        "img",
        "img_url",
        "original",
        "path",
        "file",
        "link",
        "source",
        "page_image"
    )

    private val IMAGE_EXTENSIONS = setOf(
        ".jpg", ".jpeg", ".png", ".webp", ".avif", ".gif", ".bmp", ".jfif"
    )

    private val NON_IMAGE_EXTENSIONS = setOf(
        ".js", ".mjs", ".css", ".html", ".htm", ".xml", ".svg", ".ico",
        ".woff", ".woff2", ".ttf", ".eot", ".otf", ".mp4", ".webm", ".mp3", ".pdf"
    )

    private val BLOCKED_URL_FRAGMENTS = listOf(
        "gravatar.com",
        "favicon",
        "/logo",
        "logo.",
        "/avatar",
        "avatar.",
        "doubleclick.net",
        "googlesyndication.com",
        "googletagmanager.com",
        "google-analytics.com",
        "challenges.cloudflare.com",
        "/cdn-cgi/challenge-platform",
        "facebook.com/tr",
        "popads.net",
        "exoclick.com",
        "adsterra.com"
    )

    private val LIKELY_IMAGE_PATH_HINTS = listOf(
        "/uploads/",
        "/wp-content/",
        "/chapter",
        "/capitulo",
        "/manga",
        "/page",
        "/pages/",
        "/data/",
        "/data-saver/",
        "/media/",
        "/cdn",
        "/img/",
        "/images/",
        "/storage/",
        "/proxy",
        "image=",
        "img=",
        "file="
    )

    private val STRING_LITERAL_REGEX = Regex("""["']((?:https?:|//|/)[^"'<>\\\s]{4,}|(?:https?:\\?/\\?/)[^"'<>\s]{4,})["']""")

    /**
     * Inspeciona todos os `<script>` do documento e devolve URLs de páginas normalizadas via
     * [PageUrlUtils], preservando a ordem original e descartando placeholders/não-imagens.
     */
    fun extractImageUrls(document: Document, chapterUrl: String): List<String> {
        // 1. Prioridade: ts_reader.run(...) (MangaStream / Themesia)
        val scripts = document.select("script")
        for (script in scripts) {
            val data = script.data()
            if (data.isBlank()) continue
            val tsPages = extractFromTsReader(data, chapterUrl)
            if (tsPages.isNotEmpty()) return tsPages
        }

        // 2. Prioridade: __NEXT_DATA__ (Next.js SSR/CSR)
        document.selectFirst("script#__NEXT_DATA__")?.data()?.takeIf { it.isNotBlank() }?.let { nextData ->
            val nextPages = extractFromJsonBlob(nextData, chapterUrl)
            if (nextPages.isNotEmpty()) return nextPages
        }

        // 3. Prioridade: variáveis JS conhecidas (chapter_preloaded_images, images, pages, etc.)
        var bestCandidate: List<String> = emptyList()
        for (script in scripts) {
            val data = script.data()
            if (data.isBlank()) continue
            val named = extractFromNamedJsVariables(data, chapterUrl)
            if (named.size > bestCandidate.size) {
                bestCandidate = named
            }
        }
        if (bestCandidate.isNotEmpty()) return bestCandidate

        // 4. Fallback: <script type="application/json"> ou JSON.parse(...) embutido
        for (script in scripts) {
            val data = script.data()
            if (data.isBlank()) continue
            val type = script.attr("type").lowercase(Locale.ROOT)
            if (type.contains("json")) {
                val fromJson = extractFromJsonBlob(data, chapterUrl)
                if (fromJson.size > bestCandidate.size) {
                    bestCandidate = fromJson
                }
            }
            JSON_PARSE_REGEX.findAll(data).forEach { match ->
                val rawInner = match.groupValues.getOrNull(2).orEmpty()
                if (rawInner.isNotBlank()) {
                    val unescaped = unescapeJsString(rawInner)
                    val fromParsed = extractFromJsonBlob(unescaped, chapterUrl)
                    if (fromParsed.size > bestCandidate.size) {
                        bestCandidate = fromParsed
                    }
                }
            }
        }
        return bestCandidate
    }

    internal fun extractFromTsReader(scriptData: String, chapterUrl: String): List<String> {
        val match = TS_READER_REGEX.find(scriptData) ?: return emptyList()
        val braceStart = scriptData.indexOf('{', match.range.last + 1)
        if (braceStart < 0) return emptyList()
        val rawObject = extractBalancedBlock(scriptData, braceStart, '{', '}') ?: return emptyList()

        val parsed = runCatching { json.parseToJsonElement(rawObject) }.getOrNull()
        if (parsed != null) {
            val fromSources = extractFromTsReaderJson(parsed, chapterUrl)
            if (fromSources.isNotEmpty()) return fromSources
        }

        // Fallback se o objeto JS usar aspas simples ou vírgula sobrando
        val imagesKeyIdx = rawObject.indexOf("images", ignoreCase = true)
        if (imagesKeyIdx >= 0) {
            val arrStart = rawObject.indexOf('[', imagesKeyIdx)
            if (arrStart >= 0) {
                val arrBlock = extractBalancedBlock(rawObject, arrStart, '[', ']')
                if (arrBlock != null) {
                    val extracted = extractUrlsFromArrayOrObjectBlock(arrBlock, chapterUrl)
                    if (extracted.isNotEmpty()) return extracted
                }
            }
        }
        return emptyList()
    }

    private fun extractFromTsReaderJson(root: JsonElement, chapterUrl: String): List<String> {
        val obj = root as? JsonObject ?: return emptyList()
        val sources = obj["sources"] as? JsonArray
        if (sources != null) {
            for (srcEl in sources) {
                val srcObj = srcEl as? JsonObject ?: continue
                val imagesArr = srcObj["images"] as? JsonArray ?: continue
                val urls = extractUrlsFromJsonArray(imagesArr, chapterUrl)
                if (urls.isNotEmpty()) return urls
            }
        }
        val directImages = obj["images"] as? JsonArray
        if (directImages != null) {
            return extractUrlsFromJsonArray(directImages, chapterUrl)
        }
        return emptyList()
    }

    internal fun extractFromNamedJsVariables(scriptData: String, chapterUrl: String): List<String> {
        var best: List<String> = emptyList()
        NAMED_JS_ARRAY_OR_OBJ_REGEX.findAll(scriptData).forEach { match ->
            val openChar = match.groupValues.getOrNull(1)?.firstOrNull() ?: return@forEach
            val closeChar = if (openChar == '[') ']' else '}'
            val openIdx = match.range.last
            val block = extractBalancedBlock(scriptData, openIdx, openChar, closeChar) ?: return@forEach
            val urls = extractUrlsFromArrayOrObjectBlock(block, chapterUrl)
            if (urls.size > best.size) {
                best = urls
            }
        }
        return best
    }

    internal fun extractFromJsonBlob(rawJson: String, chapterUrl: String): List<String> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return emptyList()
        val root = runCatching { json.parseToJsonElement(trimmed) }.getOrNull() ?: return emptyList()
        val candidates = mutableListOf<List<String>>()
        collectImageArraysFromJson(root, chapterUrl, candidates, depth = 0)
        return candidates.maxByOrNull { it.size }.orEmpty()
    }

    private fun collectImageArraysFromJson(
        element: JsonElement,
        chapterUrl: String,
        out: MutableList<List<String>>,
        depth: Int
    ) {
        if (depth > 16) return
        when (element) {
            is JsonObject -> {
                for ((key, value) in element) {
                    val normalizedKey = key.lowercase(Locale.ROOT)
                    if (normalizedKey in IMAGE_ARRAY_KEYS) {
                        when (value) {
                            is JsonArray -> {
                                val urls = extractUrlsFromJsonArray(value, chapterUrl)
                                if (urls.isNotEmpty()) out.add(urls)
                            }
                            is JsonObject -> {
                                val urls = extractUrlsFromJsonMapObject(value, chapterUrl)
                                if (urls.isNotEmpty()) out.add(urls)
                            }
                            else -> Unit
                        }
                    }
                    collectImageArraysFromJson(value, chapterUrl, out, depth + 1)
                }
            }
            is JsonArray -> {
                element.forEach { child ->
                    collectImageArraysFromJson(child, chapterUrl, out, depth + 1)
                }
            }
            else -> Unit
        }
    }

    private fun extractUrlsFromArrayOrObjectBlock(block: String, chapterUrl: String): List<String> {
        val parsed = runCatching { json.parseToJsonElement(block) }.getOrNull()
        if (parsed is JsonArray) {
            val urls = extractUrlsFromJsonArray(parsed, chapterUrl)
            if (urls.isNotEmpty()) return urls
        } else if (parsed is JsonObject) {
            val urls = extractUrlsFromJsonMapObject(parsed, chapterUrl)
            if (urls.isNotEmpty()) return urls
        }

        // Fallback tolerante para arrays/objetos JS com aspas simples ou vírgula no fim
        val urls = LinkedHashSet<String>()
        STRING_LITERAL_REGEX.findAll(block).forEach { m ->
            val raw = m.groupValues.getOrNull(1).orEmpty()
            normalizeCandidateImageUrl(raw, chapterUrl)?.let { urls.add(it) }
        }
        return urls.toList()
    }

    private fun extractUrlsFromJsonArray(array: JsonArray, chapterUrl: String): List<String> {
        val urls = LinkedHashSet<String>()
        for (item in array) {
            val raw = when (item) {
                is JsonPrimitive -> item.contentOrNull
                is JsonObject -> {
                    IMAGE_OBJECT_URL_KEYS.firstNotNullOfOrNull { key ->
                        (item[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                    }
                }
                else -> null
            }
            if (!raw.isNullOrBlank()) {
                normalizeCandidateImageUrl(raw, chapterUrl)?.let { urls.add(it) }
            }
        }
        return urls.toList()
    }

    private fun extractUrlsFromJsonMapObject(obj: JsonObject, chapterUrl: String): List<String> {
        val orderedEntries = obj.entries.sortedWith(
            compareBy<Map.Entry<String, JsonElement>> { it.key.toIntOrNull() ?: Int.MAX_VALUE }
                .thenBy { it.key }
        )
        val urls = LinkedHashSet<String>()
        for ((_, value) in orderedEntries) {
            val raw = when (value) {
                is JsonPrimitive -> value.contentOrNull
                is JsonObject -> IMAGE_OBJECT_URL_KEYS.firstNotNullOfOrNull { key ->
                    (value[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                }
                else -> null
            }
            if (!raw.isNullOrBlank()) {
                normalizeCandidateImageUrl(raw, chapterUrl)?.let { urls.add(it) }
            }
        }
        return urls.toList()
    }

    internal fun normalizeCandidateImageUrl(raw: String, chapterUrl: String): String? {
        val unescaped = unescapeJsString(raw).trim()
        if (unescaped.isBlank() || PageUrlUtils.isPlaceholder(unescaped)) return null
        val lower = unescaped.lowercase(Locale.ROOT)
        if (lower.startsWith("mailto:") || lower.startsWith("tel:") || lower.startsWith("blob:")) return null
        if (BLOCKED_URL_FRAGMENTS.any { lower.contains(it) }) return null

        val pathWithoutQuery = lower.substringBefore('?').substringBefore('#')
        if (NON_IMAGE_EXTENSIONS.any { pathWithoutQuery.endsWith(it) }) return null

        val hasImageExt = IMAGE_EXTENSIONS.any { pathWithoutQuery.endsWith(it) }
        val hasImageHint = LIKELY_IMAGE_PATH_HINTS.any { lower.contains(it) }
        if (!hasImageExt && !hasImageHint) return null

        val normalized = PageUrlUtils.normalize(unescaped, chapterUrl)
        if (normalized.isBlank() || PageUrlUtils.isPlaceholder(normalized)) return null
        if (!normalized.startsWith("http://", ignoreCase = true) &&
            !normalized.startsWith("https://", ignoreCase = true)
        ) {
            return null
        }
        return normalized
    }

    private fun unescapeJsString(raw: String): String {
        return raw
            .replace("\\/", "/")
            .replace("\\u002F", "/")
            .replace("\\u002f", "/")
            .replace("\\u003A", ":")
            .replace("\\u003a", ":")
            .replace("\\u0026", "&")
            .replace("\\\"", "\"")
            .replace("\\'", "'")
            .replace("\\\\", "\\")
    }

    private fun extractBalancedBlock(
        text: String,
        startIndex: Int,
        openChar: Char,
        closeChar: Char
    ): String? {
        if (startIndex !in text.indices || text[startIndex] != openChar) return null
        var depth = 0
        var inQuote: Char? = null
        var escaped = false
        for (i in startIndex until text.length) {
            val ch = text[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (inQuote != null) {
                if (ch == '\\') {
                    escaped = true
                } else if (ch == inQuote) {
                    inQuote = null
                }
                continue
            }
            when (ch) {
                '"', '\'' -> inQuote = ch
                openChar -> depth++
                closeChar -> {
                    depth--
                    if (depth == 0) {
                        return text.substring(startIndex, i + 1)
                    }
                }
            }
        }
        return null
    }
}
