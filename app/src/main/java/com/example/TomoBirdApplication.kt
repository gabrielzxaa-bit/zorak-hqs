package com.example

import android.app.Application
import android.content.Context
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.example.data.local.AppPreferences
import com.example.data.local.TomoBirdDatabase
import com.example.data.network.AdBlockEngine
import com.example.data.network.DnsProvider
import com.example.data.network.NetworkClient
import com.example.data.network.OffscreenWebViewExtractor
import com.example.data.ranking.RankingApiClient
import com.example.data.ranking.RankingSyncManager
import com.example.data.repository.MangaRepository
import com.example.data.repository.StorageManager
import com.example.data.sources.SourceRegistry
import com.example.data.update.AppUpdateManager
import com.example.worker.ChapterDownloadWorker
import com.example.worker.LibraryUpdateWorker
import com.example.worker.NotificationHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun launchBackgroundIo(block: suspend () -> Unit) {
        appScope.launch {
            runCatching { block() }
                .onFailure { if (it is CancellationException) throw it }
        }
    }

    @Volatile
    var currentPreferredLanguage: String = "pt-br"
        private set

    @Volatile
    var currentAllowAdultContent: Boolean = false
        private set

    private val _selectedExploreSourceId = MutableStateFlow<String?>(null)
    val selectedExploreSourceId: StateFlow<String?> = _selectedExploreSourceId.asStateFlow()

    private val _exploreSourceRequests = MutableSharedFlow<String>(
        replay = 0,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val exploreSourceRequests: SharedFlow<String> = _exploreSourceRequests.asSharedFlow()

    fun setSelectedExploreSourceId(sourceId: String?) {
        _selectedExploreSourceId.value = sourceId
    }

    fun requestExploreSource(sourceId: String) {
        _selectedExploreSourceId.value = sourceId
        _exploreSourceRequests.tryEmit(sourceId)
    }

    private val blockedCountPersistTrigger = MutableSharedFlow<Long>(
        replay = 0,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    val database: TomoBirdDatabase = TomoBirdDatabase.getInstance(context)
    val preferences: AppPreferences = AppPreferences(context)
    val adBlockEngine: AdBlockEngine = AdBlockEngine(
        onBlockedCountPersisted = { newCount ->
            blockedCountPersistTrigger.tryEmit(newCount)
        }
    )
    val networkClient: NetworkClient = NetworkClient(
        adBlockEngine = adBlockEngine,
        initialDnsProvider = DnsProvider.ADGUARD_DEFAULT
    ).also { client ->
        client.webViewHtmlFetcher = OffscreenWebViewExtractor(
            context = appContext,
            networkClient = client,
            adBlockEngine = adBlockEngine
        )
    }
    val storageManager: StorageManager = StorageManager(context)
    val sourceRegistry: SourceRegistry = SourceRegistry(
        context = context,
        sourceConfigDao = database.sourceConfigDao(),
        networkClient = networkClient,
        preferredLanguageProvider = { currentPreferredLanguage },
        allowAdultContentProvider = { currentAllowAdultContent }
    )
    val rankingApiClient: RankingApiClient = RankingApiClient(networkClient)
    val rankingSyncManager: RankingSyncManager = RankingSyncManager(
        preferences = preferences,
        rankingReadEventDao = database.rankingReadEventDao(),
        apiClient = rankingApiClient
    )
    val repository: MangaRepository = MangaRepository(
        context = context,
        db = database,
        sourceRegistry = sourceRegistry,
        storageManager = storageManager,
        preferences = preferences
    )
    val backupManager: com.example.data.repository.BackupManager = com.example.data.repository.BackupManager(
        context = context,
        db = database,
        preferences = preferences,
        sourceRegistry = sourceRegistry,
        repository = repository
    )
    val appUpdateManager: AppUpdateManager = AppUpdateManager(
        context = context,
        preferences = preferences,
        networkClient = networkClient,
        sourceRegistry = sourceRegistry,
        adBlockEngine = adBlockEngine
    )

    init {
        NotificationHelper.createChannels(context)
        appScope.launch {
            adBlockEngine.initializeFromDisk(context)
        }
        appScope.launch {
            sourceRegistry.initialize()
        }
        appScope.launch {
            runCatching { preferences.ensureRankingIdentity() }
                .onFailure { if (it is CancellationException) throw it }
        }
        appScope.launch {
            blockedCountPersistTrigger.collectLatest { count ->
                if (count > 0L) {
                    delay(750L)
                }
                runCatching { preferences.setAdBlockBlockedCount(count) }
                    .onFailure { if (it is CancellationException) throw it }
            }
        }
        appScope.launch {
            var syncedInitialBlockedCount = false
            var lastScheduledUpdateInterval: Int? = null
            var lastScheduledUpdateWifiOnly: Boolean? = null
            var lastDownloadWifiOnly: Boolean? = null
            preferences.settingsFlow.collectLatest { settings ->
                currentPreferredLanguage = settings.preferredLanguage
                currentAllowAdultContent = settings.allowAdultContent
                networkClient.userAgent = settings.globalUserAgent

                // Live AdBlock & DNS synchronization
                adBlockEngine.isEnabled = settings.adBlockEnabled
                adBlockEngine.updateUserRules(
                    whitelist = settings.adBlockWhitelist,
                    blacklist = settings.adBlockBlacklist
                )
                if (!syncedInitialBlockedCount) {
                    adBlockEngine.syncPersistedBlockedCount(settings.adBlockBlockedCount)
                    syncedInitialBlockedCount = true
                }
                networkClient.configureDns(
                    provider = settings.dnsProvider,
                    customDohUrl = settings.customDohUrl
                )

                // Only reschedule periodic WorkManager job when interval or Wi-Fi constraint changes
                if (lastScheduledUpdateInterval != settings.updateIntervalHours ||
                    lastScheduledUpdateWifiOnly != settings.updateWifiOnly
                ) {
                    lastScheduledUpdateInterval = settings.updateIntervalHours
                    lastScheduledUpdateWifiOnly = settings.updateWifiOnly
                    runCatching {
                        LibraryUpdateWorker.schedule(
                            context = context,
                            intervalHours = settings.updateIntervalHours,
                            wifiOnly = settings.updateWifiOnly
                        )
                    }.onFailure { if (it is CancellationException) throw it }
                }

                // If user changed download Wi-Fi policy while tasks are queued, update worker constraints
                if (lastDownloadWifiOnly != null && lastDownloadWifiOnly != settings.downloadWifiOnly) {
                    if (database.downloadDao().hasQueuedOrRunningTasks()) {
                        runCatching {
                            ChapterDownloadWorker.enqueue(
                                context = context,
                                wifiOnly = settings.downloadWifiOnly,
                                replaceExisting = true
                            )
                        }.onFailure { if (it is CancellationException) throw it }
                    }
                }
                lastDownloadWifiOnly = settings.downloadWifiOnly
            }
        }
    }
}

class TomoBirdApplication : Application(), ImageLoaderFactory {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .okHttpClient { container.networkClient.okHttpClient }
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.20)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("coil_image_cache"))
                    .maxSizeBytes(150L * 1024 * 1024)
                    .build()
            }
            .respectCacheHeaders(false)
            .crossfade(true)
            .build()
    }
}
