package com.example.ui.screens.reader

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil.Coil
import coil.annotation.ExperimentalCoilApi
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.memory.MemoryCache
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Size
import com.example.AppContainer
import com.example.data.local.ChapterEntity
import com.example.data.local.MangaEntity
import com.example.data.local.OrientationLock
import com.example.data.local.ReaderColorFilter
import com.example.data.local.ReaderMode
import com.example.data.local.ReadingDirection
import com.example.data.local.UserSettings
import com.example.data.network.AntiBotChallengeException
import com.example.data.network.HttpStatusException
import com.example.data.network.NetworkClient
import com.example.data.ranking.RankingSyncManager
import com.example.data.sources.ExternalChapterException
import com.example.data.sources.SourcePage
import com.example.ui.components.SourceErrorCard
import com.example.ui.theme.ReaderBackgroundDark
import com.example.ui.theme.ReaderNightDimTint
import com.example.ui.theme.ReaderOverlayScrim
import com.example.ui.theme.ReaderSepiaTint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

enum class VolumeKeyAction { NEXT_PAGE, PREV_PAGE }
enum class TapZone { LEFT, CENTER, RIGHT }

data class ReaderUiState(
    val manga: MangaEntity? = null,
    val currentChapter: ChapterEntity? = null,
    val allChapters: List<ChapterEntity> = emptyList(),
    val pages: List<SourcePage> = emptyList(),
    val displayPages: List<DisplayReaderPage> = emptyList(),
    val webtoonSliceMetadata: Map<String, PageSliceMetadata> = emptyMap(),
    val webtoonDisplayItems: List<ReaderDisplayItem> = emptyList(),
    val widePageUrls: Set<String> = emptySet(),
    val currentPageIndex: Int = 0,
    val scrollSyncRevision: Long = 0L,
    val retryRevision: Long = 0L,
    val isLoading: Boolean = true,
    val errorMessage: String? = null,
    val isAntiBotChallenge: Boolean = false,
    val webViewBypassUrl: String? = null,
    val isCurrentPageBookmarked: Boolean = false,
    val settings: UserSettings = UserSettings()
) {
    val currentChapterPos: Int
        get() = allChapters.indexOfFirst { it.id == currentChapter?.id }
    val hasPrevChapter: Boolean
        get() = currentChapterPos > 0
    val hasNextChapter: Boolean
        get() = currentChapterPos in 0 until (allChapters.size - 1)
    val prevChapterTitle: String?
        get() = allChapters.getOrNull(currentChapterPos - 1)?.title
    val nextChapterTitle: String?
        get() = allChapters.getOrNull(currentChapterPos + 1)?.title
}

