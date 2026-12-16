package com.example

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import com.example.ui.screens.details.MangaDetailScreen
import com.example.ui.screens.details.MangaDetailViewModel
import com.example.ui.screens.downloads.DownloadsScreen
import com.example.ui.screens.downloads.DownloadsViewModel
import com.example.ui.screens.explore.ExploreScreen
import com.example.ui.screens.explore.ExploreViewModel
import com.example.ui.screens.legal.LegalConsentDialog
import com.example.ui.screens.legal.LegalScreen
import com.example.ui.screens.legal.SupportDeveloperScreen
import com.example.ui.screens.library.LibraryScreen
import com.example.ui.screens.library.LibraryViewModel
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
@Serializable data object DownloadsRoute
@Serializable data object SettingsRoute
@Serializable data object SourceManagerRoute
@Serializable data class SourceTesterRoute(val sourceId: String)
@Serializable data class WebViewResolverRoute(val url: String, val title: String = "Resolver Cloudflare")
@Serializable data class LegalRoute(val initialTab: Int = 0)
@Serializable data object SupportDeveloperRoute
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
                ZorakHqsAppRoot(
                    container = container,
                    settingsLoaded = settings != null,
                    legalConsentAccepted = resolvedSettings.legalConsentAccepted,
                    webViewBlockPopups = resolvedSettings.webViewBlockPopups,
                    volumeKeyEvents = _volumeKeyEvents.asSharedFlow(),
                    pendingTabNavigation = _pendingTabNavigation.asStateFlow(),
                    onPendingTabConsumed = { _pendingTabNavigation.value = null },
                    onReaderVisibilityChanged = { active -> isReaderActive = active }
                )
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
    legalConsentAccepted: Boolean,
    webViewBlockPopups: Boolean,
    volumeKeyEvents: SharedFlow<VolumeKeyAction>,
    pendingTabNavigation: StateFlow<String?>,
    onPendingTabConsumed: () -> Unit,
    onReaderVisibilityChanged: (Boolean) -> Unit
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDest = backStackEntry?.destination
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val updateDialogState by container.appUpdateManager.dialogState.collectAsStateWithLifecycle()

    LaunchedEffect(settingsLoaded, legalConsentAccepted) {
        if (settingsLoaded && legalConsentAccepted) {
            container.appUpdateManager.checkOnAppStartIfEnabled()
        }
    }

    val activeDownloads by container.repository.downloadsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val activeDownloadCount = activeDownloads.count {
        it.status == DownloadStatus.DOWNLOADING.name || it.status == DownloadStatus.QUEUED.name
    }

    val tabs = listOf(
        TopLevelTab(LibraryRoute, "Biblioteca", Icons.Filled.Bookmarks, Icons.Outlined.Bookmarks, "nav_library"),
        TopLevelTab(ExploreRoute, "Explorar", Icons.Filled.Explore, Icons.Outlined.Explore, "nav_explore"),
        TopLevelTab(UpdatesRoute, "Atualizações", Icons.Filled.History, Icons.Outlined.History, "nav_updates"),
        TopLevelTab(DownloadsRoute, "Downloads", Icons.Filled.Download, Icons.Outlined.Download, "nav_downloads"),
        TopLevelTab(SettingsRoute, "Ajustes", Icons.Filled.Settings, Icons.Outlined.Settings, "nav_settings")
    )

    val isTopLevel = currentDest?.let { dest ->
        dest.hasRoute<LibraryRoute>() ||
            dest.hasRoute<ExploreRoute>() ||
            dest.hasRoute<UpdatesRoute>() ||
            dest.hasRoute<DownloadsRoute>() ||
            dest.hasRoute<SettingsRoute>()
    } ?: true

    val isReader = currentDest?.hasRoute<ReaderRoute>() == true
    val isViewingLegal = currentDest?.hasRoute<LegalRoute>() == true
    SideEffect {
        onReaderVisibilityChanged(isReader)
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

    val pendingTab by pendingTabNavigation.collectAsStateWithLifecycle()
    LaunchedEffect(pendingTab) {
        when (pendingTab) {
            NotificationHelper.TAB_UPDATES -> {
                navigateToTab(UpdatesRoute)
                onPendingTabConsumed()
            }
            NotificationHelper.TAB_DOWNLOADS -> {
                navigateToTab(DownloadsRoute)
                onPendingTabConsumed()
            }
        }
    }

    val openWebViewResolver: (String, String) -> Unit = { url, title ->
        navController.navigate(WebViewResolverRoute(url = url, title = title))
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                if (isTopLevel && !useNavRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    ) {
                        tabs.forEach { tab ->
                            val selected = currentDest?.hasRoute(tab.route::class) == true
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateToTab(tab.route) },
                                icon = {
                                    if (tab.route is DownloadsRoute && activeDownloadCount > 0) {
                                        BadgedBox(
                                            badge = {
                                                Badge(
                                                    containerColor = MaterialTheme.colorScheme.tertiary,
                                                    contentColor = MaterialTheme.colorScheme.onTertiary
                                                ) {
                                                    Text(activeDownloadCount.toString())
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
                                label = {
                                    Text(
                                        text = tab.label,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    selectedTextColor = MaterialTheme.colorScheme.tertiary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                modifier = Modifier.testTag(tab.tag)
                            )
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
                                    if (tab.route is DownloadsRoute && activeDownloadCount > 0) {
                                        BadgedBox(
                                            badge = {
                                                Badge(
                                                    containerColor = MaterialTheme.colorScheme.tertiary,
                                                    contentColor = MaterialTheme.colorScheme.onTertiary
                                                ) {
                                                    Text(activeDownloadCount.toString())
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
                                onNavigateExplore = { navigateToTab(ExploreRoute) }
                            )
                        }

                        composable<ExploreRoute> {
                            val vm: ExploreViewModel = viewModel(factory = ExploreViewModel.factory(container))
                            ExploreScreen(
                                viewModel = vm,
                                onOpenManga = { mangaId -> navController.navigate(MangaDetailRoute(mangaId)) },
                                onOpenSourceManager = { navController.navigate(SourceManagerRoute) },
                                onOpenWebViewResolver = openWebViewResolver
                            )
                        }

                        composable<UpdatesRoute> {
                            val vm: UpdatesHistoryViewModel = viewModel(factory = UpdatesHistoryViewModel.factory(container))
                            UpdatesHistoryScreen(
                                viewModel = vm,
                                onOpenReader = { mangaId, chapterId, page ->
                                    navController.navigate(ReaderRoute(mangaId, chapterId, page))
                                },
                                onOpenManga = { mangaId -> navController.navigate(MangaDetailRoute(mangaId)) }
                            )
                        }

                        composable<DownloadsRoute> {
                            val vm: DownloadsViewModel = viewModel(factory = DownloadsViewModel.factory(container))
                            DownloadsScreen(
                                viewModel = vm,
                                onOpenReader = { mangaId, chapterId, page ->
                                    navController.navigate(ReaderRoute(mangaId, chapterId, page))
                                }
                            )
                        }

                        composable<SettingsRoute> {
                            val vm: SettingsViewModel = viewModel(factory = SettingsViewModel.factory(container))
                            SettingsScreen(
                                viewModel = vm,
                                onOpenSourceManager = { navController.navigate(SourceManagerRoute) },
                                onOpenLegal = { tab -> navController.navigate(LegalRoute(tab)) },
                                onOpenSupport = { navController.navigate(SupportDeveloperRoute) }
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
                                onDone = { navController.popBackStack() },
                                onBack = { navController.popBackStack() }
                            )
                        }

                        composable<LegalRoute> { entry ->
                            val route = entry.toRoute<LegalRoute>()
                            LegalScreen(
                                initialTab = route.initialTab,
                                onBack = { navController.popBackStack() }
                            )
                        }

                        composable<SupportDeveloperRoute> {
                            SupportDeveloperScreen(
                                preferences = container.preferences,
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
                                onOpenWebViewResolver = openWebViewResolver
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
