package com.example.ui.screens.explore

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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.data.network.HttpStatusException
import com.example.data.repository.GlobalSearchSection
import com.example.data.sources.RegisteredSource
import com.example.data.sources.SearchFilters
import com.example.data.sources.SourceManga
import com.example.ui.components.EmptyStateBanner
import com.example.ui.components.MangaGridCard
import com.example.ui.components.SourceErrorCard
import com.example.ui.screens.settings.SourceManagerViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ExploreMode { CATALOG, GLOBAL_SEARCH }
enum class CatalogFeed { POPULAR, LATEST, SEARCH }

data class ExploreUiState(
    val mode: ExploreMode = ExploreMode.CATALOG,
    val activeSources: List<RegisteredSource> = emptyList(),
    val selectedSourceId: String? = null,
    val feed: CatalogFeed = CatalogFeed.POPULAR,
    val query: String = "",
    val filters: SearchFilters = SearchFilters(),
    val catalogItems: List<SourceManga> = emptyList(),
    val currentPage: Int = 1,
    val hasNextPage: Boolean = false,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val errorMessage: String? = null,
    val webViewBypassUrl: String? = null,
    val globalSections: List<GlobalSearchSection> = emptyList(),
    val isGlobalSearching: Boolean = false,
    val allowAdultContent: Boolean = false,
    val discreetAdultMode: Boolean = false
)

class ExploreViewModel(private val container: AppContainer) : ViewModel() {

    private val _uiState = MutableStateFlow(ExploreUiState())
    val uiState: StateFlow<ExploreUiState> = _uiState.asStateFlow()

    val userAgent: String get() = container.networkClient.userAgent

    private var catalogJob: Job? = null
    private var globalSearchJob: Job? = null

    init {
        viewModelScope.launch {
            container.sourceRegistry.registeredSources.collectLatest { all ->
                val active = all.filter {
                    it.config.enabled && it.config.id != SourceManagerViewModel.TEMPLATE_SOURCE_ID
                }
                val requestedFromDrawer = container.selectedExploreSourceId.value
                val currentSelected = _uiState.value.selectedSourceId
                val nextSelected = active.firstOrNull { it.config.id == requestedFromDrawer }?.config?.id
                    ?: active.firstOrNull { it.config.id == currentSelected }?.config?.id
                    ?: active.firstOrNull()?.config?.id

                val sourceChanged = nextSelected != null && nextSelected != currentSelected
                val shouldAutoLoad = (sourceChanged || _uiState.value.catalogItems.isEmpty()) &&
                    !_uiState.value.isLoading &&
                    nextSelected != null

                container.setSelectedExploreSourceId(nextSelected)
                _uiState.update {
                    it.copy(
                        activeSources = active,
                        selectedSourceId = nextSelected,
                        catalogItems = if (sourceChanged) emptyList() else it.catalogItems
                    )
                }
                if (shouldAutoLoad) {
                    loadCatalog(reset = true)
                }
            }
        }
        viewModelScope.launch {
            container.exploreSourceRequests.collect { requestedSourceId ->
                selectSource(requestedSourceId, forceCatalogMode = true)
            }
        }
        viewModelScope.launch {
            var lastAllowAdult: Boolean? = null
            container.preferences.settingsFlow.collectLatest { settings ->
                val allowChanged = lastAllowAdult != null && lastAllowAdult != settings.allowAdultContent
                lastAllowAdult = settings.allowAdultContent
                _uiState.update { cur ->
                    cur.copy(
                        allowAdultContent = settings.allowAdultContent,
                        discreetAdultMode = settings.discreetAdultMode,
                        catalogItems = if (settings.allowAdultContent) cur.catalogItems else cur.catalogItems.filter { !it.isAdult },
                        globalSections = if (settings.allowAdultContent) {
                            cur.globalSections
                        } else {
                            cur.globalSections.map { sec -> sec.copy(items = sec.items.filter { !it.isAdult }) }
                        }
                    )
                }
                if (allowChanged && _uiState.value.selectedSourceId != null) {
                    loadCatalog(reset = true)
                }
            }
        }
    }

