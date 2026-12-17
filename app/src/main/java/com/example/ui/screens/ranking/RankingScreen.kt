package com.example.ui.screens.ranking

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Leaderboard
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.data.local.AppPreferences
import com.example.data.ranking.RankingLeaderboardEntry
import com.example.data.ranking.RankingLeaderboardResponse
import com.example.data.ranking.RankingPeriod
import com.example.ui.components.EmptyStateBanner
import com.example.ui.components.SourceErrorCard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class RankingUiState(
    val selectedPeriod: RankingPeriod = RankingPeriod.GLOBAL,
    val leaderboard: RankingLeaderboardResponse? = null,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isSavingNickname: Boolean = false,
    val errorMessage: String? = null,
    val rankingEnabledByUser: Boolean = true,
    val rankingEnabledByOta: Boolean = true,
    val currentNickname: String = "",
    val currentReaderId: String = "",
    val pendingSyncCount: Int = 0
) {
    val isRankingActive: Boolean
        get() = rankingEnabledByUser && rankingEnabledByOta
}

class RankingViewModel(private val container: AppContainer) : ViewModel() {

    private val _uiState = MutableStateFlow(RankingUiState())
    val uiState: StateFlow<RankingUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val events = _events.asSharedFlow()

    private var loadJob: Job? = null

    init {
        viewModelScope.launch {
            val identity = container.preferences.ensureRankingIdentity()
            _uiState.update {
                it.copy(
                    currentNickname = identity.nickname,
                    currentReaderId = identity.readerId
                )
            }
            var initialLoaded = false
            container.preferences.settingsFlow.collectLatest { settings ->
                val wasActive = _uiState.value.isRankingActive
                val nowActive = settings.rankingEnabled && settings.rankingOtaEnabled
                _uiState.update { cur ->
                    cur.copy(
                        rankingEnabledByUser = settings.rankingEnabled,
                        rankingEnabledByOta = settings.rankingOtaEnabled,
                        currentNickname = settings.rankingNickname.ifBlank { cur.currentNickname },
                        currentReaderId = settings.rankingReaderId.ifBlank { cur.currentReaderId },
                        isLoading = if (!nowActive) false else cur.isLoading
                    )
                }
                if (nowActive && (!initialLoaded || !wasActive)) {
                    initialLoaded = true
                    loadLeaderboard(syncFirst = true, showFullLoading = _uiState.value.leaderboard == null)
                }
            }
        }
    }

    fun selectPeriod(period: RankingPeriod) {
        if (_uiState.value.selectedPeriod == period && _uiState.value.leaderboard != null) return
        _uiState.update { it.copy(selectedPeriod = period, errorMessage = null) }
        loadLeaderboard(syncFirst = false, showFullLoading = true)
    }

    fun refresh() {
        if (!_uiState.value.isRankingActive) return
        loadLeaderboard(syncFirst = true, showFullLoading = _uiState.value.leaderboard == null)
    }

    fun enableRanking() {
        viewModelScope.launch {
            container.preferences.setRankingEnabled(true)
        }
    }

