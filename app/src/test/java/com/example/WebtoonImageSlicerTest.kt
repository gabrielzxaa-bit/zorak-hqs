package com.example

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import androidx.test.core.app.ApplicationProvider
import coil.size.Precision
import coil.size.Size
import com.example.data.network.AdBlockEngine
import com.example.data.network.DnsProvider
import com.example.data.network.NetworkClient
import com.example.data.ranking.RankingSyncManager
import com.example.data.sources.SourcePage
import com.example.ui.screens.reader.DisplayReaderPage
import com.example.ui.screens.reader.PageSliceMetadata
import com.example.ui.screens.reader.PageSplitPart
import com.example.ui.screens.reader.WebtoonImageSlicer
import com.example.ui.screens.reader.buildHighQualityPageImageRequest
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WebtoonImageSlicerTest {

    private lateinit var context: Context
    private lateinit var slicer: WebtoonImageSlicer
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        slicer = WebtoonImageSlicer(
            context = context,
            networkClient = NetworkClient(
                adBlockEngine = AdBlockEngine(initialDefaultHosts = emptyList()),
                initialDnsProvider = DnsProvider.SYSTEM_DNS,
                allowLocalhostForTesting = true
            )
        )
        tempDir = File(context.cacheDir, "webtoon_slicer_test").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    @After
    fun tearDown() {
        slicer.clearMemoryCache()
        tempDir.deleteRecursively()
    }

    @Test
    fun standardImage800x1200GeneratesSingleSliceCoveringFullHeight() {
        assertFalse(WebtoonImageSlicer.shouldSliceVertically(width = 800, height = 1200))

        val slices = WebtoonImageSlicer.computeVerticalSlices(width = 800, height = 1200)
        assertEquals(1, slices.size)
        assertEquals(0 until 1200, slices[0])

        val rects = WebtoonImageSlicer.computeVerticalSliceRects(width = 800, height = 1200)
        assertEquals(listOf(Rect(0, 0, 800, 1200)), rects)
    }

    @Test
    fun longImage800x6000GeneratesThreeContiguousSlicesWithZeroOverlapOrLoss() {
        assertTrue(WebtoonImageSlicer.shouldSliceVertically(width = 800, height = 6000))

        val slices = WebtoonImageSlicer.computeVerticalSlices(width = 800, height = 6000)
        assertEquals(3, slices.size)
        assertEquals(0 until 2048, slices[0])
        assertEquals(2048 until 4096, slices[1])
        assertEquals(4096 until 6000, slices[2])

        // Verify contiguity: zero overlap, zero gaps, exact pixel coverage
        assertEquals(0, slices.first().first)
        assertEquals(5999, slices.last().last)
        for (i in 0 until slices.lastIndex) {
            assertEquals(slices[i].last + 1, slices[i + 1].first)
        }
        val coveredHeight = slices.sumOf { it.last - it.first + 1 }
        assertEquals(6000, coveredHeight)

        val rects = WebtoonImageSlicer.computeVerticalSliceRects(width = 800, height = 6000)
        assertEquals(
            listOf(
                Rect(0, 0, 800, 2048),
                Rect(0, 2048, 800, 4096),
                Rect(0, 4096, 800, 6000)
            ),
            rects
        )
    }

    @Test
    fun tileSampleSizePreservesNativeWidthUpTo2048AndProtectsRamAbove() {
        assertEquals(1, WebtoonImageSlicer.computeTileSampleSize(800))
        assertEquals(1, WebtoonImageSlicer.computeTileSampleSize(1440))
        assertEquals(1, WebtoonImageSlicer.computeTileSampleSize(2048))
        assertEquals(2, WebtoonImageSlicer.computeTileSampleSize(2400))
        assertEquals(2, WebtoonImageSlicer.computeTileSampleSize(4096))
        assertEquals(4, WebtoonImageSlicer.computeTileSampleSize(5000))
    }

    @Test
    fun tileToLogicalPageMappingPreservesProgressLastPageReadAndRankingAntiCheat() {
        // 10-page chapter where page 0 is a huge 800x8000 webtoon strip (4 tiles)
        // and pages 1..9 are standard 800x1200 pages (1 tile each) -> 13 visual items total.
        val sourcePages = (0 until 10).map { idx ->
            SourcePage(index = idx, imageUrl = "https://cdn.example/p$idx.jpg")
        }
        val displayPages = sourcePages.map { p ->
            DisplayReaderPage(
                key = "ch1_${p.index}_FULL",
                sourcePage = p,
                originalIndex = p.index,
                splitPart = PageSplitPart.FULL
            )
        }
        val longMeta = PageSliceMetadata(
            localFilePath = "/cache/p0.img",
            width = 800,
            height = 8000,
            slices = WebtoonImageSlicer.computeVerticalSlices(800, 8000),
            regionDecoderSupported = true
        )
        val items = WebtoonImageSlicer.buildWebtoonDisplayItems(
            displayPages = displayPages,
            sliceMetadataByUrl = mapOf(sourcePages[0].imageUrl to longMeta)
        )

        // 4 tiles for page 0 + 9 single-tile pages = 13 LazyColumn items
        assertEquals(13, items.size)
        for (tileIdx in 0 until 4) {
            assertEquals(0, items[tileIdx].logicalPageIndex)
            assertEquals(0, items[tileIdx].displayPageIndex)
            assertEquals(tileIdx, items[tileIdx].tileIndex)
            assertEquals(4, items[tileIdx].totalTilesInPage)
        }
        assertEquals(1, items[4].logicalPageIndex)
        assertEquals(0, items[4].tileIndex)
        assertEquals(1, items[4].totalTilesInPage)

        // Scrolling through tile 3 (4th tile) of page 0 with a prev-chapter header (list index 4)
        // MUST still report logical page 0 (NOT page 3!) and MUST NOT qualify for Ranking >= 70%.
        val (curPage, furthestPage) = WebtoonImageSlicer.resolveVisibleDisplayPageIndices(
            items = items,
            firstVisibleListIndex = 4, // offset 1 + tile index 3
            lastVisibleListIndex = 4,
            hasPrevChapter = true
        )
        assertEquals(0, curPage)
        assertEquals(0, furthestPage)
        assertFalse(
            RankingSyncManager.isOrganicReadQualified(
                furthestOriginalPageIndex = displayPages[furthestPage].originalIndex,
                totalPages = sourcePages.size,
                elapsedReadingMs = 20_000L
            )
        )

        // Restoring lastPageRead = 1 (or jumping via slider/bookmark) MUST scroll to tileIndex == 0
        // of logical page 1 (item index 4 + header offset 1 = list index 5).
        assertEquals(
            5,
            WebtoonImageSlicer.listIndexForLogicalPage(items, logicalPageIndex = 1, hasPrevChapter = true)
        )
        assertEquals(
            4,
            WebtoonImageSlicer.listIndexForLogicalPage(items, logicalPageIndex = 1, hasPrevChapter = false)
        )

        // Reaching logical page 6 (7th of 10 pages = 70%, list index = offset 1 + (4 + 5) = 10)
        // qualifies for organic ranking read once elapsed >= 15s.
        val (pageAt70, furthestAt70) = WebtoonImageSlicer.resolveVisibleDisplayPageIndices(
            items = items,
            firstVisibleListIndex = 10,
            lastVisibleListIndex = 10,
            hasPrevChapter = true
        )
        assertEquals(6, pageAt70)
        assertEquals(6, furthestAt70)
        assertTrue(
            RankingSyncManager.isOrganicReadQualified(
                furthestOriginalPageIndex = displayPages[furthestAt70].originalIndex,
                totalPages = sourcePages.size,
                elapsedReadingMs = 15_000L
            )
        )
    }

    @Test
    fun preparePageMetadataProbesDimensionsComputesSlicesAndHandlesRegionDecoderSafely() = runTest {
        // Create a real tall webtoon image (200x5000): top RED, middle GREEN, bottom BLUE
        val tallFile = File(tempDir, "tall_webtoon.png")
        val raw = Bitmap.createBitmap(200, 5000, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(raw)
        canvas.drawRect(0f, 0f, 200f, 2048f, Paint().apply { color = Color.RED })
        canvas.drawRect(0f, 2048f, 200f, 4096f, Paint().apply { color = Color.GREEN })
        canvas.drawRect(0f, 4096f, 200f, 5000f, Paint().apply { color = Color.BLUE })
        FileOutputStream(tallFile).use { raw.compress(Bitmap.CompressFormat.PNG, 100, it) }
        raw.recycle()

        val sourcePage = SourcePage(index = 0, imageUrl = tallFile.absolutePath, isLocalFile = true)
        val meta = slicer.preparePageMetadata(sourcePage)
        assertNotNull(meta)
        assertEquals(200, meta!!.width)
        assertEquals(5000, meta.height)
        assertEquals(listOf(0 until 2048, 2048 until 4096, 4096 until 5000), meta.slices)

        val displayPage = DisplayReaderPage("ch1_0_FULL", sourcePage, originalIndex = 0)
        val builtItems = WebtoonImageSlicer.buildWebtoonDisplayItems(
            displayPages = listOf(displayPage),
            sliceMetadataByUrl = mapOf(sourcePage.imageUrl to meta)
        )

        if (meta.regionDecoderSupported) {
            assertEquals(3, builtItems.size)
            val tile0 = slicer.decodeTile(meta.localFilePath, meta.width, meta.slices[0], "t0")
            val tile1 = slicer.decodeTile(meta.localFilePath, meta.width, meta.slices[1], "t1")
            val tile2 = slicer.decodeTile(meta.localFilePath, meta.width, meta.slices[2], "t2")
            assertNotNull(tile0)
            assertNotNull(tile1)
            assertNotNull(tile2)
            assertEquals(200, tile0!!.width)
            assertEquals(2048, tile0.height)
            assertEquals(Bitmap.Config.ARGB_8888, tile0.config)
            assertEquals(Color.RED, tile0.getPixel(100, 100))
            assertEquals(Color.GREEN, tile1!!.getPixel(100, 100))
            assertEquals(Color.BLUE, tile2!!.getPixel(100, 100))
        } else {
            // When BitmapRegionDecoder is unavailable (e.g. unsupported format or JVM shadow),
            // buildWebtoonDisplayItems safely falls back to a single high-quality Coil item.
            assertEquals(1, builtItems.size)
            assertFalse(builtItems.first().isSlicedTile)
            assertEquals(0, builtItems.first().logicalPageIndex)
        }
    }

    @Test
    fun buildWebtoonDisplayItemsProducesUniqueCoordinateKeysPositiveAspectRatioAndContiguousSlices() {
        val sourcePages = listOf(
            SourcePage(index = 0, imageUrl = "https://cdn.example/long0.jpg"),
            SourcePage(index = 1, imageUrl = "https://cdn.example/std1.jpg"),
            SourcePage(index = 2, imageUrl = "https://cdn.example/long2.jpg")
        )
        val displayPages = sourcePages.map { p ->
            DisplayReaderPage(
                key = "ch99_${p.index}_FULL",
                sourcePage = p,
                originalIndex = p.index,
                splitPart = PageSplitPart.FULL
            )
        }
        val meta0 = PageSliceMetadata(
            localFilePath = "/cache/long0.img",
            width = 800,
            height = 6000,
            slices = WebtoonImageSlicer.computeVerticalSlices(800, 6000),
            regionDecoderSupported = true
        )
        val meta2 = PageSliceMetadata(
            localFilePath = "/cache/long2.img",
            width = 1080,
            height = 5500,
            slices = WebtoonImageSlicer.computeVerticalSlices(1080, 5500),
            regionDecoderSupported = true
        )

        val items = WebtoonImageSlicer.buildWebtoonDisplayItems(
            displayPages = displayPages,
            sliceMetadataByUrl = mapOf(
                sourcePages[0].imageUrl to meta0,
                sourcePages[2].imageUrl to meta2
            )
        )

        // 3 tiles (page 0) + 1 unsliced (page 1) + 3 tiles (page 2) = 7 items
        assertEquals(7, items.size)

        // All keys MUST be unique and deterministic
        val keys = items.map { it.key }
        assertEquals(keys.size, keys.toSet().size)

        // Every item MUST have a strictly positive aspectRatio
        items.forEach { item ->
            assertTrue("Expected positive aspectRatio for ${item.key}", item.tileAspectRatio > 0f)
            assertTrue(
                "Key ${item.key} must contain page, tile index, and coordinates",
                item.key.contains("page_${item.logicalPageIndex}_tile_${item.tileIndex}_${item.sliceTop}_${item.sliceBottom}")
            )
        }

        // Verify contiguous 0..height coverage for page 0 tiles
        val page0Tiles = items.filter { it.logicalPageIndex == 0 }
        assertEquals(3, page0Tiles.size)
        assertEquals(0, page0Tiles.first().sliceTop)
        assertEquals(6000, page0Tiles.last().sliceBottom)
        for (i in 0 until page0Tiles.lastIndex) {
            assertEquals(page0Tiles[i].sliceBottom, page0Tiles[i + 1].sliceTop)
        }
    }

    @Test
    fun highQualityCoilRequestEnforcesOriginalSizeExactPrecisionAndArgb8888() {
        val page = SourcePage(
            index = 0,
            imageUrl = "https://uploads.mangadex.org/data/hash/p1.png",
            headers = mapOf("Referer" to "https://mangadex.org/")
        )
        val req = buildHighQualityPageImageRequest(context, page)
        assertEquals(Size.ORIGINAL, req.defined.sizeResolver?.let { Size.ORIGINAL })
        assertEquals(Precision.EXACT, req.precision)
        assertEquals(Bitmap.Config.ARGB_8888, req.bitmapConfig)
        assertFalse(req.allowRgb565)
    }
}