    fun setMode(mode: ExploreMode) {
        _uiState.update { it.copy(mode = mode) }
        if (mode == ExploreMode.GLOBAL_SEARCH &&
            _uiState.value.query.isNotBlank() &&
            _uiState.value.globalSections.isEmpty() &&
            !_uiState.value.isGlobalSearching
        ) {
            performGlobalSearch()
        }
    }

    fun selectSource(sourceId: String, forceCatalogMode: Boolean = false) {
        val current = _uiState.value
        val alreadyOnTarget = current.selectedSourceId == sourceId &&
            (!forceCatalogMode || current.mode == ExploreMode.CATALOG) &&
            current.catalogItems.isNotEmpty()
        if (alreadyOnTarget) return
        container.setSelectedExploreSourceId(sourceId)
        val nextFeed = if (current.query.isBlank()) CatalogFeed.POPULAR else CatalogFeed.SEARCH
        _uiState.update {
            it.copy(
                mode = if (forceCatalogMode) ExploreMode.CATALOG else it.mode,
                selectedSourceId = sourceId,
                feed = nextFeed,
                catalogItems = emptyList(),
                currentPage = 1,
                hasNextPage = false,
                errorMessage = null,
                webViewBypassUrl = null
            )
        }
        loadCatalog(reset = true)
    }

    fun selectFeed(feed: CatalogFeed) {
        _uiState.update {
            it.copy(
                feed = feed,
                catalogItems = emptyList(),
                currentPage = 1,
                hasNextPage = false,
                errorMessage = null,
                webViewBypassUrl = null
            )
        }
        loadCatalog(reset = true)
    }

    fun updateQuery(q: String) {
        _uiState.update { it.copy(query = q) }
    }

    fun updateFilters(filters: SearchFilters) {
        _uiState.update { it.copy(filters = filters) }
        if (_uiState.value.mode == ExploreMode.GLOBAL_SEARCH && _uiState.value.query.isNotBlank()) {
            performGlobalSearch()
        } else {
            _uiState.update { it.copy(feed = CatalogFeed.SEARCH) }
            loadCatalog(reset = true)
        }
    }

    fun submitSearch() {
        val state = _uiState.value
        if (state.mode == ExploreMode.GLOBAL_SEARCH) {
            performGlobalSearch()
        } else {
            _uiState.update {
                it.copy(feed = if (it.query.isBlank()) CatalogFeed.POPULAR else CatalogFeed.SEARCH)
            }
            loadCatalog(reset = true)
        }
    }

