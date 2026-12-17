package com.example.ui.screens.settings

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ChromeReaderMode
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cookie
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.Leaderboard
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.BuildConfig
import com.example.data.local.OrientationLock
import com.example.data.local.ReaderColorFilter
import com.example.data.local.ReaderMode
import com.example.data.local.ReadingDirection
import com.example.data.local.UserSettings
import com.example.data.network.AdBlockEngine
import com.example.data.network.AdBlockRuleStats
import com.example.data.network.DnsProvider
import com.example.data.network.DnsProviderFactory
import com.example.data.repository.BackupImportSummary
import com.example.data.repository.StorageManager
import com.example.data.repository.StorageStats
import com.example.ui.screens.legal.DonationCard
import com.example.ui.theme.AppThemeMode
import com.example.util.AppConstants
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

data class SettingsUiState(
    val settings: UserSettings = UserSettings(),
    val storageStats: StorageStats = StorageStats(0L, 0L),
    val activeSourceCount: Int = 0,
    val totalSourceCount: Int = 0,
    val isBackupBusy: Boolean = false,
    val lastImportSummary: BackupImportSummary? = null,
    val adBlockBlockedCount: Long = 0L,
    val adBlockRuleStats: AdBlockRuleStats = AdBlockRuleStats(),
    val isCheckingAppUpdates: Boolean = false
)

class SettingsViewModel(private val container: AppContainer) : ViewModel() {

    private val storageStats = MutableStateFlow(StorageStats(0L, 0L))
    private val isBackupBusy = MutableStateFlow(false)
    private val lastImportSummary = MutableStateFlow<BackupImportSummary?>(null)
    private val _events = MutableSharedFlow<String>()
    val events = _events.asSharedFlow()

