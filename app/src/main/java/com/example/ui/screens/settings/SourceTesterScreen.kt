package com.example.ui.screens.settings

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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.data.network.HttpStatusException
import com.example.data.sources.SearchFilters
import com.example.data.sources.SourcePage
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class DiagnosticStatus { PENDING, RUNNING, SUCCESS, WARNING, FAILED }

data class DiagnosticStepResult(
    val stepKey: String,
    val title: String,
    val status: DiagnosticStatus = DiagnosticStatus.PENDING,
    val httpStatus: Int? = null,
    val latencyMs: Long = 0L,
    val itemCount: Int? = null,
    val detailLog: String = "",
    val webViewUrl: String? = null
)

data class SourceTesterUiState(
    val sourceId: String = "",
    val sourceName: String = "",
    val sourceBaseUrl: String = "",
    val searchQuery: String = "one",
    val isRunning: Boolean = false,
    val steps: List<DiagnosticStepResult> = initialSteps()
)

private fun initialSteps(): List<DiagnosticStepResult> = listOf(
    DiagnosticStepResult("popular", "1. Catálogo Popular (getPopular)"),
    DiagnosticStepResult("latest", "2. Catálogo Recentes (getLatest)"),
    DiagnosticStepResult("search", "3. Pesquisa (search)"),
    DiagnosticStepResult("details", "4. Detalhes da Obra (getMangaDetails)"),
    DiagnosticStepResult("chapters", "5. Lista de Capítulos (getChapters)"),
    DiagnosticStepResult("pages", "6. Páginas do Capítulo (getPageUrls)"),
    DiagnosticStepResult("image", "7. Acesso HTTP à 1ª Página (Imagem)")
)

