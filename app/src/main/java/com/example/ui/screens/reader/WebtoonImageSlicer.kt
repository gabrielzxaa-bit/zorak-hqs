package com.example.ui.screens.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import android.util.LruCache
import com.example.data.network.NetworkClient
import com.example.data.sources.SourcePage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Probed metadata for a chapter page stored on disk (offline or disk-cached).
 * Computed using `BitmapFactory.Options(inJustDecodeBounds = true)` with zero pixel allocation.
 */
data class PageSliceMetadata(
    val localFilePath: String,
    val width: Int,
    val height: Int,
    val slices: List<IntRange>,
    val regionDecoderSupported: Boolean
)

/**
 * Explicit Webtoon display item mapping a visual tile in the `LazyColumn` back to its
 * canonical [logicalPageIndex] (real page in the chapter) and [displayPageIndex].
 *
 * This guarantees that slicing a long vertical manhwa page into N tiles NEVER corrupts
 * `currentPage`, `lastPageRead`, bookmarks, or the `>= 70%` anti-cheat threshold for Ranking.
 */
data class ReaderDisplayItem(
    val key: String,
    val displayPage: DisplayReaderPage,
    val logicalPageIndex: Int,
    val displayPageIndex: Int,
    val tileIndex: Int,
    val totalTilesInPage: Int,
    val sliceRange: IntRange? = null,
    val imageWidth: Int = 0,
    val imageHeight: Int = 0,
    val localFilePath: String? = null
) {
    val isSlicedTile: Boolean
        get() = totalTilesInPage > 1 && sliceRange != null && !localFilePath.isNullOrBlank() && imageWidth > 0

    val sliceTop: Int
        get() = sliceRange?.first ?: 0

    val sliceBottom: Int
        get() = sliceRange?.let { it.last + 1 } ?: imageHeight

    val sliceHeight: Int
        get() = sliceRange?.let { (it.last - it.first + 1).coerceAtLeast(1) } ?: imageHeight

    val tileAspectRatio: Float
        get() = if (imageWidth > 0 && sliceHeight > 0) {
            (imageWidth.toFloat() / sliceHeight.toFloat()).coerceIn(0.05f, 20f)
        } else {
            0.7f
        }
}

/**
 * Native Webtoon/Manhwa vertical image slicer using [BitmapRegionDecoder] with zero external
 * dependencies.
 *
 * - Reads dimensions via `inJustDecodeBounds = true` without loading full bitmaps into RAM.
 * - Slices tall strips (`height > 2048` or `height > width * 2.5f`) into contiguous strips of at
 *   most `2048 px` height, preserving 100% native width (`inSampleSize = 1` whenever `width <= 2048`)
 *   and `Bitmap.Config.ARGB_8888`.
 * - Decodes tiles strictly on demand on [Dispatchers.IO] backed by a bounded LRU cache so memory
 *   usage stays low even on 100+ page manhwa chapters.
 * - Falls back safely (`regionDecoderSupported = false`) if an image format is not supported by
 *   [BitmapRegionDecoder], allowing the UI to fall back to the high-quality Coil pipeline.
 */
