package com.example

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.ui.geometry.Offset
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ReadingDirection
import com.example.data.network.AdBlockEngine
import com.example.data.network.DnsProvider
import com.example.data.network.NetworkClient
import com.example.data.sources.SourcePage
import com.example.ui.screens.reader.DisplayReaderPage
import com.example.ui.screens.reader.EdgeSwipeAction
import com.example.ui.screens.reader.PageImageProcessor
import com.example.ui.screens.reader.PageSplitPart
import com.example.ui.screens.reader.ReaderLayoutEngine
import com.example.ui.screens.reader.TapZone
import com.example.ui.screens.reader.TapZoneAction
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
class ReaderEngineTest {

    private lateinit var context: Context
    private lateinit var processor: PageImageProcessor
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        processor = PageImageProcessor(
            NetworkClient(
                adBlockEngine = AdBlockEngine(initialDefaultHosts = emptyList()),
                initialDnsProvider = DnsProvider.SYSTEM_DNS,
                allowLocalhostForTesting = true
            )
        )
        tempDir = File(context.cacheDir, "reader_test_pages").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    @After
    fun tearDown() {
        processor.clearMemoryCache()
        tempDir.deleteRecursively()
    }

    @Test
    fun autoSplitSplitsOnlyWidePagesAndRespectsRtlAndLtr() {
        val pages = listOf(
            SourcePage(index = 0, imageUrl = "p0.jpg"),
            SourcePage(index = 1, imageUrl = "wide.jpg"),
            SourcePage(index = 2, imageUrl = "p2.jpg")
        )
        val wideUrls = setOf("wide.jpg")

        // RTL: portrait pages stay FULL; wide page splits RIGHT_HALF -> LEFT_HALF
        val rtlDisplay = ReaderLayoutEngine.buildDisplayPages(
            chapterId = "ch1",
            pages = pages,
            autoSplit = true,
            direction = ReadingDirection.RTL,
            widePageUrls = wideUrls
        )
        assertEquals(4, rtlDisplay.size)
        assertEquals(PageSplitPart.FULL, rtlDisplay[0].splitPart)
        assertEquals(0, rtlDisplay[0].originalIndex)
        assertEquals(PageSplitPart.RIGHT_HALF, rtlDisplay[1].splitPart)
        assertEquals(1, rtlDisplay[1].originalIndex)
        assertEquals(PageSplitPart.LEFT_HALF, rtlDisplay[2].splitPart)
        assertEquals(1, rtlDisplay[2].originalIndex)
        assertEquals(PageSplitPart.FULL, rtlDisplay[3].splitPart)
        assertEquals(2, rtlDisplay[3].originalIndex)

        // LTR: wide page splits LEFT_HALF -> RIGHT_HALF
        val ltrDisplay = ReaderLayoutEngine.buildDisplayPages(
            chapterId = "ch1",
            pages = pages,
            autoSplit = true,
            direction = ReadingDirection.LTR,
            widePageUrls = wideUrls
        )
        assertEquals(4, ltrDisplay.size)
        assertEquals(PageSplitPart.LEFT_HALF, ltrDisplay[1].splitPart)
        assertEquals(PageSplitPart.RIGHT_HALF, ltrDisplay[2].splitPart)

        // Auto-split disabled: no page is duplicated
        val offDisplay = ReaderLayoutEngine.buildDisplayPages(
            chapterId = "ch1",
            pages = pages,
            autoSplit = false,
            direction = ReadingDirection.RTL,
            widePageUrls = wideUrls
        )
        assertEquals(3, offDisplay.size)
        assertTrue(offDisplay.all { it.splitPart == PageSplitPart.FULL })
    }

    @Test
    fun resolveAnchorKeepsUserOnSamePageWhenEarlierWidePageExpands() {
        val pages = (0..3).map { SourcePage(index = it, imageUrl = "p$it.jpg") }
        val before = ReaderLayoutEngine.buildDisplayPages(
            chapterId = "ch1",
            pages = pages,
            autoSplit = true,
            direction = ReadingDirection.RTL,
            widePageUrls = emptySet()
        )
        // User is viewing page 2 (index 2)
        val anchor = before[2]

        // Page 1 is discovered to be wide and expands into 2 display pages
        val after = ReaderLayoutEngine.buildDisplayPages(
            chapterId = "ch1",
            pages = pages,
            autoSplit = true,
            direction = ReadingDirection.RTL,
            widePageUrls = setOf("p1.jpg")
        )
        val newIndex = ReaderLayoutEngine.resolveAnchorDisplayIndex(
            newDisplayPages = after,
            anchorPage = anchor,
            fallbackIndex = 2,
            direction = ReadingDirection.RTL
        )
        assertEquals(3, newIndex)
        assertEquals(2, after[newIndex].originalIndex)
    }

