package com.example.animetracker.data.notify

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.animetracker.AnimeTrackerApp
import com.example.animetracker.domain.model.WatchStatus
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/** Every ~30 minutes in the background: asks the PC what's downloaded; at 08:00 / 20:00 AniList what aired. */
class BackgroundCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = (applicationContext as AnimeTrackerApp).container
        runCatching { c.pcLink.refresh() }            // notifies finished downloads (onFinished)
        runCatching { BackgroundChecks.checkAiring(applicationContext) }
        return Result.success()
    }
}

object BackgroundChecks {
    private const val WORK = "background-checks"

    fun schedule(context: Context) {
        try {
            val req = PeriodicWorkRequestBuilder<BackgroundCheckWorker>(30, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
        } catch (e: Exception) {
            // WorkManager not available (unit tests)
        }
    }

    /** New episodes of Watching shows since the last announcement -> notifications, at 08:00 and 20:00. */
    suspend fun checkAiring(context: Context) {
        val c = (context.applicationContext as AnimeTrackerApp).container
        val store = c.pcLinkStore
        val nowSec = System.currentTimeMillis() / 1000
        if (!store.notifyEpisodes.first()) {
            store.setAiringCheckedUntil(nowSec)
            return
        }
        val last = store.airingCheckedUntil()
        if (last <= 0L) {                       // first run: from now on
            store.setAiringCheckedUntil(nowSec)
            return
        }
        if (!AiringChecker.slotPassed(last, nowSec)) return   // not 08:00 / 20:00 yet
        val window = AiringChecker.window(last, nowSec) ?: return
        val watching = c.database.animeDao().getAllSavedAnime()
            .filter { it.watchStatus == WatchStatus.WATCHING.name }
            .map { it.aniListId }
        if (watching.isNotEmpty()) {
            val aired = c.airing.aired(watching, window.first, window.last)
            aired.groupBy { it.aniListId }.forEach { (id, eps) ->
                val last = eps.maxBy { it.episode }
                Notifier.newEpisode(context, id, last.title, last.episode)
            }
        }
        store.setAiringCheckedUntil(nowSec)
    }
}