    fun updateNickname(rawNickname: String) {
        val clean = AppPreferences.sanitizeNickname(rawNickname)
        if (clean.length !in 2..20) {
            viewModelScope.launch {
                _events.emit("O apelido deve ter entre 2 e 20 caracteres.")
            }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isSavingNickname = true) }
            val result = container.rankingSyncManager.updateNicknameAndSync(clean)
            _uiState.update { it.copy(isSavingNickname = false) }
            result.onSuccess {
                _events.emit("Apelido atualizado para \"$clean\"!")
                loadLeaderboard(syncFirst = false, showFullLoading = false)
            }.onFailure { err ->
                _events.emit(err.message ?: "Não foi possível atualizar o apelido agora.")
            }
        }
    }

    private fun loadLeaderboard(syncFirst: Boolean, showFullLoading: Boolean) {
        if (!_uiState.value.isRankingActive) {
            _uiState.update { it.copy(isLoading = false, isRefreshing = false) }
            return
        }
        loadJob?.cancel()
        val period = _uiState.value.selectedPeriod
        loadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = showFullLoading,
                    isRefreshing = !showFullLoading,
                    errorMessage = null
                )
            }
            try {
                if (syncFirst) {
                    runCatching { container.rankingSyncManager.syncPendingEvents() }
                        .onFailure { if (it is CancellationException) throw it }
                }
                val pending = runCatching { container.database.rankingReadEventDao().countPendingEvents() }
                    .getOrDefault(0)
                val result = container.rankingSyncManager.fetchLeaderboard(period)
                result.onSuccess { response ->
                    _uiState.update {
                        it.copy(
                            leaderboard = response,
                            isLoading = false,
                            isRefreshing = false,
                            errorMessage = null,
                            pendingSyncCount = pending
                        )
                    }
                }.onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isRefreshing = false,
                            errorMessage = err.message ?: "Não foi possível conectar ao servidor de ranking.",
                            pendingSyncCount = pending
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = e.message ?: "Erro ao carregar ranking."
                    )
                }
            }
        }
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    RankingViewModel(container) as T
            }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RankingScreen(
    viewModel: RankingViewModel,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showNicknameDialog by remember { mutableStateOf(false) }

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
                        onClick = onBack,
                        modifier = Modifier.testTag("ranking_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Voltar")
                    }
                },
                title = {
                    Column {
                        Text(
                            text = "Ranking de Leitores",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "Anônimo • Leitura Orgânica",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                },
                actions = {
                    if (state.isRankingActive) {
                        IconButton(
                            onClick = viewModel::refresh,
                            enabled = !state.isLoading && !state.isRefreshing,
                            modifier = Modifier.testTag("ranking_refresh_button")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = "Atualizar ranking")
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        bottomBar = {
            val leaderboard = state.leaderboard
            if (state.isRankingActive && leaderboard != null) {
                MyRankingFooterCard(
                    rank = leaderboard.me?.rank,
                    nickname = leaderboard.me?.nickname?.ifBlank { state.currentNickname }
                        ?: state.currentNickname,
                    chaptersRead = leaderboard.me?.chaptersRead ?: 0,
                    periodLabel = state.selectedPeriod.label,
                    pendingSyncCount = state.pendingSyncCount
                )
            }
        }
    ) { innerPadding ->
        when {
            !state.rankingEnabledByOta -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    EmptyStateBanner(
                        title = "Ranking temporariamente pausado",
                        subtitle = "O servidor remoto de ranking está em manutenção ou desativado temporariamente via OTA. Sua leitura local continua funcionando normalmente.",
                        primaryActionLabel = "Voltar",
                        onPrimaryAction = onBack
                    )
                }
            }

            !state.rankingEnabledByUser -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    EmptyStateBanner(
                        title = "Ranking desativado",
                        subtitle = "Você optou por não participar do Ranking de Leitores. Nenhum hash anônimo de leitura está sendo enviado. Você pode reativar quando quiser.",
                        primaryActionLabel = "Ativar Ranking",
                        onPrimaryAction = viewModel::enableRanking,
                        secondaryActionLabel = "Configurações",
                        onSecondaryAction = onOpenSettings
                    )
                }
            }

            else -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    // Period selector: Diário | Semanal | Global
                    SingleChoiceSegmentedButtonRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        RankingPeriod.entries.forEachIndexed { index, period ->
                            SegmentedButton(
                                selected = state.selectedPeriod == period,
                                onClick = { viewModel.selectPeriod(period) },
                                shape = SegmentedButtonDefaults.itemShape(
                                    index = index,
                                    count = RankingPeriod.entries.size
                                ),
                                modifier = Modifier.testTag("ranking_period_${period.apiValue}")
                            ) {
                                Text(period.label)
                            }
                        }
                    }

                    PullToRefreshBox(
                        isRefreshing = state.isRefreshing,
                        onRefresh = viewModel::refresh,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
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
                                            text = "Carregando ranking...",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }

                            state.errorMessage != null && state.leaderboard == null -> {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(16.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    SourceErrorCard(
                                        message = state.errorMessage!!,
                                        onRetry = viewModel::refresh
                                    )
                                }
                            }

                            else -> {
                                val leaderboard = state.leaderboard
                                val entries = leaderboard?.entries.orEmpty().take(50)
                                val top3 = entries.take(3)
                                val rest = if (entries.size > 3) entries.drop(3) else emptyList()

                                LazyColumn(
                                    contentPadding = PaddingValues(
                                        start = 16.dp,
                                        end = 16.dp,
                                        top = 8.dp,
                                        bottom = 24.dp
                                    ),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                    modifier = Modifier.fillMaxSize()
                                ) {
                                    // Summary Card (totalUsers, activeUsers7d, nickname edit)
                                    item(key = "ranking_summary") {
                                        RankingSummaryCard(
                                            totalUsers = leaderboard?.totalUsers ?: 0,
                                            activeUsers7d = leaderboard?.activeUsers7d ?: 0,
                                            nickname = state.currentNickname,
                                            isSavingNickname = state.isSavingNickname,
                                            onEditNickname = { showNicknameDialog = true }
                                        )
                                    }

                                    if (state.errorMessage != null) {
                                        item(key = "ranking_inline_error") {
                                            Surface(
                                                color = MaterialTheme.colorScheme.errorContainer,
                                                shape = MaterialTheme.shapes.medium,
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Text(
                                                    text = state.errorMessage!!,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                                    modifier = Modifier.padding(12.dp)
                                                )
                                            }
                                        }
                                    }

                                    if (entries.isEmpty()) {
                                        item(key = "ranking_empty") {
                                            EmptyStateBanner(
                                                title = "Nenhum leitor neste período ainda",
                                                subtitle = "Leia capítulos normalmente no leitor para aparecer no ranking ${state.selectedPeriod.label.lowercase()}!"
                                            )
                                        }
                                    } else {
                                        item(key = "ranking_podium") {
                                            RankingPodiumSection(
                                                topEntries = top3,
                                                currentReaderId = state.currentReaderId
                                            )
                                        }

                                        if (rest.isNotEmpty()) {
                                            item(key = "ranking_list_header") {
                                                Text(
                                                    text = "TOP 50 LEITORES",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.tertiary,
                                                    modifier = Modifier.padding(top = 4.dp)
                                                )
                                            }
                                            items(rest, key = { "${it.rank}_${it.readerId}" }) { entry ->
                                                RankingRowCard(
                                                    entry = entry,
                                                    isCurrentUser = entry.readerId == state.currentReaderId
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

    if (showNicknameDialog) {
        NicknameEditDialog(
            initialNickname = state.currentNickname,
            isSaving = state.isSavingNickname,
            onDismiss = { showNicknameDialog = false },
            onConfirm = { newNick ->
                showNicknameDialog = false
                viewModel.updateNickname(newNick)
            }
        )
    }
}

@Composable
private fun RankingSummaryCard(
    totalUsers: Int,
    activeUsers7d: Int,
    nickname: String,
    isSavingNickname: Boolean,
    onEditNickname: () -> Unit
) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.5f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("ranking_summary_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.primaryContainer,
                            MaterialTheme.colorScheme.surface
                        )
                    )
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.weight(1f)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Group,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Total de leitores",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                        Text(
                            text = totalUsers.toString(),
                            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.testTag("ranking_total_users")
                        )
                    }
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.weight(1f)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Leaderboard,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Ativos (7 dias)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                        Text(
                            text = activeUsers7d.toString(),
                            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.testTag("ranking_active_users_7d")
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Person,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = "Seu apelido no ranking",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Text(
                            text = nickname.ifBlank { "Leitor" },
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("ranking_my_nickname")
                        )
                    }
                }
                FilledTonalButton(
                    onClick = onEditNickname,
                    enabled = !isSavingNickname,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("ranking_edit_nickname_button")
                ) {
                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Editar")
                }
            }
        }
    }
}

