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
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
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
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.pcLink.screenHz = runCatching {
            getSystemService(android.hardware.display.DisplayManager::class.java)
                .getDisplay(android.view.Display.DEFAULT_DISPLAY).supportedModes.maxOf { it.refreshRate }
        }.getOrDefault(0f)
        Notifier.createChannels(this)
        BackgroundChecks.schedule(this)
    }
}
