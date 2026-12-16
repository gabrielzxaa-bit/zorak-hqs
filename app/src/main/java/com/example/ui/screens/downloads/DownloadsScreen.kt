package com.example.ui.screens.downloads

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.data.local.DownloadStatus
import com.example.data.local.DownloadTaskEntity
import com.example.ui.components.EmptyStateBanner
import com.example.ui.components.MangaCoverImage
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class DownloadsUiState(
    val tasks: List<DownloadTaskEntity> = emptyList(),
    val maxConcurrent: Int = 2,
    val wifiOnly: Boolean = true
)

class DownloadsViewModel(private val container: AppContainer) : ViewModel() {

    private val _events = MutableSharedFlow<String>()
    val events = _events.asSharedFlow()

    val uiState: StateFlow<DownloadsUiState> = combine(
        container.repository.downloadsFlow,
        container.preferences.settingsFlow
    ) { tasks, settings ->
        DownloadsUiState(
            tasks = tasks,
            maxConcurrent = settings.maxConcurrentDownloads,
            wifiOnly = settings.downloadWifiOnly
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DownloadsUiState())

    fun sourceHeaders(sourceId: String): Map<String, String> =
        container.sourceRegistry.getSourceHeaders(sourceId)

    fun prioritize(chapterId: String) = viewModelScope.launch {
        container.repository.prioritizeDownload(chapterId)
        _events.emit("Capítulo movido para o topo da fila.")
    }

    fun pause(chapterId: String) = viewModelScope.launch {
        container.repository.pauseDownload(chapterId)
    }

    fun resume(chapterId: String) = viewModelScope.launch {
        container.repository.resumeDownload(chapterId)
    }

    fun remove(chapterId: String, deleteFiles: Boolean = false) = viewModelScope.launch {
        container.repository.removeDownloadTask(chapterId, deleteFiles = deleteFiles)
        _events.emit(
            if (deleteFiles) "Download e arquivos offline removidos."
            else "Removido da fila de downloads."
        )
    }

    fun pauseAll() = viewModelScope.launch {
        container.repository.pauseAllDownloads()
        _events.emit("Todos os downloads ativos foram pausados.")
    }

    fun resumeAll() = viewModelScope.launch {
        container.repository.resumeAllDownloads()
        _events.emit("Fila de downloads retomada.")
    }

    fun clearCompleted() = viewModelScope.launch {
        container.repository.clearCompletedDownloads()
        _events.emit("Downloads concluídos removidos da lista (arquivos offline mantidos).")
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    DownloadsViewModel(container) as T
            }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(
    viewModel: DownloadsViewModel,
    onOpenReader: (mangaId: String, chapterId: String, startPage: Int) -> Unit,
    onBack: (() -> Unit)? = null
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var completedTaskToRemove by remember { mutableStateOf<DownloadTaskEntity?>(null) }

    LaunchedEffect(Unit) {
        viewModel.events.collect { snackbarHostState.showSnackbar(it) }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.testTag("downloads_back_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Voltar")
                        }
                    }
                },
                title = {
                    Column {
                        Text(
                            text = "Downloads",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "Até ${state.maxConcurrent} simultâneos • ${if (state.wifiOnly) "Apenas Wi-Fi" else "Qualquer rede"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                actions = {
                    if (state.tasks.any { it.status == DownloadStatus.COMPLETED.name }) {
                        IconButton(
                            onClick = viewModel::clearCompleted,
                            modifier = Modifier.testTag("downloads_clear_completed")
                        ) {
                            Icon(Icons.Default.CleaningServices, contentDescription = "Limpar concluídos")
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
            if (state.tasks.isNotEmpty()) {
                // Global controls bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FilledTonalButton(
                        onClick = viewModel::resumeAll,
                        modifier = Modifier.weight(1f).testTag("downloads_resume_all")
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Retomar tudo")
                    }
                    OutlinedButton(
                        onClick = viewModel::pauseAll,
                        modifier = Modifier.weight(1f).testTag("downloads_pause_all")
                    ) {
                        Icon(Icons.Default.Pause, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Pausar tudo")
                    }
                }

                LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(state.tasks, key = { it.chapterId }) { task ->
                        DownloadTaskCard(
                            task = task,
                            headers = viewModel.sourceHeaders(task.sourceId),
                            onPrioritize = { viewModel.prioritize(task.chapterId) },
                            onPause = { viewModel.pause(task.chapterId) },
                            onResume = { viewModel.resume(task.chapterId) },
                            onRemove = {
                                if (task.status == DownloadStatus.COMPLETED.name) {
                                    completedTaskToRemove = task
                                } else {
                                    viewModel.remove(task.chapterId, deleteFiles = false)
                                }
                            },
                            onReadOffline = { onOpenReader(task.mangaId, task.chapterId, 0) }
                        )
                    }
                }
            } else {
                EmptyStateBanner(
                    title = "Fila de downloads vazia",
                    subtitle = "Baixe capítulos na tela de detalhes de qualquer mangá para ler 100% offline com prioridade e controle de fila."
                )
            }
        }
    }

    completedTaskToRemove?.let { task ->
        AlertDialog(
            onDismissRequest = { completedTaskToRemove = null },
            title = { Text("Remover download concluído") },
            text = {
                Text(
                    "Deseja apenas remover \"${task.chapterTitle}\" desta lista ou também excluir os arquivos offline do aparelho?",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                FilledTonalButton(
                    onClick = {
                        viewModel.remove(task.chapterId, deleteFiles = true)
                        completedTaskToRemove = null
                    }
                ) {
                    Text("Excluir arquivos")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = { completedTaskToRemove = null }) {
                        Text("Cancelar")
                    }
                    TextButton(
                        onClick = {
                            viewModel.remove(task.chapterId, deleteFiles = false)
                            completedTaskToRemove = null
                        }
                    ) {
                        Text("Só da lista")
                    }
                }
            }
        )
    }
}

@Composable
private fun DownloadTaskCard(
    task: DownloadTaskEntity,
    headers: Map<String, String>,
    onPrioritize: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRemove: () -> Unit,
    onReadOffline: () -> Unit
) {
    val status = runCatching { DownloadStatus.valueOf(task.status) }.getOrDefault(DownloadStatus.QUEUED)
    val fraction = if (task.totalPages > 0) {
        (task.progress.toFloat() / task.totalPages.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                MangaCoverImage(
                    coverUrl = task.mangaCoverUrl,
                    contentDescription = task.mangaTitle,
                    headers = headers,
                    modifier = Modifier
                        .width(46.dp)
                        .height(64.dp)
                        .clip(MaterialTheme.shapes.small)
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = task.mangaTitle,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = task.chapterTitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            color = when (status) {
                                DownloadStatus.DOWNLOADING -> MaterialTheme.colorScheme.tertiaryContainer
                                DownloadStatus.COMPLETED -> MaterialTheme.colorScheme.primaryContainer
                                DownloadStatus.FAILED -> MaterialTheme.colorScheme.errorContainer
                                else -> MaterialTheme.colorScheme.surfaceVariant
                            },
                            shape = MaterialTheme.shapes.extraSmall
                        ) {
                            Text(
                                text = when (status) {
                                    DownloadStatus.QUEUED -> "Na fila"
                                    DownloadStatus.DOWNLOADING -> "Baixando..."
                                    DownloadStatus.PAUSED -> "Pausado"
                                    DownloadStatus.COMPLETED -> "Offline pronto"
                                    DownloadStatus.FAILED -> "Erro"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = when (status) {
                                    DownloadStatus.DOWNLOADING -> MaterialTheme.colorScheme.onTertiaryContainer
                                    DownloadStatus.COMPLETED -> MaterialTheme.colorScheme.onPrimaryContainer
                                    DownloadStatus.FAILED -> MaterialTheme.colorScheme.onErrorContainer
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        if (task.totalPages > 0) {
                            Text(
                                text = "${task.progress}/${task.totalPages} págs",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                    }
                    if (!task.errorMessage.isNullOrBlank()) {
                        Text(
                            text = task.errorMessage,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (status == DownloadStatus.DOWNLOADING || status == DownloadStatus.QUEUED || status == DownloadStatus.PAUSED) {
                if (task.totalPages > 0) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        color = MaterialTheme.colorScheme.tertiary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(MaterialTheme.shapes.extraSmall)
                    )
                } else if (status == DownloadStatus.DOWNLOADING) {
                    LinearProgressIndicator(
                        color = MaterialTheme.colorScheme.tertiary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(MaterialTheme.shapes.extraSmall)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (status == DownloadStatus.QUEUED || status == DownloadStatus.PAUSED) {
                    IconButton(
                        onClick = onPrioritize,
                        modifier = Modifier.testTag("download_prioritize_${task.chapterId}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.VerticalAlignTop,
                            contentDescription = "Priorizar (mover para o topo)",
                            tint = MaterialTheme.colorScheme.tertiary
                        )
                    }
                }
                if (status == DownloadStatus.DOWNLOADING || status == DownloadStatus.QUEUED) {
                    IconButton(
                        onClick = onPause,
                        modifier = Modifier.testTag("download_pause_${task.chapterId}")
                    ) {
                        Icon(Icons.Default.Pause, contentDescription = "Pausar download")
                    }
                }
                if (status == DownloadStatus.PAUSED || status == DownloadStatus.FAILED) {
                    IconButton(
                        onClick = onResume,
                        modifier = Modifier.testTag("download_resume_${task.chapterId}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Retomar download",
                            tint = MaterialTheme.colorScheme.tertiary
                        )
                    }
                }
                if (status == DownloadStatus.COMPLETED) {
                    FilledTonalButton(
                        onClick = onReadOffline,
                        modifier = Modifier.testTag("download_read_offline")
                    ) {
                        Text("Ler offline")
                    }
                    Spacer(Modifier.width(4.dp))
                }
                IconButton(
                    onClick = onRemove,
                    modifier = Modifier.testTag("download_remove_${task.chapterId}")
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Remover da fila",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}
