package com.example.ui.screens.library

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.data.local.LibraryViewMode
import com.example.data.local.MangaEntity
import com.example.data.local.MangaReadProgress
import com.example.data.local.ReadingStatus
import com.example.data.local.readingStatusEnum
import com.example.data.local.UserSettings
import com.example.ui.components.EmptyStateBanner
import com.example.ui.components.MangaGridCard
import com.example.ui.components.MangaListRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale

enum class LibraryFilter(val label: String) {
    ALL("Todos"),
    DOWNLOADED("Baixados")
}

enum class LibrarySort(val label: String) {
    LAST_UPDATED("Última atualização"),
    RECENT_READ("Lidos recentemente"),
    ALPHABETICAL("A–Z"),
    UNREAD("Mais não lidos")
}

fun sortLibraryMangas(
    mangas: List<MangaEntity>,
    sort: LibrarySort
): List<MangaEntity> {
    val userComparator: Comparator<MangaEntity> = when (sort) {
        LibrarySort.LAST_UPDATED -> compareByDescending<MangaEntity> { it.lastUpdatedAt }
            .thenBy { it.title.lowercase(Locale.ROOT) }
        LibrarySort.RECENT_READ -> compareByDescending<MangaEntity> { it.lastReadAt }
            .thenBy { it.title.lowercase(Locale.ROOT) }
        LibrarySort.ALPHABETICAL -> compareBy<MangaEntity> { it.title.lowercase(Locale.ROOT) }
        LibrarySort.UNREAD -> compareByDescending<MangaEntity> { it.unreadCount }
            .thenBy { it.title.lowercase(Locale.ROOT) }
    }
    return mangas.sortedWith(
        Comparator { a, b ->
            val aHasNew = a.newChaptersCount > 0
            val bHasNew = b.newChaptersCount > 0
            when {
                aHasNew && !bHasNew -> -1
                !aHasNew && bHasNew -> 1
                aHasNew && bHasNew -> {
                    val byNewAt = b.lastNewChapterAt.compareTo(a.lastNewChapterAt)
                    if (byNewAt != 0) byNewAt else userComparator.compare(a, b)
                }
                else -> userComparator.compare(a, b)
            }
        }
    )
}

data class LibraryUiState(
    val mangas: List<MangaEntity> = emptyList(),
    val readProgress: Map<String, MangaReadProgress> = emptyMap(),
    val newChapterCounts: Map<String, Int> = emptyMap(),
    val availableSourceIds: List<String> = emptyList(),
    val selectedFilter: LibraryFilter = LibraryFilter.ALL,
    val selectedSourceId: String? = null,
    val selectedSort: LibrarySort = LibrarySort.LAST_UPDATED,
    val searchQuery: String = "",
    val isRefreshing: Boolean = false,
    val isImporting: Boolean = false,
    val settings: UserSettings = UserSettings(),
    val selectedStatus: ReadingStatus? = null,
    val statusCounts: Map<ReadingStatus, Int> = emptyMap(),
    val totalLibraryCount: Int = 0,
    val downloadedCount: Int = 0
)

class LibraryViewModel(private val container: AppContainer) : ViewModel() {

    private val selectedFilter = MutableStateFlow(LibraryFilter.ALL)
    private val selectedSourceId = MutableStateFlow<String?>(null)
    private val selectedSort = MutableStateFlow(LibrarySort.LAST_UPDATED)
    private val searchQuery = MutableStateFlow("")
    private val isRefreshing = MutableStateFlow(false)
    private val isImporting = MutableStateFlow(false)
    private val selectedStatus = MutableStateFlow<ReadingStatus?>(null)

    private val _events = MutableSharedFlow<String>()
    val events = _events.asSharedFlow()