class SourceTesterViewModel(
    private val container: AppContainer,
    private val sourceId: String
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        SourceTesterUiState(
            sourceId = sourceId,
            sourceName = container.sourceRegistry.getSourceName(sourceId),
            sourceBaseUrl = container.sourceRegistry.getSourceById(sourceId)?.baseUrl.orEmpty()
        )
    )
    val uiState: StateFlow<SourceTesterUiState> = _uiState.asStateFlow()

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun runDiagnostic() {
        if (_uiState.value.isRunning) return
        val source = container.sourceRegistry.getSourceById(sourceId)
        if (source == null) {
            _uiState.update {
                it.copy(
                    steps = initialSteps().mapIndexed { idx, s ->
                        if (idx == 0) s.copy(status = DiagnosticStatus.FAILED, detailLog = "Fonte '$sourceId' não encontrada no registro.")
                        else s
                    }
                )
            }
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    sourceName = container.sourceRegistry.getSourceName(sourceId),
                    sourceBaseUrl = source.baseUrl,
                    isRunning = true,
                    steps = initialSteps()
                )
            }

            var firstMangaUrl: String? = null
            var firstChapterUrl: String? = null
            var firstPage: SourcePage? = null

            // Step 1: getPopular
            updateStep("popular") { it.copy(status = DiagnosticStatus.RUNNING) }
            val popStart = System.currentTimeMillis()
            try {
                val popular = source.getPopular(1)
                val latency = System.currentTimeMillis() - popStart
                firstMangaUrl = popular.items.firstOrNull()?.url
                updateStep("popular") {
                    it.copy(
                        status = if (popular.items.isNotEmpty()) DiagnosticStatus.SUCCESS else DiagnosticStatus.WARNING,
                        httpStatus = 200,
                        latencyMs = latency,
                        itemCount = popular.items.size,
                        detailLog = if (popular.items.isNotEmpty()) {
                            "Primeiro item: ${popular.items.first().title}\nURL: ${popular.items.first().url}\nhasNextPage=${popular.hasNextPage}"
                        } else {
                            "HTTP 200 retornado, porém 0 mangás extraídos. Verifique o seletor 'listItem'."
                        }
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                recordFailure("popular", popStart, e, source.baseUrl)
            }

            // Step 2: getLatest
            if (!source.supportsLatest) {
                updateStep("latest") {
                    it.copy(
                        status = DiagnosticStatus.WARNING,
                        latencyMs = 0L,
                        detailLog = "Fonte configurada com supportsLatest = false (rota latestPath não utilizada)."
                    )
                }
            } else {
                updateStep("latest") { it.copy(status = DiagnosticStatus.RUNNING) }
                val latestStart = System.currentTimeMillis()
                try {
                    val latest = source.getLatest(1)
                    val latency = System.currentTimeMillis() - latestStart
                    if (firstMangaUrl.isNullOrBlank()) {
                        firstMangaUrl = latest.items.firstOrNull()?.url
                    }
                    updateStep("latest") {
                        it.copy(
                            status = if (latest.items.isNotEmpty()) DiagnosticStatus.SUCCESS else DiagnosticStatus.WARNING,
                            httpStatus = 200,
                            latencyMs = latency,
                            itemCount = latest.items.size,
                            detailLog = if (latest.items.isNotEmpty()) {
                                "Primeiro recente: ${latest.items.first().title}\nURL: ${latest.items.first().url}\nhasNextPage=${latest.hasNextPage}"
                            } else {
                                "HTTP 200 retornado, porém 0 mangás extraídos em Recentes. Verifique 'latestPath'."
                            }
                        )
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    recordFailure("latest", latestStart, e, source.baseUrl)
                }
            }

            // Step 3: search
            val query = _uiState.value.searchQuery.trim().ifBlank { "a" }
            updateStep("search") { it.copy(status = DiagnosticStatus.RUNNING) }
            val searchStart = System.currentTimeMillis()
            try {
                val searchRes = source.search(query, 1, SearchFilters())
                val latency = System.currentTimeMillis() - searchStart
                if (firstMangaUrl.isNullOrBlank()) {
                    firstMangaUrl = searchRes.items.firstOrNull()?.url
                }
                updateStep("search") {
                    it.copy(
                        status = if (searchRes.items.isNotEmpty()) DiagnosticStatus.SUCCESS else DiagnosticStatus.WARNING,
                        httpStatus = 200,
                        latencyMs = latency,
                        itemCount = searchRes.items.size,
                        detailLog = if (searchRes.items.isNotEmpty()) {
                            "Busca por '$query' retornou ${searchRes.items.size} obra(s). Topo: ${searchRes.items.first().title}"
                        } else {
                            "Busca por '$query' retornou 0 resultados. Verifique 'searchPath' e seletores."
                        }
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                recordFailure("search", searchStart, e, source.baseUrl)
            }

            // Step 4: getMangaDetails
            val targetMangaUrl = firstMangaUrl
            if (targetMangaUrl.isNullOrBlank()) {
                updateStep("details") {
                    it.copy(status = DiagnosticStatus.FAILED, detailLog = "Ignorado: nenhuma URL de mangá obtida nas etapas anteriores.")
                }
            } else {
                updateStep("details") { it.copy(status = DiagnosticStatus.RUNNING) }
                val detStart = System.currentTimeMillis()
                try {
                    val details = source.getMangaDetails(targetMangaUrl)
                    val latency = System.currentTimeMillis() - detStart
                    updateStep("details") {
                        it.copy(
                            status = DiagnosticStatus.SUCCESS,
                            httpStatus = 200,
                            latencyMs = latency,
                            itemCount = details.genres.size,
                            detailLog = "Título: ${details.title}\nAutor: ${details.author.ifBlank { "—" }}\nStatus: ${details.status}\nGêneros: ${details.genres.size} • Capa: ${if (details.coverUrl.isNotBlank()) "OK" else "Ausente"}"
                        )
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    recordFailure("details", detStart, e, targetMangaUrl)
                }
            }

            // Step 5: getChapters
            if (targetMangaUrl.isNullOrBlank()) {
                updateStep("chapters") {
                    it.copy(status = DiagnosticStatus.FAILED, detailLog = "Ignorado: nenhuma URL de mangá disponível.")
                }
            } else {
                updateStep("chapters") { it.copy(status = DiagnosticStatus.RUNNING) }
                val chStart = System.currentTimeMillis()
                try {
                    val chapters = source.getChapters(targetMangaUrl)
                    val latency = System.currentTimeMillis() - chStart
                    firstChapterUrl = chapters.firstOrNull()?.url
                    updateStep("chapters") {
                        it.copy(
                            status = if (chapters.isNotEmpty()) DiagnosticStatus.SUCCESS else DiagnosticStatus.WARNING,
                            httpStatus = 200,
                            latencyMs = latency,
                            itemCount = chapters.size,
                            detailLog = if (chapters.isNotEmpty()) {
                                "Capítulos extraídos: ${chapters.size}\nMais recente: ${chapters.first().title}\nURL: ${chapters.first().url}"
                            } else {
                                "0 capítulos extraídos. Verifique o seletor 'chapterItem'."
                            }
                        )
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    recordFailure("chapters", chStart, e, targetMangaUrl)
                }
            }

            // Step 6: getPageUrls
            val targetChapterUrl = firstChapterUrl
            if (targetChapterUrl.isNullOrBlank()) {
                updateStep("pages") {
                    it.copy(status = DiagnosticStatus.FAILED, detailLog = "Ignorado: nenhum capítulo obtido na etapa 5.")
                }
            } else {
                updateStep("pages") { it.copy(status = DiagnosticStatus.RUNNING) }
                val pgStart = System.currentTimeMillis()
                try {
                    val pages = source.getPageUrls(targetChapterUrl)
                    val latency = System.currentTimeMillis() - pgStart
                    firstPage = pages.firstOrNull()
                    updateStep("pages") {
                        it.copy(
                            status = if (pages.isNotEmpty()) DiagnosticStatus.SUCCESS else DiagnosticStatus.WARNING,
                            httpStatus = 200,
                            latencyMs = latency,
                            itemCount = pages.size,
                            detailLog = if (pages.isNotEmpty()) {
                                "${pages.size} página(s) prontas para leitura!\n1ª imagem: ${pages.first().imageUrl}"
                            } else {
                                "0 imagens encontradas. Verifique 'pageImage' e 'pageImageAttr'."
                            }
                        )
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    recordFailure("pages", pgStart, e, targetChapterUrl)
                }
            }

            // Step 7: Verify 1st page image HTTP access
            val pageToProbe = firstPage
            if (pageToProbe == null) {
                updateStep("image") {
                    it.copy(status = DiagnosticStatus.FAILED, detailLog = "Ignorado: nenhuma página retornada na etapa 6.")
                }
            } else {
                updateStep("image") { it.copy(status = DiagnosticStatus.RUNNING) }
                val imgStart = System.currentTimeMillis()
                try {
                    val probe = withContext(Dispatchers.IO) {
                        container.networkClient.probeUrl(pageToProbe.imageUrl, pageToProbe.headers)
                    }
                    val latency = System.currentTimeMillis() - imgStart
                    val isImageType = probe.contentType.startsWith("image/", ignoreCase = true) ||
                        probe.contentType.contains("octet-stream", ignoreCase = true)
                    updateStep("image") {
                        it.copy(
                            status = if (isImageType) DiagnosticStatus.SUCCESS else DiagnosticStatus.WARNING,
                            httpStatus = probe.code,
                            latencyMs = latency,
                            detailLog = "URL: ${probe.finalUrl}\nContent-Type: ${probe.contentType.ifBlank { "desconhecido" }}\nTamanho: ${if (probe.contentLength >= 0) "${probe.contentLength} bytes" else "chunked/streaming"}"
                        )
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    recordFailure("image", imgStart, e, pageToProbe.imageUrl)
                }
            }

            _uiState.update { it.copy(isRunning = false) }
        }
    }

    private fun recordFailure(stepKey: String, startMs: Long, err: Exception, fallbackUrl: String) {
        val latency = System.currentTimeMillis() - startMs
        val httpEx = err as? HttpStatusException
        val code = httpEx?.code
        val webUrl = httpEx?.takeIf { it.requiresWebViewBypass }?.requestUrl
            ?: fallbackUrl.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        val logText = buildString {
            append("${err::class.simpleName}: ${err.message ?: "Erro desconhecido"}")
            if (httpEx != null) {
                append("\nURL: ${httpEx.requestUrl}")
            }
        }
        updateStep(stepKey) {
            it.copy(
                status = DiagnosticStatus.FAILED,
                httpStatus = code,
                latencyMs = latency,
                detailLog = logText,
                webViewUrl = webUrl
            )
        }
    }

    private fun updateStep(key: String, transform: (DiagnosticStepResult) -> DiagnosticStepResult) {
        _uiState.update { state ->
            state.copy(steps = state.steps.map { if (it.stepKey == key) transform(it) else it })
        }
    }

    companion object {
        fun factory(container: AppContainer, sourceId: String): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    SourceTesterViewModel(container, sourceId) as T
            }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourceTesterScreen(
    viewModel: SourceTesterViewModel,
    onBack: () -> Unit,
    onOpenWebViewResolver: (url: String, title: String) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Testar Fonte", style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = state.sourceName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("tester_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Voltar")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { innerPadding ->
        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            item(key = "controls") {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Pipeline de Diagnóstico End-to-End",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = "URL base: ${state.sourceBaseUrl.ifBlank { "—" }}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        OutlinedTextField(
                            value = state.searchQuery,
                            onValueChange = viewModel::updateSearchQuery,
                            label = { Text("Termo para etapa search()") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("tester_query_input")
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = viewModel::runDiagnostic,
                                enabled = !state.isRunning,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.tertiary,
                                    contentColor = MaterialTheme.colorScheme.onTertiary
                                ),
                                modifier = Modifier.weight(1f).testTag("tester_run_button")
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (state.isRunning) "Executando..." else "Executar Diagnóstico")
                            }
                            if (state.sourceBaseUrl.startsWith("http")) {
                                OutlinedButton(
                                    onClick = { onOpenWebViewResolver(state.sourceBaseUrl, state.sourceName) },
                                    modifier = Modifier.testTag("tester_open_webview")
                                ) {
                                    Icon(Icons.Default.Public, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("WebView")
                                }
                            }
                        }
                    }
                }
            }

            items(state.steps, key = { it.stepKey }) { step ->
                Card(
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(
                        1.dp,
                        when (step.status) {
                            DiagnosticStatus.SUCCESS -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.6f)
                            DiagnosticStatus.FAILED -> MaterialTheme.colorScheme.error.copy(alpha = 0.7f)
                            else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                        }
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            when (step.status) {
                                DiagnosticStatus.RUNNING -> CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.tertiary
                                )
                                DiagnosticStatus.SUCCESS -> Icon(
                                    Icons.Default.CheckCircle,
                                    contentDescription = "Sucesso",
                                    tint = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.size(20.dp)
                                )
                                DiagnosticStatus.WARNING -> Icon(
                                    Icons.Default.HourglassTop,
                                    contentDescription = "Aviso",
                                    tint = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.size(20.dp)
                                )
                                DiagnosticStatus.FAILED -> Icon(
                                    Icons.Default.Error,
                                    contentDescription = "Falha",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(20.dp)
                                )
                                DiagnosticStatus.PENDING -> Icon(
                                    Icons.Default.RadioButtonUnchecked,
                                    contentDescription = "Pendente",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Text(
                                text = step.title,
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        if (step.status != DiagnosticStatus.PENDING && step.status != DiagnosticStatus.RUNNING) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                step.httpStatus?.let { code ->
                                    MetricChip("HTTP $code")
                                }
                                MetricChip("${step.latencyMs} ms")
                                step.itemCount?.let { count ->
                                    MetricChip("$count itens")
                                }
                            }
                        }

                        if (step.detailLog.isNotBlank()) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = step.detailLog,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }

                        if (step.status == DiagnosticStatus.FAILED && !step.webViewUrl.isNullOrBlank()) {
                            OutlinedButton(
                                onClick = { onOpenWebViewResolver(step.webViewUrl, state.sourceName) }
                            ) {
                                Icon(Icons.Default.Public, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Abrir no WebView (Cloudflare)")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricChip(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = MaterialTheme.shapes.extraSmall
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}
