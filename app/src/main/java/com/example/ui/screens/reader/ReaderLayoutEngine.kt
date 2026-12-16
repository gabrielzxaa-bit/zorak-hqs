package com.example.ui.screens.reader

import androidx.compose.ui.geometry.Offset
import com.example.data.local.ReadingDirection
import com.example.data.sources.SourcePage
import kotlin.math.abs

enum class TapZoneAction {
    TOGGLE_CONTROLS,
    NEXT_PAGE,
    PREV_PAGE
}

enum class EdgeSwipeAction {
    NONE,
    NEXT_CHAPTER,
    PREV_CHAPTER
}

/**
 * Pure layout, paging, spread, zoom-clamping, and gesture helper for the Reader engine.
 * Decoupled from Compose/Android UI so every edge case is deterministic and unit-testable.
 */
object ReaderLayoutEngine {

    /**
     * Builds display pages from raw chapter pages.
     * Only pages confirmed as wide (width > height, present in [widePageUrls]) are split into
     * two halves when [autoSplit] is enabled — portrait pages stay as a single [PageSplitPart.FULL] page.
     * Respects reading direction: RTL = RIGHT_HALF then LEFT_HALF; LTR = LEFT_HALF then RIGHT_HALF.
     */
    fun buildDisplayPages(
        chapterId: String,
        pages: List<SourcePage>,
        autoSplit: Boolean,
        direction: ReadingDirection,
        widePageUrls: Set<String>
    ): List<DisplayReaderPage> {
        if (pages.isEmpty()) return emptyList()
        if (!autoSplit) {
            return pages.map { p ->
                DisplayReaderPage(
                    key = "${chapterId}_${p.index}_FULL",
                    sourcePage = p,
                    originalIndex = p.index,
                    splitPart = PageSplitPart.FULL
                )
            }
        }
        val firstPart = firstSplitPart(direction)
        val secondPart = secondSplitPart(direction)
        return pages.flatMap { p ->
            if (p.imageUrl in widePageUrls) {
                listOf(
                    DisplayReaderPage(
                        key = "${chapterId}_${p.index}_${firstPart.name}",
                        sourcePage = p,
                        originalIndex = p.index,
                        splitPart = firstPart
                    ),
                    DisplayReaderPage(
                        key = "${chapterId}_${p.index}_${secondPart.name}",
                        sourcePage = p,
                        originalIndex = p.index,
                        splitPart = secondPart
                    )
                )
            } else {
                listOf(
                    DisplayReaderPage(
                        key = "${chapterId}_${p.index}_FULL",
                        sourcePage = p,
                        originalIndex = p.index,
                        splitPart = PageSplitPart.FULL
                    )
                )
            }
        }
    }

    fun firstSplitPart(direction: ReadingDirection): PageSplitPart =
        if (direction == ReadingDirection.RTL) PageSplitPart.RIGHT_HALF else PageSplitPart.LEFT_HALF

    fun secondSplitPart(direction: ReadingDirection): PageSplitPart =
        if (direction == ReadingDirection.RTL) PageSplitPart.LEFT_HALF else PageSplitPart.RIGHT_HALF

    /**
     * Finds the best display index in [newDisplayPages] corresponding to the previously viewed
     * [anchorPage] so toggling Auto-Split, changing RTL/LTR, or dynamically expanding a wide page
     * keeps the user anchored on the exact same content without jumping.
     */
    fun resolveAnchorDisplayIndex(
        newDisplayPages: List<DisplayReaderPage>,
        anchorPage: DisplayReaderPage?,
        fallbackIndex: Int,
        direction: ReadingDirection
    ): Int {
        if (newDisplayPages.isEmpty()) return 0
        if (anchorPage == null) {
            return fallbackIndex.coerceIn(0, newDisplayPages.lastIndex)
        }
        // 1. Exact match on original page + split part
        val exact = newDisplayPages.indexOfFirst {
            it.originalIndex == anchorPage.originalIndex && it.splitPart == anchorPage.splitPart
        }
        if (exact >= 0) return exact

        // 2. Anchor was FULL and just split into two halves -> land on the reading-order first half
        if (anchorPage.splitPart == PageSplitPart.FULL) {
            val first = firstSplitPart(direction)
            val firstHalfIdx = newDisplayPages.indexOfFirst {
                it.originalIndex == anchorPage.originalIndex && it.splitPart == first
            }
            if (firstHalfIdx >= 0) return firstHalfIdx
        }

        // 3. Fallback to first display page for the same original index
        val sameOriginal = newDisplayPages.indexOfFirst { it.originalIndex == anchorPage.originalIndex }
        if (sameOriginal >= 0) return sameOriginal

        return fallbackIndex.coerceIn(0, newDisplayPages.lastIndex)
    }

