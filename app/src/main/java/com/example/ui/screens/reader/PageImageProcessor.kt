package com.example.ui.screens.reader

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.LruCache
import androidx.core.content.FileProvider
import com.example.data.local.ReadingDirection
import com.example.data.network.NetworkClient
import com.example.data.sources.SourcePage
import com.example.util.AppConstants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class PageSplitPart { FULL, LEFT_HALF, RIGHT_HALF }

data class DisplayReaderPage(
    val key: String,
    val sourcePage: SourcePage,
    val originalIndex: Int,
    val splitPart: PageSplitPart = PageSplitPart.FULL
)

data class ProcessedPageResult(
    val bitmap: Bitmap,
    val isWideSpread: Boolean
)

/**
 * Memory-safe Bitmap processor: fetches bytes on Dispatchers.IO and runs pixel processing
 * (Auto-Split for width > height, Auto-Crop for uniform white/black margins) on Dispatchers.Default
 * with bounded LRU caches and strict intermediate Bitmap recycling to prevent OutOfMemoryError.
 */
class PageImageProcessor(
    private val networkClient: NetworkClient
) {
    private val maxBitmapCacheKb: Int =
        (Runtime.getRuntime().maxMemory() / 1024L / 8L).toInt().coerceIn(8 * 1024, 64 * 1024)

    private val bitmapCache = object : LruCache<String, Bitmap>(maxBitmapCacheKb) {
        override fun sizeOf(key: String, value: Bitmap): Int {
            return (value.byteCount / 1024).coerceAtLeast(1)
        }
    }

    // Small bounded raw-bytes cache (up to 12 MB) so splitting a wide page into LEFT/RIGHT
    // or toggling Auto-Crop/Auto-Split does not re-download the same page over the network.
    private val rawBytesCache = object : LruCache<String, ByteArray>(12 * 1024) {
        override fun sizeOf(key: String, value: ByteArray): Int {
            return (value.size / 1024).coerceAtLeast(1)
        }
    }

    private val widePageMap = ConcurrentHashMap<String, Boolean>()

    fun isKnownWidePage(imageUrl: String): Boolean = widePageMap[imageUrl] == true

    /**
     * Probes local/offline page files with `inJustDecodeBounds = true` (zero pixel allocation)
     * so Auto-Split and Double-Page Landscape know wide spreads immediately on chapter load.
     */
    suspend fun probeLocalWidePages(pages: List<SourcePage>): Set<String> = withContext(Dispatchers.IO) {
        val detected = LinkedHashSet<String>()
        for (page in pages) {
            coroutineContext.ensureActive()
            if (!page.isLocalFile) {
                if (widePageMap[page.imageUrl] == true) detected.add(page.imageUrl)
                continue
            }
            val cached = widePageMap[page.imageUrl]
            if (cached != null) {
                if (cached) detected.add(page.imageUrl)
                continue
            }
            val file = File(page.imageUrl)
            if (!file.exists()) continue
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, opts)
            if (opts.outWidth > 0 && opts.outHeight > 0) {
                val isWide = opts.outWidth > opts.outHeight
                widePageMap[page.imageUrl] = isWide
                if (isWide) detected.add(page.imageUrl)
            }
        }
        detected
    }

    suspend fun loadProcessedPage(
        page: DisplayReaderPage,
        autoCrop: Boolean,
        autoSplit: Boolean,
        direction: ReadingDirection
    ): ProcessedPageResult? {
        val effectiveRequestedPart = if (
            autoSplit &&
            page.splitPart == PageSplitPart.FULL &&
            widePageMap[page.sourcePage.imageUrl] == true
        ) {
            ReaderLayoutEngine.firstSplitPart(direction)
        } else {
            page.splitPart
        }

        val cacheKey = buildCacheKey(page.sourcePage.imageUrl, effectiveRequestedPart, autoCrop, autoSplit)
        bitmapCache.get(cacheKey)?.takeIf { !it.isRecycled }?.let { cachedBmp ->
            return ProcessedPageResult(
                bitmap = cachedBmp,
                isWideSpread = widePageMap[page.sourcePage.imageUrl] == true
            )
        }

        val bytes = withContext(Dispatchers.IO) { fetchImageBytes(page.sourcePage) } ?: return null

        val result = withContext(Dispatchers.Default) {
            coroutineContext.ensureActive()
            val decoded = decodeDownsampled(bytes) ?: return@withContext null
            var working: Bitmap = decoded
            val isWide = working.width > working.height
            widePageMap[page.sourcePage.imageUrl] = isWide

            try {
                // 1. Auto-Split wide images (width > height) respecting RTL/LTR reading order.
                // If the page arrived as FULL (before width > height was known), slice the first
                // reading-order half immediately so there is zero unsplit flash.
                val resolvedPart = when {
                    !autoSplit || !isWide -> PageSplitPart.FULL
                    page.splitPart == PageSplitPart.FULL -> ReaderLayoutEngine.firstSplitPart(direction)
                    else -> page.splitPart
                }

                if (resolvedPart != PageSplitPart.FULL) {
                    val splitBmp = splitWideBitmap(working, resolvedPart)
                    if (splitBmp != working) {
                        working.recycle()
                        working = splitBmp
                    }
                }

                coroutineContext.ensureActive()

                // 2. Auto-Crop uniform white or black scanner margins
                if (autoCrop) {
                    val cropped = cropUniformBorders(working)
                    if (cropped != working) {
                        working.recycle()
                        working = cropped
                    }
                }

                val finalKey = buildCacheKey(page.sourcePage.imageUrl, resolvedPart, autoCrop, autoSplit)
                bitmapCache.put(finalKey, working)
                ProcessedPageResult(bitmap = working, isWideSpread = isWide)
            } catch (ce: CancellationException) {
                if (!working.isRecycled) working.recycle()
                throw ce
            } catch (e: Throwable) {
                if (!working.isRecycled) working.recycle()
                throw e
            }
        } ?: return null

        return result
    }

    suspend fun loadProcessedBitmap(
        page: DisplayReaderPage,
        autoCrop: Boolean,
        autoSplit: Boolean,
        direction: ReadingDirection
    ): Bitmap? = loadProcessedPage(page, autoCrop, autoSplit, direction)?.bitmap

    suspend fun savePageToGallery(
        context: Context,
        page: DisplayReaderPage,
        autoCrop: Boolean,
        autoSplit: Boolean,
        direction: ReadingDirection,
        mangaTitle: String
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val bitmap = loadProcessedBitmap(page, autoCrop, autoSplit, direction)
                ?: return@withContext Result.failure(IllegalStateException("Página ainda não carregada."))
            val safeTitle = mangaTitle.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(32).ifBlank { "pagina" }
            val partSuffix = when (page.splitPart) {
                PageSplitPart.FULL -> ""
                PageSplitPart.LEFT_HALF -> "_esq"
                PageSplitPart.RIGHT_HALF -> "_dir"
            }
            val fileName = "${safeTitle}_p${page.originalIndex + 1}${partSuffix}_${System.currentTimeMillis() % 10000}.jpg"

            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(
                        MediaStore.Images.Media.RELATIVE_PATH,
                        "${Environment.DIRECTORY_PICTURES}/${AppConstants.GALLERY_ALBUM_NAME}"
                    )
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }

            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext Result.failure(IllegalStateException("Falha ao criar arquivo na galeria."))

            try {
                resolver.openOutputStream(uri)?.use { out ->
                    if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)) {
                        throw IllegalStateException("Erro ao gravar imagem na galeria.")
                    }
                } ?: throw IllegalStateException("Fluxo de saída indisponível.")

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                    resolver.update(uri, done, null, null)
                }
                Result.success(fileName)
            } catch (ce: CancellationException) {
                runCatching { resolver.delete(uri, null, null) }
                throw ce
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                Result.failure(e)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    internal suspend fun prepareShareFile(
        context: Context,
        page: DisplayReaderPage,
        autoCrop: Boolean,
        autoSplit: Boolean,
        direction: ReadingDirection,
        mangaTitle: String
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            val bitmap = loadProcessedBitmap(page, autoCrop, autoSplit, direction)
                ?: return@withContext Result.failure(IllegalStateException("Página ainda não carregada."))
            val shareDir = File(context.cacheDir, "shared_pages").apply { if (!exists()) mkdirs() }
            // Keep cache folder small by cleaning older shared images
            shareDir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(5)?.forEach { it.delete() }

            val safeTitle = mangaTitle.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(28).ifBlank { "zorak_page" }
            val partSuffix = when (page.splitPart) {
                PageSplitPart.FULL -> ""
                PageSplitPart.LEFT_HALF -> "_esq"
                PageSplitPart.RIGHT_HALF -> "_dir"
            }
            val file = File(shareDir, "${safeTitle}_p${page.originalIndex + 1}${partSuffix}.jpg")
            FileOutputStream(file).use { fos ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 90, fos)) {
                    throw IllegalStateException("Erro ao gerar arquivo para compartilhamento.")
                }
            }
            Result.success(file)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun prepareShareUri(
        context: Context,
        page: DisplayReaderPage,
        autoCrop: Boolean,
        autoSplit: Boolean,
        direction: ReadingDirection,
        mangaTitle: String
    ): Result<Uri> = withContext(Dispatchers.IO) {
        val fileResult = prepareShareFile(context, page, autoCrop, autoSplit, direction, mangaTitle)
        fileResult.fold(
            onSuccess = { file ->
                try {
                    Result.success(
                        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    Result.failure(e)
                }
            },
            onFailure = { Result.failure(it) }
        )
    }

    fun evictPage(imageUrl: String) {
        if (imageUrl.isBlank()) return
        rawBytesCache.remove(imageUrl)
        widePageMap.remove(imageUrl)
        val prefix = "$imageUrl|"
        bitmapCache.snapshot().keys.forEach { key ->
            if (key.startsWith(prefix)) {
                bitmapCache.remove(key)
            }
        }
    }

    fun clearMemoryCache() {
        bitmapCache.evictAll()
        rawBytesCache.evictAll()
        widePageMap.clear()
    }

    private fun buildCacheKey(
        imageUrl: String,
        splitPart: PageSplitPart,
        autoCrop: Boolean,
        autoSplit: Boolean
    ): String = "$imageUrl|part=${splitPart.name}|crop=$autoCrop|split=$autoSplit"

    private fun fetchImageBytes(page: SourcePage): ByteArray? {
        if (!page.isLocalFile) {
            rawBytesCache.get(page.imageUrl)?.takeIf { isValidImageBytes(it) }?.let { return it }
            rawBytesCache.remove(page.imageUrl)
        }
        return try {
            val bytes = if (page.isLocalFile) {
                val file = File(page.imageUrl)
                if (file.exists()) file.readBytes() else null
            } else {
                var downloaded: ByteArray? = null
                var lastError: Exception? = null
                // URL principal e, se falhar, alternativas (ex.: MangaDex data-saver).
                for (candidate in listOf(page.imageUrl) + page.fallbackImageUrls) {
                    try {
                        val attemptBytes = networkClient.executeImageRaw(candidate, page.headers).use { response ->
                            if (NetworkClient.isLikelyNonImageContentType(response.header("Content-Type"))) {
                                null
                            } else {
                                response.body?.bytes()
                            }
                        }
                        if (attemptBytes != null && attemptBytes.isNotEmpty() && isValidImageBytes(attemptBytes)) {
                            downloaded = attemptBytes
                            break
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        lastError = e
                    }
                }
                if (downloaded == null && lastError != null) throw lastError
                downloaded
            }
            if (bytes != null && bytes.isNotEmpty() && !page.isLocalFile &&
                bytes.size <= MAX_CACHED_RAW_BYTES && isValidImageBytes(bytes)
            ) {
                rawBytesCache.put(page.imageUrl, bytes)
            }
            bytes
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            null
        }
    }

    private fun isValidImageBytes(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        return bounds.outWidth > 0 && bounds.outHeight > 0
    }

    private fun decodeDownsampled(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return null

        val sampleSize = calculateSampleSize(w, h)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
    }

    companion object {
        private const val MAX_STANDARD_DIM_PX = 2400
        private const val MAX_TEXTURE_DIM_PX = 4096
        private const val MAX_TOTAL_PIXELS = 4_500_000L
        private const val MAX_CACHED_RAW_BYTES = 4 * 1024 * 1024 // 4 MB per single image

        /**
         * Calculates a power-of-two [BitmapFactory.Options.inSampleSize] that prevents OOM and
         * OpenGL texture overflow (> 4096px) while preserving sharpness for tall Webtoon strips
         * (e.g., 800x3600 stays 800x3600 instead of shrinking to 200px wide).
         */
        internal fun calculateSampleSize(width: Int, height: Int): Int {
            if (width <= 0 || height <= 0) return 1
            val aspectRatio = max(width, height).toFloat() / min(width, height).coerceAtLeast(1).toFloat()
            val maxSingleDim = if (aspectRatio > 2.5f) MAX_TEXTURE_DIM_PX else MAX_STANDARD_DIM_PX

            var sampleSize = 1
            while (
                (width / sampleSize) > maxSingleDim ||
                (height / sampleSize) > maxSingleDim ||
                ((width / sampleSize).toLong() * (height / sampleSize).toLong()) > MAX_TOTAL_PIXELS
            ) {
                sampleSize *= 2
            }
            return sampleSize
        }

        /**
         * Splits a wide bitmap (width > height) into its left or right half, preserving every
         * column even when width is odd.
         */
        internal fun splitWideBitmap(source: Bitmap, splitPart: PageSplitPart): Bitmap {
            if (splitPart == PageSplitPart.FULL || source.width <= source.height) return source
            val halfW = source.width / 2
            if (halfW <= 0) return source
            val startX = if (splitPart == PageSplitPart.RIGHT_HALF) halfW else 0
            val sliceW = if (splitPart == PageSplitPart.RIGHT_HALF) source.width - halfW else halfW
            if (sliceW <= 0 || startX + sliceW > source.width) return source
            return Bitmap.createBitmap(source, startX, 0, sliceW, source.height)
        }

        /**
         * Detects and crops uniform white/black scanner margins on Dispatchers.Default using a
         * single bulk [Bitmap.getPixels] read instead of per-pixel JNI calls.
         */
        internal fun cropUniformBorders(bitmap: Bitmap): Bitmap {
            val w = bitmap.width
            val h = bitmap.height
            if (w < 64 || h < 64) return bitmap

            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

            fun pixelAt(x: Int, y: Int): Int = pixels[y * w + x]

            // Sample 4 corners with small inward inset to avoid 1px scanner edge noise
            val inset = 2
            val corners = intArrayOf(
                pixelAt(inset, inset),
                pixelAt(w - 1 - inset, inset),
                pixelAt(inset, h - 1 - inset),
                pixelAt(w - 1 - inset, h - 1 - inset)
            )
            // Pick consensus background color (a corner matching at least 2 other corners, else top-left)
            val bgColor = corners.firstOrNull { candidate ->
                corners.count { other -> colorsClose(candidate, other, 26) } >= 3
            } ?: corners[0]

            val step = 4
            val maxVertCrop = (h * 0.18f).toInt()
            val maxHorizCrop = (w * 0.18f).toInt()

            var top = 0
            var bottom = h - 1
            var left = 0
            var right = w - 1

            while (top < maxVertCrop && isUniformRow(pixels, w, top, 0, w - 1, step, bgColor)) {
                top += 2
            }
            while (bottom > h - 1 - maxVertCrop && isUniformRow(pixels, w, bottom, 0, w - 1, step, bgColor)) {
                bottom -= 2
            }
            while (left < maxHorizCrop && isUniformCol(pixels, w, left, top, bottom, step, bgColor)) {
                left += 2
            }
            while (right > w - 1 - maxHorizCrop && isUniformCol(pixels, w, right, top, bottom, step, bgColor)) {
                right -= 2
            }

            val newW = (right - left + 1).coerceAtLeast(1)
            val newH = (bottom - top + 1).coerceAtLeast(1)
            if (newW >= w - 8 && newH >= h - 8) return bitmap
            if (newW < w * 0.5f || newH < h * 0.5f) return bitmap

            return Bitmap.createBitmap(bitmap, left, top, newW, newH)
        }

        private fun isUniformRow(
            pixels: IntArray,
            width: Int,
            y: Int,
            xStart: Int,
            xEnd: Int,
            step: Int,
            refColor: Int
        ): Boolean {
            val rowOffset = y * width
            var x = xStart
            while (x <= xEnd) {
                if (!colorsClose(pixels[rowOffset + x], refColor, 26)) return false
                x += step
            }
            return colorsClose(pixels[rowOffset + xEnd], refColor, 26)
        }

        private fun isUniformCol(
            pixels: IntArray,
            width: Int,
            x: Int,
            yStart: Int,
            yEnd: Int,
            step: Int,
            refColor: Int
        ): Boolean {
            var y = yStart
            while (y <= yEnd) {
                if (!colorsClose(pixels[y * width + x], refColor, 26)) return false
                y += step
            }
            return colorsClose(pixels[yEnd * width + x], refColor, 26)
        }

        private fun colorsClose(c1: Int, c2: Int, tolerance: Int): Boolean {
            return abs(Color.red(c1) - Color.red(c2)) < tolerance &&
                abs(Color.green(c1) - Color.green(c2)) < tolerance &&
                abs(Color.blue(c1) - Color.blue(c2)) < tolerance
        }
    }
}