@Composable
private fun RankingPodiumSection(
    topEntries: List<RankingLeaderboardEntry>,
    currentReaderId: String
) {
    val gold = Color(0xFFE8B44F)
    val silver = Color(0xFFC5C1BD)
    val bronze = Color(0xFFCC8552)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "PÓDIO",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.tertiary
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            val second = topEntries.getOrNull(1)
            val first = topEntries.getOrNull(0)
            val third = topEntries.getOrNull(2)

            if (second != null) {
                PodiumCard(
                    entry = second,
                    accentColor = silver,
                    isCurrentUser = second.readerId == currentReaderId,
                    elevated = false,
                    modifier = Modifier.weight(1f)
                )
            }
            if (first != null) {
                PodiumCard(
                    entry = first,
                    accentColor = gold,
                    isCurrentUser = first.readerId == currentReaderId,
                    elevated = true,
                    modifier = Modifier.weight(1.12f)
                )
            }
            if (third != null) {
                PodiumCard(
                    entry = third,
                    accentColor = bronze,
                    isCurrentUser = third.readerId == currentReaderId,
                    elevated = false,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun PodiumCard(
    entry: RankingLeaderboardEntry,
    accentColor: Color,
    isCurrentUser: Boolean,
    elevated: Boolean,
    modifier: Modifier = Modifier
) {
    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = if (isCurrentUser) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surface
            }
        ),
        border = BorderStroke(
            width = if (elevated || isCurrentUser) 1.5.dp else 1.dp,
            color = accentColor.copy(alpha = if (elevated) 0.85f else 0.55f)
        ),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = if (elevated) 16.dp else 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Surface(
                color = accentColor.copy(alpha = 0.22f),
                shape = CircleShape
            ) {
                Box(modifier = Modifier.padding(8.dp)) {
                    Icon(
                        imageVector = Icons.Default.EmojiEvents,
                        contentDescription = "Posição #${entry.rank}",
                        tint = accentColor,
                        modifier = Modifier.size(if (elevated) 26.dp else 20.dp)
                    )
                }
            }
            Text(
                text = "#${entry.rank}",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = accentColor
            )
            Text(
                text = entry.nickname,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
            Text(
                text = "${entry.chaptersRead} cap.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.tertiary,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun RankingRowCard(
    entry: RankingLeaderboardEntry,
    isCurrentUser: Boolean
) {
    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = if (isCurrentUser) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surface
            }
        ),
        border = BorderStroke(
            width = if (isCurrentUser) 1.5.dp else 1.dp,
            color = if (isCurrentUser) {
                MaterialTheme.colorScheme.tertiary
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = "#${entry.rank}",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isCurrentUser) "${entry.nickname} (Você)" else entry.nickname,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = "${entry.chaptersRead} cap.",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.tertiary
            )
        }
    }
}

