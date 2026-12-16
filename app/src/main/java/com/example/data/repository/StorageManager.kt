package com.example.data.repository

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import com.example.data.sources.SourceRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlin.coroutines.coroutineContext

data class StorageStats(
    val cacheBytes: Long,
    val downloadsBytes: Long,
    val localImportsBytes: Long = 0L,
    val readDownloadsBytes: Long = 0L,
    val readDownloadsCount: Int = 0
) {
    val totalBytes: Long
        get() = cacheBytes + downloadsBytes

    val onlineDownloadsBytes: Long
        get() = (downloadsBytes - localImportsBytes).coerceAtLeast(0L)
}

data class LocalImportResult(
    val mangaId: String,
    val title: String,
    val coverPath: String,
    val chapters: List<ImportedChapter>
)

data class ImportedChapter(
    val chapterId: String,
    val title: String,
    val chapterNumber: Float,
    val localDirPath: String,
    val pageCount: Int
)

class StorageManager(private val context: Context) {

    val downloadsRootDir: File
        get() = File(context.filesDir, "downloads").apply { if (!exists()) mkdirs() }

    fun findChapterDir(sourceId: String, mangaId: String, chapterId: String): File {
        val safeSource = sanitizeSegment(sourceId)
        val safeManga = stableHashSegment(mangaId)
        val safeChapter = stableHashSegment(chapterId)
        val target = File(File(File(downloadsRootDir, safeSource), safeManga), safeChapter)
        ensureWithinRoot(target, downloadsRootDir)
        return target
    }

    fun getChapterDir(sourceId: String, mangaId: String, chapterId: String): File {
        val target = findChapterDir(sourceId, mangaId, chapterId)
        if (!target.exists()) target.mkdirs()
        return target
    }

    fun getLocalPagesForDir(dirPath: String?): List<File> {
        if (dirPath.isNullOrBlank()) return emptyList()
        val dir = File(dirPath)
        if (!dir.exists() || !dir.isDirectory) return emptyList()
        return dir.listFiles()
            ?.filter { it.isFile && isSupportedImageName(it.name) }
            ?.sortedWith(NaturalFileNameComparator)
            .orEmpty()
    }

    fun directorySizeBytes(dirPath: String?): Long {
        if (dirPath.isNullOrBlank()) return 0L
        return directorySize(File(dirPath))
    }

    fun deleteDirectorySafe(dirPath: String?): Boolean {
        if (dirPath.isNullOrBlank()) return false
        val target = File(dirPath)
        val rootCanonical = downloadsRootDir.canonicalPath + File.separator
        if (!target.canonicalPath.startsWith(rootCanonical)) return false
        val deleted = target.deleteRecursively()
        pruneEmptyParents(target.parentFile)
        return deleted
    }

    suspend fun calculateStorageStats(
        readDownloadedPaths: List<String> = emptyList()
    ): StorageStats = withContext(Dispatchers.IO) {
        val cacheBytes = directorySize(context.cacheDir)
        val downloadsBytes = directorySize(downloadsRootDir)
        val localDir = File(downloadsRootDir, sanitizeSegment(SourceRegistry.LOCAL_SOURCE_ID))
        val localImportsBytes = directorySize(localDir)
        val uniqueReadDirs = readDownloadedPaths
            .filter { it.isNotBlank() }
            .distinct()
        val readDownloadsBytes = uniqueReadDirs.sumOf { directorySizeBytes(it) }
        StorageStats(
            cacheBytes = cacheBytes,
            downloadsBytes = downloadsBytes,
            localImportsBytes = localImportsBytes,
            readDownloadsBytes = readDownloadsBytes,
            readDownloadsCount = uniqueReadDirs.size
        )
    }

    @OptIn(ExperimentalCoilApi::class)
    suspend fun clearAppCache(): Long = withContext(Dispatchers.IO) {
        val before = directorySize(context.cacheDir)
        runCatching {
            val loader = context.imageLoader
            loader.memoryCache?.clear()
            loader.diskCache?.clear()
        }
        context.cacheDir.listFiles()?.forEach { child ->
            runCatching { child.deleteRecursively() }
        }
        val after = directorySize(context.cacheDir)
        (before - after).coerceAtLeast(0L)
    }