    val uiState: StateFlow<LibraryUiState> = combine(
        container.repository.libraryFlow,
        container.repository.readProgressFlow,
        container.repository.newChapterCountsFlow,
        container.preferences.settingsFlow,
        combine(selectedFilter, selectedSourceId) { filter, sourceId -> filter to sourceId }
    ) { allMangas, readProgress, newCounts, settings, (filter, sourceId) ->
        val availableSources = allMangas.map { it.sourceId }.distinct()
        val effectiveSourceId = sourceId?.takeIf { it in availableSources }
        LibraryUiState(
            mangas = allMangas,
            readProgress = readProgress,
            newChapterCounts = newCounts,
            availableSourceIds = availableSources,
            selectedFilter = filter,
            selectedSourceId = effectiveSourceId,
            settings = settings
        )
    }.combine(
        combine(selectedSort, searchQuery, isRefreshing, isImporting, selectedStatus) { sort, q, r, imp, st ->
            listOf(sort, q, r, imp, st)
        }
    ) { state, extras ->
        val sort = extras[0] as LibrarySort
        val query = extras[1] as String
        val refreshing = extras[2] as Boolean
        val importing = extras[3] as Boolean
        val statusFilter = extras[4] as ReadingStatus?
        val statusCounts = ReadingStatus.entries.associateWith { st ->
            state.mangas.count { it.readingStatusEnum == st }
        }
        val filtered = state.mangas
            .filter { manga ->
                val matchesStatus = statusFilter == null || manga.readingStatusEnum == statusFilter
                val matchesFilter = when (state.selectedFilter) {
                    LibraryFilter.ALL -> true
                    LibraryFilter.DOWNLOADED -> manga.downloadedCount > 0
                }
                val matchesSource = state.selectedSourceId == null || manga.sourceId == state.selectedSourceId
                val matchesQuery = query.isBlank() || manga.title.contains(query.trim(), ignoreCase = true)
                matchesFilter && matchesSource && matchesQuery && matchesStatus
            }
            .let { list -> sortLibraryMangas(list, sort) }
        state.copy(
            mangas = filtered,
            selectedSort = sort,
            searchQuery = query,
            isRefreshing = refreshing,
            isImporting = importing,
            selectedStatus = statusFilter,
            statusCounts = statusCounts,
            totalLibraryCount = state.mangas.size,
            downloadedCount = state.mangas.count { it.downloadedCount > 0 }
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), LibraryUiState())

    fun sourceLabel(sourceId: String): String = container.sourceRegistry.getSourceName(sourceId)

    fun sourceHeaders(sourceId: String): Map<String, String> = container.sourceRegistry.getSourceHeaders(sourceId)

    fun setLibraryColumns(cols: Int) {
        viewModelScope.launch {
            container.preferences.setLibraryColumns(cols.coerceIn(2, 4))
            container.preferences.setLibraryViewMode(LibraryViewMode.GRID)
        }
    }

    fun setFilter(filter: LibraryFilter) {
        selectedFilter.value = filter
    }

    fun selectAll() {
        selectedFilter.value = LibraryFilter.ALL
        selectedStatus.value = null
    }

    fun toggleDownloaded() {
        selectedStatus.value = null
        selectedFilter.value = if (selectedFilter.value == LibraryFilter.DOWNLOADED) LibraryFilter.ALL else LibraryFilter.DOWNLOADED
    }

    fun setSourceFilter(sourceId: String?) {
        selectedSourceId.value = if (selectedSourceId.value == sourceId) null else sourceId
    }

    fun setStatusFilter(status: ReadingStatus?) {
        selectedStatus.value = status
        selectedFilter.value = LibraryFilter.ALL
    }

    fun setSort(sort: LibrarySort) {
        selectedSort.value = sort
    }

    fun setSearchQuery(query: String) {
        searchQuery.value = query
    }

    fun toggleViewMode() {
        viewModelScope.launch {
            val current = uiState.value.settings.libraryViewMode
            container.preferences.setLibraryViewMode(
                if (current == LibraryViewMode.GRID) LibraryViewMode.LIST else LibraryViewMode.GRID
            )
        }
    }