    @Test
    fun doublePageSpreadsRespectSoloWideAndRtlOrder() {
        val pages = (0..4).map { SourcePage(index = it, imageUrl = "p$it.jpg") }
        val display = ReaderLayoutEngine.buildDisplayPages(
            chapterId = "ch1",
            pages = pages,
            autoSplit = false,
            direction = ReadingDirection.RTL,
            widePageUrls = setOf("p2.jpg")
        )
        val spreads = ReaderLayoutEngine.buildDoublePageSpreads(
            displayPages = display,
            widePageUrls = setOf("p2.jpg"),
            autoSplit = false
        )
        // Expected spreads: [p0, p1], [p2 (solo wide)], [p3, p4]
        assertEquals(3, spreads.size)
        assertEquals(listOf(0, 1), spreads[0].map { it.originalIndex })
        assertEquals(listOf(2), spreads[1].map { it.originalIndex })
        assertEquals(listOf(3, 4), spreads[2].map { it.originalIndex })

        // RTL visual row puts earlier reading page (p0) on the RIGHT and later page (p1) on the LEFT
        val rtlRow = ReaderLayoutEngine.orderSpreadForVisualRow(spreads[0], ReadingDirection.RTL)
        assertEquals(listOf(1, 0), rtlRow.map { it.originalIndex })

        val ltrRow = ReaderLayoutEngine.orderSpreadForVisualRow(spreads[0], ReadingDirection.LTR)
        assertEquals(listOf(0, 1), ltrRow.map { it.originalIndex })

        // Last spread furthest index resolves to 4 (marking chapter completed even with even page count)
        assertEquals(3, ReaderLayoutEngine.firstDisplayIndexInSpread(spreads, 2, display))
        assertEquals(4, ReaderLayoutEngine.lastDisplayIndexInSpread(spreads, 2, display))
    }

    @Test
    fun webtoonHeaderOffsetMapsPageIndicesAccurately() {
        // Without prev chapter banner
        assertEquals(0, ReaderLayoutEngine.webtoonListIndexForDisplayPage(0, hasPrevChapter = false))
        assertEquals(2, ReaderLayoutEngine.webtoonListIndexForDisplayPage(2, hasPrevChapter = false))

        // With prev chapter banner at list index 0
        assertEquals(1, ReaderLayoutEngine.webtoonListIndexForDisplayPage(0, hasPrevChapter = true))
        assertEquals(3, ReaderLayoutEngine.webtoonListIndexForDisplayPage(2, hasPrevChapter = true))

        // Reading page 0 (at list index 1) maps back to display index 0
        assertEquals(
            0,
            ReaderLayoutEngine.webtoonDisplayPageForListState(
                firstVisibleItemIndex = 1,
                lastVisibleItemIndex = 2,
                totalDisplayPages = 5,
                hasPrevChapter = true
            )
        )
        // Scrolling to bottom (next chapter banner visible at index 6) reports last display page 4
        assertEquals(
            4,
            ReaderLayoutEngine.webtoonDisplayPageForListState(
                firstVisibleItemIndex = 4,
                lastVisibleItemIndex = 6,
                totalDisplayPages = 5,
                hasPrevChapter = true
            )
        )
    }