    /**
     * Groups [displayPages] into 2-page spreads for [com.example.data.local.ReaderMode.DOUBLE_PAGE_LANDSCAPE].
     * When [autoSplit] is disabled and a page is confirmed wide (double-page scan), it gets its own
     * solo full-width spread instead of being squished next to another page.
     */
    fun buildDoublePageSpreads(
        displayPages: List<DisplayReaderPage>,
        widePageUrls: Set<String>,
        autoSplit: Boolean
    ): List<List<DisplayReaderPage>> {
        if (displayPages.isEmpty()) return emptyList()
        val spreads = mutableListOf<List<DisplayReaderPage>>()
        var i = 0
        while (i < displayPages.size) {
            val current = displayPages[i]
            val currentIsSoloWide = !autoSplit && current.sourcePage.imageUrl in widePageUrls
            if (currentIsSoloWide) {
                spreads.add(listOf(current))
                i += 1
                continue
            }
            val next = displayPages.getOrNull(i + 1)
            val nextIsSoloWide = next != null && !autoSplit && next.sourcePage.imageUrl in widePageUrls
            if (next != null && !nextIsSoloWide) {
                spreads.add(listOf(current, next))
                i += 2
            } else {
                spreads.add(listOf(current))
                i += 1
            }
        }
        return spreads
    }

    /**
     * Orders pages inside a 2-page spread for visual horizontal display.
     * In RTL (Manga), the earlier reading page goes on the RIGHT and the later page on the LEFT.
     */
    fun orderSpreadForVisualRow(
        spread: List<DisplayReaderPage>,
        direction: ReadingDirection
    ): List<DisplayReaderPage> {
        return if (direction == ReadingDirection.RTL && spread.size == 2) {
            listOf(spread[1], spread[0])
        } else {
            spread
        }
    }

    fun spreadIndexForDisplayIndex(
        spreads: List<List<DisplayReaderPage>>,
        displayIndex: Int,
        displayPages: List<DisplayReaderPage>
    ): Int {
        if (spreads.isEmpty() || displayPages.isEmpty()) return 0
        val target = displayPages.getOrNull(displayIndex.coerceIn(0, displayPages.lastIndex)) ?: return 0
        val idx = spreads.indexOfFirst { spread -> spread.any { it.key == target.key } }
        return if (idx >= 0) idx else 0
    }

    fun firstDisplayIndexInSpread(
        spreads: List<List<DisplayReaderPage>>,
        spreadIndex: Int,
        displayPages: List<DisplayReaderPage>
    ): Int {
        val spread = spreads.getOrNull(spreadIndex) ?: return 0
        val firstKey = spread.firstOrNull()?.key ?: return 0
        val idx = displayPages.indexOfFirst { it.key == firstKey }
        return if (idx >= 0) idx else 0
    }

    fun lastDisplayIndexInSpread(
        spreads: List<List<DisplayReaderPage>>,
        spreadIndex: Int,
        displayPages: List<DisplayReaderPage>
    ): Int {
        val spread = spreads.getOrNull(spreadIndex) ?: return 0
        val lastKey = spread.lastOrNull()?.key ?: return 0
        val idx = displayPages.indexOfFirst { it.key == lastKey }
        return if (idx >= 0) idx else 0
    }

    fun webtoonHeaderOffset(hasPrevChapter: Boolean): Int = if (hasPrevChapter) 1 else 0

    fun webtoonListIndexForDisplayPage(displayIndex: Int, hasPrevChapter: Boolean): Int =
        displayIndex.coerceAtLeast(0) + webtoonHeaderOffset(hasPrevChapter)

