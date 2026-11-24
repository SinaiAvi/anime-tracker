package com.example.animetracker.data.notify

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

data class AiredEpisode(val aniListId: Int, val title: String, val episode: Int, val airingAt: Long)

/**
 * "New episode out" for shows you're Watching: AniList's airing schedule between the last check and now
 * (AniList `airingSchedules`, public data, no sign-in needed).
 */
class AiringChecker(private val http: OkHttpClient = OkHttpClient()) {

    /** Episodes of [ids] that aired after [fromSec] and up to [toSec] (unix seconds). */
    suspend fun aired(ids: List<Int>, fromSec: Long, toSec: Long): List<AiredEpisode> = withContext(Dispatchers.IO) {
        val out = mutableListOf<AiredEpisode>()
        for (chunk in ids.distinct().chunked(50)) {
            var page = 1
            while (page <= 5) {
                val vars = JSONObject().put("ids", JSONArray(chunk)).put("from", fromSec).put("to", toSec)
                    .put("page", page)
                val body = JSONObject().put("query", QUERY).put("variables", vars).toString()
                val req = Request.Builder().url("https://graphql.anilist.co")
                    .header("Accept", "application/json")
                    .post(body.toRequestBody("application/json".toMediaType())).build()
                val json = http.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) throw java.io.IOException("AniList ${r.code}")
                    JSONObject(r.body?.string().orEmpty())
                }
                val (items, more) = parse(json)
                out += items
                if (!more) break
                page++
            }
        }
        out
    }

    companion object {
        const val QUERY = """query (${'$'}ids: [Int], ${'$'}from: Int, ${'$'}to: Int, ${'$'}page: Int) {
  Page(page: ${'$'}page, perPage: 50) {
    pageInfo { hasNextPage }
    airingSchedules(mediaId_in: ${'$'}ids, airingAt_greater: ${'$'}from, airingAt_lesser: ${'$'}to, sort: TIME) {
      episode airingAt media { id title { romaji english } }
    }
  }
}"""

        fun parse(json: JSONObject): Pair<List<AiredEpisode>, Boolean> {
            val page = json.optJSONObject("data")?.optJSONObject("Page") ?: return emptyList<AiredEpisode>() to false
            val list = page.optJSONArray("airingSchedules") ?: JSONArray()
            val items = (0 until list.length()).mapNotNull { k ->
                val o = list.optJSONObject(k) ?: return@mapNotNull null
                val m = o.optJSONObject("media") ?: return@mapNotNull null
                val t = m.optJSONObject("title")
                val title = t?.optString("english")?.takeIf { it.isNotBlank() && it != "null" }
                    ?: t?.optString("romaji").orEmpty()
                AiredEpisode(m.optInt("id"), title, o.optInt("episode"), o.optLong("airingAt"))
            }
            return items to (page.optJSONObject("pageInfo")?.optBoolean("hasNextPage") ?: false)
        }

        /** New-episode notifications come at these hours (local time), not every check. */
        val SLOTS = listOf(8, 20)

        /**
         * Was one of the daily notification times ([SLOTS]) passed since [lastCheckedSec]? Background checks
         * run every ~30 min; new episodes are only announced at the first check after 08:00 / 20:00
         * (or when the app is opened after a missed time).
         */
        fun slotPassed(lastCheckedSec: Long, nowSec: Long, zone: java.util.TimeZone = java.util.TimeZone.getDefault(),
                       slots: List<Int> = SLOTS): Boolean {
            if (lastCheckedSec <= 0L || nowSec <= lastCheckedSec) return false
            val cal = java.util.Calendar.getInstance(zone)
            cal.timeInMillis = lastCheckedSec * 1000
            cal.set(java.util.Calendar.MINUTE, 0); cal.set(java.util.Calendar.SECOND, 0)
            cal.set(java.util.Calendar.MILLISECOND, 0)
            while (cal.timeInMillis <= nowSec * 1000) {      // every whole hour after the last check
                val t = cal.timeInMillis / 1000
                if (t > lastCheckedSec && cal.get(java.util.Calendar.HOUR_OF_DAY) in slots) return true
                cal.add(java.util.Calendar.HOUR_OF_DAY, 1)
                if (t - lastCheckedSec > 3 * 86_400L) return true   // phone off for days
            }
            return false
        }

        /** The window to look at: from the last check (at most 2 days back - no flood after a long break). */
        fun window(lastCheckedSec: Long, nowSec: Long): LongRange? {
            if (lastCheckedSec <= 0L) return null   // first run: start from now
            val from = maxOf(lastCheckedSec, nowSec - 2 * 86_400L)
            return if (from >= nowSec) null else from..nowSec
        }
    }
}
