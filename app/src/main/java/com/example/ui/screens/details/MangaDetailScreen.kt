package com.example.ui.screens.details

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RemoveDone
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.data.local.ChapterEntity
import com.example.data.local.DownloadStatus
import com.example.data.local.MangaEntity
import com.example.data.network.HttpStatusException
import com.example.data.repository.ChapterReadSnapshot
import com.example.data.repository.GlobalSearchSection
import com.example.data.sources.SearchFilters
import com.example.data.sources.SourceManga
import com.example.ui.components.AdultContentBadge
import com.example.ui.components.MangaCoverImage
import com.example.ui.components.NewChaptersBadge
import com.example.ui.components.SourceErrorCard
import com.example.ui.components.WebViewBypassDialog
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class DetailSnackbarEvent(
    val message: String,
    val undoSnapshot: List<ChapterReadSnapshot>? = null
)

data class MangaDetailUiState(
    val manga: MangaEntity? = null,
    val chapters: List<ChapterEntity> = emptyList(),
    val readCount: Int = 0,
    val totalCount: Int = 0,
    val activeDownloadStatuses: Map<String, DownloadStatus> = emptyMap(),
    val isSyncing: Boolean = false,
    val errorMessage: String? = null,
    val webViewBypassUrl: String? = null,
    val sortDescending: Boolean = true,
    val isMigrating: Boolean = false,
    val migrationCandidates: List<GlobalSearchSection> = emptyList(),
    val allowAdultContent: Boolean = false,
    val discreetAdultMode: Boolean = false
) {
    val allChaptersRead: Boolean
        get() = totalCount > 0 && readCount >= totalCount
}

