package com.example

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Alignment
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Leaderboard
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.NewReleases
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.data.local.DownloadStatus
import com.example.data.local.UserSettings
import com.example.ui.components.AppUpdateDialog
import com.example.ui.components.SplashSessionState
import com.example.ui.components.ZorakSplashOverlay
import com.example.ui.screens.details.MangaDetailScreen
import com.example.ui.screens.details.MangaDetailViewModel
import com.example.ui.screens.downloads.DownloadsScreen
import com.example.ui.screens.downloads.DownloadsViewModel
import com.example.ui.screens.explore.ExploreScreen
import com.example.ui.screens.explore.ExploreViewModel
import com.example.ui.screens.history.HistoryScreen
import com.example.ui.screens.history.HistoryViewModel
import com.example.ui.screens.legal.LegalConsentDialog
import com.example.ui.screens.legal.LegalScreen
import com.example.ui.screens.library.LibraryScreen
import com.example.ui.screens.library.LibraryViewModel
import com.example.ui.screens.ranking.RankingScreen
import com.example.ui.screens.ranking.RankingViewModel
import com.example.ui.screens.reader.ReaderScreen
import com.example.ui.screens.reader.ReaderViewModel
import com.example.ui.screens.reader.VolumeKeyAction
import com.example.ui.screens.settings.SettingsScreen
import com.example.ui.screens.settings.SettingsViewModel
import com.example.ui.screens.settings.SourceManagerScreen
import com.example.ui.screens.settings.SourceManagerViewModel
import com.example.ui.screens.settings.SourceTesterScreen
import com.example.ui.screens.settings.SourceTesterViewModel
import com.example.ui.screens.updates.UpdatesHistoryScreen
import com.example.ui.screens.updates.UpdatesHistoryViewModel
import com.example.ui.screens.webview.WebViewResolverScreen
import com.example.ui.theme.TomoBirdTheme
import com.example.util.AppConstants
import com.example.worker.NotificationHelper
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

// Type-safe Navigation Compose routes
@Serializable data object LibraryRoute
@Serializable data object ExploreRoute
@Serializable data object UpdatesRoute
@Serializable data object HistoryRoute
@Serializable data object DownloadsRoute
@Serializable data object RankingRoute
@Serializable data object SettingsRoute
@Serializable data object SourceManagerRoute
@Serializable data class SourceTesterRoute(val sourceId: String)
@Serializable data class WebViewResolverRoute(val url: String, val title: String = "Resolver Cloudflare")
@Serializable data class LegalRoute(val initialTab: Int = 0)
@Serializable data class MangaDetailRoute(val mangaId: String)
@Serializable data class ReaderRoute(val mangaId: String, val chapterId: String, val startPage: Int = 0)

private data class TopLevelTab(
    val route: Any,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String
)

class MainActivity : ComponentActivity() {

    private val _volumeKeyEvents = MutableSharedFlow<VolumeKeyAction>(extraBufferCapacity = 4)
    private val _pendingTabNavigation = MutableStateFlow<String?>(null)
    private var isReaderActive: Boolean = false
    private var volumeKeysEnabled: Boolean = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleNavigationIntent(intent)

        val container = (application as TomoBirdApplication).container