    @Test
    fun tapZonesAndEdgeSwipesRespectRtlAndLtr() {
        assertEquals(
            TapZoneAction.NEXT_PAGE,
            ReaderLayoutEngine.resolveTapAction(TapZone.LEFT, tapZonesEnabled = true, direction = ReadingDirection.RTL)
        )
        assertEquals(
            TapZoneAction.PREV_PAGE,
            ReaderLayoutEngine.resolveTapAction(TapZone.RIGHT, tapZonesEnabled = true, direction = ReadingDirection.RTL)
        )
        assertEquals(
            TapZoneAction.PREV_PAGE,
            ReaderLayoutEngine.resolveTapAction(TapZone.LEFT, tapZonesEnabled = true, direction = ReadingDirection.LTR)
        )
        assertEquals(
            TapZoneAction.NEXT_PAGE,
            ReaderLayoutEngine.resolveTapAction(TapZone.RIGHT, tapZonesEnabled = true, direction = ReadingDirection.LTR)
        )
        assertEquals(
            TapZoneAction.TOGGLE_CONTROLS,
            ReaderLayoutEngine.resolveTapAction(TapZone.LEFT, tapZonesEnabled = false, direction = ReadingDirection.RTL)
        )

        // Overscroll chapter transitions
        assertEquals(
            EdgeSwipeAction.NEXT_CHAPTER,
            ReaderLayoutEngine.resolveEdgeSwipeAction(
                accumulatedDeltaX = 150f,
                thresholdPx = 100f,
                isAtFirstPage = false,
                isAtLastPage = true,
                direction = ReadingDirection.RTL
            )
        )
        assertEquals(
            EdgeSwipeAction.NEXT_CHAPTER,
            ReaderLayoutEngine.resolveEdgeSwipeAction(
                accumulatedDeltaX = -150f,
                thresholdPx = 100f,
                isAtFirstPage = false,
                isAtLastPage = true,
                direction = ReadingDirection.LTR
            )
        )
        assertEquals(
            EdgeSwipeAction.PREV_CHAPTER,
            ReaderLayoutEngine.resolveEdgeSwipeAction(
                accumulatedDeltaX = 150f,
                thresholdPx = 100f,
                isAtFirstPage = true,
                isAtLastPage = false,
                direction = ReadingDirection.LTR
            )
        )
    }

    @Test
    fun zoomPanClampingAndDoubleTapOffsetStayWithinContainerBounds() {
        // Unzoomed resets to zero
        assertEquals(Offset.Zero, ReaderLayoutEngine.clampPanOffset(Offset(200f, -300f), 1000f, 2000f, 1f))

        // At 2x zoom on 1000x2000 container: maxX = 500, maxY = 1000
        val clamped = ReaderLayoutEngine.clampPanOffset(Offset(900f, -1500f), 1000f, 2000f, 2f)
        assertEquals(500f, clamped.x, 0.01f)
        assertEquals(-1000f, clamped.y, 0.01f)

        // Double tap near top-left shifts content positively (toward center), clamped within bounds
        val dtOffset = ReaderLayoutEngine.calculateDoubleTapOffset(Offset(100f, 200f), 1000f, 2000f, 2f)
        assertTrue(dtOffset.x in 0f..500f)
        assertTrue(dtOffset.y in 0f..1000f)
    }

    @Test
    fun sampleSizePreservesSharpnessForWebtoonStripsAndProtectsMemory() {
        // Normal manga page 1200x1800 -> crisp 1x
        assertEquals(1, PageImageProcessor.calculateSampleSize(1200, 1800))
        // Tall Webtoon strip 800x3600 (2.88 MP, aspect 4.5, <= 4096px) -> crisp 1x!
        assertEquals(1, PageImageProcessor.calculateSampleSize(800, 3600))
        // Ultra-tall Webtoon strip 800x7000 (> 4096px) -> 2x (400x3500, safe for GL texture limit)
        assertEquals(2, PageImageProcessor.calculateSampleSize(800, 7000))
        // Huge 4800x3400 spread -> downsampled to prevent OOM
        assertTrue(PageImageProcessor.calculateSampleSize(4800, 3400) >= 2)
    }