class ReaderViewModel(
    private val container: AppContainer,
    private val mangaId: String,
    initialChapterId: String,
    private val initialPage: Int
) : ViewModel() {

    val pageProcessor = PageImageProcessor(container.networkClient)
    val webtoonSlicer = WebtoonImageSlicer(container.appContext, container.networkClient)
    val defaultUserAgent: String
        get() = container.networkClient.effectiveUserAgent()

    private val probingWebtoonUrls = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private var lastAttemptedChapterId: String = initialChapterId

    private val _uiState = MutableStateFlow(ReaderUiState())
    val uiState: StateFlow<ReaderUiState> = _uiState.asStateFlow()

    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val toastEvents = _toastEvents.asSharedFlow()

    private var loadChapterJob: Job? = null
    private var preloadJob: Job? = null
    private var progressJob: Job? = null
    private var organicReadTimerJob: Job? = null

    private var chapterSessionStartElapsedMs: Long = 0L
    private var chapterMaxOriginalPageIndex: Int = -1
    private var chapterOrganicRecorded: Boolean = false
    private var activeOrganicChapterId: String? = null

    private data class PendingProgressSave(
        val chapterId: String,
        val pageIndex: Int,
        val totalPages: Int,
        val markRead: Boolean
    )

    @Volatile
    private var pendingProgressSave: PendingProgressSave? = null

    init {
        viewModelScope.launch {
            container.preferences.settingsFlow.collectLatest { settings ->
                val prev = _uiState.value.settings
                val modeChanged = prev.readerMode != settings.readerMode
                val layoutChanged = prev.autoSplitDoublePages != settings.autoSplitDoublePages ||
                    prev.readingDirection != settings.readingDirection

                _uiState.update { state ->
                    state.copy(
                        settings = settings,
                        scrollSyncRevision = if (modeChanged && state.displayPages.isNotEmpty()) {
                            state.scrollSyncRevision + 1L
                        } else {
                            state.scrollSyncRevision
                        }
                    )
                }
                if (layoutChanged) {
                    rebuildDisplayPages(forceScrollSync = true)
                }
                if (settings.readerMode == ReaderMode.WEBTOON_VERTICAL &&
                    !settings.autoCropBorders &&
                    !settings.autoSplitDoublePages &&
                    _uiState.value.displayPages.isNotEmpty()
                ) {
                    triggerWebtoonProbingAround(_uiState.value.currentPageIndex)
                }
            }
        }
        viewModelScope.launch {
            val manga = container.repository.getManga(mangaId)
            val chapters = container.repository.getChaptersList(mangaId)
                .sortedWith(compareBy<ChapterEntity> { it.chapterNumber }.thenBy { it.uploadedAt }.thenBy { it.id })
            _uiState.update { it.copy(manga = manga, allChapters = chapters) }
            loadChapter(initialChapterId, initialPage, startAtEnd = false)
        }
    }

    fun loadChapter(chapterId: String, startPage: Int = 0, startAtEnd: Boolean = false) {
        lastAttemptedChapterId = chapterId
        loadChapterJob?.cancel()
        preloadJob?.cancel()
        organicReadTimerJob?.cancel()
        probingWebtoonUrls.clear()
        chapterSessionStartElapsedMs = 0L
        chapterMaxOriginalPageIndex = -1
        chapterOrganicRecorded = false
        activeOrganicChapterId = null
        loadChapterJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = true,
                    errorMessage = null,
                    isAntiBotChallenge = false,
                    webViewBypassUrl = null,
                    pages = emptyList(),
                    displayPages = emptyList(),
                    webtoonSliceMetadata = emptyMap(),
                    webtoonDisplayItems = emptyList(),
                    widePageUrls = emptySet()
                )
            }
            val chapter = container.repository.getChapter(chapterId)
            _uiState.update { it.copy(currentChapter = chapter) }

            val result = container.repository.loadChapterPages(chapterId)
            result.onSuccess { fetchedPages ->
                val detectedLocalWide = pageProcessor.probeLocalWidePages(fetchedPages)
                val settings = _uiState.value.settings
                val display = ReaderLayoutEngine.buildDisplayPages(
                    chapterId = chapterId,
                    pages = fetchedPages,
                    autoSplit = settings.autoSplitDoublePages,
                    direction = settings.readingDirection,
                    widePageUrls = detectedLocalWide
                )
                val resolvedIdx = if (display.isEmpty()) {
                    0
                } else if (startAtEnd) {
                    display.lastIndex
                } else {
                    val targetOrig = startPage.coerceIn(0, (fetchedPages.size - 1).coerceAtLeast(0))
                    display.indexOfFirst { it.originalIndex == targetOrig }
                        .takeIf { it >= 0 }
                        ?: targetOrig.coerceIn(0, display.lastIndex)
                }

                chapterSessionStartElapsedMs = SystemClock.elapsedRealtime()
                chapterMaxOriginalPageIndex = -1
                chapterOrganicRecorded = false
                activeOrganicChapterId = chapterId

                val webtoonItems = WebtoonImageSlicer.buildWebtoonDisplayItems(
                    displayPages = display,
                    sliceMetadataByUrl = emptyMap()
                )
                _uiState.update {
                    it.copy(
                        pages = fetchedPages,
                        widePageUrls = detectedLocalWide,
                        displayPages = display,
                        webtoonSliceMetadata = emptyMap(),
                        webtoonDisplayItems = webtoonItems,
                        currentPageIndex = resolvedIdx,
                        scrollSyncRevision = it.scrollSyncRevision + 1L,
                        isLoading = false
                    )
                }
                onPageChanged(resolvedIdx, immediatePersist = true)
                if (settings.readerMode == ReaderMode.WEBTOON_VERTICAL &&
                    !settings.autoCropBorders &&
                    !settings.autoSplitDoublePages
                ) {
                    triggerWebtoonProbingAround(resolvedIdx)
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                val isAntiBot = err is AntiBotChallengeException ||
                    (err is HttpStatusException && err.requiresWebViewBypass)
                val chapterHttpUrl = chapter?.url?.takeIf {
                    it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
                }
                val webUrl = (err as? ExternalChapterException)?.externalUrl
                    ?: (err as? AntiBotChallengeException)?.challengeUrl
                    ?: (err as? HttpStatusException)
                        ?.takeIf { it.requiresWebViewBypass }
                        ?.requestUrl
                    ?: chapterHttpUrl
                    ?: chapter?.let { container.sourceRegistry.getSourceById(it.sourceId)?.baseUrl }
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = err.message ?: "Erro ao carregar páginas do capítulo.",
                        isAntiBotChallenge = isAntiBot,
                        webViewBypassUrl = webUrl
                    )
                }
            }
        }
    }

    /**
     * "Tentar novamente" do capítulo: sincroniza cookies, descarta caches em memória/disco
     * (Bitmap, bytes brutos, Webtoon slicer e Coil) e refaz o fetch completo das páginas.
     */
    @OptIn(ExperimentalCoilApi::class)
    fun retryChapter(chapterId: String) {
        val urlsToEvict = _uiState.value.pages
            .filterNot { it.isLocalFile }
            .flatMap { listOf(it.imageUrl) + it.fallbackImageUrls }
            .distinct()

        container.networkClient.cookieJar.syncFromWebView()
        pageProcessor.clearMemoryCache()
        webtoonSlicer.clearMemoryCache()
        _uiState.update { it.copy(retryRevision = it.retryRevision + 1L) }

        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                webtoonSlicer.clearAllCaches(urlsToEvict)
                runCatching {
                    val loader = Coil.imageLoader(container.appContext)
                    urlsToEvict.forEach { url ->
                        loader.memoryCache?.remove(MemoryCache.Key(url))
                        loader.diskCache?.remove(url)
                    }
                }
            }
            loadChapter(chapterId, 0)
        }
    }

    /**
     * Chamado imediatamente ao voltar do [WebViewResolverScreen] após resolução de anti-bot/Cloudflare.
     */
    fun onWebViewChallengeResolved() {
        val targetId = _uiState.value.currentChapter?.id ?: lastAttemptedChapterId
        retryChapter(targetId)
    }

    fun onWidePageDetected(imageUrl: String) {
        val state = _uiState.value
        if (imageUrl in state.widePageUrls) return
        val updatedWide = state.widePageUrls + imageUrl
        _uiState.update { it.copy(widePageUrls = updatedWide) }
        if (state.settings.autoSplitDoublePages || state.settings.readerMode == ReaderMode.DOUBLE_PAGE_LANDSCAPE) {
            rebuildDisplayPages(forceScrollSync = false)
        }
    }

    private fun rebuildDisplayPages(forceScrollSync: Boolean) {
        val state = _uiState.value
        val pages = state.pages
        val chapterId = state.currentChapter?.id ?: return
        if (pages.isEmpty()) return

        val anchorPage = state.displayPages.getOrNull(state.currentPageIndex)
        val newDisplay = ReaderLayoutEngine.buildDisplayPages(
            chapterId = chapterId,
            pages = pages,
            autoSplit = state.settings.autoSplitDoublePages,
            direction = state.settings.readingDirection,
            widePageUrls = state.widePageUrls
        )
        val newIndex = ReaderLayoutEngine.resolveAnchorDisplayIndex(
            newDisplayPages = newDisplay,
            anchorPage = anchorPage,
            fallbackIndex = state.currentPageIndex,
            direction = state.settings.readingDirection
        )
        val indexShifted = newIndex != state.currentPageIndex
        val needSync = forceScrollSync || indexShifted || state.settings.readerMode == ReaderMode.DOUBLE_PAGE_LANDSCAPE

        val newWebtoonItems = WebtoonImageSlicer.buildWebtoonDisplayItems(
            displayPages = newDisplay,
            sliceMetadataByUrl = state.webtoonSliceMetadata
        )
        _uiState.update {
            it.copy(
                displayPages = newDisplay,
                webtoonDisplayItems = newWebtoonItems,
                currentPageIndex = newIndex,
                scrollSyncRevision = if (needSync) it.scrollSyncRevision + 1L else it.scrollSyncRevision
            )
        }
    }

    fun triggerWebtoonProbingAround(displayIndex: Int) {
        val state = _uiState.value
        if (state.settings.readerMode != ReaderMode.WEBTOON_VERTICAL) return
        if (state.settings.autoCropBorders || state.settings.autoSplitDoublePages) return
        val pages = state.displayPages
        if (pages.isEmpty()) return
        val clamped = displayIndex.coerceIn(0, pages.lastIndex)
        val ahead = state.settings.preloadPageCount.coerceAtLeast(2)
        val start = (clamped - 1).coerceAtLeast(0)
        val end = (clamped + ahead).coerceAtMost(pages.lastIndex)
        for (idx in start..end) {
            prepareWebtoonPageMetadata(pages[idx].sourcePage)
        }
    }

    fun onWebtoonTileDecodeFailed(imageUrl: String) {
        if (imageUrl.isBlank()) return
        _uiState.update { state ->
            val existing = state.webtoonSliceMetadata[imageUrl] ?: return@update state
            if (!existing.regionDecoderSupported) return@update state
            val updatedMeta = state.webtoonSliceMetadata + (
                imageUrl to existing.copy(regionDecoderSupported = false)
            )
            val updatedItems = WebtoonImageSlicer.buildWebtoonDisplayItems(
                displayPages = state.displayPages,
                sliceMetadataByUrl = updatedMeta
            )
            state.copy(
                webtoonSliceMetadata = updatedMeta,
                webtoonDisplayItems = updatedItems
            )
        }
    }

    fun prepareWebtoonPageMetadata(sourcePage: SourcePage) {
        val url = sourcePage.imageUrl
        if (url.isBlank()) return
        if (_uiState.value.webtoonSliceMetadata.containsKey(url)) return
        if (!probingWebtoonUrls.add(url)) return

        val expectedChapterId = _uiState.value.currentChapter?.id
        viewModelScope.launch {
            try {
                val meta = webtoonSlicer.preparePageMetadata(sourcePage) ?: return@launch
                _uiState.update { state ->
                    if (state.currentChapter?.id != expectedChapterId) return@update state
                    if (state.webtoonSliceMetadata.containsKey(url)) return@update state
                    val updatedMeta = state.webtoonSliceMetadata + (url to meta)
                    val updatedItems = WebtoonImageSlicer.buildWebtoonDisplayItems(
                        displayPages = state.displayPages,
                        sliceMetadataByUrl = updatedMeta
                    )
                    state.copy(
                        webtoonSliceMetadata = updatedMeta,
                        webtoonDisplayItems = updatedItems
                    )
                }
            } finally {
                probingWebtoonUrls.remove(url)
            }
        }
    }

    fun onPageChanged(
        displayIndex: Int,
        furthestDisplayIndex: Int = displayIndex,
        immediatePersist: Boolean = false
    ) {
        val state = _uiState.value
        val chap = state.currentChapter ?: return
        val clampedIdx = displayIndex.coerceIn(0, (state.displayPages.size - 1).coerceAtLeast(0))
        val displayPage = state.displayPages.getOrNull(clampedIdx) ?: return
        val furthestPage = state.displayPages.getOrNull(
            furthestDisplayIndex.coerceIn(clampedIdx, state.displayPages.lastIndex)
        ) ?: displayPage

        val originalPage = displayPage.originalIndex
        val furthestOriginal = furthestPage.originalIndex
        val total = state.pages.size
        val markRead = total > 0 && furthestOriginal >= total - 1

        _uiState.update { it.copy(currentPageIndex = clampedIdx) }
        schedulePreload(clampedIdx)
        evaluateOrganicChapterRead(chap = chap, furthestOriginal = furthestOriginal, totalPages = total)

        val savePayload = PendingProgressSave(
            chapterId = chap.id,
            pageIndex = originalPage,
            totalPages = total,
            markRead = markRead
        )
        pendingProgressSave = savePayload

        progressJob?.cancel()
        progressJob = viewModelScope.launch {
            if (!immediatePersist && !markRead) {
                delay(220L)
            }
            container.repository.saveReadingProgress(
                mangaId = mangaId,
                chapterId = savePayload.chapterId,
                pageIndex = savePayload.pageIndex,
                totalPages = savePayload.totalPages,
                markRead = savePayload.markRead
            )
            if (pendingProgressSave == savePayload) {
                pendingProgressSave = null
            }
            val bookmarked = container.repository.isPageBookmarked(chap.id, originalPage)
            _uiState.update { it.copy(isCurrentPageBookmarked = bookmarked) }
        }
    }

    private fun schedulePreload(currentDisplayIndex: Int) {
        val state = _uiState.value
        val preloadCount = state.settings.preloadPageCount
        if (preloadCount <= 0 || state.displayPages.isEmpty()) return

        preloadJob?.cancel()
        preloadJob = viewModelScope.launch {
            val snapshotPages = state.displayPages
            val settings = state.settings
            val useWebtoonSlicerPreload = settings.readerMode == ReaderMode.WEBTOON_VERTICAL &&
                !settings.autoCropBorders &&
                !settings.autoSplitDoublePages
            val startOffset = if (useWebtoonSlicerPreload) 0 else 1
            for (offset in startOffset..preloadCount) {
                val target = snapshotPages.getOrNull(currentDisplayIndex + offset) ?: break
                if (useWebtoonSlicerPreload) {
                    prepareWebtoonPageMetadata(target.sourcePage)
                } else if (settings.autoCropBorders || settings.autoSplitDoublePages) {
                    val res = pageProcessor.loadProcessedPage(
                        page = target,
                        autoCrop = settings.autoCropBorders,
                        autoSplit = settings.autoSplitDoublePages,
                        direction = settings.readingDirection
                    )
                    if (res != null && res.isWideSpread) {
                        onWidePageDetected(target.sourcePage.imageUrl)
                    }
                }
            }
        }
    }

    fun toggleBookmark() {
        val state = _uiState.value
        val chap = state.currentChapter ?: return
        val origIdx = state.displayPages.getOrNull(state.currentPageIndex)?.originalIndex ?: 0
        viewModelScope.launch {
            val saved = container.repository.toggleBookmark(
                mangaId = mangaId,
                chapterId = chap.id,
                pageIndex = origIdx,
                totalPages = state.pages.size
            )
            _uiState.update { it.copy(isCurrentPageBookmarked = saved) }
            _toastEvents.emit(if (saved) "Página ${origIdx + 1} favoritada!" else "Marcador removido.")
        }
    }

    fun saveCurrentPageToGallery(context: Context) {
        val state = _uiState.value
        val page = state.displayPages.getOrNull(state.currentPageIndex) ?: return
        viewModelScope.launch {
            val res = pageProcessor.savePageToGallery(
                context = context,
                page = page,
                autoCrop = state.settings.autoCropBorders,
                autoSplit = state.settings.autoSplitDoublePages,
                direction = state.settings.readingDirection,
                mangaTitle = state.manga?.title ?: "Zorak_HQs"
            )
            res.onSuccess { fileName ->
                _toastEvents.emit("Salva na galeria: $fileName")
            }.onFailure { err ->
                _toastEvents.emit(err.message ?: "Erro ao salvar página na galeria.")
            }
        }
    }

    fun shareCurrentPage(context: Context) {
        val state = _uiState.value
        val page = state.displayPages.getOrNull(state.currentPageIndex) ?: return
        viewModelScope.launch {
            val res = pageProcessor.prepareShareUri(
                context = context,
                page = page,
                autoCrop = state.settings.autoCropBorders,
                autoSplit = state.settings.autoSplitDoublePages,
                direction = state.settings.readingDirection,
                mangaTitle = state.manga?.title ?: "Zorak_HQs"
            )
            res.onSuccess { uri ->
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "image/jpeg"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(
                        Intent.EXTRA_TEXT,
                        "${state.manga?.title.orEmpty()} — ${state.currentChapter?.title.orEmpty()}"
                    )
                    clipData = ClipData.newRawUri("Página", uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val chooser = Intent.createChooser(shareIntent, "Compartilhar página").apply {
                    if (context !is Activity) {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                }
                runCatching { context.startActivity(chooser) }
                    .onFailure { _toastEvents.emit("Nenhum aplicativo disponível para compartilhar.") }
            }.onFailure { err ->
                _toastEvents.emit(err.message ?: "Erro ao compartilhar página.")
            }
        }
    }

    fun openAdjacentChapter(next: Boolean, startAtEnd: Boolean = false) {
        val state = _uiState.value
        val pos = state.currentChapterPos
        val target = if (next) state.allChapters.getOrNull(pos + 1) else state.allChapters.getOrNull(pos - 1)
        if (target != null) {
            viewModelScope.launch {
                _toastEvents.emit(if (next) "Próximo: ${target.title}" else "Anterior: ${target.title}")
            }
            loadChapter(target.id, startPage = 0, startAtEnd = startAtEnd)
        } else {
            viewModelScope.launch {
                _toastEvents.emit(if (next) "Você chegou ao último capítulo." else "Este é o primeiro capítulo.")
            }
        }
    }

    fun setReaderMode(mode: ReaderMode) = viewModelScope.launch { container.preferences.setReaderMode(mode) }
    fun setDirection(dir: ReadingDirection) = viewModelScope.launch { container.preferences.setReadingDirection(dir) }
    fun setColorFilter(filter: ReaderColorFilter) = viewModelScope.launch { container.preferences.setReaderColorFilter(filter) }
    fun setOrientationLock(lock: OrientationLock) = viewModelScope.launch { container.preferences.setOrientationLock(lock) }
    fun setAutoSplit(enabled: Boolean) = viewModelScope.launch { container.preferences.setAutoSplitDoublePages(enabled) }
    fun setAutoCrop(enabled: Boolean) = viewModelScope.launch { container.preferences.setAutoCropBorders(enabled) }
    fun setKeepScreenOn(enabled: Boolean) = viewModelScope.launch { container.preferences.setKeepScreenOn(enabled) }
    fun setVolumeKeys(enabled: Boolean) = viewModelScope.launch { container.preferences.setVolumeKeysNavigate(enabled) }
    fun setBrightness(brightness: Float) = viewModelScope.launch { container.preferences.setReaderBrightness(brightness) }
    fun setTapZonesEnabled(enabled: Boolean) = viewModelScope.launch { container.preferences.setTapZonesEnabled(enabled) }

    private fun evaluateOrganicChapterRead(
        chap: ChapterEntity,
        furthestOriginal: Int,
        totalPages: Int
    ) {
        if (chapterOrganicRecorded || activeOrganicChapterId != chap.id) return
        if (totalPages <= 0 || chapterSessionStartElapsedMs <= 0L) return

        chapterMaxOriginalPageIndex = maxOf(chapterMaxOriginalPageIndex, furthestOriginal)
        val manga = _uiState.value.manga ?: return
        val elapsedMs = (SystemClock.elapsedRealtime() - chapterSessionStartElapsedMs).coerceAtLeast(0L)

        if (RankingSyncManager.isOrganicReadQualified(chapterMaxOriginalPageIndex, totalPages, elapsedMs)) {
            chapterOrganicRecorded = true
            organicReadTimerJob?.cancel()
            viewModelScope.launch {
                container.rankingSyncManager.recordOrganicChapterRead(
                    sourceId = chap.sourceId,
                    mangaUrl = manga.url,
                    chapterUrl = chap.url,
                    furthestOriginalPageIndex = chapterMaxOriginalPageIndex,
                    totalPages = totalPages,
                    elapsedReadingMs = elapsedMs,
                    triggerSync = true
                )
            }
        } else if (RankingSyncManager.isOrganicReadQualified(
                furthestOriginalPageIndex = chapterMaxOriginalPageIndex,
                totalPages = totalPages,
                elapsedReadingMs = RankingSyncManager.MIN_ORGANIC_READ_MS
            )
        ) {
            // Reader already reached >= 70% (or last page for <= 3 pages), wait for remaining dwell time
            val remainingMs = (RankingSyncManager.MIN_ORGANIC_READ_MS - elapsedMs).coerceAtLeast(100L)
            if (organicReadTimerJob?.isActive != true) {
                val expectedChapterId = chap.id
                organicReadTimerJob = viewModelScope.launch {
                    delay(remainingMs)
                    if (chapterOrganicRecorded || activeOrganicChapterId != expectedChapterId) return@launch
                    val finalElapsed = (SystemClock.elapsedRealtime() - chapterSessionStartElapsedMs).coerceAtLeast(0L)
                    if (RankingSyncManager.isOrganicReadQualified(chapterMaxOriginalPageIndex, totalPages, finalElapsed)) {
                        chapterOrganicRecorded = true
                        container.rankingSyncManager.recordOrganicChapterRead(
                            sourceId = chap.sourceId,
                            mangaUrl = manga.url,
                            chapterUrl = chap.url,
                            furthestOriginalPageIndex = chapterMaxOriginalPageIndex,
                            totalPages = totalPages,
                            elapsedReadingMs = finalElapsed,
                            triggerSync = true
                        )
                    }
                }
            }
        }
    }

    override fun onCleared() {
        val pending = pendingProgressSave
        pendingProgressSave = null
        if (pending != null) {
            container.launchBackgroundIo {
                container.repository.saveReadingProgress(
                    mangaId = mangaId,
                    chapterId = pending.chapterId,
                    pageIndex = pending.pageIndex,
                    totalPages = pending.totalPages,
                    markRead = pending.markRead
                )
            }
        }
        super.onCleared()
        loadChapterJob?.cancel()
        preloadJob?.cancel()
        progressJob?.cancel()
        organicReadTimerJob?.cancel()
        probingWebtoonUrls.clear()
        pageProcessor.clearMemoryCache()
        webtoonSlicer.clearMemoryCache()
    }

    companion object {
        fun factory(
            container: AppContainer,
            mangaId: String,
            chapterId: String,
            startPage: Int
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                ReaderViewModel(container, mangaId, chapterId, startPage) as T
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ReaderScreen(
    viewModel: ReaderViewModel,
    volumeKeyEvents: SharedFlow<VolumeKeyAction>,
    onBack: () -> Unit,
    onOpenWebViewResolver: (url: String, title: String) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    var showControls by remember { mutableStateOf(true) }
    var showReaderSettings by remember { mutableStateOf(false) }
    var showThumbnailGrid by remember { mutableStateOf(false) }
    var showBrightnessPopup by remember { mutableStateOf(false) }
    var toastBanner by remember { mutableStateOf<String?>(null) }

    // 1. Capture original window attributes ONCE and restore ONCE when leaving ReaderScreen.
    // Decoupled from brightness/orientation keys so dragging the brightness slider never flickers!
    DisposableEffect(activity) {
        val originalBrightness = activity?.window?.attributes?.screenBrightness
            ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        val originalOrientation = activity?.requestedOrientation
            ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

        onDispose {
            if (activity != null) {
                activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                activity.requestedOrientation = originalOrientation
                val attrs = activity.window.attributes
                attrs.screenBrightness = originalBrightness
                activity.window.attributes = attrs
                WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    // Keep Screen On
    LaunchedEffect(activity, state.settings.keepScreenOn) {
        if (activity != null) {
            if (state.settings.keepScreenOn) {
                activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    // Orientation Lock
    LaunchedEffect(activity, state.settings.orientationLock) {
        if (activity != null) {
            activity.requestedOrientation = when (state.settings.orientationLock) {
                OrientationLock.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                OrientationLock.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                OrientationLock.AUTO -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    // Independent Screen Brightness
    LaunchedEffect(activity, state.settings.readerBrightness) {
        if (activity != null) {
            val attrs = activity.window.attributes
            attrs.screenBrightness = if (state.settings.readerBrightness < 0f) {
                WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            } else {
                state.settings.readerBrightness.coerceIn(0.05f, 1.0f)
            }
            activity.window.attributes = attrs
        }
    }

    // Immersive Edge-to-Edge System Bars
    LaunchedEffect(activity, showControls) {
        if (activity != null) {
            val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (showControls) {
                controller.show(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.hide(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.toastEvents.collectLatest { msg ->
            toastBanner = msg
            delay(1900)
            toastBanner = null
        }
    }

    val isDoublePage = state.settings.readerMode == ReaderMode.DOUBLE_PAGE_LANDSCAPE
    val isWebtoon = state.settings.readerMode == ReaderMode.WEBTOON_VERTICAL
    val isRtl = state.settings.readingDirection == ReadingDirection.RTL

    val doublePageSpreads = remember(state.displayPages, state.widePageUrls, state.settings.autoSplitDoublePages) {
        ReaderLayoutEngine.buildDoublePageSpreads(
            displayPages = state.displayPages,
            widePageUrls = state.widePageUrls,
            autoSplit = state.settings.autoSplitDoublePages
        )
    }
    val pagerCount = if (isDoublePage) doublePageSpreads.size else state.displayPages.size

    val pagerState = rememberPagerState(
        initialPage = 0,
        pageCount = { pagerCount.coerceAtLeast(1) }
    )
    val webtoonListState = rememberLazyListState()
    var currentZoom by remember { mutableFloatStateOf(1f) }
    var isSyncingScroll by remember { mutableStateOf(false) }

    // Programmatic scroll sync (chapter switch, readerMode change, Auto-Split / RTL toggle, anchor shift)
    LaunchedEffect(state.scrollSyncRevision, state.settings.readerMode, state.currentChapter?.id) {
        if (state.displayPages.isNotEmpty()) {
            isSyncingScroll = true
            try {
                currentZoom = 1f
                val targetIdx = state.currentPageIndex.coerceIn(0, state.displayPages.lastIndex)
                if (state.settings.readerMode == ReaderMode.WEBTOON_VERTICAL) {
                    val listIdx = WebtoonImageSlicer.listIndexForDisplayPage(
                        items = state.webtoonDisplayItems,
                        displayPageIndex = targetIdx,
                        hasPrevChapter = state.hasPrevChapter
                    )
                    webtoonListState.scrollToItem(listIdx)
                } else {
                    val pagerIdx = if (state.settings.readerMode == ReaderMode.DOUBLE_PAGE_LANDSCAPE) {
                        ReaderLayoutEngine.spreadIndexForDisplayIndex(
                            spreads = doublePageSpreads,
                            displayIndex = targetIdx,
                            displayPages = state.displayPages
                        )
                    } else {
                        targetIdx
                    }.coerceIn(0, (pagerCount - 1).coerceAtLeast(0))
                    pagerState.scrollToPage(pagerIdx)
                }
            } finally {
                isSyncingScroll = false
            }
        }
    }

    // Reset zoom lock whenever settled page changes
    LaunchedEffect(pagerState.currentPage, state.currentChapter?.id, state.settings.readerMode) {
        currentZoom = 1f
    }

    // Observe user paging in Paged / Double-Page mode
    val latestDisplayPages by rememberUpdatedState(state.displayPages)
    val latestWebtoonItems by rememberUpdatedState(state.webtoonDisplayItems)
    val latestSpreads by rememberUpdatedState(doublePageSpreads)
    val latestReaderMode by rememberUpdatedState(state.settings.readerMode)
    val latestHasPrevChapter by rememberUpdatedState(state.hasPrevChapter)

    LaunchedEffect(pagerState, state.settings.readerMode) {
        if (state.settings.readerMode == ReaderMode.WEBTOON_VERTICAL) return@LaunchedEffect
        snapshotFlow { pagerState.currentPage }
            .distinctUntilChanged()
            .collect { pageIdx ->
                if (isSyncingScroll || latestDisplayPages.isEmpty()) return@collect
                if (latestReaderMode == ReaderMode.DOUBLE_PAGE_LANDSCAPE) {
                    val firstIdx = ReaderLayoutEngine.firstDisplayIndexInSpread(
                        spreads = latestSpreads,
                        spreadIndex = pageIdx,
                        displayPages = latestDisplayPages
                    )
                    val lastIdx = ReaderLayoutEngine.lastDisplayIndexInSpread(
                        spreads = latestSpreads,
                        spreadIndex = pageIdx,
                        displayPages = latestDisplayPages
                    )
                    viewModel.onPageChanged(firstIdx, furthestDisplayIndex = lastIdx)
                } else {
                    val idx = pageIdx.coerceIn(0, latestDisplayPages.lastIndex)
                    viewModel.onPageChanged(idx)
                }
            }
    }

    // Observe user scrolling in Webtoon Vertical mode (with accurate header offset)
    LaunchedEffect(webtoonListState, state.settings.readerMode) {
        if (state.settings.readerMode != ReaderMode.WEBTOON_VERTICAL) return@LaunchedEffect
        snapshotFlow {
            val layoutInfo = webtoonListState.layoutInfo
            val first = webtoonListState.firstVisibleItemIndex
            val last = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: first
            first to last
        }
            .distinctUntilChanged()
            .collect { (firstVisible, lastVisible) ->
                if (isSyncingScroll || latestDisplayPages.isEmpty() || latestWebtoonItems.isEmpty()) return@collect
                val (currentDisplayIdx, furthestDisplayIdx) = WebtoonImageSlicer.resolveVisibleDisplayPageIndices(
                    items = latestWebtoonItems,
                    firstVisibleListIndex = firstVisible,
                    lastVisibleListIndex = lastVisible,
                    hasPrevChapter = latestHasPrevChapter
                )
                viewModel.onPageChanged(currentDisplayIdx, furthestDisplayIndex = furthestDisplayIdx)
            }
    }

    fun jumpToDisplayPage(targetDisplayIndex: Int, animate: Boolean = false) {
        if (state.displayPages.isEmpty()) return
        val clamped = targetDisplayIndex.coerceIn(0, state.displayPages.lastIndex)
        scope.launch {
            currentZoom = 1f
            if (state.settings.readerMode == ReaderMode.WEBTOON_VERTICAL) {
                val listIdx = WebtoonImageSlicer.listIndexForDisplayPage(
                    items = state.webtoonDisplayItems,
                    displayPageIndex = clamped,
                    hasPrevChapter = state.hasPrevChapter
                )
                if (animate) webtoonListState.animateScrollToItem(listIdx)
                else webtoonListState.scrollToItem(listIdx)
            } else {
                val pTarget = if (isDoublePage) {
                    ReaderLayoutEngine.spreadIndexForDisplayIndex(
                        spreads = doublePageSpreads,
                        displayIndex = clamped,
                        displayPages = state.displayPages
                    )
                } else {
                    clamped
                }.coerceIn(0, (pagerCount - 1).coerceAtLeast(0))
                if (animate) pagerState.animateScrollToPage(pTarget)
                else pagerState.scrollToPage(pTarget)
            }
        }
    }

    fun stepPage(forward: Boolean) {
        if (state.displayPages.isEmpty()) return
        scope.launch {
            currentZoom = 1f
            if (state.settings.readerMode == ReaderMode.WEBTOON_VERTICAL) {
                val (cur, _) = WebtoonImageSlicer.resolveVisibleDisplayPageIndices(
                    items = state.webtoonDisplayItems,
                    firstVisibleListIndex = webtoonListState.firstVisibleItemIndex,
                    lastVisibleListIndex = webtoonListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
                        ?: webtoonListState.firstVisibleItemIndex,
                    hasPrevChapter = state.hasPrevChapter
                )
                if (forward && cur >= state.displayPages.lastIndex) {
                    viewModel.openAdjacentChapter(next = true)
                } else if (!forward && cur <= 0) {
                    viewModel.openAdjacentChapter(next = false, startAtEnd = true)
                } else {
                    val target = (cur + if (forward) 1 else -1).coerceIn(0, state.displayPages.lastIndex)
                    val listIdx = WebtoonImageSlicer.listIndexForDisplayPage(
                        items = state.webtoonDisplayItems,
                        displayPageIndex = target,
                        hasPrevChapter = state.hasPrevChapter
                    )
                    webtoonListState.animateScrollToItem(listIdx)
                }
            } else {
                val cur = pagerState.currentPage
                val last = (pagerCount - 1).coerceAtLeast(0)
                if (forward && cur >= last) {
                    viewModel.openAdjacentChapter(next = true)
                } else if (!forward && cur <= 0) {
                    viewModel.openAdjacentChapter(next = false, startAtEnd = true)
                } else {
                    pagerState.animateScrollToPage((cur + if (forward) 1 else -1).coerceIn(0, last))
                }
            }
        }
    }

    fun toggleHudControls() {
        showControls = !showControls
        if (!showControls) showBrightnessPopup = false
    }

    // Volume Keys navigation (with automatic boundary chapter transition)
    LaunchedEffect(volumeKeyEvents, state.settings.volumeKeysNavigate, state.settings.readerMode, pagerCount) {
        volumeKeyEvents.collect { action ->
            if (!state.settings.volumeKeysNavigate || state.displayPages.isEmpty()) return@collect
            stepPage(forward = action == VolumeKeyAction.NEXT_PAGE)
        }
    }

    // Horizontal overscroll chapter transition state
    val edgeSwipeThresholdPx = with(density) { 108.dp.toPx() }
    var overscrollAccumX by remember { mutableFloatStateOf(0f) }
    var pendingEdgeHint by remember { mutableStateOf<String?>(null) }

    val latestIsRtl by rememberUpdatedState(isRtl)
    val latestPagerCount by rememberUpdatedState(pagerCount)
    val latestHasNextChapter by rememberUpdatedState(state.hasNextChapter)
    val latestPrevTitle by rememberUpdatedState(state.prevChapterTitle)
    val latestNextTitle by rememberUpdatedState(state.nextChapterTitle)
    val latestCurrentZoom by rememberUpdatedState(currentZoom)

    val edgeChapterNestedScroll = remember(edgeSwipeThresholdPx) {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (source != NestedScrollSource.UserInput || latestCurrentZoom > 1.02f) {
                    overscrollAccumX = 0f
                    pendingEdgeHint = null
                    return Offset.Zero
                }
                if (abs(available.x) > 0.5f) {
                    val isAtFirst = pagerState.currentPage <= 0
                    val isAtLast = pagerState.currentPage >= (latestPagerCount - 1).coerceAtLeast(0)
                    overscrollAccumX += available.x
                    val previewAction = ReaderLayoutEngine.resolveEdgeSwipeAction(
                        accumulatedDeltaX = overscrollAccumX,
                        thresholdPx = edgeSwipeThresholdPx * 0.35f,
                        isAtFirstPage = isAtFirst,
                        isAtLastPage = isAtLast,
                        direction = if (latestIsRtl) ReadingDirection.RTL else ReadingDirection.LTR
                    )
                    pendingEdgeHint = when (previewAction) {
                        EdgeSwipeAction.NEXT_CHAPTER -> if (latestHasNextChapter) {
                            "Solte para próximo: ${latestNextTitle.orEmpty()}"
                        } else {
                            "Último capítulo"
                        }
                        EdgeSwipeAction.PREV_CHAPTER -> if (latestHasPrevChapter) {
                            "Solte para anterior: ${latestPrevTitle.orEmpty()}"
                        } else {
                            "Primeiro capítulo"
                        }
                        EdgeSwipeAction.NONE -> null
                    }
                } else if (abs(consumed.x) > 1f) {
                    overscrollAccumX = 0f
                    pendingEdgeHint = null
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                val isAtFirst = pagerState.currentPage <= 0
                val isAtLast = pagerState.currentPage >= (latestPagerCount - 1).coerceAtLeast(0)
                val action = ReaderLayoutEngine.resolveEdgeSwipeAction(
                    accumulatedDeltaX = overscrollAccumX,
                    thresholdPx = edgeSwipeThresholdPx,
                    isAtFirstPage = isAtFirst,
                    isAtLastPage = isAtLast,
                    direction = if (latestIsRtl) ReadingDirection.RTL else ReadingDirection.LTR
                )
                overscrollAccumX = 0f
                pendingEdgeHint = null
                when (action) {
                    EdgeSwipeAction.NEXT_CHAPTER -> viewModel.openAdjacentChapter(next = true)
                    EdgeSwipeAction.PREV_CHAPTER -> viewModel.openAdjacentChapter(next = false, startAtEnd = true)
                    EdgeSwipeAction.NONE -> Unit
                }
                return Velocity.Zero
            }
        }
    }

    // Format page counter label (shows spread range like "9-10 / 10" in 2-page mode)
    val pageCounterLabel = remember(state.currentPageIndex, state.displayPages.size, isDoublePage, doublePageSpreads) {
        val total = state.displayPages.size
        if (total == 0) {
            "0 / 0"
        } else if (isDoublePage) {
            val spreadIdx = ReaderLayoutEngine.spreadIndexForDisplayIndex(
                spreads = doublePageSpreads,
                displayIndex = state.currentPageIndex,
                displayPages = state.displayPages
            )
            val firstIdx = ReaderLayoutEngine.firstDisplayIndexInSpread(doublePageSpreads, spreadIdx, state.displayPages)
            val lastIdx = ReaderLayoutEngine.lastDisplayIndexInSpread(doublePageSpreads, spreadIdx, state.displayPages)
            if (firstIdx != lastIdx) "${firstIdx + 1}-${lastIdx + 1} / $total" else "${firstIdx + 1} / $total"
        } else {
            "${state.currentPageIndex + 1} / $total"
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ReaderBackgroundDark)
    ) {
        when {
            state.isLoading -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.tertiary)
                        Text(
                            text = "Carregando páginas...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFFEFEBE9)
                        )
                    }
                }
            }

            state.errorMessage != null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    SourceErrorCard(
                        message = state.errorMessage!!,
                        onRetry = { state.currentChapter?.id?.let { viewModel.retryChapter(it) } },
                        webViewUrl = state.webViewBypassUrl,
                        onOpenWebView = { url ->
                            onOpenWebViewResolver(url, state.manga?.title ?: "Resolver Cloudflare")
                        },
                        isAntiBotError = state.isAntiBotChallenge
                    )
                }
            }

            state.displayPages.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Nenhuma página encontrada.", color = Color(0xFFEFEBE9))
                }
            }

            isWebtoon -> {
                // Continuous vertical LazyColumn with 0.dp spacing between tiles/pages + edge chapter cards
                val needsPixelProcessing = state.settings.autoCropBorders || state.settings.autoSplitDoublePages
                LaunchedEffect(isWebtoon, state.currentChapter?.id, state.displayPages.size, needsPixelProcessing) {
                    if (!needsPixelProcessing && state.displayPages.isNotEmpty()) {
                        viewModel.triggerWebtoonProbingAround(state.currentPageIndex)
                    }
                }
                LazyColumn(
                    state = webtoonListState,
                    verticalArrangement = Arrangement.spacedBy(0.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    if (state.hasPrevChapter) {
                        item(key = "webtoon_prev_banner") {
                            ChapterBoundaryCard(
                                label = "Capítulo Anterior",
                                title = state.prevChapterTitle.orEmpty(),
                                onClick = { viewModel.openAdjacentChapter(next = false, startAtEnd = true) }
                            )
                        }
                    }
                    itemsIndexed(state.webtoonDisplayItems, key = { _, item -> item.key }) { _, item ->
                        if (!needsPixelProcessing) {
                            LaunchedEffect(item.displayPage.sourcePage.imageUrl) {
                                viewModel.prepareWebtoonPageMetadata(item.displayPage.sourcePage)
                            }
                        }
                        ZoomableReaderContainer(
                            resetZoomKey = item.key,
                            fillWidthOnly = true,
                            onZoomChanged = {},
                            onSingleTap = ::toggleHudControls
                        ) {
                            if (needsPixelProcessing) {
                                ProcessedReaderImage(
                                    page = item.displayPage,
                                    processor = viewModel.pageProcessor,
                                    autoCrop = state.settings.autoCropBorders,
                                    autoSplit = state.settings.autoSplitDoublePages,
                                    direction = state.settings.readingDirection,
                                    fillWidthOnly = true,
                                    onWidePageDetected = viewModel::onWidePageDetected
                                )
                            } else {
                                WebtoonTileOrPageImage(
                                    item = item,
                                    slicer = viewModel.webtoonSlicer,
                                    defaultUserAgent = viewModel.defaultUserAgent,
                                    chapterRetryRevision = state.retryRevision,
                                    onWidePageDetected = viewModel::onWidePageDetected,
                                    onTileDecodeFailed = viewModel::onWebtoonTileDecodeFailed
                                )
                            }
                        }
                    }
                    if (state.hasNextChapter) {
                        item(key = "webtoon_next_banner") {
                            ChapterBoundaryCard(
                                label = "Próximo Capítulo",
                                title = state.nextChapterTitle.orEmpty(),
                                onClick = { viewModel.openAdjacentChapter(next = true) }
                            )
                        }
                    }
                }
            }

            else -> {
                val needsPixelProcessing = state.settings.autoCropBorders || state.settings.autoSplitDoublePages
                HorizontalPager(
                    state = pagerState,
                    reverseLayout = isRtl,
                    userScrollEnabled = currentZoom <= 1.02f,
                    beyondViewportPageCount = 1,
                    modifier = Modifier
                        .fillMaxSize()
                        .nestedScroll(edgeChapterNestedScroll)
                ) { pageIdx ->
                    val isSettledHere = pagerState.currentPage == pageIdx
                    if (isDoublePage) {
                        val spread = doublePageSpreads.getOrNull(pageIdx).orEmpty()
                        val ordered = ReaderLayoutEngine.orderSpreadForVisualRow(spread, state.settings.readingDirection)
                        ZoomableReaderContainer(
                            resetZoomKey = "${state.currentChapter?.id}_spread_${pageIdx}_$isSettledHere",
                            fillWidthOnly = false,
                            onZoomChanged = { zoom ->
                                if (pagerState.currentPage == pageIdx) currentZoom = zoom
                            },
                            onSingleTap = ::toggleHudControls
                        ) {
                            Row(
                                modifier = Modifier.fillMaxSize(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ordered.forEach { p ->
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxSize(),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (needsPixelProcessing) {
                                            ProcessedReaderImage(
                                                page = p,
                                                processor = viewModel.pageProcessor,
                                                autoCrop = state.settings.autoCropBorders,
                                                autoSplit = state.settings.autoSplitDoublePages,
                                                direction = state.settings.readingDirection,
                                                fillWidthOnly = false,
                                                onWidePageDetected = viewModel::onWidePageDetected
                                            )
                                        } else {
                                            HighQualityCoilPageImage(
                                                page = p,
                                                fillWidthOnly = false,
                                                defaultUserAgent = viewModel.defaultUserAgent,
                                                chapterRetryRevision = state.retryRevision,
                                                onWidePageDetected = viewModel::onWidePageDetected
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        val page = state.displayPages.getOrNull(pageIdx)
                        if (page != null) {
                            ZoomableReaderContainer(
                                resetZoomKey = "${page.key}_$isSettledHere",
                                fillWidthOnly = false,
                                onZoomChanged = { zoom ->
                                    if (pagerState.currentPage == pageIdx) currentZoom = zoom
                                },
                                onSingleTap = ::toggleHudControls
                            ) {
                                if (needsPixelProcessing) {
                                    ProcessedReaderImage(
                                        page = page,
                                        processor = viewModel.pageProcessor,
                                        autoCrop = state.settings.autoCropBorders,
                                        autoSplit = state.settings.autoSplitDoublePages,
                                        direction = state.settings.readingDirection,
                                        fillWidthOnly = false,
                                        onWidePageDetected = viewModel::onWidePageDetected
                                    )
                                } else {
                                    HighQualityCoilPageImage(
                                        page = page,
                                        fillWidthOnly = false,
                                        defaultUserAgent = viewModel.defaultUserAgent,
                                        chapterRetryRevision = state.retryRevision,
                                        onWidePageDetected = viewModel::onWidePageDetected
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Color filter overlay (does not intercept pointer events)
        when (state.settings.readerColorFilter) {
            ReaderColorFilter.SEPIA_BROWN -> Box(Modifier.fillMaxSize().background(ReaderSepiaTint))
            ReaderColorFilter.NIGHT_DIM -> Box(Modifier.fillMaxSize().background(ReaderNightDimTint))
            ReaderColorFilter.NORMAL -> Unit
        }

        // Live horizontal edge-pull hint pill for automatic chapter transition
        AnimatedVisibility(
            visible = pendingEdgeHint != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 24.dp)
        ) {
            Surface(
                color = ReaderOverlayScrim,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary),
                shape = MaterialTheme.shapes.medium
            ) {
                Text(
                    text = pendingEdgeHint.orEmpty(),
                    style = MaterialTheme.typography.labelLarge,
                    color = Color(0xFFEFEBE9),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }
        }

        // Subtle permanent bottom-right page pill when overlays are hidden
        if (state.displayPages.isNotEmpty() && !showControls) {
            Surface(
                color = ReaderOverlayScrim,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(12.dp)
            ) {
                Text(
                    text = pageCounterLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFEFEBE9),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }

        // Center Toast Feedback
        AnimatedVisibility(
            visible = toastBanner != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Surface(
                color = MaterialTheme.colorScheme.tertiary,
                shape = MaterialTheme.shapes.medium
            ) {
                Text(
                    text = toastBanner.orEmpty(),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onTertiary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
        }

        // Top Bar: Title, Chapter, Bookmark, Save to Gallery (MediaStore), Share (FileProvider)
        AnimatedVisibility(
            visible = showControls,
            enter = slideInVertically { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ReaderOverlayScrim)
                    .statusBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("reader_back_button")) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Sair do leitor",
                        tint = Color(0xFFEFEBE9)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.manga?.title.orEmpty(),
                        style = MaterialTheme.typography.titleSmall,
                        color = Color(0xFFEFEBE9),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = state.currentChapter?.title.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFD48C46),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = viewModel::toggleBookmark,
                    modifier = Modifier.testTag("reader_bookmark_button")
                ) {
                    Icon(
                        imageVector = if (state.isCurrentPageBookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                        contentDescription = "Favoritar página",
                        tint = if (state.isCurrentPageBookmarked) Color(0xFFD48C46) else Color(0xFFEFEBE9)
                    )
                }
                IconButton(
                    onClick = { viewModel.saveCurrentPageToGallery(context) },
                    modifier = Modifier.testTag("reader_save_gallery_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.SaveAlt,
                        contentDescription = "Salvar página na galeria",
                        tint = Color(0xFFEFEBE9)
                    )
                }
                IconButton(
                    onClick = { viewModel.shareCurrentPage(context) },
                    modifier = Modifier.testTag("reader_share_page_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Share,
                        contentDescription = "Compartilhar página",
                        tint = Color(0xFFEFEBE9)
                    )
                }
            }
        }

        // Bottom Bar: Independent Brightness Slider popup + Page Slider + Quick Action Strip
        AnimatedVisibility(
            visible = showControls && state.displayPages.isNotEmpty(),
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ReaderOverlayScrim)
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AnimatedVisibility(visible = showBrightnessPopup) {
                    val isAutoBrightness = state.settings.readerBrightness < 0f
                    val sliderBrightness = if (isAutoBrightness) 0.5f else state.settings.readerBrightness.coerceIn(0.05f, 1.0f)
                    Surface(
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 4.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Default.Brightness6,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary
                            )
                            Slider(
                                value = sliderBrightness,
                                onValueChange = { viewModel.setBrightness(it) },
                                valueRange = 0.05f..1.0f,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("reader_brightness_slider")
                            )
                            Text(
                                text = if (isAutoBrightness) "Auto" else "${(sliderBrightness * 100).roundToInt()}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            TextButton(onClick = { viewModel.setBrightness(-1f) }) {
                                Text("Auto")
                            }
                        }
                    }
                }

                // Chapter navigation + Page Scrubber
                val maxSliderVal = state.displayPages.lastIndex.coerceAtLeast(1).toFloat()
                val clampedSliderVal = state.currentPageIndex.toFloat().coerceIn(0f, maxSliderVal)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = { viewModel.openAdjacentChapter(next = false) },
                        enabled = state.hasPrevChapter,
                        modifier = Modifier.testTag("reader_prev_chapter")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.NavigateBefore,
                            contentDescription = "Capítulo anterior",
                            tint = if (state.hasPrevChapter) Color(0xFFEFEBE9) else Color(0x55EFEBE9)
                        )
                    }

                    Slider(
                        value = clampedSliderVal,
                        enabled = state.displayPages.size > 1,
                        onValueChange = { raw ->
                            val target = raw.roundToInt().coerceIn(0, state.displayPages.lastIndex)
                            jumpToDisplayPage(target, animate = false)
                        },
                        valueRange = 0f..maxSliderVal,
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFFD48C46),
                            activeTrackColor = Color(0xFFD48C46),
                            inactiveTrackColor = Color(0x55A1887F)
                        ),
                        modifier = Modifier.weight(1f)
                    )

                    IconButton(
                        onClick = { viewModel.openAdjacentChapter(next = true) },
                        enabled = state.hasNextChapter,
                        modifier = Modifier.testTag("reader_next_chapter")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.NavigateNext,
                            contentDescription = "Próximo capítulo",
                            tint = if (state.hasNextChapter) Color(0xFFEFEBE9) else Color(0x55EFEBE9)
                        )
                    }
                }

                // Quick Bottom Controls Strip (Thumbnail Grid, Brightness, Mode/Dir, Page Counter, Settings)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { showThumbnailGrid = true },
                        modifier = Modifier.testTag("reader_thumbnails_button")
                    ) {
                        Icon(
                            Icons.Default.GridView,
                            contentDescription = "Grade de miniaturas",
                            tint = Color(0xFFEFEBE9)
                        )
                    }

                    IconButton(
                        onClick = { showBrightnessPopup = !showBrightnessPopup },
                        modifier = Modifier.testTag("reader_brightness_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Brightness6,
                            contentDescription = "Brilho da tela",
                            tint = if (showBrightnessPopup || state.settings.readerBrightness >= 0f) Color(0xFFD48C46) else Color(0xFFEFEBE9)
                        )
                    }

                    // Instant Mode Cycle Pill
                    Surface(
                        color = Color(0xFF322420),
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .clickable {
                                val modes = ReaderMode.entries
                                val nextMode = modes[(modes.indexOf(state.settings.readerMode) + 1) % modes.size]
                                viewModel.setReaderMode(nextMode)
                            }
                            .testTag("reader_quick_mode_button")
                    ) {
                        Text(
                            text = when (state.settings.readerMode) {
                                ReaderMode.PAGED_HORIZONTAL -> "Paginado • ${state.settings.readingDirection.name}"
                                ReaderMode.WEBTOON_VERTICAL -> "Webtoon"
                                ReaderMode.DOUBLE_PAGE_LANDSCAPE -> "2 Páginas • ${state.settings.readingDirection.name}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFEFEBE9),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }

                    Text(
                        text = pageCounterLabel.replace(" / ", "/"),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFD48C46)
                    )

                    IconButton(
                        onClick = { showReaderSettings = true },
                        modifier = Modifier.testTag("reader_settings_button")
                    ) {
                        Icon(
                            Icons.Default.Tune,
                            contentDescription = "Menu completo do leitor",
                            tint = Color(0xFFEFEBE9)
                        )
                    }
                }
            }
        }
    }

    // Thumbnail Grid Sheet (auto-scrolls to current page and respects Webtoon/Double-Page mapping)
    if (showThumbnailGrid) {
        val gridState = rememberLazyGridState(
            initialFirstVisibleItemIndex = state.currentPageIndex.coerceIn(0, (state.displayPages.size - 1).coerceAtLeast(0))
        )
        ModalBottomSheet(
            onDismissRequest = { showThumbnailGrid = false },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Grade de Miniaturas (${state.displayPages.size} páginas)",
                    style = MaterialTheme.typography.titleLarge
                )
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(3),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    modifier = Modifier.height(420.dp)
                ) {
                    itemsIndexed(state.displayPages, key = { _, p -> "thumb_${p.key}" }) { idx, page ->
                        val isCurrent = idx == state.currentPageIndex
                        val partLabel = when (page.splitPart) {
                            PageSplitPart.FULL -> "${idx + 1}"
                            PageSplitPart.RIGHT_HALF -> "${idx + 1} • Dir"
                            PageSplitPart.LEFT_HALF -> "${idx + 1} • Esq"
                        }
                        Box(
                            modifier = Modifier
                                .aspectRatio(0.68f)
                                .clip(MaterialTheme.shapes.small)
                                .border(
                                    width = if (isCurrent) 2.5.dp else 1.dp,
                                    color = if (isCurrent) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outlineVariant,
                                    shape = MaterialTheme.shapes.small
                                )
                                .clickable {
                                    showThumbnailGrid = false
                                    jumpToDisplayPage(idx, animate = false)
                                }
                                .testTag("thumbnail_page_$idx")
                        ) {
                            val thumbHeaders = NetworkClient.buildImageHeaders(
                                baseHeaders = page.sourcePage.headers,
                                userAgent = viewModel.defaultUserAgent,
                                includeAdBlockBypass = true
                            )
                            AsyncImage(
                                model = ImageRequest.Builder(context)
                                    .data(if (page.sourcePage.isLocalFile) File(page.sourcePage.imageUrl) else page.sourcePage.imageUrl)
                                    .apply {
                                        if (!page.sourcePage.isLocalFile) {
                                            thumbHeaders.forEach { (k, v) -> addHeader(k, v) }
                                        }
                                    }
                                    .size(220)
                                    .build(),
                                contentDescription = "Miniatura página ${idx + 1}",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            Surface(
                                color = if (isCurrent) MaterialTheme.colorScheme.tertiary else ReaderOverlayScrim,
                                shape = MaterialTheme.shapes.extraSmall,
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(4.dp)
                            ) {
                                Text(
                                    text = partLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isCurrent) MaterialTheme.colorScheme.onTertiary else Color(0xFFEFEBE9),
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Complete Reader Settings Sheet (uses FlowRow so chips never clip on narrow screens)
    if (showReaderSettings) {
        ModalBottomSheet(
            onDismissRequest = { showReaderSettings = false },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Text("Configurações do Leitor", style = MaterialTheme.typography.headlineSmall)
                }
                item {
                    Text("Modo de Visualização", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ReaderMode.entries.forEach { mode ->
                            FilterChip(
                                selected = state.settings.readerMode == mode,
                                onClick = { viewModel.setReaderMode(mode) },
                                label = {
                                    Text(
                                        when (mode) {
                                            ReaderMode.PAGED_HORIZONTAL -> "Paginado"
                                            ReaderMode.WEBTOON_VERTICAL -> "Webtoon"
                                            ReaderMode.DOUBLE_PAGE_LANDSCAPE -> "2 Páginas"
                                        }
                                    )
                                }
                            )
                        }
                    }
                }
                item {
                    Text("Direção de Leitura", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ReadingDirection.entries.forEach { dir ->
                            FilterChip(
                                selected = state.settings.readingDirection == dir,
                                onClick = { viewModel.setDirection(dir) },
                                label = { Text(if (dir == ReadingDirection.RTL) "RTL (Mangá)" else "LTR (HQ)") }
                            )
                        }
                    }
                }
                item {
                    Text("Filtro de Cor", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ReaderColorFilter.entries.forEach { f ->
                            FilterChip(
                                selected = state.settings.readerColorFilter == f,
                                onClick = { viewModel.setColorFilter(f) },
                                label = { Text(f.label) }
                            )
                        }
                    }
                }
                item {
                    Text("Orientação", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OrientationLock.entries.forEach { o ->
                            FilterChip(
                                selected = state.settings.orientationLock == o,
                                onClick = { viewModel.setOrientationLock(o) },
                                label = { Text(o.label) }
                            )
                        }
                    }
                }
                item {
                    ReaderToggleRow("Auto-Split de páginas largas (W > H)", state.settings.autoSplitDoublePages, viewModel::setAutoSplit)
                    ReaderToggleRow("Auto-Crop de bordas uniformes", state.settings.autoCropBorders, viewModel::setAutoCrop)
                    ReaderToggleRow("Manter tela ligada", state.settings.keepScreenOn, viewModel::setKeepScreenOn)
                    ReaderToggleRow("Botões de volume passam página", state.settings.volumeKeysNavigate, viewModel::setVolumeKeys)
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
}

@Composable
private fun ChapterBoundaryCard(
    label: String,
    title: String,
    onClick: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.5f)),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 20.dp)
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(text = label.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
            Text(text = title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(4.dp))
            Button(
                onClick = onClick,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.tertiary,
                    contentColor = MaterialTheme.colorScheme.onTertiary
                )
            ) {
                Text("Ir para $label")
            }
        }
    }
}

@Composable
private fun ReaderToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/**
 * Conflict-free Pinch-to-Zoom + Double-Tap + Single-Tap (HUD toggle only) container.
 * Crucially, single-finger drags when scale <= 1.02f are NEVER consumed so HorizontalPager
 * and Webtoon LazyColumn scroll natively without gesture fights.
 */
@Composable
private fun ZoomableReaderContainer(
    resetZoomKey: Any,
    fillWidthOnly: Boolean,
    onZoomChanged: (Float) -> Unit,
    onSingleTap: () -> Unit,
    content: @Composable () -> Unit
) {
    var scale by remember(resetZoomKey) { mutableFloatStateOf(1f) }
    var offset by remember(resetZoomKey) { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    val latestOnZoomChanged by rememberUpdatedState(onZoomChanged)
    val latestOnSingleTap by rememberUpdatedState(onSingleTap)

    LaunchedEffect(resetZoomKey) {
        latestOnZoomChanged(1f)
    }

    Box(
        modifier = Modifier
            .then(if (fillWidthOnly) Modifier.fillMaxWidth() else Modifier.fillMaxSize())
            .clipToBounds()
            .onSizeChanged { containerSize = it }
            .pointerInput(resetZoomKey) {
                detectTapGestures(
                    onTap = {
                        latestOnSingleTap()
                    },
                    onDoubleTap = { tapOffset ->
                        if (scale > 1.05f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            val targetScale = 2.3f
                            scale = targetScale
                            offset = ReaderLayoutEngine.calculateDoubleTapOffset(
                                tapOffset = tapOffset,
                                containerWidth = containerSize.width.toFloat(),
                                containerHeight = containerSize.height.toFloat(),
                                targetScale = targetScale
                            )
                        }
                        latestOnZoomChanged(scale)
                    }
                )
            }
            .pointerInput(resetZoomKey) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pressedCount = event.changes.count { it.pressed }
                        if (pressedCount >= 2) {
                            // Multi-touch pinch-to-zoom + pan: always consume
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val newScale = (scale * zoomChange).coerceIn(1f, 4f)
                            scale = newScale
                            offset = ReaderLayoutEngine.clampPanOffset(
                                offset = if (newScale > 1.02f) offset + panChange else Offset.Zero,
                                containerWidth = containerSize.width.toFloat(),
                                containerHeight = containerSize.height.toFloat(),
                                scale = newScale
                            )
                            latestOnZoomChanged(scale)
                            event.changes.forEach { change ->
                                if (change.positionChanged()) change.consume()
                            }
                        } else if (pressedCount == 1 && scale > 1.02f) {
                            // Single-finger pan ONLY while zoomed in: consume so pager doesn't steal drag
                            val panChange = event.calculatePan()
                            if (panChange != Offset.Zero) {
                                offset = ReaderLayoutEngine.clampPanOffset(
                                    offset = offset + panChange,
                                    containerWidth = containerSize.width.toFloat(),
                                    containerHeight = containerSize.height.toFloat(),
                                    scale = scale
                                )
                                event.changes.forEach { change ->
                                    if (change.positionChanged()) change.consume()
                                }
                            }
                        }
                        // Single-finger while NOT zoomed (scale <= 1.02f): DO NOT consume!
                        // HorizontalPager and Webtoon LazyColumn handle scrolling cleanly.
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .then(if (fillWidthOnly) Modifier.fillMaxWidth() else Modifier.fillMaxSize())
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
            contentAlignment = Alignment.Center
        ) {
            content()
        }
    }
}

@Composable
private fun ProcessedReaderImage(
    page: DisplayReaderPage,
    processor: PageImageProcessor,
    autoCrop: Boolean,
    autoSplit: Boolean,
    direction: ReadingDirection,
    fillWidthOnly: Boolean,
    onWidePageDetected: (String) -> Unit
) {
    var retryNonce by remember(page.key) { mutableIntStateOf(0) }
    var bitmap by remember(page.key, autoCrop, autoSplit, direction) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(page.key, autoCrop, autoSplit, direction) { mutableStateOf(false) }

    val latestOnWideDetected by rememberUpdatedState(onWidePageDetected)

    LaunchedEffect(page.key, autoCrop, autoSplit, direction, retryNonce) {
        failed = false
        val loaded = processor.loadProcessedPage(page, autoCrop, autoSplit, direction)
        if (loaded != null) {
            bitmap = loaded.bitmap
            failed = false
            if (loaded.isWideSpread) {
                latestOnWideDetected(page.sourcePage.imageUrl)
            }
        } else {
            bitmap = null
            failed = true
        }
    }

    val bmp = bitmap
    when {
        bmp != null && !bmp.isRecycled -> {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "Página ${page.originalIndex + 1}",
                contentScale = if (fillWidthOnly) ContentScale.FillWidth else ContentScale.Fit,
                filterQuality = FilterQuality.High,
                modifier = Modifier.then(if (fillWidthOnly) Modifier.fillMaxWidth() else Modifier.fillMaxSize())
            )
        }
        failed -> {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(300.dp)
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = "Falha ao carregar página ${page.originalIndex + 1}",
                    color = Color(0xFFE57373),
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = {
                    processor.evictPage(page.sourcePage.imageUrl)
                    retryNonce++
                }) {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Spacer(Modifier.padding(horizontal = 4.dp))
                    Text("Tentar novamente")
                }
            }
        }
        else -> {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(360.dp),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = Color(0xFFD48C46))
            }
        }
    }
}

/**
 * High-sharpness Coil [ImageRequest] for standard reader pages (`height <= 2048` or Paged mode).
 * Avoids aggressive `DisplaySizeResolver` downsampling and RGB_565 banding.
 */
internal fun buildHighQualityPageImageRequest(
    context: Context,
    sourcePage: SourcePage,
    retryNonce: Int = 0,
    defaultUserAgent: String = UserSettings.DEFAULT_USER_AGENT,
    bypassCache: Boolean = retryNonce > 0
): ImageRequest {
    // A cada "Tentar novamente" alterna para a próxima URL alternativa (ex.: MangaDex data-saver).
    val candidates = listOf(sourcePage.imageUrl) + sourcePage.fallbackImageUrls
    val data: Any = if (sourcePage.isLocalFile) {
        File(sourcePage.imageUrl)
    } else {
        candidates[retryNonce.coerceAtLeast(0) % candidates.size]
    }
    val effectiveHeaders = if (sourcePage.isLocalFile) {
        emptyMap()
    } else {
        NetworkClient.buildImageHeaders(
            baseHeaders = sourcePage.headers,
            userAgent = defaultUserAgent,
            includeAdBlockBypass = true
        )
    }
    return ImageRequest.Builder(context)
        .data(data)
        .apply {
            effectiveHeaders.forEach { (k, v) -> addHeader(k, v) }
            if (bypassCache) {
                memoryCachePolicy(CachePolicy.WRITE_ONLY)
                diskCachePolicy(CachePolicy.WRITE_ONLY)
            }
        }
        .size(Size.ORIGINAL)
        .precision(Precision.EXACT)
        .bitmapConfig(Bitmap.Config.ARGB_8888)
        .allowRgb565(false)
        .crossfade(false)
        .setParameter("retry_nonce", retryNonce, memoryCacheKey = null)
        .build()
}

@Composable
private fun HighQualityCoilPageImage(
    page: DisplayReaderPage,
    fillWidthOnly: Boolean,
    defaultUserAgent: String = UserSettings.DEFAULT_USER_AGENT,
    chapterRetryRevision: Long = 0L,
    onWidePageDetected: (String) -> Unit
) {
    val context = LocalContext.current
    var retryNonce by remember(page.key, chapterRetryRevision) { mutableIntStateOf(0) }
    var painterState by remember(page.key, chapterRetryRevision, retryNonce) {
        mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty)
    }
    val latestOnWideDetected by rememberUpdatedState(onWidePageDetected)

    val imageRequest = remember(
        page.sourcePage.imageUrl,
        page.sourcePage.isLocalFile,
        page.sourcePage.headers,
        defaultUserAgent,
        chapterRetryRevision,
        retryNonce
    ) {
        buildHighQualityPageImageRequest(
            context = context,
            sourcePage = page.sourcePage,
            retryNonce = retryNonce,
            defaultUserAgent = defaultUserAgent,
            bypassCache = retryNonce > 0 || chapterRetryRevision > 0L
        )
    }

    Box(
        modifier = if (fillWidthOnly) Modifier.fillMaxWidth() else Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        AsyncImage(
            model = imageRequest,
            contentDescription = "Página ${page.originalIndex + 1}",
            contentScale = if (fillWidthOnly) ContentScale.FillWidth else ContentScale.Fit,
            filterQuality = FilterQuality.High,
            onState = { state ->
                painterState = state
                if (state is AsyncImagePainter.State.Success) {
                    val d = state.result.drawable
                    if (d.intrinsicWidth > 0 && d.intrinsicHeight > 0 && d.intrinsicWidth > d.intrinsicHeight) {
                        latestOnWideDetected(page.sourcePage.imageUrl)
                    }
                }
            },
            modifier = if (fillWidthOnly) Modifier.fillMaxWidth() else Modifier.fillMaxSize()
        )

        when (painterState) {
            is AsyncImagePainter.State.Loading, AsyncImagePainter.State.Empty -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(360.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = Color(0xFFD48C46))
                }
            }
            is AsyncImagePainter.State.Error -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(300.dp)
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "Falha ao carregar página ${page.originalIndex + 1}",
                        color = Color(0xFFE57373),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(onClick = { retryNonce++ }) {
                        Icon(Icons.Default.Refresh, contentDescription = null)
                        Spacer(Modifier.padding(horizontal = 4.dp))
                        Text("Tentar novamente")
                    }
                }
            }
            is AsyncImagePainter.State.Success -> Unit
        }
    }
}

@Composable
private fun WebtoonTileOrPageImage(
    item: ReaderDisplayItem,
    slicer: WebtoonImageSlicer,
    defaultUserAgent: String = UserSettings.DEFAULT_USER_AGENT,
    chapterRetryRevision: Long = 0L,
    onWidePageDetected: (String) -> Unit,
    onTileDecodeFailed: (String) -> Unit
) {
    if (!item.isSlicedTile) {
        HighQualityCoilPageImage(
            page = item.displayPage,
            fillWidthOnly = true,
            defaultUserAgent = defaultUserAgent,
            chapterRetryRevision = chapterRetryRevision,
            onWidePageDetected = onWidePageDetected
        )
        return
    }

    val sliceRange = item.sliceRange ?: return
    val localPath = item.localFilePath ?: return
    val tileAspectRatio = item.tileAspectRatio
    val latestOnTileDecodeFailed by rememberUpdatedState(onTileDecodeFailed)

    var retryNonce by remember(item.key) { mutableIntStateOf(0) }
    var bitmap by remember(item.key) { mutableStateOf<Bitmap?>(null) }
    var decodeFailed by remember(item.key) { mutableStateOf(false) }

    LaunchedEffect(item.key, localPath, sliceRange, retryNonce) {
        decodeFailed = false
        var decoded: Bitmap? = null
        for (attempt in 0 until 2) {
            decoded = slicer.decodeTile(
                localFilePath = localPath,
                imageWidth = item.imageWidth,
                sliceRange = sliceRange,
                tileCacheKey = item.key
            )
            if (decoded != null && !decoded.isRecycled) break
            if (attempt == 0) delay(150L)
        }
        if (decoded != null && !decoded.isRecycled) {
            bitmap = decoded
            decodeFailed = false
        } else {
            bitmap = null
            decodeFailed = true
            latestOnTileDecodeFailed(item.displayPage.sourcePage.imageUrl)
        }
    }

    val bmp = bitmap
    when {
        bmp != null && !bmp.isRecycled -> {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "Página ${item.logicalPageIndex + 1} (${item.tileIndex + 1}/${item.totalTilesInPage})",
                contentScale = ContentScale.FillWidth,
                filterQuality = FilterQuality.High,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(tileAspectRatio)
            )
        }
        decodeFailed -> {
            // Preserve exact tile aspectRatio so the strip never collapses while falling back to Coil
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(tileAspectRatio),
                contentAlignment = Alignment.Center
            ) {
                OutlinedButton(onClick = { retryNonce++ }) {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Spacer(Modifier.padding(horizontal = 4.dp))
                    Text("Recarregar fatia")
                }
            }
        }
        else -> {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(tileAspectRatio),
                contentAlignment = Alignment.Center
            ) {
                if (item.tileIndex == 0) {
                    CircularProgressIndicator(color = Color(0xFFD48C46))
                }
            }
        }
    }
}
