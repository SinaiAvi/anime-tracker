package com.example.animetracker

import android.app.Application
import com.example.animetracker.data.database.AnimeDatabase
import com.example.animetracker.data.network.AniListApi
import com.example.animetracker.data.repository.AnimeRepositoryImpl
import com.example.animetracker.data.sync.AuthStore
import com.example.animetracker.data.sync.RetrofitAniListSyncApi
import com.example.animetracker.data.sync.SyncManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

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

    init {
        repository.onUserStateChanged = { syncManager.requestUpload() }
    }
}

class AnimeTrackerApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
