package com.example.animetracker.data.pclink

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class PcEpisodeFile(val size: Long, val name: String)

/** An episode the PC is working on: "line" (waiting), "chrome" (trying servers), "downloading". */
data class PcBusy(val aniListId: Int, val episode: Int, val state: String, val progress: Double?)

data class PcDownloaded(
    val shows: Map<Int, Map<Int, PcEpisodeFile>>,
    val busy: List<PcBusy>
)

data class PcDownloadResult(
    val ok: Boolean,
    val asked: List<Int>,
    val onPc: List<Int>,
    val waiting: List<Int>,
    val notOut: List<Int>,
    val message: String,
    /** The PC was off: kept on the phone, sent when the PC answers. */
    val queued: Boolean = false
)

data class PcHistoryItem(val time: Long, val label: String, val text: String, val ok: Boolean)

data class PcStatus(
    val paused: Boolean,
    val chromeSeenAgo: Long?,
    val inChrome: List<String>,
    val line: List<String>,
    val history: List<PcHistoryItem>
)

/** Where an episode's file was stopped last (on the PC or the phone); [updated] = unix seconds. */
data class PcPosition(val posSec: Double, val durSec: Double, val updated: Long, val watched: Boolean)

/** The exact aniplus page for an episode (exact = /episode/<n>, else the search page; url "" = not out yet). */
data class PcEpisodeLink(val url: String, val exact: Boolean, val message: String)

/** Intro / recap / credits (seconds), from AniSkip through the PC. */
data class PcSegment(val type: String, val start: Double, val end: Double)

class PcLinkException(message: String, val unauthorized: Boolean = false) : IOException(message)

/** The PC app's phone API (Video Capture `app/phone_link.py`). */
interface PcApi {
    suspend fun hello(base: String, token: String): String
    suspend fun downloaded(base: String, token: String): PcDownloaded
    suspend fun status(base: String, token: String): PcStatus
    suspend fun download(base: String, token: String, aniListId: Int, episodes: List<Int>, season: Boolean,
                         title: String): PcDownloadResult
    suspend fun position(base: String, token: String, aniListId: Int, episode: Int): PcPosition =
        PcPosition(0.0, 0.0, 0, false)
    suspend fun setPosition(base: String, token: String, aniListId: Int, episode: Int, posSec: Double, durSec: Double,
                            final: Boolean) {}
    suspend fun link(base: String, token: String, aniListId: Int, episode: Int): PcEpisodeLink =
        PcEpisodeLink("", false, "")
    suspend fun intro(base: String, token: String, aniListId: Int, episode: Int, lengthSec: Double): List<PcSegment> =
        emptyList()
}

class HttpPcApi(client: OkHttpClient = OkHttpClient()) : PcApi {
    // home network / Tailscale: an unreachable address should fail fast, the other one is tried next
    private val http = client.newBuilder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private suspend fun call(base: String, token: String, path: String, body: JSONObject? = null): JSONObject =
        withContext(Dispatchers.IO) {
            val builder = Request.Builder().url(base + path).header("Authorization", "Bearer $token")
            if (body != null) builder.post(body.toString().toRequestBody("application/json".toMediaType()))
            http.newCall(builder.build()).execute().use { r ->
                val text = r.body?.string().orEmpty()
                val json = try { JSONObject(text) } catch (e: Exception) { JSONObject() }
                when {
                    r.code == 401 -> throw PcLinkException("The PC refused the pairing code - scan the QR code again.", true)
                    r.code == 429 -> throw PcLinkException("Too many wrong codes - the PC waits 10 minutes.", true)
                    r.code == 400 && json.has("message") -> json
                    !r.isSuccessful -> throw PcLinkException(json.optString("error").ifBlank { "PC error ${r.code}" })
                    else -> json
                }
            }
        }

    override suspend fun hello(base: String, token: String): String {
        val j = call(base, token, "/api/hello")
        if (j.optString("app") != "video-capture") throw PcLinkException("That address isn't the Video Capture app.")
        return j.optString("name", "PC")
    }

    override suspend fun downloaded(base: String, token: String) = parseDownloaded(call(base, token, "/api/downloaded"))

    override suspend fun status(base: String, token: String) = parseStatus(call(base, token, "/api/status"))

