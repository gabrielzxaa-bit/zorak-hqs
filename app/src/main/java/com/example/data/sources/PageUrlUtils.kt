package com.example.data.sources

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.nodes.Element
import java.util.Locale

/**
 * Normalização pura (sem Android) de URLs de páginas/capítulos e extração de imagens lazy-load.
 */
object PageUrlUtils {

    /** Ordem de prioridade dos atributos de imagem em capítulos antigos/lazy-load. */
    val IMAGE_ATTRIBUTE_PRIORITY: List<String> = listOf(
        "data-src",
        "data-lazy-src",
        "data-original",
        "data-cfsrc",
        "data-url",
        "data-full-url",
        "data-srcset",
        "data-lazy-srcset",
        "srcset",
        "src"
    )

    /**
     * Remove quebras/tabs e espaços de borda, converte `//host/x` em `https://host/x`, resolve
     * URLs relativas contra [baseUrl] e codifica espaços/caracteres inválidos sem recodificar
     * sequências `%XX` já existentes.
     */
    fun normalize(raw: String?, baseUrl: String): String {
        if (raw.isNullOrBlank()) return ""
        var cleaned = raw.trim().replace(Regex("[\\r\\n\\t]+"), "").trim()
        if (cleaned.isEmpty()) return ""
        cleaned = cleaned.replace(" ", "%20")
        if (cleaned.startsWith("//")) cleaned = "https:$cleaned"

        val absolute = cleaned.toHttpUrlOrNull()
        if (absolute != null) return absolute.toString()

        if (cleaned.startsWith("http://", ignoreCase = true) || cleaned.startsWith("https://", ignoreCase = true)) {
            return cleaned
        }

        val base: HttpUrl? = baseUrl.trim().replace(" ", "%20").toHttpUrlOrNull()
        val resolved = base?.resolve(cleaned)
        if (resolved != null) return resolved.toString()
        return "${baseUrl.trimEnd('/')}/${cleaned.trimStart('/')}"
    }

    fun isPlaceholder(rawUrl: String): Boolean {
        val lower = rawUrl.trim().lowercase(Locale.ROOT)
        if (lower.isBlank()) return true
        if (lower.startsWith("data:image") || lower.startsWith("javascript:") || lower == "about:blank") return true
        if (lower.contains("placeholder") || lower.contains("loading.gif") || lower.contains("loader.gif")) return true
        val fileName = lower.substringBefore('?').substringBefore('#').substringAfterLast('/')
        return fileName.contains("blank") ||
            fileName.contains("spinner") ||
            fileName.contains("spacer") ||
            fileName.contains("pixel")
    }

    fun pickFromSrcset(srcset: String, preferHighest: Boolean): String {
        val entries = srcset.split(",").map { it.trim() }.filter { it.isNotBlank() }
        if (entries.isEmpty()) return ""
        if (!preferHighest) {
            return entries.first().split(Regex("\\s+")).firstOrNull().orEmpty()
        }
        var bestUrl = ""
        var bestScore = -1f
        for (entry in entries) {
            val parts = entry.split(Regex("\\s+"))
            val url = parts.firstOrNull().orEmpty()
            if (url.isBlank()) continue
            val descriptor = parts.getOrNull(1).orEmpty().lowercase(Locale.ROOT)
            val score = when {
                descriptor.endsWith("w") -> descriptor.dropLast(1).toFloatOrNull() ?: 0f
                descriptor.endsWith("x") -> (descriptor.dropLast(1).toFloatOrNull() ?: 1f) * 10_000f
                else -> 0f
            }
            if (score >= bestScore) {
                bestScore = score
                bestUrl = url
            }
        }
        return bestUrl
    }

    /**
     * Inspeciona os atributos de lazy-load em ordem de prioridade (o [preferredAttr] da fonte
     * primeiro), ignora placeholders e devolve a URL absoluta normalizada ou `""`.
     */
    fun extractImageUrl(
        element: Element?,
        baseUrl: String,
        preferredAttr: String? = null,
        preferHighestSrcset: Boolean = false
    ): String {
        if (element == null) return ""
        val attrs = buildList {
            if (!preferredAttr.isNullOrBlank()) add(preferredAttr)
            addAll(IMAGE_ATTRIBUTE_PRIORITY)
        }.distinct()
        for (attr in attrs) {
            val raw = element.attr(attr).trim()
            if (raw.isBlank()) continue
            val candidate = if (attr.endsWith("srcset", ignoreCase = true)) {
                pickFromSrcset(raw, preferHighestSrcset)
            } else {
                raw
            }
            if (candidate.isBlank() || isPlaceholder(candidate)) continue
            val normalized = normalize(candidate, baseUrl)
            if (normalized.isNotBlank()) return normalized
        }
        return ""
    }
}
