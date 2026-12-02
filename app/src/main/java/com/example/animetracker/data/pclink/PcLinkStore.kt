package com.example.animetracker.data.pclink

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.pcLinkDataStore by preferencesDataStore(name = "pc_link")

/**
 * One episode the phone asked the PC to download (and when), until it is on the PC. [sent] = false: the PC
 * was off / unreachable - it is sent as soon as the PC answers. Episode 0 = "the whole season" (not sent yet).
 */
data class Requested(val aniListId: Int, val episode: Int, val title: String, val at: Long, val sent: Boolean = true) {
    fun encode() = "$aniListId|$episode|$at|${if (sent) 1 else 0}|${title.replace('|', '/')}"

    companion object {
        fun decode(s: String): Requested? {
            val p = s.split('|', limit = 5)
            val id = p.getOrNull(0)?.toIntOrNull() ?: return null
            val ep = p.getOrNull(1)?.toIntOrNull() ?: return null
            val at = p.getOrNull(2)?.toLongOrNull() ?: 0L
            return when {
                p.size == 5 && p[3] in setOf("0", "1") -> Requested(id, ep, p[4], at, p[3] == "1")
                p.size >= 4 -> Requested(id, ep, s.split('|', limit = 4)[3], at)   // older format
                else -> null
            }
        }
    }
}

/**
 * Where the player stopped, for the PC, while it couldn't be reached; [at] = when (ms), [who] = who watched (TV).
 * Only the newest one per episode is kept.
 */
data class QueuedPosition(val aniListId: Int, val episode: Int, val posSec: Double, val durSec: Double,
                          val final: Boolean, val at: Long, val who: String = "") {
    fun encode() = "$aniListId|$episode|$posSec|$durSec|${if (final) 1 else 0}|$at|${who.replace('|', '/')}"

    companion object {
        fun decode(s: String): QueuedPosition? {
            val p = s.split('|', limit = 7)
            if (p.size < 6) return null
            return QueuedPosition(p[0].toIntOrNull() ?: return null, p[1].toIntOrNull() ?: return null,
                p[2].toDoubleOrNull() ?: 0.0, p[3].toDoubleOrNull() ?: 0.0, p[4] == "1", p[5].toLongOrNull() ?: 0L,
                p.getOrElse(6) { "" })
        }
    }
}

/** Pairing (address/code - excluded from backups like the AniList token), asked-for episodes, notification switches. */
open class PcLinkStore(context: Context?) {
    private val store = context?.applicationContext?.pcLinkDataStore

    open val config: Flow<PcLinkConfig?> =
        store?.data?.map { PcLinkConfig.parse(it[LINK]) } ?: kotlinx.coroutines.flow.flowOf(null)

    open suspend fun currentConfig(): PcLinkConfig? = config.first()

    open suspend fun save(config: PcLinkConfig?) {
        store?.edit { if (config == null) it.remove(LINK) else it[LINK] = config.toLink() }
    }

    open suspend fun lastHost(): String? = store?.data?.first()?.get(LAST_HOST)
    open suspend fun setLastHost(host: String) {
        store?.edit { it[LAST_HOST] = host }
    }

    open suspend fun requested(): List<Requested> =
        store?.data?.first()?.get(REQUESTED).orEmpty().mapNotNull { Requested.decode(it) }

    open suspend fun setRequested(list: List<Requested>) {
        store?.edit { it[REQUESTED] = list.map { r -> r.encode() }.toSet() }
    }

    val notifyDownloads: Flow<Boolean> = store?.data?.map { it[NOTIFY_PC] ?: true } ?: kotlinx.coroutines.flow.flowOf(true)
    val notifyEpisodes: Flow<Boolean> = store?.data?.map { it[NOTIFY_AIRING] ?: true } ?: kotlinx.coroutines.flow.flowOf(true)

    suspend fun setNotifyDownloads(on: Boolean) { store?.edit { it[NOTIFY_PC] = on } }
    suspend fun setNotifyEpisodes(on: Boolean) { store?.edit { it[NOTIFY_AIRING] = on } }

    /** New-episode check: AniList airing times up to this moment (seconds) were already looked at. */
    suspend fun airingCheckedUntil(): Long = store?.data?.first()?.get(AIRING_UNTIL) ?: 0L
    suspend fun setAiringCheckedUntil(t: Long) { store?.edit { it[AIRING_UNTIL] = t } }

    /** Player positions the PC didn't get (it was off / away): sent when it answers. See [QueuedPosition]. */
    open suspend fun queuedPositions(): List<QueuedPosition> =
        store?.data?.first()?.get(POSITIONS).orEmpty().mapNotNull { QueuedPosition.decode(it) }

    open suspend fun setQueuedPositions(list: List<QueuedPosition>) {
        store?.edit { it[POSITIONS] = list.map { q -> q.encode() }.toSet() }
    }

    /** TV: who is watching ("Avi", "Dana", "Avi+Dana" = together; "" = not asked) and the household's names. */
    open suspend fun watcher(): String = store?.data?.first()?.get(WATCHER) ?: ""
    open suspend fun setWatcher(who: String) { store?.edit { it[WATCHER] = who } }
    open suspend fun profiles(): List<String> =
        store?.data?.first()?.get(PROFILES)?.split('\n')?.filter { it.isNotBlank() } ?: emptyList()
    open suspend fun setProfiles(names: List<String>) { store?.edit { it[PROFILES] = names.joinToString("\n") } }

    suspend fun askedNotificationPermission(): Boolean = store?.data?.first()?.get(ASKED_PERMISSION) ?: false
    suspend fun setAskedNotificationPermission() { store?.edit { it[ASKED_PERMISSION] = true } }

    companion object {
        private val LINK = stringPreferencesKey("link")
        private val LAST_HOST = stringPreferencesKey("last_host")
        private val REQUESTED = stringSetPreferencesKey("requested")
        private val NOTIFY_PC = booleanPreferencesKey("notify_pc")
        private val NOTIFY_AIRING = booleanPreferencesKey("notify_airing")
        private val AIRING_UNTIL = longPreferencesKey("airing_until")
        private val ASKED_PERMISSION = booleanPreferencesKey("asked_permission")
        private val POSITIONS = stringSetPreferencesKey("queued_positions")
        private val WATCHER = stringPreferencesKey("watcher")
        private val PROFILES = stringPreferencesKey("profiles")
    }
}
