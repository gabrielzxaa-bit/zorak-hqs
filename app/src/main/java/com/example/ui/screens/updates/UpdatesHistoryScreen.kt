package com.example.ui.screens.updates

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.data.local.BookmarkEntity
import com.example.data.local.MangaUpdateGroupItem
import com.example.data.local.ReadingHistoryEntity
import com.example.ui.components.AdultContentBadge
import com.example.ui.components.EmptyStateBanner
import com.example.ui.components.MangaCoverImage
import kotlinx.coroutines.CancellationException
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

data class UpdatesHistoryUiState(
    val updates: List<MangaUpdateGroupItem> = emptyList(),
    val history: List<ReadingHistoryEntity> = emptyList(),
    val latestRead: ReadingHistoryEntity? = null,
    val bookmarks: List<BookmarkEntity> = emptyList(),
    val isCheckingUpdates: Boolean = false,
    val discreetAdultMode: Boolean = false,
    val adultMangaIds: Set<String> = emptySet()
)

class UpdatesHistoryViewModel(private val container: AppContainer) : ViewModel() {

    private val isChecking = MutableStateFlow(false)
    private val _events = MutableSharedFlow<String>()
    val events = _events.asSharedFlow()

    val uiState: StateFlow<UpdatesHistoryUiState> = combine(
        container.repository.groupedUpdatesFlow,
        container.repository.historyFlow,
        container.repository.latestReadFlow,
        container.repository.bookmarksFlow,
        combine(
            isChecking,
            container.preferences.settingsFlow,
            container.repository.adultMangaIdsFlow
        ) { checking, settings, adultIds -> Triple(checking, settings.discreetAdultMode, adultIds) }
    ) { updates, history, latest, bookmarks, (checking, discreet, adultIds) ->
        UpdatesHistoryUiState(
            updates = updates,
            history = history,
            latestRead = latest,
            bookmarks = bookmarks,
            isCheckingUpdates = checking,
            discreetAdultMode = discreet,
            adultMangaIds = adultIds
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UpdatesHistoryUiState())

    fun sourceLabel(sourceId: String): String = container.sourceRegistry.getSourceName(sourceId)

    fun sourceHeaders(sourceId: String): Map<String, String> = container.sourceRegistry.getSourceHeaders(sourceId)

    fun checkNow() {
        if (isChecking.value) return
        viewModelScope.launch {
            isChecking.value = true
            try {
                val summary = container.repository.checkAllLibraryUpdates()
                _events.emit(
                    when {
                        summary.checkedMangas == 0 -> "Nenhuma obra online na biblioteca para verificar."
                        summary.newChaptersCount > 0 -> "${summary.newChaptersCount} novo(s) capítulo(s) encontrado(s)!"
                        else -> "Tudo atualizado (${summary.checkedMangas} obras verificadas)."
                    }
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _events.emit(e.message ?: "Erro ao verificar atualizações.")
            } finally {
                isChecking.value = false
            }
        }
    }

    fun deleteBookmark(id: Long) {
        viewModelScope.launch {
            container.repository.deleteBookmark(id)
        }
    }

    fun deleteHistoryEntry(mangaId: String) {
        viewModelScope.launch {
            container.repository.deleteHistoryEntry(mangaId)
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            container.repository.clearReadingHistory()
            _events.emit("Histórico de leitura limpo.")
        }
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    UpdatesHistoryViewModel(container) as T
            }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdatesHistoryScreen(
    viewModel: UpdatesHistoryViewModel,
    onOpenReader: (mangaId: String, chapterId: String, startPage: Int) -> Unit,
    onOpenManga: (String) -> Unit,
    onOpenDrawer: () -> Unit = {}
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        viewModel.events.collect { snackbarHostState.showSnackbar(it) }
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
                    Text(
                        text = "Atualizações",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                actions = {
                    IconButton(
                        onClick = viewModel::checkNow,
                        enabled = !state.isCheckingUpdates,
                        modifier = Modifier.testTag("updates_refresh_button")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "Verificar novos capítulos")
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
            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = MaterialTheme.colorScheme.background,
                contentColor = MaterialTheme.colorScheme.tertiary
            ) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = {
                        Text(
                            if (state.updates.isNotEmpty()) {
                                "Novos Capítulos (${state.updates.size})"
                            } else {
                                "Novos Capítulos"
                            }
                        )
                    },
                    modifier = Modifier.testTag("tab_new_chapters")
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("Histórico & Marcadores") },
                    modifier = Modifier.testTag("tab_history_bookmarks")
                )
            }

            if (selectedTab == 0) {
                PullToRefreshBox(
                    isRefreshing = state.isCheckingUpdates,
                    onRefresh = viewModel::checkNow,
                    modifier = Modifier.weight(1f).fillMaxWidth()
                ) {
                    if (state.updates.isEmpty()) {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(16.dp)
                        ) {
                            item {
                                EmptyStateBanner(
                                    title = "Tudo em dia!",
                                    subtitle = "Nenhum novo capítulo não lido nas suas obras favoritadas. Puxe para baixo ou toque em atualizar para verificar.",
                                    primaryActionLabel = "Verificar Agora",
                                    onPrimaryAction = viewModel::checkNow
                                )
                            }
                        }
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(2),
                            contentPadding = PaddingValues(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("updates_grouped_grid")
                        ) {
                            items(state.updates, key = { it.mangaId }) { item ->
                                val newCountLabel = if (item.newChaptersCount == 1) {
                                    "1 novo capítulo"
                                } else {
                                    "${item.newChaptersCount} novos capítulos"
                                }
                                Card(
                                    shape = MaterialTheme.shapes.medium,
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
                                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onOpenManga(item.mangaId) }
                                        .testTag("update_manga_card_${item.mangaId}")
                                ) {
                                    Column {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .aspectRatio(0.68f)
                                                .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp))
                                        ) {
                                            MangaCoverImage(
                                                coverUrl = item.mangaCoverUrl,
                                                contentDescription = item.mangaTitle,
                                                headers = viewModel.sourceHeaders(item.sourceId),
                                                isAdult = item.isAdult,
                                                discreetMode = state.discreetAdultMode,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(48.dp)
                                                    .align(Alignment.BottomCenter)
                                                    .background(
                                                        Brush.verticalGradient(
                                                            colors = listOf(Color.Transparent, Color(0xCC16100E))
                                                        )
                                                    )
                                            )
                                            Surface(
                                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f),
                                                shape = RoundedCornerShape(6.dp),
                                                modifier = Modifier
                                                    .align(Alignment.TopStart)
                                                    .padding(6.dp)
                                            ) {
                                                Text(
                                                    text = viewModel.sourceLabel(item.sourceId),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                            Surface(
                                                color = MaterialTheme.colorScheme.tertiary,
                                                shape = RoundedCornerShape(8.dp),
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .padding(6.dp)
                                            ) {
                                                Text(
                                                    text = if (item.newChaptersCount > 99) "+99" else "+${item.newChaptersCount}",
                                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                                    color = MaterialTheme.colorScheme.onTertiary,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                            if (item.isAdult) {
                                                AdultContentBadge(
                                                    modifier = Modifier
                                                        .align(Alignment.BottomStart)
                                                        .padding(6.dp)
                                                )
                                            }
                                        }
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 10.dp, vertical = 10.dp),
                                            verticalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Text(
                                                text = item.mangaTitle,
                                                style = MaterialTheme.typography.titleSmall,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = newCountLabel,
                                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                                color = MaterialTheme.colorScheme.tertiary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            val updatedLabel = formatTimestamp(
                                                item.latestUploadedAt.takeIf { it > 0L } ?: item.latestDiscoveredAt
                                            )
                                            if (updatedLabel.isNotBlank()) {
                                                Text(
                                                    text = updatedLabel,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.secondary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    // Hero "Continuar de onde parou" card
                    val latest = state.latestRead
                    if (latest != null) {
                        item(key = "continue_hero") {
                            Card(
                                shape = MaterialTheme.shapes.large,
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.5f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(
                                            Brush.horizontalGradient(
                                                colors = listOf(
                                                    MaterialTheme.colorScheme.primaryContainer,
                                                    MaterialTheme.colorScheme.surfaceVariant
                                                )
                                            )
                                        )
                                        .padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    MangaCoverImage(
                                        coverUrl = latest.mangaCoverUrl,
                                        contentDescription = latest.mangaTitle,
                                        headers = viewModel.sourceHeaders(latest.sourceId),
                                        isAdult = latest.mangaId in state.adultMangaIds,
                                        discreetMode = state.discreetAdultMode,
                                        modifier = Modifier
                                            .width(64.dp)
                                            .height(92.dp)
                                            .clip(MaterialTheme.shapes.small)
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            text = "CONTINUAR DE ONDE PAROU",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.tertiary
                                        )
                                        Text(
                                            text = latest.mangaTitle,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${latest.chapterTitle} • Pág. ${latest.pageIndex + 1}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        Button(
                                            onClick = { onOpenReader(latest.mangaId, latest.chapterId, latest.pageIndex) },
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = MaterialTheme.colorScheme.tertiary,
                                                contentColor = MaterialTheme.colorScheme.onTertiary
                                            ),
                                            modifier = Modifier.testTag("continue_reading_button")
                                        ) {
                                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Continuar leitura")
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Bookmarks section
                    if (state.bookmarks.isNotEmpty()) {
                        item(key = "bookmarks_header") {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Bookmark,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = "Páginas Marcadas (${state.bookmarks.size})",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                        }
                        items(state.bookmarks, key = { "bm_${it.id}" }) { bm ->
                            Card(
                                shape = MaterialTheme.shapes.medium,
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onOpenReader(bm.mangaId, bm.chapterId, bm.pageIndex) }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    MangaCoverImage(
                                        coverUrl = bm.mangaCoverUrl,
                                        contentDescription = bm.mangaTitle,
                                        isAdult = bm.mangaId in state.adultMangaIds,
                                        discreetMode = state.discreetAdultMode,
                                        modifier = Modifier
                                            .width(44.dp)
                                            .height(62.dp)
                                            .clip(MaterialTheme.shapes.small)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = bm.mangaTitle,
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${bm.chapterTitle} — Página ${bm.pageIndex + 1}/${bm.totalPages.coerceAtLeast(1)}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.tertiary
                                        )
                                        if (bm.note.isNotBlank()) {
                                            Text(
                                                text = bm.note,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    IconButton(onClick = { viewModel.deleteBookmark(bm.id) }) {
                                        Icon(
                                            imageVector = Icons.Default.DeleteOutline,
                                            contentDescription = "Remover marcador"
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Continuous History Section
                    item(key = "history_header") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Histórico Contínuo",
                                style = MaterialTheme.typography.titleMedium
                            )
                            if (state.history.isNotEmpty()) {
                                TextButton(onClick = viewModel::clearHistory) {
                                    Text("Limpar")
                                }
                            }
                        }
                    }

                    if (state.history.isEmpty() && state.bookmarks.isEmpty()) {
                        item(key = "history_empty") {
                            EmptyStateBanner(
                                title = "Sem histórico ainda",
                                subtitle = "Os capítulos que você ler e as páginas marcadas aparecerão automaticamente aqui."
                            )
                        }
                    } else if (state.history.isEmpty()) {
                        item(key = "history_empty_inline") {
                            Text(
                                text = "Nenhum capítulo no histórico recente.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        items(state.history, key = { "hist_${it.mangaId}" }) { item ->
                            Card(
                                shape = MaterialTheme.shapes.medium,
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onOpenReader(item.mangaId, item.chapterId, item.pageIndex) }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    MangaCoverImage(
                                        coverUrl = item.mangaCoverUrl,
                                        contentDescription = item.mangaTitle,
                                        headers = viewModel.sourceHeaders(item.sourceId),
                                        isAdult = item.mangaId in state.adultMangaIds,
                                        discreetMode = state.discreetAdultMode,
                                        modifier = Modifier
                                            .width(46.dp)
                                            .height(66.dp)
                                            .clip(MaterialTheme.shapes.small)
                                            .clickable { onOpenManga(item.mangaId) }
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = item.mangaTitle,
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${item.chapterTitle} • Pág. ${item.pageIndex + 1}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = formatTimestamp(item.readAt),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.secondary
                                        )
                                    }
                                    IconButton(onClick = { viewModel.deleteHistoryEntry(item.mangaId) }) {
                                        Icon(
                                            imageVector = Icons.Default.DeleteOutline,
                                            contentDescription = "Remover do histórico",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Surface(
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        shape = MaterialTheme.shapes.small
                                    ) {
                                        IconButton(onClick = { onOpenReader(item.mangaId, item.chapterId, item.pageIndex) }) {
                                            Icon(
                                                imageVector = Icons.Default.PlayArrow,
                                                contentDescription = "Continuar leitura",
                                                tint = MaterialTheme.colorScheme.onPrimaryContainer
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

private fun formatTimestamp(ts: Long): String {
    if (ts <= 0L) return ""
    val fmt = SimpleDateFormat("dd/MM/yyyy • HH:mm", Locale.getDefault())
    return fmt.format(Date(ts))
}