    val uiState: StateFlow<SettingsUiState> = combine(
        container.preferences.settingsFlow,
        storageStats,
        container.sourceRegistry.sourceConfigsFlow
    ) { settings, stats, sources ->
        val visibleSources = sources.filterNot { it.id == SourceManagerViewModel.TEMPLATE_SOURCE_ID }
        SettingsUiState(
            settings = settings,
            storageStats = stats,
            activeSourceCount = visibleSources.count { it.enabled },
            totalSourceCount = visibleSources.size
        )
    }.combine(combine(isBackupBusy, lastImportSummary) { b, s -> b to s }) { state, (busy, summary) ->
        state.copy(isBackupBusy = busy, lastImportSummary = summary)
    }.combine(
        combine(
            container.adBlockEngine.blockedCount,
            container.adBlockEngine.ruleStats,
            container.appUpdateManager.isChecking
        ) { blocked, ruleStats, checkingUpdates -> Triple(blocked, ruleStats, checkingUpdates) }
    ) { state, (blocked, ruleStats, checkingUpdates) ->
        state.copy(
            adBlockBlockedCount = blocked,
            adBlockRuleStats = ruleStats,
            isCheckingAppUpdates = checkingUpdates
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SettingsUiState())

    init {
        refreshStorageStats()
    }

    fun refreshStorageStats() {
        viewModelScope.launch {
            storageStats.value = container.repository.calculateDetailedStorageStats()
        }
    }

    fun setThemeMode(mode: AppThemeMode) = viewModelScope.launch { container.preferences.setThemeMode(mode) }
    fun setLibraryColumns(cols: Int) = viewModelScope.launch { container.preferences.setLibraryColumns(cols) }
    fun setPreferredLanguage(lang: String) = viewModelScope.launch { container.preferences.setPreferredLanguage(lang) }
    fun setUpdateInterval(hours: Int) = viewModelScope.launch { container.preferences.setUpdateIntervalHours(hours) }
    fun setUpdateWifiOnly(enabled: Boolean) = viewModelScope.launch { container.preferences.setUpdateWifiOnly(enabled) }
    fun setNotificationsEnabled(enabled: Boolean) = viewModelScope.launch { container.preferences.setNotificationsEnabled(enabled) }
    fun setMaxConcurrentDownloads(count: Int) = viewModelScope.launch { container.preferences.setMaxConcurrentDownloads(count) }
    fun setDownloadWifiOnly(enabled: Boolean) = viewModelScope.launch { container.preferences.setDownloadWifiOnly(enabled) }
    fun setPreloadPageCount(count: Int) = viewModelScope.launch { container.preferences.setPreloadPageCount(count) }
    fun setReaderMode(mode: ReaderMode) = viewModelScope.launch { container.preferences.setReaderMode(mode) }
    fun setReadingDirection(dir: ReadingDirection) = viewModelScope.launch { container.preferences.setReadingDirection(dir) }
    fun setAutoSplit(enabled: Boolean) = viewModelScope.launch { container.preferences.setAutoSplitDoublePages(enabled) }
    fun setAutoCrop(enabled: Boolean) = viewModelScope.launch { container.preferences.setAutoCropBorders(enabled) }
    fun setColorFilter(filter: ReaderColorFilter) = viewModelScope.launch { container.preferences.setReaderColorFilter(filter) }
    fun setOrientationLock(lock: OrientationLock) = viewModelScope.launch { container.preferences.setOrientationLock(lock) }
    fun setKeepScreenOn(enabled: Boolean) = viewModelScope.launch { container.preferences.setKeepScreenOn(enabled) }
    fun setVolumeKeys(enabled: Boolean) = viewModelScope.launch { container.preferences.setVolumeKeysNavigate(enabled) }
    fun setTapZonesEnabled(enabled: Boolean) = viewModelScope.launch { container.preferences.setTapZonesEnabled(enabled) }
    fun setAutoCheckUpdatesOnStart(enabled: Boolean) = viewModelScope.launch {
        container.preferences.setAutoCheckUpdatesOnStart(enabled)
    }

    fun setAllowAdultContent(enabled: Boolean) = viewModelScope.launch {
        container.preferences.setAllowAdultContent(enabled)
    }

    fun setDiscreetAdultMode(enabled: Boolean) = viewModelScope.launch {
        container.preferences.setDiscreetAdultMode(enabled)
    }

    fun setRankingEnabled(enabled: Boolean) = viewModelScope.launch {
        container.preferences.setRankingEnabled(enabled)
        _events.emit(
            if (enabled) "Participação no Ranking de Leitores ativada."
            else "Participação no Ranking de Leitores desativada."
        )
    }

    fun clearIgnoredAppVersion() = viewModelScope.launch {
        container.preferences.setIgnoredAppVersionCode(0)
        _events.emit("Versão ignorada limpa.")
    }

    fun checkAppUpdatesNow() = viewModelScope.launch {
        val result = container.appUpdateManager.checkForUpdates(manual = true)
        result.onSuccess { availability ->
            if (!availability.hasAnyUpdate) {
                _events.emit(
                    "O ${AppConstants.APP_NAME} já está atualizado! (v${BuildConfig.VERSION_NAME})"
                )
            }
        }.onFailure { err ->
            _events.emit(err.message ?: "Não foi possível verificar atualizações agora.")
        }
    }

    fun setAdBlockEnabled(enabled: Boolean) = viewModelScope.launch {
        container.adBlockEngine.isEnabled = enabled
        container.preferences.setAdBlockEnabled(enabled)
    }

    fun setWebViewBlockPopups(enabled: Boolean) = viewModelScope.launch {
        container.preferences.setWebViewBlockPopups(enabled)
    }

    fun setDnsProvider(provider: DnsProvider) = viewModelScope.launch {
        container.preferences.setDnsProvider(provider)
        val currentCustomUrl = uiState.value.settings.customDohUrl
        container.networkClient.configureDns(provider, currentCustomUrl)
        _events.emit("DNS atualizado para ${provider.label}.")
    }

    fun saveCustomDohUrl(rawUrl: String) = viewModelScope.launch {
        val trimmed = rawUrl.trim()
        if (!DnsProviderFactory.isValidDohUrl(trimmed)) {
            _events.emit("URL DoH inválida. Informe um endereço https:// válido.")
            return@launch
        }
        container.preferences.setCustomDohUrl(trimmed)
        container.preferences.setDnsProvider(DnsProvider.CUSTOM_DOH)
        container.networkClient.configureDns(DnsProvider.CUSTOM_DOH, trimmed)
        _events.emit("DNS-over-HTTPS customizado aplicado.")
    }

    fun resetAdBlockCounter() = viewModelScope.launch {
        container.adBlockEngine.resetBlockedCount()
        container.preferences.setAdBlockBlockedCount(0L)
        _events.emit("Contador de bloqueios zerado.")
    }

    fun addWhitelistDomain(rawDomain: String) = viewModelScope.launch {
        val normalized = AdBlockEngine.normalizeDomain(rawDomain)
        if (normalized == null) {
            _events.emit("Domínio inválido. Ex: exemplo.com")
            return@launch
        }
        container.preferences.addAdBlockWhitelistDomain(normalized)
        _events.emit("$normalized adicionado à whitelist (liberado).")
    }

    fun removeWhitelistDomain(domain: String) = viewModelScope.launch {
        container.preferences.removeAdBlockWhitelistDomain(domain)
    }

    fun addBlacklistDomain(rawDomain: String) = viewModelScope.launch {
        val normalized = AdBlockEngine.normalizeDomain(rawDomain)
        if (normalized == null) {
            _events.emit("Domínio inválido. Ex: ads.exemplo.com")
            return@launch
        }
        container.preferences.addAdBlockBlacklistDomain(normalized)
        _events.emit("$normalized adicionado à blacklist (bloqueado).")
    }

    fun removeBlacklistDomain(domain: String) = viewModelScope.launch {
        container.preferences.removeAdBlockBlacklistDomain(domain)
    }

    fun exportBackup(uri: Uri) = viewModelScope.launch {
        isBackupBusy.value = true
        val res = container.backupManager.exportBackupToUri(uri)
        isBackupBusy.value = false
        res.onSuccess { summary ->
            _events.emit(
                "Backup salvo! ${summary.mangasCount} obras, ${summary.chaptersCount} capítulos, ${summary.bookmarksCount} marcadores."
            )
        }.onFailure { err ->
            _events.emit(err.message ?: "Erro ao exportar backup.")
        }
    }

    fun importBackup(uri: Uri) = viewModelScope.launch {
        isBackupBusy.value = true
        val res = container.backupManager.importBackupFromUri(uri)
        isBackupBusy.value = false
        res.onSuccess { summary ->
            lastImportSummary.value = summary
        }.onFailure { err ->
            _events.emit(err.message ?: "Arquivo de backup inválido.")
        }
    }

    fun dismissImportSummary() {
        lastImportSummary.value = null
    }

    fun saveUserAgent(ua: String) = viewModelScope.launch {
        container.preferences.setGlobalUserAgent(ua)
        _events.emit("User-Agent global atualizado.")
    }

    fun resetUserAgent() = viewModelScope.launch {
        container.preferences.setGlobalUserAgent(UserSettings.DEFAULT_USER_AGENT)
        _events.emit("User-Agent restaurado para o padrão.")
    }

    fun clearCookies() = viewModelScope.launch {
        container.networkClient.clearCookies()
        _events.emit("Cookies do WebView e OkHttp limpos.")
    }

    fun oneKeyCleanAll() = viewModelScope.launch {
        val cacheFreed = container.storageManager.clearAppCache()
        val readClean = container.repository.cleanUpReadDownloadedChaptersDetailed()
        val totalFreed = cacheFreed + readClean.bytesFreed
        refreshStorageStats()
        _events.emit(
            if (readClean.chaptersRemoved > 0) {
                "Limpeza concluída: ${StorageManager.formatBytes(totalFreed)} liberados (${readClean.chaptersRemoved} cap. lido(s) + cache)."
            } else {
                "Cache limpo (${StorageManager.formatBytes(cacheFreed)} liberados). Nenhum capítulo baixado já lido."
            }
        )
    }

    fun oneKeyCleanCache() = viewModelScope.launch {
        val freed = container.storageManager.clearAppCache()
        refreshStorageStats()
        _events.emit("Cache limpo (${StorageManager.formatBytes(freed)} liberados).")
    }

    fun oneKeyCleanReadChapters() = viewModelScope.launch {
        val res = container.repository.cleanUpReadDownloadedChaptersDetailed()
        refreshStorageStats()
        _events.emit(
            if (res.chaptersRemoved > 0) {
                "${res.chaptersRemoved} capítulo(s) já lido(s) removidos (${StorageManager.formatBytes(res.bytesFreed)} liberados)."
            } else {
                "Nenhum capítulo baixado e já lido para limpar."
            }
        )
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    SettingsViewModel(container) as T
            }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onOpenSourceManager: () -> Unit,
    onOpenLegal: (initialTab: Int) -> Unit,
    onOpenSupport: () -> Unit,
    onBack: (() -> Unit)? = null
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val settings = state.settings
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var userAgentDraft by remember(settings.globalUserAgent) { mutableStateOf(settings.globalUserAgent) }
    var customDohDraft by remember(settings.customDohUrl) { mutableStateOf(settings.customDohUrl) }
    var customRuleDomainDraft by remember { mutableStateOf("") }
    var showAgeGateDialog by remember { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.setNotificationsEnabled(granted)
        if (!granted) {
            scope.launch {
                snackbarHostState.showSnackbar("Permissão de notificações negada no Android.")
            }
        }
    }

    val backupExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) viewModel.exportBackup(uri)
    }

    val backupImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importBackup(uri)
    }

    LaunchedEffect(Unit) {
        viewModel.refreshStorageStats()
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
                            modifier = Modifier.testTag("settings_back_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Voltar")
                        }
                    }
                },
                title = {
                    Column {
                        Text(
                            text = "Configurações",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "${AppConstants.APP_NAME} • Zero Coleta de Dados",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { innerPadding ->
        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // 1. Aparência e Geral
            item(key = "appearance") {
                SettingsSectionCard(title = "Aparência e Geral", icon = Icons.Default.Palette) {
                    Text("Tema Marrom Material 3", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            AppThemeMode.DARK_ESPRESSO to "Escuro Espresso",
                            AppThemeMode.LIGHT_PARCHMENT to "Claro Pergaminho",
                            AppThemeMode.SYSTEM to "Sistema"
                        ).forEach { (mode, label) ->
                            FilterChip(
                                selected = settings.themeMode == mode,
                                onClick = { viewModel.setThemeMode(mode) },
                                label = { Text(label) },
                                modifier = Modifier.testTag("theme_${mode.name.lowercase()}")
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Text("Colunas na Biblioteca (${settings.libraryColumns})", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(2, 3, 4).forEach { cols ->
                            FilterChip(
                                selected = settings.libraryColumns == cols,
                                onClick = { viewModel.setLibraryColumns(cols) },
                                label = { Text("$cols colunas") },
                                modifier = Modifier.testTag("columns_$cols")
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Text("Idioma Preferido dos Capítulos", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            "pt-br" to "Português (BR)",
                            "en" to "Inglês",
                            "es" to "Espanhol",
                            "all" to "Todos"
                        ).forEach { (code, label) ->
                            FilterChip(
                                selected = settings.preferredLanguage == code,
                                onClick = { viewModel.setPreferredLanguage(code) },
                                label = { Text(label) }
                            )
                        }
                    }
                }
            }

            // 1.5 Conteúdo Adulto (+18)
            item(key = "adult_content") {
                SettingsSectionCard(title = "Conteúdo Adulto (+18)", icon = Icons.Default.Lock) {
                    SettingsSwitchRow(
                        title = "Exibir conteúdo adulto (+18)",
                        subtitle = "Bloqueado por padrão. Ao desativar, obras +18 ficam ocultas sem apagar seus dados locais",
                        checked = settings.allowAdultContent,
                        onCheckedChange = { enable ->
                            if (enable) {
                                showAgeGateDialog = true
                            } else {
                                viewModel.setAllowAdultContent(false)
                            }
                        },
                        switchTestTag = "settings_adult_toggle"
                    )
                    SettingsSwitchRow(
                        title = "Modo discreto",
                        subtitle = "Aplica desfoque/cobertura escura nas capas +18 e oculta títulos em notificações",
                        checked = settings.allowAdultContent && settings.discreetAdultMode,
                        enabled = settings.allowAdultContent,
                        onCheckedChange = viewModel::setDiscreetAdultMode,
                        switchTestTag = "settings_discreet_adult_toggle"
                    )
                }
            }

            // 1.6 Ranking de Leitores (Anônimo / Zero-PII)
            item(key = "ranking_settings") {
                SettingsSectionCard(title = "Ranking de Leitores", icon = Icons.Default.Leaderboard) {
                    SettingsSwitchRow(
                        title = "Participar do Ranking de Leitores",
                        subtitle = "Envia apenas um ID aleatório anônimo, seu apelido e hashes irreversíveis (SHA-256) de capítulos lidos organicamente. Zero títulos, URLs ou dados pessoais",
                        checked = settings.rankingEnabled,
                        onCheckedChange = viewModel::setRankingEnabled,
                        switchTestTag = "settings_ranking_toggle"
                    )
                }
            }

            // 2. Atualizações e Notificações
            item(key = "updates") {
                SettingsSectionCard(title = "Atualizações e Notificações", icon = Icons.Default.Notifications) {
                    Text("Frequência em segundo plano (WorkManager)", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0 to "Manual", 3 to "3h", 6 to "6h", 12 to "12h", 24 to "24h").forEach { (hours, label) ->
                            FilterChip(
                                selected = settings.updateIntervalHours == hours,
                                onClick = {
                                    viewModel.setUpdateInterval(hours)
                                    if (hours > 0 && settings.notificationsEnabled &&
                                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                                    ) {
                                        val granted = ContextCompat.checkSelfPermission(
                                            context,
                                            Manifest.permission.POST_NOTIFICATIONS
                                        ) == PackageManager.PERMISSION_GRANTED
                                        if (!granted) {
                                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        }
                                    }
                                },
                                label = { Text(label) }
                            )
                        }
                    }
                    SettingsSwitchRow(
                        title = "Verificar apenas no Wi-Fi",
                        subtitle = "Economiza dados móveis nas checagens em background",
                        checked = settings.updateWifiOnly,
                        onCheckedChange = viewModel::setUpdateWifiOnly
                    )
                    SettingsSwitchRow(
                        title = "Notificações de novos capítulos",
                        subtitle = "Notificações agrupadas localmente quando novos capítulos saírem",
                        checked = settings.notificationsEnabled,
                        onCheckedChange = { enable ->
                            if (enable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                val alreadyGranted = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.POST_NOTIFICATIONS
                                ) == PackageManager.PERMISSION_GRANTED
                                if (alreadyGranted) {
                                    viewModel.setNotificationsEnabled(true)
                                } else {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            } else {
                                viewModel.setNotificationsEnabled(enable)
                            }
                        }
                    )
                }
            }

            // 3. Downloads e Armazenamento (One-Key Clean-Up)
            item(key = "downloads_storage") {
                SettingsSectionCard(title = "Downloads e Armazenamento", icon = Icons.Default.Storage) {
                    Text(
                        text = "Downloads simultâneos: ${settings.maxConcurrentDownloads}",
                        style = MaterialTheme.typography.labelLarge
                    )
                    Slider(
                        value = settings.maxConcurrentDownloads.toFloat(),
                        onValueChange = { viewModel.setMaxConcurrentDownloads(it.roundToInt()) },
                        valueRange = 1f..5f,
                        steps = 3
                    )

                    SettingsSwitchRow(
                        title = "Baixar apenas no Wi-Fi",
                        subtitle = "Pausa downloads automáticos em rede móvel",
                        checked = settings.downloadWifiOnly,
                        onCheckedChange = viewModel::setDownloadWifiOnly
                    )

                    Text(
                        text = "Pré-carregamento no leitor: ${settings.preloadPageCount} página(s)",
                        style = MaterialTheme.typography.labelLarge
                    )
                    Slider(
                        value = settings.preloadPageCount.toFloat(),
                        onValueChange = { viewModel.setPreloadPageCount(it.roundToInt()) },
                        valueRange = 0f..5f,
                        steps = 4
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text("Cache de imagens", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
                            Text(StorageManager.formatBytes(state.storageStats.cacheBytes), style = MaterialTheme.typography.titleMedium)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("Downloads offline", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
                            Text(StorageManager.formatBytes(state.storageStats.downloadsBytes), style = MaterialTheme.typography.titleMedium)
                        }
                    }

                    if (state.storageStats.readDownloadsCount > 0 || state.storageStats.localImportsBytes > 0L) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                if (state.storageStats.readDownloadsCount > 0) {
                                    Text(
                                        text = "Capítulos lidos limpáveis: ${state.storageStats.readDownloadsCount} (${StorageManager.formatBytes(state.storageStats.readDownloadsBytes)})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.tertiary
                                    )
                                }
                                if (state.storageStats.localImportsBytes > 0L) {
                                    Text(
                                        text = "Mangás locais importados (preservados): ${StorageManager.formatBytes(state.storageStats.localImportsBytes)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(4.dp))
                    Text("Limpeza Rápida com 1 Toque (One-Key Clean-Up)", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.tertiary)
                    Button(
                        onClick = viewModel::oneKeyCleanAll,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.tertiary,
                            contentColor = MaterialTheme.colorScheme.onTertiary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_one_key_cleanup")
                    ) {
                        Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        val cleanableBytes = state.storageStats.cacheBytes + state.storageStats.readDownloadsBytes
                        Text("Limpeza Rápida (1 Toque • ${StorageManager.formatBytes(cleanableBytes)})")
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = viewModel::oneKeyCleanCache,
                            modifier = Modifier.weight(1f).testTag("settings_clean_cache")
                        ) {
                            Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Limpar Cache")
                        }
                        OutlinedButton(
                            onClick = viewModel::oneKeyCleanReadChapters,
                            modifier = Modifier.weight(1f).testTag("settings_clean_read")
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Limpar Lidos")
                        }
                    }
                }
            }

            // 4. Padrões do Leitor
            item(key = "reader_defaults") {
                SettingsSectionCard(title = "Padrões do Leitor", icon = Icons.AutoMirrored.Filled.ChromeReaderMode) {
                    Text("Modo de Leitura", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ReaderMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.readerMode == mode,
                                onClick = { viewModel.setReaderMode(mode) },
                                label = { Text(mode.label) }
                            )
                        }
                    }

                    Text("Direção de Leitura", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ReadingDirection.entries.forEach { dir ->
                            FilterChip(
                                selected = settings.readingDirection == dir,
                                onClick = { viewModel.setReadingDirection(dir) },
                                label = { Text(dir.label) }
                            )
                        }
                    }

                    Text("Filtro de Cor", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ReaderColorFilter.entries.forEach { filter ->
                            FilterChip(
                                selected = settings.readerColorFilter == filter,
                                onClick = { viewModel.setColorFilter(filter) },
                                label = { Text(filter.label) }
                            )
                        }
                    }

                    Text("Bloqueio de Orientação", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OrientationLock.entries.forEach { lock ->
                            FilterChip(
                                selected = settings.orientationLock == lock,
                                onClick = { viewModel.setOrientationLock(lock) },
                                label = { Text(lock.label) }
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    SettingsSwitchRow("Auto-Split de páginas duplas", "Divide páginas largas automaticamente", settings.autoSplitDoublePages, viewModel::setAutoSplit)
                    SettingsSwitchRow("Auto-Crop de bordas", "Remove margens brancas ou pretas", settings.autoCropBorders, viewModel::setAutoCrop)
                    SettingsSwitchRow("Zonas de toque laterais", "Toque esquerdo/direito avança páginas", settings.tapZonesEnabled, viewModel::setTapZonesEnabled)
                    SettingsSwitchRow("Manter tela ligada", "Impede suspensão durante a leitura", settings.keepScreenOn, viewModel::setKeepScreenOn)
                    SettingsSwitchRow("Botões de volume para passar páginas", "Volume + / - avança e volta páginas", settings.volumeKeysNavigate, viewModel::setVolumeKeys)
                }
            }

            // 4.5 Backup e Restauração (Zero-Dados)
            item(key = "backup_restore") {
                SettingsSectionCard(title = "Backup e Restauração", icon = Icons.Default.Backup) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "O ${AppConstants.APP_NAME} não cria contas proprietárias nem coleta dados pessoais. O Backup Automático nativo da conta Google do Android está ativado para sua biblioteca e progresso de leitura (excluindo downloads pesados e cache).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { backupExportLauncher.launch(AppConstants.BACKUP_DEFAULT_FILENAME) },
                            enabled = !state.isBackupBusy,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier.weight(1f).testTag("settings_export_backup")
                        ) {
                            Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Exportar .zorak.json")
                        }
                        OutlinedButton(
                            onClick = { backupImportLauncher.launch(arrayOf("application/json", "application/octet-stream", "*/*")) },
                            enabled = !state.isBackupBusy,
                            modifier = Modifier.weight(1f).testTag("settings_import_backup")
                        ) {
                            Icon(Icons.Default.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Importar Backup")
                        }
                    }
                }
            }

            // 5. Bloqueador de Anúncios e DNS
            item(key = "adblock_dns") {
                SettingsSectionCard(title = "Bloqueador de Anúncios e DNS", icon = Icons.Default.Shield) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Requisições bloqueadas: ${state.adBlockBlockedCount}",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.testTag("settings_adblock_counter")
                                )
                                Text(
                                    text = "${state.adBlockRuleStats.totalBlockedDomains} domínios no filtro local • ${settings.dnsProvider.label}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(
                                onClick = viewModel::resetAdBlockCounter,
                                modifier = Modifier.testTag("settings_adblock_reset_counter")
                            ) {
                                Text("Zerar")
                            }
                        }
                    }

                    SettingsSwitchRow(
                        title = "Bloquear anúncios e rastreadores",
                        subtitle = "Filtra anúncios no OkHttp e na WebView interna (HTTP 204)",
                        checked = settings.adBlockEnabled,
                        onCheckedChange = viewModel::setAdBlockEnabled
                    )

                    SettingsSwitchRow(
                        title = "Bloquear pop-ups e redirecionamentos na WebView",
                        subtitle = "Impede novas janelas e desvios externos, liberando a fonte e Cloudflare",
                        checked = settings.webViewBlockPopups,
                        onCheckedChange = viewModel::setWebViewBlockPopups
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Text("Servidor DNS (DNS-over-HTTPS)", style = MaterialTheme.typography.labelLarge)
                    Text(
                        text = settings.dnsProvider.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        DnsProvider.entries.forEach { provider ->
                            FilterChip(
                                selected = settings.dnsProvider == provider,
                                onClick = { viewModel.setDnsProvider(provider) },
                                label = { Text(provider.label) },
                                modifier = Modifier.testTag("dns_${provider.name.lowercase()}")
                            )
                        }
                    }

                    if (settings.dnsProvider == DnsProvider.CUSTOM_DOH) {
                        OutlinedTextField(
                            value = customDohDraft,
                            onValueChange = { customDohDraft = it },
                            label = { Text("URL DNS-over-HTTPS (HTTPS)") },
                            placeholder = { Text("https://dns.adguard-dns.com/dns-query") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_custom_doh_input")
                        )
                        FilledTonalButton(
                            onClick = { viewModel.saveCustomDohUrl(customDohDraft) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_custom_doh_save")
                        ) {
                            Text("Salvar DNS Customizado")
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Text("Regras Customizadas (Whitelist / Blacklist)", style = MaterialTheme.typography.labelLarge)
                    OutlinedTextField(
                        value = customRuleDomainDraft,
                        onValueChange = { customRuleDomainDraft = it },
                        label = { Text("Domínio (ex: ads.site.com ou fonte.com)") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_adblock_domain_input")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = {
                                if (customRuleDomainDraft.isNotBlank()) {
                                    viewModel.addWhitelistDomain(customRuleDomainDraft)
                                    customRuleDomainDraft = ""
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings_adblock_add_whitelist")
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Liberar")
                        }
                        OutlinedButton(
                            onClick = {
                                if (customRuleDomainDraft.isNotBlank()) {
                                    viewModel.addBlacklistDomain(customRuleDomainDraft)
                                    customRuleDomainDraft = ""
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings_adblock_add_blacklist")
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Bloquear")
                        }
                    }

                    if (settings.adBlockWhitelist.isNotEmpty()) {
                        Text(
                            text = "Whitelist (Liberados: ${settings.adBlockWhitelist.size})",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            settings.adBlockWhitelist.sorted().forEach { domain ->
                                InputChip(
                                    selected = true,
                                    onClick = { viewModel.removeWhitelistDomain(domain) },
                                    label = { Text(domain) },
                                    trailingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Remover $domain da whitelist",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                )
                            }
                        }
                    }

                    if (settings.adBlockBlacklist.isNotEmpty()) {
                        Text(
                            text = "Blacklist (Bloqueados: ${settings.adBlockBlacklist.size})",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            settings.adBlockBlacklist.sorted().forEach { domain ->
                                InputChip(
                                    selected = false,
                                    onClick = { viewModel.removeBlacklistDomain(domain) },
                                    label = { Text(domain) },
                                    trailingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Remover $domain da blacklist",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // 6. Fontes e Rede
            item(key = "sources_network") {
                SettingsSectionCard(title = "Fontes e Rede", icon = Icons.Default.Extension) {
                    Button(
                        onClick = onOpenSourceManager,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.tertiary,
                            contentColor = MaterialTheme.colorScheme.onTertiary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_open_source_manager")
                    ) {
                        Icon(Icons.Default.Extension, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Fontes Disponíveis (${state.activeSourceCount}/${state.totalSourceCount} ativas)")
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Text("User-Agent Global", style = MaterialTheme.typography.labelLarge)
                    OutlinedTextField(
                        value = userAgentDraft,
                        onValueChange = { userAgentDraft = it },
                        minLines = 2,
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = { viewModel.saveUserAgent(userAgentDraft) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Salvar UA")
                        }
                        OutlinedButton(
                            onClick = viewModel::resetUserAgent,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Restaurar Padrão")
                        }
                    }

                    OutlinedButton(
                        onClick = viewModel::clearCookies,
                        modifier = Modifier.fillMaxWidth().testTag("settings_clear_cookies")
                    ) {
                        Icon(Icons.Default.Cookie, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Limpar Cookies de Rede / WebView")
                    }
                }
            }

            // 6.5 Atualizações do Aplicativo (OTA + Auto-Update de APK)
            item(key = "app_updates") {
                SettingsSectionCard(title = "Atualizações do Aplicativo", icon = Icons.Default.SystemUpdate) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "Versão instalada: v${BuildConfig.VERSION_NAME} (código ${BuildConfig.VERSION_CODE})",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.tertiary
                            )
                            Text(
                                text = "Fontes OTA: v${settings.installedSourcesVersion} • AdBlock OTA: v${settings.installedAdblockVersion}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    SettingsSwitchRow(
                        title = "Verificar atualizações ao abrir",
                        subtitle = "Consulta silenciosamente o manifesto OTA para fontes, AdBlock e novas versões do APK",
                        checked = settings.autoCheckUpdatesOnStart,
                        onCheckedChange = viewModel::setAutoCheckUpdatesOnStart
                    )

                    Button(
                        onClick = viewModel::checkAppUpdatesNow,
                        enabled = !state.isCheckingAppUpdates,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.tertiary,
                            contentColor = MaterialTheme.colorScheme.onTertiary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_check_updates")
                    ) {
                        Icon(Icons.Default.SystemUpdate, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (state.isCheckingAppUpdates) {
                                "Verificando atualizações..."
                            } else {
                                "Verificar atualizações agora"
                            }
                        )
                    }

                    if (settings.ignoredAppVersionCode > 0) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Versão ignorada no aviso automático: código ${settings.ignoredAppVersionCode}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = viewModel::clearIgnoredAppVersion) {
                                Text("Limpar")
                            }
                        }
                    }

                    Text(
                        text = "Canal oficial OTA: repositório oficial do ${AppConstants.APP_NAME} (atualizações de fontes, AdBlock e APK verificadas por SHA-256).",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // 7. Apoio Voluntário via Pix
            item(key = "pix_support") {
                DonationCard(
                    donationPix = settings.donationPix,
                    onCopiedMessage = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } },
                    onOpenDetails = onOpenSupport
                )
            }

            // 8. Sobre, Termos e Privacidade
            item(key = "about_legal") {
                SettingsSectionCard(title = "Sobre, Termos e Privacidade", icon = Icons.Default.Gavel) {
                    Text(
                        text = "${AppConstants.APP_NAME} v${BuildConfig.VERSION_NAME} • ${AppConstants.CREATOR_NAME}\nProjeto independente, gratuito e sem fins lucrativos.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilledTonalButton(
                            onClick = { onOpenLegal(0) },
                            modifier = Modifier.testTag("settings_open_disclaimer")
                        ) { Text("Aviso Legal") }
                        FilledTonalButton(
                            onClick = { onOpenLegal(1) },
                            modifier = Modifier.testTag("settings_open_terms")
                        ) { Text("Termos de Uso") }
                        FilledTonalButton(
                            onClick = { onOpenLegal(2) },
                            modifier = Modifier.testTag("settings_open_privacy")
                        ) { Text("Privacidade (LGPD)") }
                    }
                }
            }
        }
    }

    if (showAgeGateDialog) {
        AlertDialog(
            onDismissRequest = { showAgeGateDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Verificação de Idade (+18)") },
            text = {
                Text(
                    text = "Ao ativar esta opção, o aplicativo poderá exibir obras classificadas como conteúdo adulto (+18) nos catálogos e na sua biblioteca. Confirme que você possui 18 anos ou mais para continuar.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showAgeGateDialog = false
                        viewModel.setAllowAdultContent(true)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.tertiary,
                        contentColor = MaterialTheme.colorScheme.onTertiary
                    ),
                    modifier = Modifier.testTag("age_gate_confirm_button")
                ) {
                    Text("Confirmo ter 18 anos ou mais")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showAgeGateDialog = false },
                    modifier = Modifier.testTag("age_gate_cancel_button")
                ) {
                    Text("Cancelar")
                }
            },
            modifier = Modifier.testTag("age_gate_dialog")
        )
    }

    // Post-Import Backup Summary Dialog
    state.lastImportSummary?.let { summary ->
        AlertDialog(
            onDismissRequest = viewModel::dismissImportSummary,
            title = { Text("Backup Restaurado com Sucesso") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Schema v${summary.schemaVersion} importado no ${AppConstants.APP_NAME}:", style = MaterialTheme.typography.bodyMedium)
                    Text("• Obras na biblioteca: ${summary.mangasRestored}", style = MaterialTheme.typography.bodySmall)
                    Text("• Capítulos e progresso: ${summary.chaptersRestored}", style = MaterialTheme.typography.bodySmall)
                    Text("• Marcadores restaurados: ${summary.bookmarksRestored}", style = MaterialTheme.typography.bodySmall)
                    Text("• Itens de histórico: ${summary.historyRestored}", style = MaterialTheme.typography.bodySmall)
                    if (summary.sourcesRestored > 0) {
                        Text("• Fontes sincronizadas: ${summary.sourcesRestored}", style = MaterialTheme.typography.bodySmall)
                    }
                    Text("• Preferências aplicadas: ${if (summary.preferencesRestored) "Sim" else "Não"}", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Button(onClick = viewModel::dismissImportSummary) {
                    Text("Concluir")
                }
            }
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    icon: ImageVector,
    content: @Composable () -> Unit
) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            content()
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    switchTestTag: String? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
            )
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
            modifier = if (switchTestTag != null) Modifier.testTag(switchTestTag) else Modifier
        )
    }
}