    fun loadCatalog(reset: Boolean = true) {
        val state = _uiState.value
        val sourceId = state.selectedSourceId ?: return
        val nextPage = if (reset) 1 else state.currentPage + 1
        if (reset) {
            catalogJob?.cancel()
        } else if (state.isLoading || state.isLoadingMore || !state.hasNextPage) {
            return
        }

        val feedSnapshot = state.feed
        val querySnapshot = state.query
        val filtersSnapshot = state.filters

        catalogJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = reset,
                    isLoadingMore = !reset,
                    errorMessage = null,
                    webViewBypassUrl = null
                )
            }
            try {
                val result = when (feedSnapshot) {
                    CatalogFeed.POPULAR -> container.repository.fetchPopular(sourceId, nextPage)
                    CatalogFeed.LATEST -> container.repository.fetchLatest(sourceId, nextPage)
                    CatalogFeed.SEARCH -> container.repository.searchInSource(
                        sourceId = sourceId,
                        query = querySnapshot,
                        page = nextPage,
                        filters = filtersSnapshot
                    )
                }
                _uiState.update { cur ->
                    if (cur.selectedSourceId != sourceId) return@update cur
                    val merged = if (reset) result.items else (cur.catalogItems + result.items).distinctBy { it.compositeId }
                    cur.copy(
                        catalogItems = merged,
                        currentPage = nextPage,
                        hasNextPage = result.hasNextPage,
                        isLoading = false,
                        isLoadingMore = false
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val webUrl = (e as? HttpStatusException)
                    ?.takeIf { it.requiresWebViewBypass }
                    ?.requestUrl
                    ?: container.sourceRegistry.getSourceById(sourceId)?.baseUrl
                _uiState.update { cur ->
                    if (cur.selectedSourceId != sourceId) return@update cur
                    cur.copy(
                        isLoading = false,
                        isLoadingMore = false,
                        errorMessage = e.message ?: "Erro ao consultar catálogo.",
                        webViewBypassUrl = webUrl
                    )
                }
            }
        }
    }

    fun performGlobalSearch() {
        val query = _uiState.value.query.trim()
        if (query.isBlank()) return
        globalSearchJob?.cancel()
        val filtersSnapshot = _uiState.value.filters
        globalSearchJob = viewModelScope.launch {
            _uiState.update { it.copy(isGlobalSearching = true, globalSections = emptyList()) }
            val sections = container.repository.globalSearch(query, filtersSnapshot)
            _uiState.update { it.copy(isGlobalSearching = false, globalSections = sections) }
        }
    }

    fun openManga(sourceManga: SourceManga, onReady: (String) -> Unit) {
        viewModelScope.launch {
            val saved = container.repository.ensureMangaPreviewSaved(sourceManga)
            onReady(saved.id)
        }
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    ExploreViewModel(container) as T
            }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ExploreScreen(
    viewModel: ExploreViewModel,
    onOpenManga: (String) -> Unit,
    onOpenSourceManager: () -> Unit,
    onOpenWebViewResolver: (url: String, title: String) -> Unit,
    onOpenDrawer: () -> Unit = {}
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showFilterSheet by remember { mutableStateOf(false) }
    val selectedReg = state.activeSources.firstOrNull { it.config.id == state.selectedSourceId }

    Scaffold(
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
                            text = "Explorar",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        if (selectedReg != null) {
                            Text(
                                text = "Fonte: ${selectedReg.config.name} (${selectedReg.config.language.uppercase()})",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                actions = {
                    IconButton(
                        onClick = { showFilterSheet = true },
                        modifier = Modifier.testTag("explore_filter_button")
                    ) {
                        Icon(Icons.Default.FilterList, contentDescription = "Filtros de busca")
                    }
                    IconButton(
                        onClick = onOpenSourceManager,
                        modifier = Modifier.testTag("explore_sources_button")
                    ) {
                        Icon(Icons.Default.Extension, contentDescription = "Gerenciar fontes")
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
            // Segmented Switch: Catálogo vs Busca Global
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
            ) {
                SegmentedButton(
                    selected = state.mode == ExploreMode.CATALOG,
                    onClick = { viewModel.setMode(ExploreMode.CATALOG) },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    modifier = Modifier.testTag("explore_mode_catalog")
                ) {
                    Text("Catálogo")
                }
                SegmentedButton(
                    selected = state.mode == ExploreMode.GLOBAL_SEARCH,
                    onClick = { viewModel.setMode(ExploreMode.GLOBAL_SEARCH) },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    modifier = Modifier.testTag("explore_mode_global")
                ) {
                    Text("Busca Global")
                }
            }

            // Search bar
            OutlinedTextField(
                value = state.query,
                onValueChange = viewModel::updateQuery,
                placeholder = {
                    Text(
                        if (state.mode == ExploreMode.GLOBAL_SEARCH) {
                            "Buscar em todas as fontes ativas..."
                        } else {
                            "Buscar mangás nesta fonte..."
                        }
                    )
                },
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (state.query.isNotBlank()) {
                            IconButton(onClick = {
                                viewModel.updateQuery("")
                                if (state.mode == ExploreMode.CATALOG) {
                                    viewModel.selectFeed(CatalogFeed.POPULAR)
                                }
                            }) {
                                Icon(Icons.Default.Close, contentDescription = "Limpar busca")
                            }
                        }
                        IconButton(
                            onClick = viewModel::submitSearch,
                            modifier = Modifier.testTag("explore_search_submit")
                        ) {
                            Icon(Icons.Default.TravelExplore, contentDescription = "Executar busca")
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { viewModel.submitSearch() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .testTag("explore_search_input")
            )

            if (state.activeSources.isEmpty()) {
                EmptyStateBanner(
                    title = "Nenhuma fonte ativa",
                    subtitle = "Ative uma ou mais fontes em Fontes Disponíveis para explorar catálogos.",
                    primaryActionLabel = "Abrir Fontes Disponíveis",
                    onPrimaryAction = onOpenSourceManager
                )
            } else if (state.mode == ExploreMode.CATALOG) {
                // Popular / Latest chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = state.feed == CatalogFeed.POPULAR,
                        onClick = { viewModel.selectFeed(CatalogFeed.POPULAR) },
                        label = { Text("Populares") },
                        modifier = Modifier.testTag("explore_tab_popular")
                    )
                    if (selectedReg?.source?.supportsLatest == true) {
                        FilterChip(
                            selected = state.feed == CatalogFeed.LATEST,
                            onClick = { viewModel.selectFeed(CatalogFeed.LATEST) },
                            label = { Text("Recentes") },
                            modifier = Modifier.testTag("explore_tab_latest")
                        )
                    }
                    if (state.feed == CatalogFeed.SEARCH && state.query.isNotBlank()) {
                        FilterChip(
                            selected = true,
                            onClick = {},
                            label = { Text("Busca: ${state.query}") }
                        )
                    }
                }

                when {
                    state.isLoading -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                CircularProgressIndicator(color = MaterialTheme.colorScheme.tertiary)
                                Text(
                                    text = "Carregando catálogo...",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    state.errorMessage != null -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            SourceErrorCard(
                                message = state.errorMessage!!,
                                onRetry = { viewModel.loadCatalog(reset = true) },
                                webViewUrl = state.webViewBypassUrl,
                                onOpenWebView = { url -> onOpenWebViewResolver(url, "Resolver Cloudflare") }
                            )
                        }
                    }

                    state.catalogItems.isEmpty() -> {
                        EmptyStateBanner(
                            title = "Nenhum mangá encontrado",
                            subtitle = "Tente outro termo de busca, mude os filtros ou troque a fonte ativa."
                        )
                    }

                    else -> {
                        val selectedSourceHeaders = state.activeSources
                            .firstOrNull { it.config.id == state.selectedSourceId }
                            ?.source?.headers
                            .orEmpty()
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(3),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(state.catalogItems, key = { it.compositeId }) { item ->
                                MangaGridCard(
                                    title = item.title,
                                    coverUrl = item.coverUrl,
                                    sourceLabel = item.subtitle.ifBlank {
                                        state.activeSources.firstOrNull { it.config.id == item.sourceId }?.config?.name.orEmpty()
                                    },
                                    headers = selectedSourceHeaders,
                                    isAdult = item.isAdult,
                                    discreetMode = state.discreetAdultMode,
                                    onClick = { viewModel.openManga(item, onOpenManga) },
                                    modifier = Modifier.testTag("explore_manga_card")
                                )
                            }
                            if (state.hasNextPage) {
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 12.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (state.isLoadingMore) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(28.dp),
                                                color = MaterialTheme.colorScheme.tertiary
                                            )
                                        } else {
                                            OutlinedButton(
                                                onClick = { viewModel.loadCatalog(reset = false) },
                                                modifier = Modifier.testTag("explore_load_more")
                                            ) {
                                                Text("Carregar mais")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                // Global Search Mode: Grouped horizontal carousels per source
                when {
                    state.isGlobalSearching -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                CircularProgressIndicator(color = MaterialTheme.colorScheme.tertiary)
                                Text(
                                    text = "Buscando em ${state.activeSources.size} fonte(s)...",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                    }

                    state.globalSections.isEmpty() -> {
                        EmptyStateBanner(
                            title = "Busca Global Multi-Fontes",
                            subtitle = "Digite o título de um mangá acima e toque na lupa para pesquisar simultaneamente em todas as suas fontes ativas."
                        )
                    }

                    else -> {
                        LazyColumn(
                            contentPadding = PaddingValues(vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(state.globalSections, key = { it.sourceId }) { section ->
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = section.sourceName,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onBackground,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Surface(
                                                color = MaterialTheme.colorScheme.surfaceVariant,
                                                shape = MaterialTheme.shapes.small
                                            ) {
                                                Text(
                                                    text = "${section.items.size} resultados",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                )
                                            }
                                            if (section.items.isNotEmpty()) {
                                                TextButton(
                                                    onClick = { viewModel.selectSource(section.sourceId, forceCatalogMode = true) },
                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                                ) {
                                                    Text("Ver fonte", style = MaterialTheme.typography.labelMedium)
                                                }
                                            }
                                        }
                                    }
                                    if (section.error != null) {
                                        Box(Modifier.padding(horizontal = 16.dp)) {
                                            SourceErrorCard(
                                                message = section.error,
                                                onRetry = viewModel::performGlobalSearch,
                                                webViewUrl = section.requiresWebViewUrl,
                                                onOpenWebView = { url -> onOpenWebViewResolver(url, section.sourceName) }
                                            )
                                        }
                                    } else if (section.items.isEmpty()) {
                                        Text(
                                            text = "Nenhum resultado nesta fonte.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 16.dp)
                                        )
                                    } else {
                                        LazyRow(
                                            contentPadding = PaddingValues(horizontal = 16.dp),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            items(section.items, key = { it.compositeId }) { item ->
                                                MangaGridCard(
                                                    title = item.title,
                                                    coverUrl = item.coverUrl,
                                                    sourceLabel = section.sourceName,
                                                    headers = section.sourceHeaders,
                                                    isAdult = item.isAdult,
                                                    discreetMode = state.discreetAdultMode,
                                                    onClick = { viewModel.openManga(item, onOpenManga) },
                                                    modifier = Modifier.width(126.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showFilterSheet) {
        ModalBottomSheet(
            onDismissRequest = { showFilterSheet = false },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            var tempStatus by remember { mutableStateOf(state.filters.status) }
            var tempSort by remember { mutableStateOf(state.filters.sortBy) }
            var tempLang by remember { mutableStateOf(state.filters.language) }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text("Filtros do Catálogo", style = MaterialTheme.typography.headlineSmall)

                Text("Status da Obra", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "" to "Todos",
                        "ongoing" to "Em andamento",
                        "completed" to "Concluído",
                        "hiatus" to "Em hiato"
                    ).forEach { (key, label) ->
                        FilterChip(
                            selected = tempStatus == key,
                            onClick = { tempStatus = key },
                            label = { Text(label) }
                        )
                    }
                }

                Text("Ordenar por", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("popular" to "Populares", "latest" to "Recentes", "relevance" to "Relevância").forEach { (key, label) ->
                        FilterChip(
                            selected = tempSort == key,
                            onClick = { tempSort = key },
                            label = { Text(label) }
                        )
                    }
                }

                Text("Idioma prioritário", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("pt-br" to "PT-BR", "en" to "EN", "es" to "ES", "all" to "Todos").forEach { (key, label) ->
                        FilterChip(
                            selected = tempLang == key,
                            onClick = { tempLang = key },
                            label = { Text(label) }
                        )
                    }
                }

                Button(
                    onClick = {
                        viewModel.updateFilters(
                            SearchFilters(status = tempStatus, language = tempLang, sortBy = tempSort)
                        )
                        showFilterSheet = false
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("apply_explore_filters")
                ) {
                    Text("Aplicar Filtros")
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}
