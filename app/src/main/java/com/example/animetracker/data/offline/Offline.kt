package com.example.animetracker.data.offline

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.R
import com.example.animetracker.AnimeTrackerApp
import com.example.animetracker.data.notify.Notifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

/**
 * Episodes copied from the PC to the phone, to watch without the PC / internet. Files live in the app's own
 * folder (no storage permission): `<aniListId>_<episode>.<ext>`; `.part` while copying (resumed with Range).
 * No database: the folder is the index.
 */
class OfflineStore(private val dir: File) {
    constructor(context: Context) : this(File(context.getExternalFilesDir(null) ?: context.filesDir, "offline"))

    data class Copying(val done: Long, val total: Long)

    private val _saved = MutableStateFlow<Map<Int, Map<Int, File>>>(emptyMap())
    /** aniListId -> episode -> file on the phone. */
    val saved: StateFlow<Map<Int, Map<Int, File>>> = _saved.asStateFlow()
    private val _copying = MutableStateFlow<Map<Pair<Int, Int>, Copying>>(emptyMap())
    val copying: StateFlow<Map<Pair<Int, Int>, Copying>> = _copying.asStateFlow()

    /** Why the last copy failed (shown in the app), null = fine. */
    val lastError = MutableStateFlow<String?>(null)

    init { refresh() }

    fun refresh() {
        dir.mkdirs()
        val out = mutableMapOf<Int, MutableMap<Int, File>>()
        for (f in dir.listFiles().orEmpty()) {
            if (f.name.endsWith(".part") || f.name.endsWith(".etag")) continue
            val (id, ep) = parse(f.name) ?: continue
            out.getOrPut(id) { mutableMapOf() }[ep] = f
        }
        _saved.value = out
    }

    fun file(id: Int, ep: Int): File? = _saved.value[id]?.get(ep)?.takeIf { it.exists() }

    fun partFile(id: Int, ep: Int, ext: String) = File(dir, "${id}_$ep.$ext.part")
    fun finalFile(id: Int, ep: Int, ext: String) = File(dir, "${id}_$ep.$ext")

    fun setCopying(id: Int, ep: Int, c: Copying?) {
        _copying.value = if (c == null) _copying.value - (id to ep) else _copying.value + ((id to ep) to c)
    }

    fun delete(id: Int, ep: Int) {
        dir.listFiles().orEmpty().filter { parse(it.name.removeSuffix(".etag").removeSuffix(".part")) == (id to ep) }.forEach { it.delete() }
        refresh()
    }

    fun deleteAll() {
        dir.listFiles().orEmpty().forEach { it.delete() }
        refresh()
    }

    fun usedBytes(): Long = dir.listFiles().orEmpty().sumOf { it.length() }