    fun refreshLibrary() {
        if (isRefreshing.value) return
        viewModelScope.launch {
            isRefreshing.value = true
            try {
                val summary = container.repository.checkAllLibraryUpdates()
                val msg = when {
                    summary.checkedMangas == 0 -> "Nenhum mangá online na biblioteca para atualizar."
                    summary.newChaptersCount == 0 -> "Biblioteca verificada (${summary.checkedMangas} obras). Nenhum novo capítulo."
                    else -> "${summary.newChaptersCount} novo(s) capítulo(s) encontrado(s)!"
                }
                _events.emit(msg)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _events.emit(e.message ?: "Erro ao verificar atualizações.")
            } finally {
                isRefreshing.value = false
            }
        }
    }

    fun importCbz(uri: Uri) {
        viewModelScope.launch {
            isImporting.value = true
            val res = container.repository.importLocalCbz(uri)
            isImporting.value = false
            res.onSuccess { manga ->
                _events.emit("Importado: ${manga.title}")
            }.onFailure { err ->
                _events.emit(err.message ?: "Erro ao importar arquivo CBZ/ZIP.")
            }
        }
    }

    fun importFolder(treeUri: Uri) {
        viewModelScope.launch {
            isImporting.value = true
            val res = container.repository.importLocalFolder(treeUri)
            isImporting.value = false
            res.onSuccess { manga ->
                _events.emit("Pasta importada: ${manga.title}")
            }.onFailure { err ->
                _events.emit(err.message ?: "Erro ao importar pasta de imagens.")
            }
        }
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    LibraryViewModel(container) as T
            }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    onOpenManga: (String) -> Unit,
    onNavigateExplore: () -> Unit,
    onOpenDrawer: () -> Unit = {}
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var searchVisible by remember { mutableStateOf(false) }
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var importMenuExpanded by remember { mutableStateOf(false) }

