package com.example.ui.screens.history

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.data.local.ReadingHistoryEntity
import com.example.ui.components.EmptyStateBanner
import com.example.ui.components.MangaCoverImage
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class HistoryDateGroup(
    val label: String,
    val entries: List<ReadingHistoryEntity>
)

data class HistoryUiState(
    val groups: List<HistoryDateGroup> = emptyList(),
    val totalHistoryCount: Int = 0,
    val searchQuery: String = "",
    val discreetAdultMode: Boolean = false,
    val adultMangaIds: Set<String> = emptySet()
)

fun groupHistoryByDate(
    entries: List<ReadingHistoryEntity>,
    nowMillis: Long = System.currentTimeMillis(),
    timeZone: TimeZone = TimeZone.getDefault()
): List<HistoryDateGroup> {
    if (entries.isEmpty()) return emptyList()
    val todayCal = Calendar.getInstance(timeZone).apply {
        timeInMillis = nowMillis
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    val todayStart = todayCal.timeInMillis
    val yesterdayCal = (todayCal.clone() as Calendar).apply {
        add(Calendar.DAY_OF_YEAR, -1)
    }
    val yesterdayStart = yesterdayCal.timeInMillis

    val dateFormatter = SimpleDateFormat("dd/MM/yyyy", Locale.forLanguageTag("pt-BR")).apply {
        this.timeZone = timeZone
    }

    val grouped = LinkedHashMap<String, MutableList<ReadingHistoryEntity>>()
    entries.sortedByDescending { it.lastReadAt }.forEach { entry ->
        val label = when {
            entry.lastReadAt >= todayStart -> "Hoje"
            entry.lastReadAt >= yesterdayStart -> "Ontem"
            entry.lastReadAt > 0L -> dateFormatter.format(Date(entry.lastReadAt))
            else -> "Anterior"
        }
        grouped.getOrPut(label) { mutableListOf() }.add(entry)
    }
    return grouped.map { (label, items) -> HistoryDateGroup(label = label, entries = items) }
}

fun formatHistoryProgressSubtitle(
    entry: ReadingHistoryEntity,
    timeZone: TimeZone = TimeZone.getDefault()
): String {
    val chapterLabel = when {
        entry.chapterTitle.isNotBlank() -> entry.chapterTitle.trim()
        entry.chapterNumber >= 0f -> {
            val formatted = if (entry.chapterNumber % 1f == 0f) {
                entry.chapterNumber.toInt().toString()
            } else {
                entry.chapterNumber.toString()
            }
            "Cap. $formatted"
        }
        else -> "Capítulo"
    }
    val currentPage = (entry.lastPageIndex + 1).coerceAtLeast(1)
    val pageLabel = if (entry.totalPages > 0) {
        "Pág. ${currentPage.coerceAtMost(entry.totalPages)}/${entry.totalPages}"
    } else {
        "Pág. $currentPage"
    }
    val timeLabel = if (entry.lastReadAt > 0L) {
        SimpleDateFormat("HH:mm", Locale.forLanguageTag("pt-BR")).apply {
            this.timeZone = timeZone
        }.format(Date(entry.lastReadAt))
    } else {
        ""
    }
    return listOf(chapterLabel, pageLabel, timeLabel)
        .filter { it.isNotBlank() }
        .joinToString(" · ")
}

class HistoryViewModel(private val container: AppContainer) : ViewModel() {

    private val searchQuery = MutableStateFlow("")
    private val _events = MutableSharedFlow<String>()
    val events = _events.asSharedFlow()

    val uiState: StateFlow<HistoryUiState> = combine(
        container.repository.historyFlow,
        searchQuery,
        container.preferences.settingsFlow,
        container.repository.adultMangaIdsFlow
    ) { entries, query, settings, adultIds ->
        val trimmed = query.trim()
        val filtered = if (trimmed.isBlank()) {
            entries
        } else {
            entries.filter { it.mangaTitle.contains(trimmed, ignoreCase = true) }
        }
        HistoryUiState(
            groups = groupHistoryByDate(filtered),
            totalHistoryCount = entries.size,
            searchQuery = query,
            discreetAdultMode = settings.discreetAdultMode,
            adultMangaIds = adultIds
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), HistoryUiState())

    fun sourceHeaders(sourceId: String): Map<String, String> =
        container.sourceRegistry.getSourceHeaders(sourceId)

    fun setSearchQuery(query: String) {
        searchQuery.value = query
    }

    fun removeEntry(mangaId: String) {
        viewModelScope.launch {
            container.repository.deleteHistoryEntry(mangaId)
        }
    }

    fun clearAll() {
        viewModelScope.launch {
            container.repository.clearReadingHistory()
            searchQuery.value = ""
            _events.emit("Histórico de leitura limpo.")
        }
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    HistoryViewModel(container) as T
            }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(
    viewModel: HistoryViewModel,
    onOpenReader: (mangaId: String, chapterId: String, startPage: Int) -> Unit,
    onOpenManga: (String) -> Unit,
    onOpenDrawer: () -> Unit = {}
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showClearDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.events.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("Limpar histórico") },
            text = {
                Text(
                    "Deseja apagar todas as leituras do histórico? Suas obras na biblioteca e o progresso dos capítulos não serão removidos."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearDialog = false
                        viewModel.clearAll()
                    },
                    modifier = Modifier.testTag("history_clear_confirm_button")
                ) {
                    Text(
                        text = "Limpar",
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showClearDialog = false },
                    modifier = Modifier.testTag("history_clear_cancel_button")
                ) {
                    Text("Cancelar")
                }
            }
        )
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
                            text = "Histórico",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        if (state.totalHistoryCount > 0) {
                            Text(
                                text = "${state.totalHistoryCount} obra(s) lida(s) recentemente",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                actions = {
                    if (state.totalHistoryCount > 0) {
                        TextButton(
                            onClick = { showClearDialog = true },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.testTag("history_clear_all_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteSweep,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "Limpar histórico",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.tertiary,
                                maxLines = 1,
                                softWrap = false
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
            if (state.totalHistoryCount > 0 || state.searchQuery.isNotEmpty()) {
                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = viewModel::setSearchQuery,
                    placeholder = {
                        Text(
                            text = "Buscar título no histórico...",
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    trailingIcon = if (state.searchQuery.isNotEmpty()) {
                        {
                            IconButton(
                                onClick = { viewModel.setSearchQuery("") },
                                modifier = Modifier.testTag("history_search_clear")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Limpar busca",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    } else null,
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    textStyle = MaterialTheme.typography.bodyMedium,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.tertiary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .testTag("history_search_input")
                )
            }

            if (state.totalHistoryCount == 0) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    EmptyStateBanner(
                        title = "Nenhuma leitura registrada",
                        subtitle = "Os mangás e HQs que você abrir no leitor aparecerão aqui automaticamente, tanto da Biblioteca quanto do Explorar."
                    )
                }
            } else if (state.groups.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    EmptyStateBanner(
                        title = "Nenhum resultado no histórico",
                        subtitle = "Nenhuma obra corresponde a \"${state.searchQuery.trim()}\".",
                        primaryActionLabel = "Limpar busca",
                        onPrimaryAction = { viewModel.setSearchQuery("") }
                    )
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("history_list")
                ) {
                    state.groups.forEach { group ->
                        item(key = "header_${group.label}") {
                            Text(
                                text = group.label,
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier
                                    .padding(top = 8.dp, bottom = 2.dp)
                                    .testTag("history_group_${group.label}")
                            )
                        }
                        items(
                            items = group.entries,
                            key = { "history_${it.mangaId}" }
                        ) { entry ->
                            HistoryItemCard(
                                entry = entry,
                                headers = viewModel.sourceHeaders(entry.sourceId),
                                isAdult = entry.mangaId in state.adultMangaIds,
                                discreetMode = state.discreetAdultMode,
                                onOpenManga = { onOpenManga(entry.mangaId) },
                                onContinue = {
                                    onOpenReader(entry.mangaId, entry.chapterId, entry.lastPageIndex)
                                },
                                onRemove = { viewModel.removeEntry(entry.mangaId) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryItemCard(
    entry: ReadingHistoryEntity,
    headers: Map<String, String>,
    isAdult: Boolean,
    discreetMode: Boolean,
    onOpenManga: () -> Unit,
    onContinue: () -> Unit,
    onRemove: () -> Unit
) {
    val subtitle = remember(entry.chapterTitle, entry.chapterNumber, entry.lastPageIndex, entry.totalPages, entry.lastReadAt) {
        formatHistoryProgressSubtitle(entry)
    }

    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenManga)
            .testTag("history_item_${entry.mangaId}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            MangaCoverImage(
                coverUrl = entry.mangaCoverUrl,
                contentDescription = entry.mangaTitle,
                headers = headers,
                isAdult = isAdult,
                discreetMode = discreetMode,
                modifier = Modifier
                    .width(48.dp)
                    .height(68.dp)
                    .clip(MaterialTheme.shapes.small)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = entry.mangaTitle,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = onRemove,
                        modifier = Modifier
                            .size(28.dp)
                            .testTag("history_remove_${entry.mangaId}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteOutline,
                            contentDescription = "Remover do histórico",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    FilledTonalButton(
                        onClick = onContinue,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        modifier = Modifier
                            .height(32.dp)
                            .testTag("history_continue_${entry.mangaId}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Continuar",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}
