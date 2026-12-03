package com.example.animetracker.data.pclink

import org.json.JSONObject

/** A video on the PC that can be deleted. [copies] = bytes of its 4K copies; [orphan] = a 4K copy without its episode. */
data class PcCleanItem(
    val id: String,
    val show: String,
    val label: String,
    val watched: Boolean,
    /** Watched at (unix seconds). */
    val at: Long,
    val size: Long,
    val copies: Long,
    val busy: Boolean,
    val orphan: Boolean
) {
    /** Bytes that come free: the video with its 4K copies, or only those. */
    fun frees(onlyCopies: Boolean): Long = if (!onlyCopies) size + copies else if (orphan) size else copies
}

data class PcDrive(val name: String, val free: Long, val size: Long)

data class PcCleanList(val items: List<PcCleanItem>, val drives: List<PcDrive>)

data class PcCleanResult(val deleted: Int, val freed: Long, val failed: List<String>)

/** "Clean space on the PC": reading the PC's answers, and the quick selections. */
object PcClean {
    fun parseList(j: JSONObject): PcCleanList {
        val a = j.optJSONArray("items")
        val d = j.optJSONArray("drives")
        return PcCleanList(
            (0 until (a?.length() ?: 0)).mapNotNull { k ->
                a?.optJSONObject(k)?.let {
                    PcCleanItem(it.optString("id"), it.optString("show"), it.optString("label"), it.optBoolean("watched"),
                        it.optLong("at"), it.optLong("size"), it.optLong("copies"), it.optBoolean("busy"),
                        it.optBoolean("orphan"))
                }
            },
            (0 until (d?.length() ?: 0)).mapNotNull { k ->
                d?.optJSONObject(k)?.let { PcDrive(it.optString("drive"), it.optLong("free"), it.optLong("size")) }
            }
        )
    }

    fun parseResult(j: JSONObject): PcCleanResult {
        val f = j.optJSONArray("failed")
        return PcCleanResult(j.optInt("deleted"), j.optLong("freed"), (0 until (f?.length() ?: 0)).mapNotNull { k ->
            f?.optJSONObject(k)?.let { "${it.optString("label")}: ${it.optString("why")}" }
        })
    }

    /** Ids of the watched ones, watched more than [days] days ago, without the [keep] last watched of each show. */
    fun watched(items: List<PcCleanItem>, nowSec: Long, days: Int = 0, keep: Int = 0): Set<String> {
        val kept = if (keep == 0) emptySet() else items.filter { it.watched && !it.orphan && it.show != "Movies" }
            .groupBy { it.show }.values
            .flatMap { g -> g.sortedWith(compareBy({ it.at }, { it.label })).takeLast(keep) }.map { it.id }.toSet()
        return items.filter { it.watched && !it.busy && it.id !in kept && (days == 0 || nowSec - it.at >= days * 86_400L) }
            .map { it.id }.toSet()
    }

    fun gb(bytes: Long): String =
        if (bytes >= 1L shl 30) "%.1f GB".format(java.util.Locale.US, bytes / (1L shl 30).toDouble())
        else "${bytes / (1L shl 20)} MB"
}
