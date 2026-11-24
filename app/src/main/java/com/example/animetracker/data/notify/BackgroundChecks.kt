package com.example.animetracker.data.notify

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.animetracker.AnimeTrackerApp
import com.example.animetracker.domain.model.WatchStatus
import kotlinx.coroutines.flow.first
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * Background work, only when needed:
 * - new episodes: ONE AniList check just before each announcement (08:00 and 20:00, an alarm -> [AiringWorker]);
 * - the PC: every ~30 min ONLY while episodes you asked for are pending ([PcRequestsWorker]) - it also sends
 *   requests made while the PC was off/asleep once it answers; with nothing asked, nothing runs.
 */
object BackgroundChecks {
    private const val PC_WORK = "pc-requests"
    private const val AIRING_WORK = "airing-check"

    fun schedule(context: Context) {
        try {
            WorkManager.getInstance(context).cancelUniqueWork("background-checks")   // the old every-30-min check
        } catch (e: Exception) {
            return   // WorkManager not available (unit tests)
        }
        scheduleNextAiring(context)
    }

    /** Next announcement time (08:00 or 20:00 local) after [nowMs]. */
    fun nextSlot(nowMs: Long, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): Long {
        val cal = Calendar.getInstance(zone)
        cal.timeInMillis = nowMs
        cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
        while (true) {
            cal.add(Calendar.HOUR_OF_DAY, 1)
            if (cal.get(Calendar.HOUR_OF_DAY) in AiringChecker.SLOTS && cal.timeInMillis > nowMs) return cal.timeInMillis
        }
    }

    /** Exact alarms allowed ("Alarms & reminders" in the app's Android settings)? */
    fun exactAllowed(context: Context): Boolean {
        val am = context.getSystemService(AlarmManager::class.java) ?: return false
        return android.os.Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
    }

    /** Exact when allowed, else inexact (Android may then run it up to ~1 h after 08:00 / 20:00). */
    fun scheduleNextAiring(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(context, 1, Intent(context, AiringAlarmReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val at = nextSlot(System.currentTimeMillis())
        try {
            if (exactAllowed(context)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    /** Asked-for episodes pending: check the PC every ~30 min in the background; none: stop. */
    fun watchRequests(context: Context, pending: Boolean) {
        try {
            val wm = WorkManager.getInstance(context)
            if (!pending) {
                wm.cancelUniqueWork(PC_WORK)
                return
            }
            val req = PeriodicWorkRequestBuilder<PcRequestsWorker>(30, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            wm.enqueueUniquePeriodicWork(PC_WORK, ExistingPeriodicWorkPolicy.KEEP, req)
        } catch (e: Exception) {
            // WorkManager not available (unit tests)
        }
    }

    fun runAiringCheck(context: Context) {
        val req = OneTimeWorkRequestBuilder<AiringWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(AIRING_WORK, ExistingWorkPolicy.KEEP, req)
    }

    /** New episodes of Watching shows since the last announcement -> notifications (at 08:00 / 20:00). */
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
        if (!AiringChecker.slotPassed(last, nowSec)) return   // not 08:00 / 20:00 yet (nothing to ask)
        val window = AiringChecker.window(last, nowSec) ?: return
        val watching = c.database.animeDao().getAllSavedAnime()
            .filter { it.watchStatus == WatchStatus.WATCHING.name }
            .map { it.aniListId }
        if (watching.isNotEmpty()) {
            val aired = c.airing.aired(watching, window.first, window.last)
            aired.groupBy { it.aniListId }.forEach { (id, eps) ->
                val ep = eps.maxBy { it.episode }
                Notifier.newEpisode(context, id, ep.title, ep.episode)
            }
        }
        store.setAiringCheckedUntil(nowSec)
    }
}

/** 08:00 / 20:00: run the new-episode check (when online) and set the next alarm. Also after a reboot. */
class AiringAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != android.app.AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        ) BackgroundChecks.runAiringCheck(context)
        BackgroundChecks.scheduleNextAiring(context)
    }
}

class AiringWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        return try {
            BackgroundChecks.checkAiring(applicationContext)
            Result.success()
        } catch (e: Exception) {
            if (runAttemptCount < 3) Result.retry() else Result.success()
        }
    }
}

/** While asked-for episodes are pending: sends queued requests, notifies finished ones, stops when none left. */
class PcRequestsWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = (applicationContext as AnimeTrackerApp).container
        if (c.pcLinkStore.requested().isEmpty() || c.pcLinkStore.currentConfig() == null) {
            BackgroundChecks.watchRequests(applicationContext, false)
            return Result.success()
        }
        runCatching { c.pcLink.refresh() }   // onFinished -> notification; onPending(false) -> stops this
        return Result.success()
    }
}
