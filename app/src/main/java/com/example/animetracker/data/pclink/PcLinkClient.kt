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

/** An episode file on the PC; [copies] = its 4K copies there (engine "fast" / "best" / "smooth" -> bytes). */
data class PcEpisodeFile(val size: Long, val name: String, val copies: Map<String, Long> = emptyMap())

/** An episode the PC is working on: "line" (waiting), "chrome" (trying servers), "downloading". */
data class PcBusy(val aniListId: Int, val episode: Int, val state: String, val progress: Double?)

data class PcDownloaded(
    val shows: Map<Int, Map<Int, PcEpisodeFile>>,
    val busy: List<PcBusy>,
    /** The PC's "play the 4K copy when there is one" setting. */
    val play4k: Boolean = true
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

/** A Video Capture PC found on this network (a TV has no camera for the QR code). */
data class PcFound(val host: String, val port: Int, val name: String)

/** A pairing request's state on the PC: waiting / denied / expired / ok (+ the pc-link, once). */
data class PcPairState(val state: String, val link: String?)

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
                            final: Boolean, who: String = "", at: Long = 0L) {}
    /** The household's names (the PC's Netflix profiles, same-name ones as one) for the TV's "Who's watching?". */
    suspend fun profiles(base: String, token: String): List<String> = emptyList()
    /** A torrent link: the PC checks that it's free to share and downloads it. Returns what it says. */
    suspend fun sendLink(base: String, token: String, link: String): String = throw PcLinkException("not supported")
    /** Videos on the PC that can be deleted / delete those (by id). */
    suspend fun cleanList(base: String, token: String): PcCleanList = PcCleanList(emptyList(), emptyList())
    suspend fun clean(base: String, token: String, ids: List<String>, onlyCopies: Boolean, forever: Boolean): PcCleanResult =
        throw PcLinkException("not supported")
    suspend fun link(base: String, token: String, aniListId: Int, episode: Int): PcEpisodeLink =
        PcEpisodeLink("", false, "")
    suspend fun intro(base: String, token: String, aniListId: Int, episode: Int, lengthSec: Double): List<PcSegment> =
        emptyList()
    /** No code: "is a Video Capture PC there?" -> its name, or null. Short timeout (network scan). */
    suspend fun ping(base: String): String? = null
    /** No code: ask the PC to link this device (the PC shows "Allow?") -> request id. */
    suspend fun pairRequest(base: String, device: String): String = throw PcLinkException("not supported")
    suspend fun pairState(base: String, request: String): PcPairState = PcPairState("expired", null)
    /** The PC's AniList sign-in token (null = the PC isn't signed in). */
    suspend fun anilistToken(base: String, token: String): String? = null
}

class HttpPcApi(client: OkHttpClient = OkHttpClient()) : PcApi {
    // home network / Tailscale: an unreachable address should fail fast, the other one is tried next
    private val http = client.newBuilder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    /** Deleting many big files can take the PC a while. */
    private val patient = http.newBuilder().readTimeout(5, TimeUnit.MINUTES).build()

    private suspend fun call(base: String, token: String, path: String, body: JSONObject? = null,
                             client: OkHttpClient = http): JSONObject =
        withContext(Dispatchers.IO) {
            val builder = Request.Builder().url(base + path).header("Authorization", "Bearer $token")
            if (body != null) builder.post(body.toString().toRequestBody("application/json".toMediaType()))
            client.newCall(builder.build()).execute().use { r ->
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

    private val quick = client.newBuilder()
        .connectTimeout(700, TimeUnit.MILLISECONDS)
        .readTimeout(2, TimeUnit.SECONDS)
        .build()

    override suspend fun ping(base: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            quick.newCall(Request.Builder().url("$base/api/ping").build()).execute().use { r ->
                val j = JSONObject(r.body?.string().orEmpty())
                if (r.isSuccessful && j.optString("app") == "video-capture") j.optString("name", "PC") else null
            }
        }.getOrNull()
    }

    private suspend fun open(base: String, path: String, body: JSONObject? = null): Pair<Int, JSONObject> =
        withContext(Dispatchers.IO) {
            val b = Request.Builder().url(base + path)
            if (body != null) b.post(body.toString().toRequestBody("application/json".toMediaType()))
            http.newCall(b.build()).execute().use { r ->
                r.code to (try { JSONObject(r.body?.string().orEmpty()) } catch (e: Exception) { JSONObject() })
            }
        }

    override suspend fun pairRequest(base: String, device: String): String {
        val (code, j) = open(base, "/api/pair", JSONObject().put("device", device))
        if (code != 200 || j.optString("request").isBlank())
            throw PcLinkException(j.optString("error").ifBlank { "The PC didn't take the request (error $code)." })
        return j.optString("request")
    }

    override suspend fun pairState(base: String, request: String): PcPairState {
        val (_, j) = open(base, "/api/pair/$request")
        return PcPairState(j.optString("state", "expired"), j.optString("link").ifBlank { null })
    }

    override suspend fun anilistToken(base: String, token: String): String? =
        try {
            call(base, token, "/api/anilist").optString("token").ifBlank { null }
        } catch (e: PcLinkException) {
            if (e.unauthorized) throw e else null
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
                                     durSec: Double, final: Boolean, who: String, at: Long) {
        val body = JSONObject().put("id", aniListId).put("ep", episode)
            .put("pos", posSec).put("dur", durSec).put("final", final)
        if (who.isNotEmpty()) body.put("who", who)
        if (at > 0) body.put("at", at)
        call(base, token, "/api/position", body)
    }

    override suspend fun sendLink(base: String, token: String, link: String): String =
        call(base, token, "/api/torrent", JSONObject().put("link", link), patient).optString("message")

    override suspend fun cleanList(base: String, token: String) = PcClean.parseList(call(base, token, "/api/clean"))

    override suspend fun clean(base: String, token: String, ids: List<String>, onlyCopies: Boolean,
                               forever: Boolean): PcCleanResult =
        PcClean.parseResult(call(base, token, "/api/clean", JSONObject().put("ids", JSONArray(ids))
            .put("what", if (onlyCopies) "copies" else "all").put("forever", forever), patient))

    override suspend fun profiles(base: String, token: String): List<String> {
        val a = call(base, token, "/api/profiles").optJSONArray("names") ?: return emptyList()
        return (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }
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
                    val cj = f.optJSONObject("copies")
                    val copies = cj?.keys()?.asSequence()?.associateWith { k -> cj.optLong(k) }.orEmpty()
                    row[ep.toIntOrNull() ?: continue] = PcEpisodeFile(f.optLong("size"), f.optString("name"), copies)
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
            return PcDownloaded(shows, busy, j.optBoolean("play4k", true))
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