        setContent {
            val settings by container.preferences.settingsFlow.collectAsStateWithLifecycle(
                initialValue = null
            )
            val resolvedSettings = settings ?: UserSettings()
            SideEffect {
                volumeKeysEnabled = resolvedSettings.volumeKeysNavigate
            }

            TomoBirdTheme(themeMode = resolvedSettings.themeMode) {
                var showSplash by remember { mutableStateOf(SplashSessionState.shouldShow()) }

                Box(modifier = Modifier.fillMaxSize()) {
                    ZorakHqsAppRoot(
                        container = container,
                        settingsLoaded = settings != null,
                        settings = resolvedSettings,
                        volumeKeyEvents = _volumeKeyEvents.asSharedFlow(),
                        pendingTabNavigation = _pendingTabNavigation.asStateFlow(),
                        onPendingTabConsumed = { _pendingTabNavigation.value = null },
                        onReaderVisibilityChanged = { active -> isReaderActive = active }
                    )

                    if (showSplash) {
                        ZorakSplashOverlay(
                            onFinished = {
                                SplashSessionState.markPlayed()
                                showSplash = false
                            }
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNavigationIntent(intent)
    }

    private fun handleNavigationIntent(intent: Intent?) {
        val targetTab = intent?.getStringExtra(NotificationHelper.EXTRA_NAV_TAB)
        if (!targetTab.isNullOrBlank()) {
            _pendingTabNavigation.value = targetTab
            intent.removeExtra(NotificationHelper.EXTRA_NAV_TAB)
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (isReaderActive && volumeKeysEnabled) {
            when (keyCode) {
                KeyEvent.KEYCODE_VOLUME_DOWN -> {
                    _volumeKeyEvents.tryEmit(VolumeKeyAction.NEXT_PAGE)
                    return true
                }
                KeyEvent.KEYCODE_VOLUME_UP -> {
                    _volumeKeyEvents.tryEmit(VolumeKeyAction.PREV_PAGE)
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (isReaderActive && volumeKeysEnabled &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP)
        ) {
            return true
        }
        return super.onKeyUp(keyCode, event)
    }
}

@Composable
private fun ZorakHqsAppRoot(
    container: AppContainer,
    settingsLoaded: Boolean,
    settings: UserSettings,
    volumeKeyEvents: SharedFlow<VolumeKeyAction>,
    pendingTabNavigation: StateFlow<String?>,
    onPendingTabConsumed: () -> Unit,
    onReaderVisibilityChanged: (Boolean) -> Unit
) {
    val legalConsentAccepted = settings.legalConsentAccepted
    val webViewBlockPopups = settings.webViewBlockPopups
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDest = backStackEntry?.destination
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val updateDialogState by container.appUpdateManager.dialogState.collectAsStateWithLifecycle()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)

    val postNotificationsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        scope.launch {
            container.preferences.setNotificationPermissionRequested(true)
            if (!granted) {
                container.preferences.setNotificationsEnabled(false)
            }
        }
    }

    LaunchedEffect(
        settingsLoaded,
        legalConsentAccepted,
        settings.notificationsEnabled,
        settings.notificationPermissionRequested
    ) {
        if (settingsLoaded && legalConsentAccepted) {
            container.appUpdateManager.checkOnAppStartIfEnabled()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                settings.notificationsEnabled &&
                !settings.notificationPermissionRequested
            ) {
                val alreadyGranted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (alreadyGranted) {
                    container.preferences.setNotificationPermissionRequested(true)
                } else {
                    container.preferences.setNotificationPermissionRequested(true)
                    postNotificationsLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
    }

    val activeDownloads by container.repository.downloadsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val activeDownloadCount = activeDownloads.count {
        it.status == DownloadStatus.DOWNLOADING.name || it.status == DownloadStatus.QUEUED.name
    }
    val groupedUpdates by container.repository.groupedUpdatesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val unreadUpdatesCount = groupedUpdates.size

    val registeredSources by container.sourceRegistry.registeredSources.collectAsStateWithLifecycle()
    val activeSources = registeredSources.filter {
        it.config.enabled && it.config.id != SourceManagerViewModel.TEMPLATE_SOURCE_ID
    }
    val selectedExploreSourceId by container.selectedExploreSourceId.collectAsStateWithLifecycle()

    val tabs = listOf(
        TopLevelTab(LibraryRoute, "Biblioteca", Icons.Filled.Bookmarks, Icons.Outlined.Bookmarks, "nav_library"),
        TopLevelTab(UpdatesRoute, "Atualizações", Icons.Filled.NewReleases, Icons.Outlined.NewReleases, "nav_updates"),
        TopLevelTab(HistoryRoute, "Histórico", Icons.Rounded.History, Icons.Rounded.History, "nav_history"),
        TopLevelTab(ExploreRoute, "Explorar", Icons.Filled.Explore, Icons.Outlined.Explore, "nav_explore")
    )

    val isTopLevel = currentDest?.let { dest ->
        dest.hasRoute<LibraryRoute>() ||
            dest.hasRoute<UpdatesRoute>() ||
            dest.hasRoute<HistoryRoute>() ||
            dest.hasRoute<ExploreRoute>()
    } ?: true

    val isReader = currentDest?.hasRoute<ReaderRoute>() == true
    val isViewingLegal = currentDest?.hasRoute<LegalRoute>() == true
    SideEffect {
        onReaderVisibilityChanged(isReader)
    }

    BackHandler(enabled = drawerState.isOpen) {
        scope.launch { drawerState.close() }
    }

    val navigateToTab: (Any) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    val openDrawer: () -> Unit = {
        scope.launch { drawerState.open() }
    }

    val pendingTab by pendingTabNavigation.collectAsStateWithLifecycle()
    LaunchedEffect(pendingTab) {
        when (pendingTab) {
            NotificationHelper.TAB_UPDATES -> {
                navigateToTab(UpdatesRoute)
                onPendingTabConsumed()
            }
            NotificationHelper.TAB_DOWNLOADS -> {
                navController.navigate(DownloadsRoute) { launchSingleTop = true }
                onPendingTabConsumed()
            }
        }
    }

    val openWebViewResolver: (String, String) -> Unit = { url, title ->
        navController.navigate(WebViewResolverRoute(url = url, title = title))
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = !isReader && legalConsentAccepted,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = MaterialTheme.colorScheme.surface,
                drawerContentColor = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .widthIn(max = 310.dp)
                    .testTag("main_navigation_drawer")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 12.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = AppConstants.APP_NAME,
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Catálogos & Configurações",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }

                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )

                    Text(
                        text = "FONTES ATIVAS",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
                    )

                    if (activeSources.isEmpty()) {
                        Text(
                            text = "Nenhuma fonte ativa no momento.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                        )
                    } else {
                        activeSources.forEach { reg ->
                            val isSelected = currentDest?.hasRoute<ExploreRoute>() == true &&
                                selectedExploreSourceId == reg.config.id
                            NavigationDrawerItem(
                                label = {
                                    Text(
                                        text = reg.config.name,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                selected = isSelected,
                                onClick = {
                                    container.requestExploreSource(reg.config.id)
                                    scope.launch { drawerState.close() }
                                    navigateToTab(ExploreRoute)
                                },
                                icon = {
                                    Icon(
                                        imageVector = Icons.Default.Public,
                                        contentDescription = null
                                    )
                                },
                                badge = {
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        shape = MaterialTheme.shapes.extraSmall
                                    ) {
                                        Text(
                                            text = reg.config.language.uppercase(),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                },
                                colors = NavigationDrawerItemDefaults.colors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    selectedTextColor = MaterialTheme.colorScheme.onPrimaryContainer
                                ),
                                modifier = Modifier
                                    .padding(NavigationDrawerItemDefaults.ItemPadding)
                                    .testTag("drawer_source_${reg.config.id}")
                            )
                        }
                    }

                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(vertical = 10.dp)
                    )

                    Text(
                        text = "APLICATIVO",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
                    )

                    NavigationDrawerItem(
                        label = { Text("Ranking") },
                        selected = currentDest?.hasRoute<RankingRoute>() == true,
                        onClick = {
                            scope.launch { drawerState.close() }
                            navController.navigate(RankingRoute) { launchSingleTop = true }
                        },
                        icon = { Icon(Icons.Default.Leaderboard, contentDescription = null) },
                        colors = NavigationDrawerItemDefaults.colors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            selectedTextColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        modifier = Modifier
                            .padding(NavigationDrawerItemDefaults.ItemPadding)
                            .testTag("drawer_ranking")
                    )

                    NavigationDrawerItem(
                        label = { Text("Downloads") },
                        selected = currentDest?.hasRoute<DownloadsRoute>() == true,
                        onClick = {
                            scope.launch { drawerState.close() }
                            navController.navigate(DownloadsRoute) { launchSingleTop = true }
                        },
                        icon = { Icon(Icons.Default.Download, contentDescription = null) },
                        badge = if (activeDownloadCount > 0) {
                            {
                                Badge(
                                    containerColor = MaterialTheme.colorScheme.tertiary,
                                    contentColor = MaterialTheme.colorScheme.onTertiary
                                ) {
                                    Text(activeDownloadCount.toString())
                                }
                            }
                        } else null,
                        colors = NavigationDrawerItemDefaults.colors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            selectedTextColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        modifier = Modifier
                            .padding(NavigationDrawerItemDefaults.ItemPadding)
                            .testTag("drawer_downloads")
                    )

                    NavigationDrawerItem(
                        label = { Text("Fontes Disponíveis") },
                        selected = currentDest?.hasRoute<SourceManagerRoute>() == true,
                        onClick = {
                            scope.launch { drawerState.close() }
                            navController.navigate(SourceManagerRoute) { launchSingleTop = true }
                        },
                        icon = { Icon(Icons.Default.Extension, contentDescription = null) },
                        colors = NavigationDrawerItemDefaults.colors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            selectedTextColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        modifier = Modifier
                            .padding(NavigationDrawerItemDefaults.ItemPadding)
                            .testTag("drawer_source_manager")
                    )

                    NavigationDrawerItem(
                        label = { Text("Configurações") },
                        selected = currentDest?.hasRoute<SettingsRoute>() == true,
                        onClick = {
                            scope.launch { drawerState.close() }
                            navController.navigate(SettingsRoute) { launchSingleTop = true }
                        },
                        icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                        colors = NavigationDrawerItemDefaults.colors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            selectedTextColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        modifier = Modifier
                            .padding(NavigationDrawerItemDefaults.ItemPadding)
                            .testTag("drawer_settings")
                    )

                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useNavRail = maxWidth >= 600.dp

            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                bottomBar = {
                    if (isTopLevel && !useNavRail) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = MaterialTheme.colorScheme.surface,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            tonalElevation = 3.dp
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .navigationBarsPadding()
                                    .height(56.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                tabs.forEach { tab ->
                                    val selected = currentDest?.hasRoute(tab.route::class) == true
                                    val iconTint = if (selected) MaterialTheme.colorScheme.onSecondaryContainer
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                    val labelColor = if (selected) MaterialTheme.colorScheme.tertiary
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .selectable(
                                                selected = selected,
                                                onClick = { navigateToTab(tab.route) },
                                                role = Role.Tab,
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null
                                            )
                                            .testTag(tab.tag),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .width(48.dp)
                                                .height(26.dp)
                                                .background(
                                                    color = if (selected) MaterialTheme.colorScheme.secondaryContainer
                                                    else Color.Transparent,
                                                    shape = RoundedCornerShape(13.dp)
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            val iconVector = if (selected) tab.selectedIcon else tab.unselectedIcon
                                            if (tab.route is UpdatesRoute && unreadUpdatesCount > 0) {
                                                BadgedBox(
                                                    badge = {
                                                        Badge(
                                                            containerColor = MaterialTheme.colorScheme.tertiary,
                                                            contentColor = MaterialTheme.colorScheme.onTertiary
                                                        ) {
                                                            Text(
                                                                if (unreadUpdatesCount > 99) "99+"
                                                                else unreadUpdatesCount.toString()
                                                            )
                                                        }
                                                    }
                                                ) {
                                                    Icon(
                                                        imageVector = iconVector,
                                                        contentDescription = tab.label,
                                                        tint = iconTint,
                                                        modifier = Modifier.size(20.dp)
                                                    )
                                                }
                                            } else {
                                                Icon(
                                                    imageVector = iconVector,
                                                    contentDescription = tab.label,
                                                    tint = iconTint,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                        }
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = tab.label,
                                            fontSize = 11.sp,
                                            lineHeight = 13.sp,
                                            color = labelColor,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (isTopLevel && useNavRail) {
                        NavigationRail(
                            containerColor = MaterialTheme.colorScheme.surface,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        ) {
                            tabs.forEach { tab ->
                                val selected = currentDest?.hasRoute(tab.route::class) == true
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { navigateToTab(tab.route) },
                                    icon = {
                                        if (tab.route is UpdatesRoute && unreadUpdatesCount > 0) {
                                            BadgedBox(
                                                badge = {
                                                    Badge(
                                                        containerColor = MaterialTheme.colorScheme.tertiary,
                                                        contentColor = MaterialTheme.colorScheme.onTertiary
                                                    ) {
                                                        Text(
                                                            if (unreadUpdatesCount > 99) "99+"
                                                            else unreadUpdatesCount.toString()
                                                        )
                                                    }
                                                }
                                            ) {
                                                Icon(
                                                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                    contentDescription = tab.label
                                                )
                                            }
                                        } else {
                                            Icon(
                                                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                contentDescription = tab.label
                                            )
                                        }
                                    },
                                    label = { Text(tab.label, maxLines = 1) },
                                    modifier = Modifier.testTag(tab.tag)
                                )
                            }
                        }
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                        NavHost(
                            navController = navController,
                            startDestination = LibraryRoute
                        ) {
                            composable<LibraryRoute> {
                                val vm: LibraryViewModel = viewModel(factory = LibraryViewModel.factory(container))
                                LibraryScreen(
                                    viewModel = vm,
                                    onOpenManga = { mangaId -> navController.navigate(MangaDetailRoute(mangaId)) },
                                    onNavigateExplore = { navigateToTab(ExploreRoute) },
                                    onOpenDrawer = openDrawer
                                )
                            }

                            composable<ExploreRoute> {
                                val vm: ExploreViewModel = viewModel(factory = ExploreViewModel.factory(container))
                                ExploreScreen(
                                    viewModel = vm,
                                    onOpenManga = { mangaId -> navController.navigate(MangaDetailRoute(mangaId)) },
                                    onOpenSourceManager = { navController.navigate(SourceManagerRoute) },
                                    onOpenWebViewResolver = openWebViewResolver,
                                    onOpenDrawer = openDrawer
                                )
                            }

                            composable<UpdatesRoute> {
                                val vm: UpdatesHistoryViewModel = viewModel(factory = UpdatesHistoryViewModel.factory(container))
                                UpdatesHistoryScreen(
                                    viewModel = vm,
                                    onOpenReader = { mangaId, chapterId, page ->
                                        navController.navigate(ReaderRoute(mangaId, chapterId, page))
                                    },
                                    onOpenManga = { mangaId -> navController.navigate(MangaDetailRoute(mangaId)) },
                                    onOpenDrawer = openDrawer
                                )
                            }

                            composable<HistoryRoute> {
                                val vm: HistoryViewModel = viewModel(factory = HistoryViewModel.factory(container))
                                HistoryScreen(
                                    viewModel = vm,
                                    onOpenReader = { mangaId, chapterId, page ->
                                        navController.navigate(ReaderRoute(mangaId, chapterId, page))
                                    },
                                    onOpenManga = { mangaId -> navController.navigate(MangaDetailRoute(mangaId)) },
                                    onOpenDrawer = openDrawer
                                )
                            }

                            composable<DownloadsRoute> {
                                val vm: DownloadsViewModel = viewModel(factory = DownloadsViewModel.factory(container))
                                DownloadsScreen(
                                    viewModel = vm,
                                    onOpenReader = { mangaId, chapterId, page ->
                                        navController.navigate(ReaderRoute(mangaId, chapterId, page))
                                    },
                                    onBack = { navController.popBackStack() }
                                )
                            }

                            composable<RankingRoute> {
                                val vm: RankingViewModel = viewModel(factory = RankingViewModel.factory(container))
                                RankingScreen(
                                    viewModel = vm,
                                    onBack = { navController.popBackStack() },
                                    onOpenSettings = {
                                        navController.navigate(SettingsRoute) { launchSingleTop = true }
                                    }
                                )
                            }

                            composable<SettingsRoute> {
                                val vm: SettingsViewModel = viewModel(factory = SettingsViewModel.factory(container))
                                SettingsScreen(
                                    viewModel = vm,
                                    onOpenSourceManager = { navController.navigate(SourceManagerRoute) },
                                    onOpenLegal = { tab -> navController.navigate(LegalRoute(tab)) },
                                    onBack = { navController.popBackStack() }
                                )
                            }

                            composable<SourceManagerRoute> {
                                val vm: SourceManagerViewModel = viewModel(factory = SourceManagerViewModel.factory(container))
                                SourceManagerScreen(
                                    viewModel = vm,
                                    onBack = { navController.popBackStack() },
                                    onTestSource = { sourceId -> navController.navigate(SourceTesterRoute(sourceId)) },
                                    onOpenWebViewResolver = openWebViewResolver
                                )
                            }

                            composable<SourceTesterRoute> { entry ->
                                val route = entry.toRoute<SourceTesterRoute>()
                                val vm: SourceTesterViewModel = viewModel(
                                    key = "tester_${route.sourceId}",
                                    factory = SourceTesterViewModel.factory(container, route.sourceId)
                                )
                                SourceTesterScreen(
                                    viewModel = vm,
                                    onBack = { navController.popBackStack() },
                                    onOpenWebViewResolver = openWebViewResolver
                                )
                            }

                            composable<WebViewResolverRoute> { entry ->
                                val route = entry.toRoute<WebViewResolverRoute>()
                                WebViewResolverScreen(
                                    url = route.url,
                                    title = route.title,
                                    networkClient = container.networkClient,
                                    adBlockEngine = container.adBlockEngine,
                                    blockPopups = webViewBlockPopups,
                                    onDone = {
                                        navController.previousBackStackEntry?.savedStateHandle?.set(
                                            "webview_resolved_nonce",
                                            System.currentTimeMillis()
                                        )
                                        navController.popBackStack()
                                    },
                                    onBack = {
                                        navController.previousBackStackEntry?.savedStateHandle?.set(
                                            "webview_resolved_nonce",
                                            System.currentTimeMillis()
                                        )
                                        navController.popBackStack()
                                    }
                                )
                            }

                            composable<LegalRoute> { entry ->
                                val route = entry.toRoute<LegalRoute>()
                                LegalScreen(
                                    initialTab = route.initialTab,
                                    onBack = { navController.popBackStack() }
                                )
                            }

                            composable<MangaDetailRoute> { entry ->
                                val route = entry.toRoute<MangaDetailRoute>()
                                val vm: MangaDetailViewModel = viewModel(
                                    key = "detail_${route.mangaId}",
                                    factory = MangaDetailViewModel.factory(container, route.mangaId)
                                )
                                MangaDetailScreen(
                                    viewModel = vm,
                                    onBack = { navController.popBackStack() },
                                    onOpenReader = { mangaId, chapterId, startPage ->
                                        navController.navigate(ReaderRoute(mangaId, chapterId, startPage))
                                    },
                                    onMigratedToNewManga = { newMangaId ->
                                        navController.navigate(MangaDetailRoute(newMangaId)) {
                                            popUpTo<MangaDetailRoute> { inclusive = true }
                                        }
                                    },
                                    onOpenWebViewResolver = openWebViewResolver,
                                    onOpenSettings = {
                                        navController.navigate(SettingsRoute) { launchSingleTop = true }
                                    }
                                )
                            }

                            composable<ReaderRoute> { entry ->
                                val route = entry.toRoute<ReaderRoute>()
                                val vm: ReaderViewModel = viewModel(
                                    key = "reader_${route.mangaId}_${route.chapterId}",
                                    factory = ReaderViewModel.factory(
                                        container = container,
                                        mangaId = route.mangaId,
                                        chapterId = route.chapterId,
                                        startPage = route.startPage
                                    )
                                )
                                val webViewResolvedNonce by entry.savedStateHandle
                                    .getStateFlow("webview_resolved_nonce", 0L)
                                    .collectAsStateWithLifecycle()
                                LaunchedEffect(webViewResolvedNonce) {
                                    if (webViewResolvedNonce > 0L) {
                                        entry.savedStateHandle["webview_resolved_nonce"] = 0L
                                        vm.onWebViewChallengeResolved()
                                    }
                                }
                                ReaderScreen(
                                    viewModel = vm,
                                    volumeKeyEvents = volumeKeyEvents,
                                    onBack = { navController.popBackStack() },
                                    onOpenWebViewResolver = openWebViewResolver
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Mandatory First-Launch Legal Consent Dialog (temporarily yields while user reads full LegalScreen)
    if (settingsLoaded && !legalConsentAccepted && !isViewingLegal) {
        LegalConsentDialog(
            onAccept = {
                scope.launch { container.preferences.setLegalConsentAccepted(true) }
            },
            onReadFullSection = { tabIdx ->
                navController.navigate(LegalRoute(tabIdx))
            }
        )
    } else if (settingsLoaded && legalConsentAccepted) {
        AppUpdateDialog(
            state = updateDialogState,
            onConfirmUpdate = { availability ->
                container.appUpdateManager.startUpdate(availability, context)
            },
            onDismissLater = {
                container.appUpdateManager.dismissDialog()
            },
            onIgnoreVersion = { versionCode ->
                container.appUpdateManager.ignoreAppVersion(versionCode)
            },
            onCancelDownload = {
                container.appUpdateManager.cancelActiveDownloadAndDismiss()
            },
            onRetryInstall = {
                container.appUpdateManager.retryInstallReadyApk(context)
            }
        )
    }
}