class WebtoonImageSlicer(
    context: Context,
    private val networkClient: NetworkClient
) {
    private val cacheDir = File(context.cacheDir, "webtoon_slice_cache").apply {
        if (!exists()) mkdirs()
    }

    // Bounded LRU cache (8 MB..32 MB depending on heap) so only visible/nearby tiles stay in RAM.
    private val maxTileCacheKb: Int =
        (Runtime.getRuntime().maxMemory() / 1024L / 10L).toInt().coerceIn(8 * 1024, 32 * 1024)

    private val tileBitmapCache = object : LruCache<String, Bitmap>(maxTileCacheKb) {
        override fun sizeOf(key: String, value: Bitmap): Int {
            return (value.byteCount / 1024).coerceAtLeast(1)
        }
    }

    private val metadataCache = ConcurrentHashMap<String, PageSliceMetadata>()
    private val downloadLocks = ConcurrentHashMap<String, Mutex>()
    private val fileDecoderLocks = ConcurrentHashMap<String, Mutex>()

    private fun downloadLockFor(url: String): Mutex =
        downloadLocks.computeIfAbsent(url) { Mutex() }

    private fun decoderLockFor(filePath: String): Mutex =
        fileDecoderLocks.computeIfAbsent(filePath) { Mutex() }

    fun getCachedMetadata(imageUrl: String): PageSliceMetadata? = metadataCache[imageUrl]

    /**
     * Ensures the page exists on disk (offline file or bounded disk cache) and probes its
     * dimensions and [BitmapRegionDecoder] compatibility without allocating pixel memory.
     */
    suspend fun preparePageMetadata(page: SourcePage): PageSliceMetadata? = withContext(Dispatchers.IO) {
        val existing = metadataCache[page.imageUrl]
        if (existing != null && File(existing.localFilePath).exists()) {
            return@withContext existing
        }
        coroutineContext.ensureActive()

        val localFile = downloadLockFor(page.imageUrl).withLock {
            val cachedAfterLock = metadataCache[page.imageUrl]
            if (cachedAfterLock != null && File(cachedAfterLock.localFilePath).exists()) {
                return@withLock File(cachedAfterLock.localFilePath)
            }
            resolveOrDownloadToDisk(page)
        } ?: return@withContext null
        coroutineContext.ensureActive()

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(localFile.absolutePath, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width <= 0 || height <= 0) {
            if (!page.isLocalFile && localFile.parentFile == cacheDir) {
                runCatching { localFile.delete() }
            }
            return@withContext null
        }

        val slices = computeVerticalSlices(width, height, DEFAULT_MAX_SLICE_HEIGHT)
        val needsSlicing = shouldSliceVertically(width, height, DEFAULT_MAX_SLICE_HEIGHT) && slices.size > 1
        val regionSupported = if (needsSlicing) {
            decoderLockFor(localFile.absolutePath).withLock {
                probeRegionDecoderSupport(localFile)
            }
        } else {
            false
        }

        val metadata = PageSliceMetadata(
            localFilePath = localFile.absolutePath,
            width = width,
            height = height,
            slices = slices,
            regionDecoderSupported = regionSupported
        )
        metadataCache[page.imageUrl] = metadata
        metadata
    }

    /**
     * Decodes a single vertical tile (`Rect(0, sliceRange.first, imageWidth, sliceRange.last + 1)`)
     * on [Dispatchers.IO] using a per-file synchronized [BitmapRegionDecoder] with
     * `Bitmap.Config.ARGB_8888` and `inSampleSize = 1` (unless `imageWidth > 2048`).
     */
    suspend fun decodeTile(
        localFilePath: String,
        imageWidth: Int,
        sliceRange: IntRange,
        tileCacheKey: String
    ): Bitmap? = withContext(Dispatchers.IO) {
        tileBitmapCache.get(tileCacheKey)?.takeIf { !it.isRecycled }?.let { return@withContext it }
        coroutineContext.ensureActive()

        val file = File(localFilePath)
        if (!file.exists() || file.length() <= 0L || imageWidth <= 0 || sliceRange.isEmpty()) {
            return@withContext null
        }

        val rect = Rect(0, sliceRange.first, imageWidth, sliceRange.last + 1)
        val sampleSize = computeTileSampleSize(imageWidth, DEFAULT_MAX_TILE_WIDTH)

        decoderLockFor(file.absolutePath).withLock {
            tileBitmapCache.get(tileCacheKey)?.takeIf { !it.isRecycled }?.let { return@withLock it }
            coroutineContext.ensureActive()

            for (attempt in 0 until MAX_TILE_DECODE_ATTEMPTS) {
                coroutineContext.ensureActive()
                val options = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                try {
                    val decoder = openRegionDecoder(file)
                    if (decoder == null) {
                        if (attempt + 1 < MAX_TILE_DECODE_ATTEMPTS) continue else return@withLock null
                    }
                    try {
                        coroutineContext.ensureActive()
                        val bitmap = decoder.decodeRegion(rect, options)
                        if (bitmap != null && !bitmap.isRecycled) {
                            tileBitmapCache.put(tileCacheKey, bitmap)
                            return@withLock bitmap
                        }
                    } finally {
                        runCatching { decoder.recycle() }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: OutOfMemoryError) {
                    tileBitmapCache.evictAll()
                } catch (_: Exception) {
                    // Retry once before returning null so the caller can fall back safely
                }
            }
            null
        }
    }

    fun clearMemoryCache() {
        tileBitmapCache.evictAll()
        metadataCache.clear()
    }

    fun clearAllCaches(pageUrls: Collection<String> = emptyList()) {
        clearMemoryCache()
        pageUrls.forEach { url ->
            if (url.isNotBlank()) {
                val cached = File(cacheDir, "${sha256Hex(url)}.img")
                if (cached.exists()) {
                    runCatching { cached.delete() }
                }
            }
        }
    }

    private fun resolveOrDownloadToDisk(page: SourcePage): File? {
        if (page.isLocalFile) {
            val f = File(page.imageUrl)
            return f.takeIf { it.exists() && it.length() > 0L }
        }
        val target = File(cacheDir, "${sha256Hex(page.imageUrl)}.img")
        if (target.exists() && target.length() > 0L) {
            if (isValidImageFile(target)) {
                target.setLastModified(System.currentTimeMillis())
                return target
            }
            runCatching { target.delete() }
        }
        val candidates = listOf(page.imageUrl) + page.fallbackImageUrls
        for (candidate in candidates) {
            val tempFile = File(cacheDir, "${target.name}.${System.nanoTime()}.tmp")
            try {
                val downloadedOk = networkClient.executeImageRaw(candidate, page.headers).use { response ->
                    if (NetworkClient.isLikelyNonImageContentType(response.header("Content-Type"))) {
                        false
                    } else {
                        val body = response.body ?: return@use false
                        FileOutputStream(tempFile).use { out ->
                            body.byteStream().use { input ->
                                input.copyTo(out, bufferSize = 16 * 1024)
                            }
                            out.flush()
                            runCatching { out.fd.sync() }
                        }
                        tempFile.length() > 0L && isValidImageFile(tempFile)
                    }
                }
                if (!downloadedOk) {
                    tempFile.delete()
                    continue
                }
                // Atomic rename: never delete an existing valid target before rename succeeds on POSIX/Android.
                if (!tempFile.renameTo(target)) {
                    if (target.exists() && target.length() > 0L && isValidImageFile(target)) {
                        tempFile.delete()
                    } else {
                        target.delete()
                        if (!tempFile.renameTo(target)) {
                            tempFile.delete()
                            continue
                        }
                    }
                }
                trimDiskCacheIfNeeded()
                return target
            } catch (ce: CancellationException) {
                tempFile.delete()
                throw ce
            } catch (_: Exception) {
                tempFile.delete()
            }
        }
        return null
    }

    private fun isValidImageFile(file: File): Boolean {
        if (!file.exists() || file.length() <= 0L) return false
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        return bounds.outWidth > 0 && bounds.outHeight > 0
    }

    private fun trimDiskCacheIfNeeded() {
        runCatching {
            val files = cacheDir.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") } ?: return
            var totalBytes = files.sumOf { it.length() }
            if (totalBytes <= MAX_DISK_CACHE_BYTES) return
            val sortedOldestFirst = files.sortedBy { it.lastModified() }
            for (file in sortedOldestFirst) {
                if (totalBytes <= DISK_CACHE_TARGET_BYTES) break
                val len = file.length()
                if (file.delete()) {
                    totalBytes -= len
                }
            }
        }
    }

    private fun probeRegionDecoderSupport(file: File): Boolean {
        return try {
            val decoder = openRegionDecoder(file) ?: return false
            try {
                decoder.width > 0 && decoder.height > 0
            } finally {
                runCatching { decoder.recycle() }
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun openRegionDecoder(file: File): BitmapRegionDecoder? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            BitmapRegionDecoder.newInstance(file.absolutePath)
        } else {
            @Suppress("DEPRECATION")
            BitmapRegionDecoder.newInstance(file.absolutePath, false)
        }
    }

    private fun sha256Hex(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            for (b in digest) {
                val i = b.toInt() and 0xFF
                if (i < 16) append('0')
                append(i.toString(16))
            }
        }
    }

    companion object {
        const val DEFAULT_MAX_SLICE_HEIGHT = 2048
        const val DEFAULT_MAX_TILE_WIDTH = 2048
        const val LONG_ASPECT_RATIO_THRESHOLD = 2.5f
        private const val MAX_TILE_DECODE_ATTEMPTS = 2
        private const val MAX_DISK_CACHE_BYTES = 120L * 1024L * 1024L
        private const val DISK_CACHE_TARGET_BYTES = 90L * 1024L * 1024L

        /**
         * Returns true when an image should go through the vertical slicing pipeline
         * (`height > maxSliceHeight` or `height > width * 2.5f`).
         */
        fun shouldSliceVertically(
            width: Int,
            height: Int,
            maxSliceHeight: Int = DEFAULT_MAX_SLICE_HEIGHT
        ): Boolean {
            if (width <= 0 || height <= 0) return false
            return height > maxSliceHeight || height.toFloat() > width.toFloat() * LONG_ASPECT_RATIO_THRESHOLD
        }

        /**
         * Computes contiguous vertical slices (`IntRange`, inclusive of both ends, i.e. `top until bottom`)
         * covering `0 until height` with zero overlap and zero dropped pixels.
         *
         * Example:
         * - `800x1200` (max 2048) -> `[0..1199]` (1 slice covering `0 until 1200`)
         * - `800x6000` (max 2048) -> `[0..2047, 2048..4095, 4096..5999]` (3 contiguous slices)
         */
        fun computeVerticalSlices(
            width: Int,
            height: Int,
            maxSliceHeight: Int = DEFAULT_MAX_SLICE_HEIGHT
        ): List<IntRange> {
            if (width <= 0 || height <= 0) return emptyList()
            val safeMax = maxSliceHeight.coerceAtLeast(1)
            if (height <= safeMax) {
                return listOf(0 until height)
            }
            val slices = mutableListOf<IntRange>()
            var top = 0
            while (top < height) {
                val bottom = minOf(top + safeMax, height)
                slices.add(top until bottom)
                top = bottom
            }
            return slices
        }

        /**
         * Convenience helper returning Android [Rect] bounds (`left = 0, top, right = width, bottom`)
         * for each vertical slice.
         */
        fun computeVerticalSliceRects(
            width: Int,
            height: Int,
            maxSliceHeight: Int = DEFAULT_MAX_SLICE_HEIGHT
        ): List<Rect> {
            return computeVerticalSlices(width, height, maxSliceHeight).map { range ->
                Rect(0, range.first, width, range.last + 1)
            }
        }

        /**
         * Preserves 100% native width (`inSampleSize = 1`) whenever `width <= maxWidth` (2048px),
         * applying power-of-two downsampling only if `width > maxWidth` to protect RAM.
         */
        fun computeTileSampleSize(
            width: Int,
            maxWidth: Int = DEFAULT_MAX_TILE_WIDTH
        ): Int {
            if (width <= 0 || maxWidth <= 0) return 1
            var sample = 1
            while ((width / sample) > maxWidth) {
                sample *= 2
            }
            return sample
        }

        /**
         * Expands [displayPages] into [ReaderDisplayItem] tiles for Webtoon mode while preserving
         * each item's exact [ReaderDisplayItem.logicalPageIndex] and [ReaderDisplayItem.displayPageIndex].
         */
        fun buildWebtoonDisplayItems(
            displayPages: List<DisplayReaderPage>,
            sliceMetadataByUrl: Map<String, PageSliceMetadata>
        ): List<ReaderDisplayItem> {
            if (displayPages.isEmpty()) return emptyList()
            val items = ArrayList<ReaderDisplayItem>(displayPages.size)
            displayPages.forEachIndexed { displayIdx, page ->
                val meta = sliceMetadataByUrl[page.sourcePage.imageUrl]
                if (
                    meta != null &&
                    meta.regionDecoderSupported &&
                    shouldSliceVertically(meta.width, meta.height) &&
                    meta.slices.size > 1
                ) {
                    meta.slices.forEachIndexed { tileIdx, range ->
                        val sliceTop = range.first
                        val sliceBottom = range.last + 1
                        items.add(
                            ReaderDisplayItem(
                                key = "${page.key}_page_${page.originalIndex}_tile_${tileIdx}_${sliceTop}_${sliceBottom}",
                                displayPage = page,
                                logicalPageIndex = page.originalIndex,
                                displayPageIndex = displayIdx,
                                tileIndex = tileIdx,
                                totalTilesInPage = meta.slices.size,
                                sliceRange = range,
                                imageWidth = meta.width,
                                imageHeight = meta.height,
                                localFilePath = meta.localFilePath
                            )
                        )
                    }
                } else {
                    val fullBottom = meta?.height ?: 0
                    items.add(
                        ReaderDisplayItem(
                            key = "${page.key}_page_${page.originalIndex}_tile_0_0_${fullBottom}",
                            displayPage = page,
                            logicalPageIndex = page.originalIndex,
                            displayPageIndex = displayIdx,
                            tileIndex = 0,
                            totalTilesInPage = 1,
                            sliceRange = meta?.let { 0 until it.height },
                            imageWidth = meta?.width ?: 0,
                            imageHeight = meta?.height ?: 0,
                            localFilePath = meta?.localFilePath
                        )
                    )
                }
            }
            return items
        }

        /**
         * Resolves the `LazyColumn` index of the FIRST tile (`tileIndex == 0`) for a given
         * [displayPageIndex], accounting for the optional previous-chapter header banner.
         */
        fun listIndexForDisplayPage(
            items: List<ReaderDisplayItem>,
            displayPageIndex: Int,
            hasPrevChapter: Boolean
        ): Int {
            val offset = ReaderLayoutEngine.webtoonHeaderOffset(hasPrevChapter)
            if (items.isEmpty()) return offset
            val exactFirstTile = items.indexOfFirst {
                it.displayPageIndex == displayPageIndex && it.tileIndex == 0
            }
            if (exactFirstTile >= 0) return exactFirstTile + offset
            val anyTile = items.indexOfFirst { it.displayPageIndex == displayPageIndex }
            if (anyTile >= 0) return anyTile + offset
            return offset
        }

        /**
         * Resolves the `LazyColumn` index of the FIRST tile (`tileIndex == 0`) for a given
         * [logicalPageIndex] (canonical chapter page index), accounting for the header offset.
         */
        fun listIndexForLogicalPage(
            items: List<ReaderDisplayItem>,
            logicalPageIndex: Int,
            hasPrevChapter: Boolean
        ): Int {
            val offset = ReaderLayoutEngine.webtoonHeaderOffset(hasPrevChapter)
            if (items.isEmpty()) return offset
            val exactFirstTile = items.indexOfFirst {
                it.logicalPageIndex == logicalPageIndex && it.tileIndex == 0
            }
            if (exactFirstTile >= 0) return exactFirstTile + offset
            val anyTile = items.indexOfFirst { it.logicalPageIndex == logicalPageIndex }
            if (anyTile >= 0) return anyTile + offset
            return offset
        }

        /**
         * Maps the visible `LazyColumn` item range (`firstVisibleListIndex..lastVisibleListIndex`)
         * back to `(currentDisplayPageIndex, furthestDisplayPageIndex)` so progress, `lastPageRead`,
         * bookmarks, and Ranking anti-cheat ALWAYS use canonical page indices instead of tile counts.
         */
        fun resolveVisibleDisplayPageIndices(
            items: List<ReaderDisplayItem>,
            firstVisibleListIndex: Int,
            lastVisibleListIndex: Int,
            hasPrevChapter: Boolean
        ): Pair<Int, Int> {
            if (items.isEmpty()) return 0 to 0
            val offset = ReaderLayoutEngine.webtoonHeaderOffset(hasPrevChapter)
            val lastItemListIdx = offset + items.lastIndex
            if (lastVisibleListIndex > lastItemListIdx && firstVisibleListIndex >= offset) {
                val lastDisplay = items.last().displayPageIndex
                return lastDisplay to lastDisplay
            }
            val firstIdx = (firstVisibleListIndex - offset).coerceIn(0, items.lastIndex)
            val lastIdx = (lastVisibleListIndex - offset).coerceIn(firstIdx, items.lastIndex)
            return items[firstIdx].displayPageIndex to items[lastIdx].displayPageIndex
        }
    }
}