    suspend fun importCbzOrZip(uri: Uri): Result<LocalImportResult> = withContext(Dispatchers.IO) {
        val createdDirs = mutableListOf<File>()
        try {
            val displayName = resolveDisplayName(uri) ?: "Manga_Local_${System.currentTimeMillis()}.cbz"
            val cleanTitle = displayName
                .substringBeforeLast('.')
                .replace('_', ' ')
                .trim()
                .ifBlank { "Mangá Importado" }

            val mangaId = "${SourceRegistry.LOCAL_SOURCE_ID}::cbz_${System.currentTimeMillis()}"
            val stagingDir = File(
                File(downloadsRootDir, sanitizeSegment(SourceRegistry.LOCAL_SOURCE_ID)),
                "staging_${stableHashSegment(mangaId)}"
            )
            ensureWithinRoot(stagingDir, downloadsRootDir)
            if (!stagingDir.exists()) stagingDir.mkdirs()
            createdDirs.add(stagingDir)

            data class ExtractedZipEntry(
                val normalizedPath: String,
                val parentFolder: String,
                val ext: String,
                val tempFile: File
            )

            val extractedEntries = mutableListOf<ExtractedZipEntry>()
            val stagingCanonical = stagingDir.canonicalPath + File.separator

            context.contentResolver.openInputStream(uri)?.use { rawInput ->
                ZipInputStream(rawInput).use { zis ->
                    var entry = zis.nextEntry
                    var counter = 0
                    while (entry != null) {
                        coroutineContext.ensureActive()
                        val rawName = entry.name.replace('\\', '/')
                        if (!entry.isDirectory) {
                            // Strict Zip-Slip check on every zip entry path before filtering
                            val simulatedTarget = File(stagingDir, rawName)
                            if (!simulatedTarget.canonicalPath.startsWith(stagingCanonical)) {
                                throw SecurityException("Arquivo compacto contém caminho inválido.")
                            }
                        }
                        if (!entry.isDirectory && isSupportedImageName(rawName)) {
                            val ext = rawName.substringAfterLast('.', "jpg").lowercase(Locale.ROOT)
                            val tempFile = File(stagingDir, String.format(Locale.US, "tmp_%06d.%s", ++counter, ext))
                            if (!tempFile.canonicalPath.startsWith(stagingCanonical)) {
                                throw SecurityException("Arquivo compacto contém caminho inválido.")
                            }

                            FileOutputStream(tempFile).use { fos ->
                                zis.copyTo(fos)
                            }
                            if (tempFile.length() > 0L) {
                                val normalizedPath = rawName.trimStart('/')
                                val parentFolder = normalizedPath.substringBeforeLast('/', "")
                                extractedEntries.add(
                                    ExtractedZipEntry(
                                        normalizedPath = normalizedPath,
                                        parentFolder = parentFolder,
                                        ext = ext,
                                        tempFile = tempFile
                                    )
                                )
                            } else {
                                tempFile.delete()
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            } ?: throw IllegalStateException("Não foi possível abrir o arquivo selecionado.")

            if (extractedEntries.isEmpty()) {
                throw IllegalArgumentException("Nenhuma imagem válida (.jpg, .png, .webp) encontrada no arquivo.")
            }

            val groupedByFolder = extractedEntries.groupBy { it.parentFolder }
            val importedChapters = mutableListOf<ImportedChapter>()
            var coverPath = ""

            if (groupedByFolder.size <= 1) {
                // Single-chapter CBZ/ZIP sorted naturally by full relative path
                val sorted = extractedEntries.sortedWith { a, b ->
                    NaturalStringComparator.compare(a.normalizedPath, b.normalizedPath)
                }
                val chapterId = "$mangaId::ch_1"
                val targetDir = getChapterDir(SourceRegistry.LOCAL_SOURCE_ID, mangaId, chapterId)
                createdDirs.add(targetDir)

                sorted.forEachIndexed { idx, item ->
                    val finalFile = File(targetDir, String.format(Locale.US, "%04d.%s", idx + 1, item.ext))
                    moveFile(item.tempFile, finalFile)
                    if (idx == 0) coverPath = finalFile.absolutePath
                }

                importedChapters.add(
                    ImportedChapter(
                        chapterId = chapterId,
                        title = "Capítulo Único ($cleanTitle)",
                        chapterNumber = 1f,
                        localDirPath = targetDir.absolutePath,
                        pageCount = sorted.size
                    )
                )
            } else {
                // Multi-folder ZIP -> one chapter per folder sorted naturally
                val sortedFolders = groupedByFolder.keys.sortedWith(NaturalStringComparator)
                sortedFolders.forEachIndexed { folderIdx, folderName ->
                    val folderItems = groupedByFolder[folderName].orEmpty().sortedWith { a, b ->
                        NaturalStringComparator.compare(a.normalizedPath, b.normalizedPath)
                    }
                    if (folderItems.isNotEmpty()) {
                        val chNum = (importedChapters.size + 1).toFloat()
                        val chapterId = "$mangaId::ch_${folderIdx + 1}"
                        val targetDir = getChapterDir(SourceRegistry.LOCAL_SOURCE_ID, mangaId, chapterId)
                        createdDirs.add(targetDir)

                        folderItems.forEachIndexed { idx, item ->
                            val finalFile = File(targetDir, String.format(Locale.US, "%04d.%s", idx + 1, item.ext))
                            moveFile(item.tempFile, finalFile)
                            if (coverPath.isBlank() && idx == 0) coverPath = finalFile.absolutePath
                        }

                        val chapterTitle = folderName
                            .substringAfterLast('/')
                            .replace('_', ' ')
                            .trim()
                            .ifBlank { "Capítulo ${importedChapters.size + 1}" }

                        importedChapters.add(
                            ImportedChapter(
                                chapterId = chapterId,
                                title = chapterTitle,
                                chapterNumber = chNum,
                                localDirPath = targetDir.absolutePath,
                                pageCount = folderItems.size
                            )
                        )
                    }
                }
            }

            stagingDir.deleteRecursively()

            Result.success(
                LocalImportResult(
                    mangaId = mangaId,
                    title = cleanTitle,
                    coverPath = coverPath,
                    chapters = importedChapters
                )
            )
        } catch (ce: CancellationException) {
            createdDirs.forEach { runCatching { it.deleteRecursively() } }
            throw ce
        } catch (e: Exception) {
            createdDirs.forEach { runCatching { it.deleteRecursively() } }
            Result.failure(e)
        }
    }

    suspend fun importImageFolder(treeUri: Uri): Result<LocalImportResult> = withContext(Dispatchers.IO) {
        val createdDirs = mutableListOf<File>()
        try {
            val rootDoc = DocumentFile.fromTreeUri(context, treeUri)
                ?: throw IllegalArgumentException("Pasta inválida selecionada.")
            val mangaTitle = rootDoc.name?.trim()?.ifBlank { "Pasta Local" } ?: "Pasta Local"
            val mangaId = "${SourceRegistry.LOCAL_SOURCE_ID}::dir_${System.currentTimeMillis()}"

            val children = rootDoc.listFiles()
            val subDirs = children
                .filter { it.isDirectory && !(it.name.orEmpty().startsWith(".")) }
                .sortedWith { a, b -> NaturalStringComparator.compare(a.name.orEmpty(), b.name.orEmpty()) }
            val rootImages = children
                .filter { it.isFile && isSupportedImageName(it.name.orEmpty()) }
                .sortedWith { a, b -> NaturalStringComparator.compare(a.name.orEmpty(), b.name.orEmpty()) }

            val importedChapters = mutableListOf<ImportedChapter>()
            var coverPath = ""

            if (rootImages.isNotEmpty()) {
                coroutineContext.ensureActive()
                val chapterId = "$mangaId::ch_1"
                val destDir = getChapterDir(SourceRegistry.LOCAL_SOURCE_ID, mangaId, chapterId)
                createdDirs.add(destDir)
                val copied = copyDocumentImages(rootImages, destDir)
                if (copied.isNotEmpty()) {
                    coverPath = copied.first().absolutePath
                    importedChapters.add(
                        ImportedChapter(
                            chapterId = chapterId,
                            title = if (subDirs.isEmpty()) "Capítulo Único ($mangaTitle)" else "Capítulo 1",
                            chapterNumber = 1f,
                            localDirPath = destDir.absolutePath,
                            pageCount = copied.size
                        )
                    )
                }
            }

            subDirs.forEachIndexed { idx, subDir ->
                coroutineContext.ensureActive()
                val imgs = subDir.listFiles()
                    .filter { it.isFile && isSupportedImageName(it.name.orEmpty()) }
                    .sortedWith { a, b -> NaturalStringComparator.compare(a.name.orEmpty(), b.name.orEmpty()) }
                if (imgs.isNotEmpty()) {
                    val chNum = (importedChapters.size + 1).toFloat()
                    val chapterId = "$mangaId::sub_${idx + 1}"
                    val destDir = getChapterDir(SourceRegistry.LOCAL_SOURCE_ID, mangaId, chapterId)
                    createdDirs.add(destDir)
                    val copied = copyDocumentImages(imgs, destDir)
                    if (copied.isNotEmpty()) {
                        if (coverPath.isBlank()) coverPath = copied.first().absolutePath
                        importedChapters.add(
                            ImportedChapter(
                                chapterId = chapterId,
                                title = subDir.name?.trim()?.ifBlank { "Capítulo ${idx + 1}" } ?: "Capítulo ${idx + 1}",
                                chapterNumber = chNum,
                                localDirPath = destDir.absolutePath,
                                pageCount = copied.size
                            )
                        )
                    }
                }
            }

            if (importedChapters.isEmpty()) {
                throw IllegalArgumentException("Nenhuma imagem encontrada na pasta selecionada.")
            }

            Result.success(
                LocalImportResult(
                    mangaId = mangaId,
                    title = mangaTitle,
                    coverPath = coverPath,
                    chapters = importedChapters
                )
            )
        } catch (ce: CancellationException) {
            createdDirs.forEach { runCatching { it.deleteRecursively() } }
            throw ce
        } catch (e: Exception) {
            createdDirs.forEach { runCatching { it.deleteRecursively() } }
            Result.failure(e)
        }
    }

    private fun moveFile(src: File, dst: File) {
        if (dst.exists()) dst.delete()
        if (!src.renameTo(dst)) {
            src.copyTo(dst, overwrite = true)
            src.delete()
        }
    }

    private fun pruneEmptyParents(startDir: File?) {
        val rootCanonical = downloadsRootDir.canonicalPath
        var current = startDir
        while (current != null && current.exists() && current.isDirectory) {
            val currentCanonical = runCatching { current.canonicalPath }.getOrNull() ?: break
            if (currentCanonical == rootCanonical || !currentCanonical.startsWith(rootCanonical + File.separator)) {
                break
            }
            val children = current.listFiles()
            if (children != null && children.isEmpty()) {
                val parent = current.parentFile
                current.delete()
                current = parent
            } else {
                break
            }
        }
    }

    private fun copyDocumentImages(docs: List<DocumentFile>, destDir: File): List<File> {
        val result = mutableListOf<File>()
        docs.forEachIndexed { idx, doc ->
            val ext = doc.name?.substringAfterLast('.', "jpg")?.lowercase(Locale.ROOT) ?: "jpg"
            val outFile = File(destDir, String.format(Locale.US, "%04d.%s", idx + 1, ext))
            context.contentResolver.openInputStream(doc.uri)?.use { input ->
                FileOutputStream(outFile).use { output -> input.copyTo(output) }
                if (outFile.length() > 0L) {
                    result.add(outFile)
                } else {
                    outFile.delete()
                }
            }
        }
        return result
    }

    private fun resolveDisplayName(uri: Uri): String? {
        val queried = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
        if (!queried.isNullOrBlank()) return queried
        return uri.lastPathSegment
            ?.replace('\\', '/')
            ?.substringAfterLast('/')
            ?.substringAfterLast(':')
            ?.takeIf { it.isNotBlank() }
    }

    private fun directorySize(dir: File): Long {
        if (!dir.exists()) return 0L
        var total = 0L
        dir.walkTopDown().forEach { file ->
            if (file.isFile) total += file.length()
        }
        return total
    }

    private fun ensureWithinRoot(target: File, root: File) {
        val rootPath = root.canonicalPath
        val targetPath = target.canonicalPath
        if (targetPath != rootPath && !targetPath.startsWith(rootPath + File.separator)) {
            throw SecurityException("Caminho de arquivo fora do diretório permitido.")
        }
    }

    companion object {
        private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")

        fun isSupportedImageName(name: String): Boolean {
            val normalized = name.replace('\\', '/')
            val segments = normalized.split('/').filter { it.isNotEmpty() }
            if (segments.isEmpty()) return false
            if (segments.any { seg ->
                    seg.equals("__MACOSX", ignoreCase = true) || seg.startsWith(".")
                }
            ) {
                return false
            }
            val fileName = segments.last()
            val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
            return ext in IMAGE_EXTENSIONS
        }

        fun sanitizeSegment(raw: String): String {
            return raw.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(40).ifBlank { "item" }
        }

        fun stableHashSegment(raw: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
            return digest.take(12).joinToString("") { "%02x".format(it) }
        }

        fun formatBytes(bytes: Long): String {
            if (bytes < 1024L) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return String.format(Locale.getDefault(), "%.1f KB", kb)
            val mb = kb / 1024.0
            if (mb < 1024.0) return String.format(Locale.getDefault(), "%.1f MB", mb)
            return String.format(Locale.getDefault(), "%.2f GB", mb / 1024.0)
        }
    }
}

internal object NaturalStringComparator : Comparator<String> {
    private val chunkRegex = Regex("(\\d+|\\D+)")
    override fun compare(a: String, b: String): Int {
        val partsA = chunkRegex.findAll(a.lowercase(Locale.ROOT)).map { it.value }.toList()
        val partsB = chunkRegex.findAll(b.lowercase(Locale.ROOT)).map { it.value }.toList()
        val len = minOf(partsA.size, partsB.size)
        for (i in 0 until len) {
            val numA = partsA[i].toLongOrNull()
            val numB = partsB[i].toLongOrNull()
            val cmp = if (numA != null && numB != null) {
                numA.compareTo(numB)
            } else {
                partsA[i].compareTo(partsB[i])
            }
            if (cmp != 0) return cmp
        }
        return partsA.size.compareTo(partsB.size)
    }
}

private object NaturalFileNameComparator : Comparator<File> {
    override fun compare(a: File, b: File): Int = NaturalStringComparator.compare(a.name, b.name)
}
