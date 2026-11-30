package com.example.animetracker

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.CoroutineExceptionHandler
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Robustness: unexpected errors are written to `files/crash_log.txt` (newest last, ~64 KB kept) so they can be
 * read later (`adb shell run-as com.aistudio.animetracker.bhkjpz cat files/crash_log.txt`), and background work
 * runs under [guard] - an error there shows a short message instead of closing the app.
 */
object CrashLog {
    private const val FILE = "crash_log.txt"
    private const val MAX = 64 * 1024

    fun record(context: Context, e: Throwable, where: String = "") {
        Log.e("AnimeTracker", "error $where", e)
        runCatching {
            val f = File(context.filesDir, FILE)
            val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            val text = (if (f.exists()) f.readText() else "") +
                "\n=== $stamp $where\n" + Log.getStackTraceString(e)
            f.writeText(if (text.length > MAX) text.takeLast(MAX) else text)
        }
    }

    fun read(context: Context): String = runCatching { File(context.filesDir, FILE).readText() }.getOrDefault("")

    /** Logs crashes that still happen (then lets Android close the app as usual). */
    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            record(app, e, "CRASH on ${t.name}")
            previous?.uncaughtException(t, e)
        }
    }

    /** For coroutines: log, tell the user (if [say] is given), keep the app running. */
    fun guard(context: Context, where: String, say: ((String) -> Unit)? = null) =
        CoroutineExceptionHandler { _, e ->
            record(context.applicationContext, e, where)
            say?.invoke("Something went wrong (${e.javaClass.simpleName}${e.message?.let { ": " + it.take(80) } ?: ""}) - the app kept running.")
        }
}

/** startActivity that never crashes: a page that doesn't exist on this device (TVs: no browser, fewer settings). */
fun Context.openSafely(intent: Intent, whenMissing: String = "This device can't open that.") {
    try {
        if (this !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(this, whenMissing, Toast.LENGTH_LONG).show()
    } catch (e: SecurityException) {
        Toast.makeText(this, whenMissing, Toast.LENGTH_LONG).show()
    }
}