    val cbzPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importCbz(uri)
    }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) viewModel.importFolder(uri)
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(
                        onClick = onOpenDrawer,
                        modifier = Modifier.testTag("open_drawer_button")
                    ) {
                        Icon(Icons.Default.Menu, contentDescription = "Abrir menu lateral")
                    }
                },
                title = {
                    Column {
                        Text(
                            text = com.example.util.AppConstants.APP_NAME,
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = if (state.mangas.isNotEmpty()) {
                                "Biblioteca • ${state.mangas.size} obra(s) na estante"
                            } else {
                                "Biblioteca Pessoal"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                actions = {
                    IconButton(
                        onClick = {
                            searchVisible = !searchVisible
                            if (!searchVisible) viewModel.setSearchQuery("")
                        },
                        modifier = Modifier.testTag("library_search_toggle")
                    ) {
                        Icon(
                            imageVector = if (searchVisible) Icons.Default.Close else Icons.Default.Search,
                            contentDescription = "Buscar na biblioteca"
                        )
                    }
                    IconButton(
                        onClick = viewModel::toggleViewMode,
                        modifier = Modifier.testTag("library_view_toggle")
                    ) {
                        Icon(
                            imageVector = if (state.settings.libraryViewMode == LibraryViewMode.GRID) {
                                Icons.AutoMirrored.Filled.ViewList
                            } else {
                                Icons.Default.GridView
                            },
                            contentDescription = "Alternar Grade/Lista"
                        )
                    }
                    Box {
                        IconButton(
                            onClick = { sortMenuExpanded = true },
                            modifier = Modifier.testTag("library_sort_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = "Ordenar biblioteca")
                        }
                        DropdownMenu(
                            expanded = sortMenuExpanded,
                            onDismissRequest = { sortMenuExpanded = false }
                        ) {
                            LibrarySort.entries.forEach { sort ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = if (state.selectedSort == sort) "✓ ${sort.label}" else sort.label,
                                            color = if (state.selectedSort == sort) {
                                                MaterialTheme.colorScheme.tertiary
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            }
                                        )
                                    },
                                    onClick = {
                                        viewModel.setSort(sort)
                                        sortMenuExpanded = false
                                    }
                                )
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            listOf(2, 3, 4).forEach { cols ->
                                val selectedCols = state.settings.libraryViewMode == LibraryViewMode.GRID &&
                                    state.settings.libraryColumns == cols
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = if (selectedCols) "✓ Grade: $cols colunas" else "Grade: $cols colunas",
                                            color = if (selectedCols) {
                                                MaterialTheme.colorScheme.tertiary
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            }
                                        )
                                    },
                                    onClick = {
                                        viewModel.setLibraryColumns(cols)
                                        sortMenuExpanded = false
                                    }
                                )
                            }
                        }
                    }
                    Box {
                        IconButton(
                            onClick = { importMenuExpanded = true },
                            modifier = Modifier.testTag("library_import_button")
                        ) {
                            Icon(Icons.Default.FolderZip, contentDescription = "Importar mangá local")
                        }
                        DropdownMenu(
                            expanded = importMenuExpanded,
                            onDismissRequest = { importMenuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Importar arquivo .CBZ / .ZIP") },
                                leadingIcon = { Icon(Icons.Default.FolderZip, contentDescription = null) },
                                onClick = {
                                    importMenuExpanded = false
                                    cbzPicker.launch(arrayOf("application/zip", "application/x-cbz", "application/octet-stream", "*/*"))
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Importar pasta de imagens") },
                                leadingIcon = { Icon(Icons.Default.CreateNewFolder, contentDescription = null) },
                                onClick = {
                                    importMenuExpanded = false
                                    folderPicker.launch(null)
                                }
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            AnimatedVisibility(visible = searchVisible) {
                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = viewModel::setSearchQuery,
                    placeholder = { Text("Filtrar títulos na estante...") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .testTag("library_search_input")
                )
            }

            // Linha unica de filtros: status + baixados + fontes (30dp, compacta)
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.testTag("library_status_row")
                ) {
                    item(key = "status_all") {
                        LibraryStatusChip(
                            label = "Todos (${state.totalLibraryCount})",
                            selected = state.selectedStatus == null && state.selectedFilter == LibraryFilter.ALL,
                            onClick = { viewModel.selectAll() },
                            modifier = Modifier.testTag("library_status_all")
                        )
                    }
                    items(ReadingStatus.entries, key = { it.name }) { st ->
                        LibraryStatusChip(
                            label = "${st.label} (${state.statusCounts[st] ?: 0})",
                            selected = state.selectedStatus == st,
                            onClick = { viewModel.setStatusFilter(if (state.selectedStatus == st) null else st) },
                            modifier = Modifier.testTag("library_status_${st.name.lowercase()}")
                        )
                    }
                    item(key = "filter_downloaded") {
                        LibraryStatusChip(
                            label = "Baixados (${state.downloadedCount})",
                            selected = state.selectedFilter == LibraryFilter.DOWNLOADED,
                            onClick = { viewModel.toggleDownloaded() },
                            modifier = Modifier.testTag("library_filter_downloaded")
                        )
                    }
                    items(state.availableSourceIds, key = { "src_$it" }) { srcId ->
                        LibraryStatusChip(
                            label = viewModel.sourceLabel(srcId),
                            selected = state.selectedSourceId == srcId,
                            onClick = { viewModel.setSourceFilter(srcId) }
                        )
                    }
                }
            }

            AnimatedVisibility(visible = state.isImporting) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    LinearProgressIndicator(
                        color = MaterialTheme.colorScheme.tertiary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "Importando mangá local...",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }
            }

            PullToRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = viewModel::refreshLibrary,
                modifier = Modifier.weight(1f).fillMaxWidth()
            ) {
                val isUnfiltered = state.searchQuery.isBlank() &&
                    state.selectedFilter == LibraryFilter.ALL &&
                    state.selectedStatus == null &&
                    state.selectedSourceId == null
                if (state.mangas.isEmpty()) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        contentPadding = PaddingValues(top = 12.dp, bottom = 32.dp)
                    ) {
                        item {
                            EmptyStateBanner(
                                title = if (isUnfiltered) {
                                    "Sua estante está pronta"
                                } else {
                                    "Nenhuma obra neste filtro"
                                },
                                subtitle = if (isUnfiltered) {
                                    "Adicione mangás do catálogo multi-fontes ou importe arquivos .CBZ/.ZIP e pastas locais."
                                } else {
                                    "Tente limpar a busca ou selecionar outro filtro."
                                },
                                showArtwork = isUnfiltered,
                                primaryActionLabel = "Explorar Catálogos",
                                onPrimaryAction = onNavigateExplore,
                                secondaryActionLabel = "Importar CBZ",
                                onSecondaryAction = {
                                    cbzPicker.launch(arrayOf("application/zip", "application/x-cbz", "application/octet-stream", "*/*"))
                                }
                            )
                        }
                    }
                } else if (state.settings.libraryViewMode == LibraryViewMode.GRID) {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(state.settings.libraryColumns.coerceIn(2, 4)),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(state.mangas, key = { it.id }) { manga ->
                            val progress = state.readProgress[manga.id]
                            val totalCount = progress?.totalCount ?: manga.totalChapters
                            val readCount = progress?.readCount ?: (manga.totalChapters - manga.unreadCount).coerceAtLeast(0)
                            val readLabel = if (totalCount > 0) "$readCount / $totalCount lidos" else null
                            MangaGridCard(
                                title = manga.title,
                                coverUrl = manga.coverUrl,
                                sourceLabel = viewModel.sourceLabel(manga.sourceId),
                                unreadCount = (totalCount - readCount).coerceAtLeast(0),
                                newChaptersCount = manga.newChaptersCount,
                                downloadedCount = manga.downloadedCount,
                                readProgressLabel = readLabel,
                                lastReadSubtitle = manga.lastReadChapterTitle?.let { "Último: $it" },
                                readingStatus = manga.readingStatusEnum.takeIf { state.selectedStatus != ReadingStatus.READING && it != ReadingStatus.READING },
                                headers = viewModel.sourceHeaders(manga.sourceId),
                                isAdult = manga.isAdult,
                                discreetMode = state.settings.discreetAdultMode,
                                onClick = { onOpenManga(manga.id) },
                                modifier = Modifier.testTag("library_manga_card")
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(state.mangas, key = { it.id }) { manga ->
                            val progress = state.readProgress[manga.id]
                            val totalCount = progress?.totalCount ?: manga.totalChapters
                            val readCount = progress?.readCount ?: (manga.totalChapters - manga.unreadCount).coerceAtLeast(0)
                            val readLabel = if (totalCount > 0) "$readCount / $totalCount lidos" else null
                            MangaListRow(
                                title = manga.title,
                                coverUrl = manga.coverUrl,
                                sourceLabel = viewModel.sourceLabel(manga.sourceId),
                                subtitle = manga.lastReadChapterTitle?.let { "Último lido: $it" }
                                    ?: "$totalCount capítulo(s) • ${manga.status}",
                                unreadCount = (totalCount - readCount).coerceAtLeast(0),
                                newChaptersCount = manga.newChaptersCount,
                                downloadedCount = manga.downloadedCount,
                                readProgressLabel = readLabel,
                                readingStatus = manga.readingStatusEnum.takeIf { state.selectedStatus != ReadingStatus.READING && it != ReadingStatus.READING },
                                headers = viewModel.sourceHeaders(manga.sourceId),
                                isAdult = manga.isAdult,
                                discreetMode = state.settings.discreetAdultMode,
                                onClick = { onOpenManga(manga.id) },
                                modifier = Modifier.testTag("library_manga_row")
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryStatusChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(30.dp),
        shape = RoundedCornerShape(8.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
        border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                fontSize = 12.sp,
                lineHeight = 15.sp,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer
                else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