    override suspend fun download(base: String, token: String, aniListId: Int, episodes: List<Int>, season: Boolean,
                                  title: String): PcDownloadResult {
        val body = JSONObject().put("id", aniListId).put("title", title)
        if (season) body.put("season", true)
        body.put("episodes", JSONArray(episodes))
        return parseDownloadResult(call(base, token, "/api/download", body))
    }

    override suspend fun position(base: String, token: String, aniListId: Int, episode: Int): PcPosition {
        val j = call(base, token, "/api/position/$aniListId/$episode")
        return PcPosition(j.optDouble("pos", 0.0), j.optDouble("dur", 0.0), j.optLong("updated"), j.optBoolean("watched"))
    }

    override suspend fun setPosition(base: String, token: String, aniListId: Int, episode: Int, posSec: Double,
                                     durSec: Double, final: Boolean) {
        call(base, token, "/api/position", JSONObject().put("id", aniListId).put("ep", episode)
            .put("pos", posSec).put("dur", durSec).put("final", final))
    }

    override suspend fun link(base: String, token: String, aniListId: Int, episode: Int): PcEpisodeLink {
        val j = call(base, token, "/api/link/$aniListId/$episode")
        return PcEpisodeLink(j.optString("url"), j.optBoolean("exact"), j.optString("message"))
    }

    override suspend fun intro(base: String, token: String, aniListId: Int, episode: Int, lengthSec: Double) =
        parseSegments(call(base, token, "/api/intro/$aniListId/$episode?len=${lengthSec.toInt()}"))

    companion object {
        fun parseSegments(j: JSONObject): List<PcSegment> {
            val a = j.optJSONArray("segments") ?: return emptyList()
            return (0 until a.length()).mapNotNull { k ->
                a.optJSONObject(k)?.let { PcSegment(it.optString("type"), it.optDouble("start"), it.optDouble("end")) }
            }.filter { it.end > it.start }
        }

        private fun ints(a: JSONArray?): List<Int> = if (a == null) emptyList() else (0 until a.length()).map { a.optInt(it) }

        fun parseDownloaded(j: JSONObject): PcDownloaded {
            val shows = mutableMapOf<Int, Map<Int, PcEpisodeFile>>()
            val s = j.optJSONObject("shows") ?: JSONObject()
            for (id in s.keys()) {
                val eps = s.optJSONObject(id) ?: continue
                val row = mutableMapOf<Int, PcEpisodeFile>()
                for (ep in eps.keys()) {
                    val f = eps.optJSONObject(ep) ?: continue
                    row[ep.toIntOrNull() ?: continue] = PcEpisodeFile(f.optLong("size"), f.optString("name"))
                }
                id.toIntOrNull()?.let { if (row.isNotEmpty()) shows[it] = row }
            }
            val busy = mutableListOf<PcBusy>()
            val b = j.optJSONArray("busy") ?: JSONArray()
            for (k in 0 until b.length()) {
                val o = b.optJSONObject(k) ?: continue
                if (o.isNull("id") || o.isNull("ep")) continue
                busy += PcBusy(o.optInt("id"), o.optInt("ep"), o.optString("state"),
                    if (o.isNull("progress")) null else o.optDouble("progress"))
            }
            return PcDownloaded(shows, busy)
        }

        fun parseDownloadResult(j: JSONObject) = PcDownloadResult(
            ok = j.optBoolean("ok"),
            asked = ints(j.optJSONArray("asked")),
            onPc = ints(j.optJSONArray("onPc")),
            waiting = ints(j.optJSONArray("waiting")),
            notOut = ints(j.optJSONArray("notOut")),
            message = j.optString("message")
        )

        fun parseStatus(j: JSONObject): PcStatus {
            fun labels(a: JSONArray?) = if (a == null) emptyList() else
                (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("label") }
            val h = j.optJSONArray("history") ?: JSONArray()
            return PcStatus(
                paused = j.optBoolean("paused"),
                chromeSeenAgo = if (j.isNull("chromeSeenAgo")) null else j.optLong("chromeSeenAgo"),
                inChrome = labels(j.optJSONArray("inChrome")),
                line = labels(j.optJSONArray("line")),
                history = (0 until h.length()).mapNotNull { k ->
                    h.optJSONObject(k)?.let { PcHistoryItem(it.optLong("time"), it.optString("label"),
                        it.optString("text"), it.optBoolean("ok")) }
                }
            )
        }
    }
}