@Composable
private fun MyRankingFooterCard(
    rank: Int?,
    nickname: String,
    chaptersRead: Int,
    periodLabel: String,
    pendingSyncCount: Int
) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.65f)),
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .testTag("ranking_my_footer")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiary,
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = if (rank != null) "#$rank" else "—",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onTertiary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Sua posição ($periodLabel)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                    Text(
                        text = nickname.ifBlank { "Leitor" },
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (pendingSyncCount > 0) {
                        Text(
                            text = "$pendingSyncCount capítulo(s) aguardando sincronização",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = chaptersRead.toString(),
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Text(
                    text = if (chaptersRead == 1) "capítulo" else "capítulos",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
        }
    }
}

@Composable
private fun NicknameEditDialog(
    initialNickname: String,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var draft by remember(initialNickname) { mutableStateOf(initialNickname) }
    val clean = AppPreferences.sanitizeNickname(draft)
    val isValid = clean.length in 2..20

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text("Alterar Apelido") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Escolha um apelido público anônimo entre 2 e 20 caracteres. Não utilize dados pessoais.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = draft,
                    onValueChange = { if (it.length <= 24) draft = it },
                    label = { Text("Apelido (2 a 20 caracteres)") },
                    singleLine = true,
                    isError = draft.isNotEmpty() && !isValid,
                    supportingText = {
                        Text("${clean.length}/20 caracteres")
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ranking_nickname_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(clean) },
                enabled = isValid && !isSaving,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.tertiary,
                    contentColor = MaterialTheme.colorScheme.onTertiary
                ),
                modifier = Modifier.testTag("ranking_nickname_save")
            ) {
                Text("Salvar")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar")
            }
        }
    )
}
