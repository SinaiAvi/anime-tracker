package com.example.animetracker

import android.app.Application
import com.example.animetracker.data.database.AnimeDatabase
import com.example.animetracker.data.network.AniListApi
import com.example.animetracker.data.notify.AiringChecker
import com.example.animetracker.data.notify.BackgroundChecks
import com.example.animetracker.data.notify.Notifier
import com.example.animetracker.data.pclink.HttpPcApi
import com.example.animetracker.data.pclink.PcLinkRepository
import com.example.animetracker.data.pclink.PcLinkStore
import com.example.animetracker.data.repository.AnimeRepositoryImpl
import com.example.animetracker.data.sync.AuthStore
import com.example.animetracker.data.sync.RetrofitAniListSyncApi
import com.example.animetracker.data.sync.SyncManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first

/** App-wide singletons (one database, one API client, one sync manager for all screens). */
class AppContainer(app: Application) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default +
        com.example.animetracker.CrashLog.guard(app, "appScope"))
    val database: AnimeDatabase = AnimeDatabase.getDatabase(app)
    val api: AniListApi = AniListApi.create()
    val repository = AnimeRepositoryImpl(api, database)
    val authStore = AuthStore(app)
    val syncManager = SyncManager(
        db = database,
        api = RetrofitAniListSyncApi(api),
        auth = authStore,
        mapMedia = { repository.mapMediaToAnime(it) },
        scope = appScope
    )

    /** The PC app (Video Capture) as this phone's server: downloaded marks, Download on PC, Play from PC. */
    val pcLinkStore = PcLinkStore(app)
    val pcLink = PcLinkRepository(pcLinkStore, HttpPcApi(), appScope)
    val airing = AiringChecker()
    /** Episodes copied from the PC to the phone (offline viewing). */
    val offline = com.example.animetracker.data.offline.OfflineStore(app)

    init {
        repository.onUserStateChanged = { syncManager.requestUpload() }
        pcLink.onFinished = { done ->
            if (pcLinkStore.notifyDownloads.first()) Notifier.pcDownloaded(app, done)
        }
        // background PC checks only while episodes you asked for are pending
        pcLink.onPending = { pending -> BackgroundChecks.watchRequests(app, pending) }
    }
}

class AnimeTrackerApp : Application() {
    /** This device's home-network prefixes ("192.168.1."), from its IPv4 addresses (Wi-Fi / cable). */
    fun localPrefixes(): List<String> = runCatching {
        val cm = getSystemService(android.net.ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        val nets = listOfNotNull(cm.activeNetwork) + cm.allNetworks.toList()
        nets.distinct().flatMap { cm.getLinkProperties(it)?.linkAddresses.orEmpty() }
            .mapNotNull { it.address as? java.net.Inet4Address }
            .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress && it.isSiteLocalAddress }
            .map { it.hostAddress!!.substringBeforeLast('.') + "." }
            .distinct()
    }.getOrDefault(emptyList())

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        container = AppContainer(this)
        container.pcLink.localPrefixes = { localPrefixes() }
        container.pcLink.screenHz = runCatching {
            getSystemService(android.hardware.display.DisplayManager::class.java)
                .getDisplay(android.view.Display.DEFAULT_DISPLAY).supportedModes.maxOf { it.refreshRate }
        }.getOrDefault(0f)
        runCatching {   // what the PC's 4K copies (HEVC) need: can this device play them?
            val hevc = android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).codecInfos
                .filter { !it.isEncoder && it.supportedTypes.any { t -> t.equals("video/hevc", true) } }
                .mapNotNull { runCatching { it.getCapabilitiesForType("video/hevc").videoCapabilities }.getOrNull() }
            container.pcLink.decodes4k = hevc.any { it.areSizeAndRateSupported(3840, 2160, 24.0) }
            container.pcLink.decodes4k144 = hevc.any { it.areSizeAndRateSupported(3840, 2160, 143.0) }
        }
        Notifier.createChannels(this)
        BackgroundChecks.schedule(this)
    }
}