class MangaDetailViewModel(
    private val container: AppContainer,
    private val mangaId: String
) : ViewModel() {

    private val isSyncing = MutableStateFlow(false)
    private val errorMessage = MutableStateFlow<String?>(null)
    private val webViewUrl = MutableStateFlow<String?>(null)
    private val sortDesc = MutableStateFlow(true)
    private val isMigrating = MutableStateFlow(false)
    private val migrationCandidates = MutableStateFlow<List<GlobalSearchSection>>(emptyList())

    private val _events = MutableSharedFlow<DetailSnackbarEvent>()
    val events = _events.asSharedFlow()

    val userAgent: String get() = container.networkClient.userAgent

    val uiState: StateFlow<MangaDetailUiState> = combine(
        container.repository.observeManga(mangaId),
        container.repository.observeChapters(mangaId),
        container.repository.observeReadProgress(mangaId),
        combine(isSyncing, errorMessage, sortDesc) { syncing, err, desc -> Triple(syncing, err, desc) }
    ) { manga, chapters, progress, (syncing, err, desc) ->
        val sorted = if (desc) {
            chapters.sortedWith(compareByDescending<ChapterEntity> { it.chapterNumber }.thenByDescending { it.uploadedAt })
        } else {
            chapters.sortedWith(compareBy<ChapterEntity> { it.chapterNumber }.thenBy { it.uploadedAt })
        }
        MangaDetailUiState(
            manga = manga,
            chapters = sorted,
            readCount = progress?.readCount ?: 0,
            totalCount = progress?.totalCount ?: chapters.size,
            isSyncing = syncing,
            errorMessage = err,
            sortDescending = desc
        )
    }.combine(
        combine(
            webViewUrl,
            isMigrating,
            migrationCandidates,
            container.repository.downloadsFlow,
            container.preferences.settingsFlow
        ) { w, m, c, tasks, settings ->
            val statusMap = tasks
                .filter { it.mangaId == mangaId }
                .associate { t ->
                    t.chapterId to runCatching { DownloadStatus.valueOf(t.status) }.getOrDefault(DownloadStatus.QUEUED)
                }
            listOf(w, m, c, statusMap, settings.allowAdultContent, settings.discreetAdultMode)
        }
    ) { state, extras ->
        @Suppress("UNCHECKED_CAST")
        state.copy(
            webViewBypassUrl = extras[0] as String?,
            isMigrating = extras[1] as Boolean,
            migrationCandidates = extras[2] as List<GlobalSearchSection>,
            activeDownloadStatuses = extras[3] as Map<String, DownloadStatus>,
            allowAdultContent = extras[4] as Boolean,
            discreetAdultMode = extras[5] as Boolean
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), MangaDetailUiState())

    init {
        viewModelScope.launch {
            container.repository.recalculateMangaCounters(mangaId)
        }
        syncFromSource()
    }

    fun sourceName(sourceId: String): String = container.sourceRegistry.getSourceName(sourceId)

    fun sourceHeaders(sourceId: String): Map<String, String> = container.sourceRegistry.getSourceHeaders(sourceId)

    fun syncFromSource() {
        if (isSyncing.value) return
        viewModelScope.launch {
            isSyncing.value = true
            errorMessage.value = null
            webViewUrl.value = null
            val res = container.repository.syncMangaDetailsAndChapters(mangaId)
            isSyncing.value = false
            res.onFailure { e ->
                errorMessage.value = e.message ?: "Erro ao carregar capítulos."
                webViewUrl.value = (e as? HttpStatusException)
                    ?.takeIf { it.requiresWebViewBypass }
                    ?.requestUrl
                    ?: uiState.value.manga?.let { container.sourceRegistry.getSourceById(it.sourceId)?.baseUrl }
            }
        }
    }

    fun toggleLibrary() {
        viewModelScope.launch {
            val added = container.repository.toggleLibrary(mangaId)
            _events.emit(DetailSnackbarEvent(if (added) "Adicionado à Biblioteca!" else "Removido da Biblioteca."))
        }
    }

    fun setReadingStatus(status: com.example.data.local.ReadingStatus) {
        viewModelScope.launch {
            val wasInLibrary = uiState.value.manga?.inLibrary == true
            val ok = container.repository.setReadingStatus(mangaId, status)
            if (ok && !wasInLibrary) {
                _events.emit(DetailSnackbarEvent("Adicionado à Biblioteca como \"${status.label}\"."))
            }
        }
    }

    fun toggleSort() {
        sortDesc.value = !sortDesc.value
    }

    fun toggleChapterRead(chapter: ChapterEntity) {
        viewModelScope.launch {
            container.repository.setChapterRead(mangaId, chapter.id, !chapter.isRead)
        }
    }

    fun clearNewChapters() {
        viewModelScope.launch {
            container.repository.clearNewChapters(mangaId)
            _events.emit(DetailSnackbarEvent("Capítulos novos marcados como vistos."))
        }
    }

    fun toggleMarkAllChaptersRead() {
        val current = uiState.value
        if (current.totalCount <= 0) return
        val targetReadState = !current.allChaptersRead
        viewModelScope.launch {
            val snapshot = container.repository.markAllChaptersRead(mangaId, targetReadState)
            val msg = if (targetReadState) {
                "Todos os ${current.totalCount} capítulos marcados como lidos."
            } else {
                "Todos os capítulos desmarcados como não lidos."
            }
            _events.emit(DetailSnackbarEvent(message = msg, undoSnapshot = snapshot))
        }
    }

    fun undoMarkAllChaptersRead(snapshot: List<ChapterReadSnapshot>) {
        viewModelScope.launch {
            container.repository.restoreChaptersReadState(mangaId, snapshot)
        }
    }

    fun downloadChapter(chapter: ChapterEntity) {
        val manga = uiState.value.manga ?: return
        viewModelScope.launch {
            container.repository.enqueueChapterDownload(manga, chapter)
            _events.emit(DetailSnackbarEvent("Na fila de download: ${chapter.title}"))
        }
    }

    fun deleteDownloadedChapter(chapter: ChapterEntity) {
        viewModelScope.launch {
            container.repository.deleteDownloadedChapter(mangaId, chapter.id)
            _events.emit(DetailSnackbarEvent("Download removido: ${chapter.title}"))
        }
    }

    fun downloadNextUnread(count: Int = 5) {
        val manga = uiState.value.manga ?: return
        val targets = uiState.value.chapters
            .sortedBy { it.chapterNumber }
            .filter { !it.isRead && !it.isDownloaded }
            .take(count)
        if (targets.isEmpty()) {
            viewModelScope.launch { _events.emit(DetailSnackbarEvent("Nenhum capítulo não lido para baixar.")) }
            return
        }
        viewModelScope.launch {
            targets.forEach { container.repository.enqueueChapterDownload(manga, it) }
            _events.emit(DetailSnackbarEvent("${targets.size} capítulo(s) adicionados à fila de download."))
        }
    }

    fun searchMigrationTargets(query: String) {
        if (query.isBlank()) return
        viewModelScope.launch {
            isMigrating.value = true
            val currentSourceId = uiState.value.manga?.sourceId
            val results = container.repository.globalSearch(query, SearchFilters())
                .map { section ->
                    section.copy(items = section.items.filter { it.compositeId != mangaId })
                }
                .filter { it.items.isNotEmpty() && (it.sourceId != currentSourceId || it.items.isNotEmpty()) }
            migrationCandidates.value = results
            isMigrating.value = false
        }
    }

    fun confirmMigration(target: SourceManga, onMigrated: (String) -> Unit) {
        if (isMigrating.value) return
        viewModelScope.launch {
            isMigrating.value = true
            val res = container.repository.migrateMangaSource(mangaId, target)
            isMigrating.value = false
            res.onSuccess { newId ->
                _events.emit(DetailSnackbarEvent("Obra migrada preservando histórico e progresso!"))
                onMigrated(newId)
            }.onFailure { err ->
                _events.emit(DetailSnackbarEvent(err.message ?: "Erro ao migrar obra."))
            }
        }
    }

    companion object {
        fun factory(container: AppContainer, mangaId: String): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    MangaDetailViewModel(container, mangaId) as T
            }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MangaDetailScreen(
    viewModel: MangaDetailViewModel,
    onBack: () -> Unit,
    onOpenReader: (mangaId: String, chapterId: String, startPage: Int) -> Unit,
    onMigratedToNewManga: (String) -> Unit,
    onOpenWebViewResolver: (url: String, title: String) -> Unit,
    onOpenSettings: () -> Unit = {}
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var expandDescription by remember { mutableStateOf(false) }
    var showMigrationDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            val snapshot = event.undoSnapshot
            if (snapshot != null) {
                snackbarHostState.currentSnackbarData?.dismiss()
                val result = snackbarHostState.showSnackbar(
                    message = event.message,
                    actionLabel = "Desfazer",
                    withDismissAction = true,
                    duration = SnackbarDuration.Long
                )
                if (result == SnackbarResult.ActionPerformed) {
                    viewModel.undoMarkAllChaptersRead(snapshot)
                }
            } else {
                snackbarHostState.showSnackbar(event.message)
            }
        }
    }

    val manga = state.manga

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = manga?.title ?: "Detalhes",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("detail_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Voltar")
                    }
                },
                actions = {
                    if (manga != null && !manga.isLocal) {
                        IconButton(
                            onClick = {
                                showMigrationDialog = true
                                viewModel.searchMigrationTargets(manga.title)
                            },
                            modifier = Modifier.testTag("detail_migrate_button")
                        ) {
                            Icon(Icons.Default.SwapHoriz, contentDescription = "Migrar fonte")
                        }
                        IconButton(
                            onClick = viewModel::syncFromSource,
                            enabled = !state.isSyncing,
                            modifier = Modifier.testTag("detail_refresh_button")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = "Atualizar capítulos")
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { innerPadding ->
        if (manga == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.tertiary)
            }
            return@Scaffold
        }

        if (manga.isAdult && !state.allowAdultContent) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("adult_restricted_notice")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = "Conteúdo restrito +18",
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(44.dp)
                        )
                        AdultContentBadge()
                        Text(
                            text = "Conteúdo Restrito (+18)",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Esta obra foi classificada como conteúdo adulto (+18) e está bloqueada nas suas configurações atuais. Capas e capítulos não são exibidos enquanto o filtro estiver ativo.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = onBack,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("adult_restricted_back")
                            ) {
                                Text("Voltar")
                            }
                            Button(
                                onClick = onOpenSettings,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.tertiary,
                                    contentColor = MaterialTheme.colorScheme.onTertiary
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("adult_restricted_settings")
                            ) {
                                Text("Configurações")
                            }
                        }
                    }
                }
            }
            return@Scaffold
        }

        val nextChapterToRead = remember(state.chapters, manga.lastReadChapterId) {
            state.chapters.firstOrNull { it.id == manga.lastReadChapterId }
                ?: state.chapters.sortedBy { it.chapterNumber }.firstOrNull { !it.isRead }
                ?: state.chapters.lastOrNull()
        }

        LazyColumn(
            contentPadding = PaddingValues(bottom = 32.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Atmospheric Header
            item(key = "hero") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                    MaterialTheme.colorScheme.background
                                )
                            )
                        )
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        MangaCoverImage(
                            coverUrl = manga.coverUrl,
                            contentDescription = manga.title,
                            headers = viewModel.sourceHeaders(manga.sourceId),
                            isAdult = manga.isAdult,
                            discreetMode = state.discreetAdultMode,
                            modifier = Modifier
                                .width(114.dp)
                                .height(166.dp)
                                .clip(MaterialTheme.shapes.medium)
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = manga.title,
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            if (manga.author.isNotBlank()) {
                                Text(
                                    text = "Autor: ${manga.author}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = viewModel.sourceName(manga.sourceId),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = manga.status,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                                if (manga.isAdult) {
                                    AdultContentBadge()
                                }
                            }
                            if (state.totalCount > 0) {
                                Surface(
                                    color = MaterialTheme.colorScheme.tertiaryContainer,
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier.testTag("detail_read_progress_badge")
                                ) {
                                    Text(
                                        text = "${state.readCount} / ${state.totalCount} lidos",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Action Buttons
            item(key = "actions") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                if (nextChapterToRead != null) {
                                    val startPage = if (nextChapterToRead.id == manga.lastReadChapterId) {
                                        manga.lastReadPage
                                    } else 0
                                    onOpenReader(manga.id, nextChapterToRead.id, startPage)
                                }
                            },
                            enabled = nextChapterToRead != null,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.tertiary,
                                contentColor = MaterialTheme.colorScheme.onTertiary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("detail_read_primary")
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (manga.lastReadAt > 0L) "Continuar" else "Ler agora")
                        }

                        FilledTonalButton(
                            onClick = viewModel::toggleLibrary,
                            modifier = Modifier.testTag("detail_favorite_button")
                        ) {
                            Icon(
                                imageVector = if (manga.inLibrary) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                contentDescription = null,
                                tint = if (manga.inLibrary) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (manga.inLibrary) "Na Estante" else "Favoritar")
                        }
                    }

                    com.example.ui.components.ReadingStatusPill(
                        current = if (manga.inLibrary) com.example.data.local.ReadingStatus.fromStorage(manga.readingStatus) else null,
                        onSelect = viewModel::setReadingStatus
                    )

                    if (!manga.isLocal) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = { viewModel.downloadNextUnread(5) },
                                modifier = Modifier.weight(1f).testTag("detail_download_batch")
                            ) {
                                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Baixar Próx. 5")
                            }
                            if (manga.inLibrary) {
                                OutlinedButton(
                                    onClick = {
                                        showMigrationDialog = true
                                        viewModel.searchMigrationTargets(manga.title)
                                    },
                                    modifier = Modifier.weight(1f).testTag("detail_migrate_action")
                                ) {
                                    Icon(Icons.Default.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Migrar Fonte")
                                }
                            }
                        }
                    }
                }
            }

            // Synopsis & Genres
            if (manga.description.isNotBlank() || manga.genres.isNotBlank()) {
                item(key = "synopsis") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (manga.description.isNotBlank()) {
                            Text(
                                text = manga.description,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = if (expandDescription) Int.MAX_VALUE else 4,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.clickable { expandDescription = !expandDescription }
                            )
                        }
                        if (manga.genres.isNotBlank()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                manga.genres.split(",").map { it.trim() }.filter { it.isNotBlank() }.take(12).forEach { tag ->
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text(
                                            text = tag,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Error Card if sync failed
            if (state.errorMessage != null) {
                item(key = "error") {
                    Box(Modifier.padding(16.dp)) {
                        SourceErrorCard(
                            message = state.errorMessage!!,
                            onRetry = viewModel::syncFromSource,
                            webViewUrl = state.webViewBypassUrl,
                            onOpenWebView = { url -> onOpenWebViewResolver(url, manga.title) }
                        )
                    }
                }
            }

            // Chapters Header
            item(key = "chapters_header") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = if (state.totalCount > 0) {
                                    "Capítulos (${state.readCount} / ${state.totalCount} lidos)"
                                } else {
                                    "Capítulos (${state.chapters.size})"
                                },
                                style = MaterialTheme.typography.titleMedium
                            )
                            if (state.isSyncing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.tertiary
                                )
                            }
                        }
                        TextButton(onClick = viewModel::toggleSort) {
                            Text(if (state.sortDescending) "Mais recentes ↓" else "Crescente ↑")
                        }
                    }
                    if (state.totalCount > 0 || manga.newChaptersCount > 0) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (manga.newChaptersCount > 0) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    NewChaptersBadge(
                                        count = manga.newChaptersCount,
                                        compact = false
                                    )
                                    TextButton(
                                        onClick = viewModel::clearNewChapters,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                        modifier = Modifier.testTag("detail_clear_new_chapters_button")
                                    ) {
                                        Text(
                                            text = "Limpar novos",
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                    }
                                }
                            } else {
                                Spacer(Modifier.width(1.dp))
                            }
                            if (state.totalCount > 0) {
                                FilledTonalButton(
                                    onClick = viewModel::toggleMarkAllChaptersRead,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier.testTag("detail_mark_all_read_button")
                                ) {
                                    Icon(
                                        imageVector = if (state.allChaptersRead) Icons.Default.RemoveDone else Icons.Default.DoneAll,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = if (state.allChaptersRead) "Desmarcar todos" else "Marcar todos como lidos",
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Chapters List
            items(state.chapters, key = { it.id }) { chapter ->
                Card(
                    shape = MaterialTheme.shapes.small,
                    colors = CardDefaults.cardColors(
                        containerColor = if (chapter.isRead) {
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.65f)
                        } else {
                            MaterialTheme.colorScheme.surface
                        }
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .clickable { onOpenReader(manga.id, chapter.id, chapter.lastPageRead) }
                        .testTag("chapter_item_${chapter.id}")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = chapter.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (chapter.isRead) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (chapter.isNew && !chapter.isRead) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.tertiary,
                                        shape = RoundedCornerShape(4.dp)
                                    ) {
                                        Text(
                                            text = "NOVO",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onTertiary,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                            }
                            val meta = listOfNotNull(
                                chapter.scanlator.takeIf { it.isNotBlank() },
                                chapter.uploadedAt.takeIf { it > 0L }?.let { formatDateShort(it) },
                                if (chapter.lastPageRead > 0 && !chapter.isRead) "Pág. ${chapter.lastPageRead + 1}" else null
                            ).joinToString(" • ")
                            if (meta.isNotBlank()) {
                                Text(
                                    text = meta,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        IconButton(
                            onClick = { viewModel.toggleChapterRead(chapter) },
                            modifier = Modifier.testTag("chapter_read_toggle_${chapter.id}")
                        ) {
                            Icon(
                                imageVector = if (chapter.isRead) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                contentDescription = if (chapter.isRead) "Marcar como não lido" else "Marcar como lido",
                                tint = if (chapter.isRead) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        if (!manga.isLocal) {
                            val dlStatus = state.activeDownloadStatuses[chapter.id]
                            if (dlStatus == DownloadStatus.DOWNLOADING || dlStatus == DownloadStatus.QUEUED) {
                                Box(
                                    modifier = Modifier.size(48.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.tertiary
                                    )
                                }
                            } else {
                                IconButton(
                                    onClick = {
                                        if (chapter.isDownloaded) {
                                            viewModel.deleteDownloadedChapter(chapter)
                                        } else {
                                            viewModel.downloadChapter(chapter)
                                        }
                                    }
                                ) {
                                    Icon(
                                        imageVector = if (chapter.isDownloaded) Icons.Default.DownloadDone else Icons.Default.Download,
                                        contentDescription = if (chapter.isDownloaded) "Remover download offline" else "Baixar capítulo",
                                        tint = if (chapter.isDownloaded) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showMigrationDialog && manga != null) {
        var migrationQuery by remember { mutableStateOf(manga.title) }
        AlertDialog(
            onDismissRequest = { showMigrationDialog = false },
            title = { Text("Migrar Fonte da Obra") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Escolha outra fonte para migrar '${manga.title}'. Seu histórico, capítulos lidos e marcadores serão preservados.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = migrationQuery,
                            onValueChange = { migrationQuery = it },
                            singleLine = true,
                            label = { Text("Buscar título") },
                            modifier = Modifier.weight(1f)
                        )
                        FilledTonalButton(onClick = { viewModel.searchMigrationTargets(migrationQuery) }) {
                            Text("Buscar")
                        }
                    }

                    if (state.isMigrating) {
                        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = MaterialTheme.colorScheme.tertiary)
                        }
                    } else {
                        val flatCandidates = state.migrationCandidates.flatMap { sec ->
                            sec.items.take(4).map { Triple(sec.sourceName, sec.sourceHeaders, it) }
                        }
                        if (flatCandidates.isEmpty()) {
                            Text(
                                text = "Nenhum candidato encontrado nas fontes ativas. Ative mais fontes no Gerenciador de Fontes.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            LazyColumn(
                                modifier = Modifier.height(240.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                items(flatCandidates, key = { it.third.compositeId }) { (srcName, headers, candidate) ->
                                    Card(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                viewModel.confirmMigration(candidate) { newId ->
                                                    showMigrationDialog = false
                                                    onMigratedToNewManga(newId)
                                                }
                                            },
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            MangaCoverImage(
                                                coverUrl = candidate.coverUrl,
                                                contentDescription = candidate.title,
                                                headers = headers,
                                                modifier = Modifier.width(36.dp).height(50.dp).clip(MaterialTheme.shapes.extraSmall)
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(candidate.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text(srcName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showMigrationDialog = false }) { Text("Fechar") }
            }
        )
    }
}

private fun formatDateShort(ts: Long): String =
    SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date(ts))