    @Test
    fun autoSplitAndAutoCropProcessBitmapsAccuratelyAndCleanly() = runTest {
        // 1. Create a wide image (400x200): left half RED, right half BLUE, with white scanner borders
        val wideFile = File(tempDir, "wide_spread.png")
        val rawWide = Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(rawWide)
        canvas.drawColor(Color.WHITE)
        val leftPaint = Paint().apply { color = Color.RED }
        val rightPaint = Paint().apply { color = Color.BLUE }
        canvas.drawRect(24f, 24f, 198f, 176f, leftPaint)
        canvas.drawRect(202f, 24f, 376f, 176f, rightPaint)
        FileOutputStream(wideFile).use { rawWide.compress(Bitmap.CompressFormat.PNG, 100, it) }
        rawWide.recycle()

        // 2. Create a portrait image (200x320)
        val portraitFile = File(tempDir, "portrait.png")
        val rawPortrait = Bitmap.createBitmap(200, 320, Bitmap.Config.ARGB_8888)
        Canvas(rawPortrait).drawColor(Color.DKGRAY)
        FileOutputStream(portraitFile).use { rawPortrait.compress(Bitmap.CompressFormat.PNG, 100, it) }
        rawPortrait.recycle()

        val wideSource = SourcePage(0, wideFile.absolutePath, isLocalFile = true)
        val portraitSource = SourcePage(1, portraitFile.absolutePath, isLocalFile = true)

        // Probe local wide pages (zero pixel allocation)
        val detectedWide = processor.probeLocalWidePages(listOf(wideSource, portraitSource))
        assertEquals(setOf(wideFile.absolutePath), detectedWide)

        // Split RIGHT_HALF (should be BLUE) without crop -> 200x200
        val rightPage = DisplayReaderPage("ch_0_R", wideSource, 0, PageSplitPart.RIGHT_HALF)
        val rightRes = processor.loadProcessedPage(rightPage, autoCrop = false, autoSplit = true, ReadingDirection.RTL)
        assertNotNull(rightRes)
        assertTrue(rightRes!!.isWideSpread)
        assertEquals(200, rightRes.bitmap.width)
        assertEquals(200, rightRes.bitmap.height)
        val rightCenter = rightRes.bitmap.getPixel(100, 100)
        assertTrue(
            "Expected BLUE in right half, got rgb=(${Color.red(rightCenter)},${Color.green(rightCenter)},${Color.blue(rightCenter)})",
            Color.blue(rightCenter) > 180 && Color.red(rightCenter) < 60
        )

        // Split LEFT_HALF (should be RED) with Auto-Crop -> trimmed white borders (< 200x200)
        val leftPage = DisplayReaderPage("ch_0_L", wideSource, 0, PageSplitPart.LEFT_HALF)
        val leftCropped = processor.loadProcessedPage(leftPage, autoCrop = true, autoSplit = true, ReadingDirection.RTL)
        assertNotNull(leftCropped)
        assertTrue("Expected auto-crop to trim width, got ${leftCropped!!.bitmap.width}", leftCropped.bitmap.width < 190)
        assertTrue("Expected auto-crop to trim height, got ${leftCropped.bitmap.height}", leftCropped.bitmap.height < 180)
        val leftCenter = leftCropped.bitmap.getPixel(leftCropped.bitmap.width / 2, leftCropped.bitmap.height / 2)
        assertTrue(
            "Expected RED in left half, got rgb=(${Color.red(leftCenter)},${Color.green(leftCenter)},${Color.blue(leftCenter)})",
            Color.red(leftCenter) > 180 && Color.blue(leftCenter) < 60
        )

        // Portrait page with Auto-Split enabled is NOT split
        val portraitPage = DisplayReaderPage("ch_1_F", portraitSource, 1, PageSplitPart.FULL)
        val portraitRes = processor.loadProcessedPage(portraitPage, autoCrop = false, autoSplit = true, ReadingDirection.RTL)
        assertNotNull(portraitRes)
        assertFalse(portraitRes!!.isWideSpread)
        assertEquals(200, portraitRes.bitmap.width)
        assertEquals(320, portraitRes.bitmap.height)

        // Share file generation writes valid JPEG inside cacheDir/shared_pages/ for FileProvider
        val shareFileResult = processor.prepareShareFile(
            context = context,
            page = leftPage,
            autoCrop = true,
            autoSplit = true,
            direction = ReadingDirection.RTL,
            mangaTitle = "Zorak Test"
        )
        assertTrue("Share file failed: ${shareFileResult.exceptionOrNull()}", shareFileResult.isSuccess)
        val shareFile = shareFileResult.getOrThrow()
        assertTrue(shareFile.exists())
        assertTrue(shareFile.length() > 0L)
        assertEquals("shared_pages", shareFile.parentFile?.name)
        val decodedShare = android.graphics.BitmapFactory.decodeFile(shareFile.absolutePath)
        assertNotNull(decodedShare)
        assertEquals(leftCropped.bitmap.width, decodedShare.width)
        assertEquals(leftCropped.bitmap.height, decodedShare.height)
        decodedShare.recycle()
    }
}