    companion object {
        fun parse(name: String): Pair<Int, Int>? {
            val m = Regex("^(\\d+)_(\\d+)\\.[A-Za-z0-9]{2,5}$").find(name) ?: return null
            return m.groupValues[1].toInt() to m.groupValues[2].toInt()
        }

        fun ext(pcName: String?): String =
            pcName?.substringAfterLast('.', "")?.lowercase()?.takeIf { it.matches(Regex("[a-z0-9]{2,5}")) } ?: "mkv"

        private const val NOTIF_CHANNEL = Notifier.CHANNEL_PC

        fun save(context: Context, id: Int, ep: Int, title: String, ext: String) {
            val req = OneTimeWorkRequestBuilder<OfflineCopyWorker>()
                .setInputData(workDataOf("id" to id, "ep" to ep, "title" to title, "ext" to ext))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("offline-$id-$ep", ExistingWorkPolicy.REPLACE, req)   // a press restarts a waiting retry (resumes)
        }

        fun cancel(context: Context, id: Int, ep: Int) {
            WorkManager.getInstance(context).cancelUniqueWork("offline-$id-$ep")
        }

        fun notification(context: Context, title: String, text: String, done: Long, total: Long) =
            NotificationCompat.Builder(context, NOTIF_CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(title)
                .setContentText(text)
                .setOnlyAlertOnce(true)
                .setOngoing(total > 0 && done < total)
                .setProgress(if (total > 0) 1000 else 0, if (total > 0) (done * 1000 / total).toInt() else 0,
                    total <= 0)
                .build()
    }
}

/** Copies one episode from the PC (resumes a broken copy with an HTTP Range request). */
class OfflineCopyWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = (applicationContext as AnimeTrackerApp).container
        val id = inputData.getInt("id", 0)
        val ep = inputData.getInt("ep", 0)
        val title = inputData.getString("title") ?: ""
        val ext = inputData.getString("ext") ?: "mkv"
        val store = c.offline
        if (store.file(id, ep) != null) return Result.success()
        if (!c.pcLink.state.value.connected) c.pcLink.refresh()
        val url = c.pcLink.fileUrl(id, ep) ?: return Result.failure()
        val token = c.pcLink.token() ?: return Result.failure()
        val part = store.partFile(id, ep, ext)
        val label = "$title - episode $ep"
        android.util.Log.i("OfflineCopy", "saving $id/$ep from $url (attempt $runAttemptCount)")
        store.lastError.value = null
        setForegroundSafe(label, "Saving to the phone…", 0, 0)
        return try {
            withContext(Dispatchers.IO) {
                val http = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
                val have = if (part.exists()) part.length() else 0L
                val tagFile = java.io.File(part.path + ".etag")
                val tag = if (have > 0 && tagFile.exists()) tagFile.readText() else ""
                val req = Request.Builder().url(url).header("Authorization", "Bearer $token")
                    .apply { if (have > 0) header("Range", "bytes=$have-") }
                    .apply { if (tag.isNotEmpty()) header("If-Range", tag) }.build()
                http.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) throw java.io.IOException("PC answered ${r.code}")
                    r.header("ETag")?.let { tagFile.writeText(it) } ?: tagFile.delete()
                    val append = r.code == 206
                    val start = if (append) have else 0L
                    val total = start + (r.body?.contentLength() ?: -1L).coerceAtLeast(0L)
                    FileOutputStream(part, append).use { out ->
                        val input = r.body!!.byteStream()
                        val buf = ByteArray(256 * 1024)
                        var done = start
                        var last = 0L
                        while (true) {
                            if (isStopped) throw java.io.IOException("stopped")
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            if (System.currentTimeMillis() - last > 1000) {
                                last = System.currentTimeMillis()
                                store.setCopying(id, ep, OfflineStore.Copying(done, total))
                                setForegroundSafe(label, "Saving to the phone: ${done * 100 / maxOf(total, 1)}%", done, total)
                            }
                        }
                    }
                }
            }
            part.renameTo(store.finalFile(id, ep, ext))
            java.io.File(part.path + ".etag").delete()
            store.setCopying(id, ep, null)
            store.refresh()
            Notifier.offlineSaved(applicationContext, id, label)
            Result.success()
        } catch (e: Throwable) {
            android.util.Log.w("OfflineCopy", "saving $id/$ep failed (attempt $runAttemptCount)", e)
            store.setCopying(id, ep, null)
            store.lastError.value = "Couldn't save episode $ep: ${e.javaClass.simpleName} ${e.message ?: ""}".trim()
            if (isStopped) Result.failure() else if (runAttemptCount < 5) Result.retry() else Result.failure()
        }
    }

    private suspend fun setForegroundSafe(title: String, text: String, done: Long, total: Long) {
        val n = OfflineStore.notification(applicationContext, title, text, done, total)
        val info = if (Build.VERSION.SDK_INT >= 29)
            ForegroundInfo(3_000_000 + (inputData.getInt("id", 0) % 100_000), n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(3_000_000 + (inputData.getInt("id", 0) % 100_000), n)
        runCatching { setForeground(info) }
    }
}