    fun webtoonDisplayPageForListState(
        firstVisibleItemIndex: Int,
        lastVisibleItemIndex: Int,
        totalDisplayPages: Int,
        hasPrevChapter: Boolean
    ): Int {
        if (totalDisplayPages <= 0) return 0
        val offset = webtoonHeaderOffset(hasPrevChapter)
        val lastPageListIdx = offset + totalDisplayPages - 1
        // If user scrolled all the way to the bottom (showing the last page or next-chapter card),
        // report the last page so chapter progress marks completed even for short trailing pages.
        if (lastVisibleItemIndex >= lastPageListIdx && firstVisibleItemIndex >= offset) {
            val mappedFirst = (firstVisibleItemIndex - offset).coerceIn(0, totalDisplayPages - 1)
            if (lastVisibleItemIndex > lastPageListIdx || mappedFirst >= totalDisplayPages - 1) {
                return totalDisplayPages - 1
            }
        }
        return (firstVisibleItemIndex - offset).coerceIn(0, totalDisplayPages - 1)
    }

    fun resolveTapAction(
        zone: TapZone,
        tapZonesEnabled: Boolean,
        direction: ReadingDirection
    ): TapZoneAction {
        if (!tapZonesEnabled || zone == TapZone.CENTER) return TapZoneAction.TOGGLE_CONTROLS
        val isRtl = direction == ReadingDirection.RTL
        return when (zone) {
            TapZone.LEFT -> if (isRtl) TapZoneAction.NEXT_PAGE else TapZoneAction.PREV_PAGE
            TapZone.RIGHT -> if (isRtl) TapZoneAction.PREV_PAGE else TapZoneAction.NEXT_PAGE
            TapZone.CENTER -> TapZoneAction.TOGGLE_CONTROLS
        }
    }

    /**
     * Evaluates accumulated horizontal overscroll on the HorizontalPager boundary.
     * In LTR: dragging left (negative delta) at the last page -> NEXT_CHAPTER; dragging right at page 0 -> PREV_CHAPTER.
     * In RTL: dragging right (positive delta) at the last page -> NEXT_CHAPTER; dragging left at page 0 -> PREV_CHAPTER.
     */
    fun resolveEdgeSwipeAction(
        accumulatedDeltaX: Float,
        thresholdPx: Float,
        isAtFirstPage: Boolean,
        isAtLastPage: Boolean,
        direction: ReadingDirection
    ): EdgeSwipeAction {
        if (thresholdPx <= 0f || abs(accumulatedDeltaX) < thresholdPx) return EdgeSwipeAction.NONE
        val isRtl = direction == ReadingDirection.RTL
        val swipingForward = if (isRtl) accumulatedDeltaX > 0f else accumulatedDeltaX < 0f
        return when {
            swipingForward && isAtLastPage -> EdgeSwipeAction.NEXT_CHAPTER
            !swipingForward && isAtFirstPage -> EdgeSwipeAction.PREV_CHAPTER
            else -> EdgeSwipeAction.NONE
        }
    }

    /**
     * Clamps pan translation so a zoomed image cannot be dragged off into empty void.
     */
    fun clampPanOffset(
        offset: Offset,
        containerWidth: Float,
        containerHeight: Float,
        scale: Float
    ): Offset {
        if (scale <= 1.01f || containerWidth <= 0f || containerHeight <= 0f) return Offset.Zero
        val maxX = (containerWidth * (scale - 1f)) / 2f
        val maxY = (containerHeight * (scale - 1f)) / 2f
        return Offset(
            x = offset.x.coerceIn(-maxX, maxX),
            y = offset.y.coerceIn(-maxY, maxY)
        )
    }

    /**
     * Calculates the focal pan offset when double-tapping a point [tapOffset] inside a container
     * so the tapped region stays centered as the image zooms to [targetScale].
     */
    fun calculateDoubleTapOffset(
        tapOffset: Offset,
        containerWidth: Float,
        containerHeight: Float,
        targetScale: Float
    ): Offset {
        if (targetScale <= 1.01f || containerWidth <= 0f || containerHeight <= 0f) return Offset.Zero
        val centerX = containerWidth / 2f
        val centerY = containerHeight / 2f
        val raw = Offset(
            x = (centerX - tapOffset.x) * (targetScale - 1f),
            y = (centerY - tapOffset.y) * (targetScale - 1f)
        )
        return clampPanOffset(raw, containerWidth, containerHeight, targetScale)
    }
}
