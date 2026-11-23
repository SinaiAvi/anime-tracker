package com.example.animetracker.data.sync

import androidx.room.withTransaction
import com.example.animetracker.data.database.AnimeDatabase
import com.example.animetracker.data.database.AnimeEntity
import com.example.animetracker.data.network.AniListListEntry
import com.example.animetracker.data.network.AniListMedia
import com.example.animetracker.domain.model.Anime
import com.example.animetracker.domain.model.WatchStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface SyncState {
    data object Idle : SyncState
    data object Syncing : SyncState
    data class Error(val message: String) : SyncState
}

/**
 * Two-way sync between the phone's list and the user's AniList list.
 *
 * Rules:
 *  - A local change (status / watched episodes) is flagged `pendingSync` and uploaded shortly after.
 *  - Download: AniList wins for every entry without a pending local change. Entries removed on
 *    AniList are removed here. On the very first sync, if the same show is on both sides, the one
 *    with more watched episodes wins.
 *  - Upload: pending entries are saved on AniList; removed entries are deleted there.
 */
class SyncManager(
    private val db: AnimeDatabase,
    private val api: AniListSyncApi,
    private val auth: AuthStore,
    private val mapMedia: (AniListMedia) -> Anime,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
    private val uploadDelayMs: Long = 3_000
) {
    private val dao = db.animeDao()
    private val mutex = Mutex()
    private var uploadJob: Job? = null

    private val _state = MutableStateFlow<SyncState>(SyncState.Idle)
    val state: StateFlow<SyncState> = _state.asStateFlow()

    /** Uploads local changes a few seconds after the last one (several taps = one upload). */
    fun requestUpload() {
        uploadJob?.cancel()
        uploadJob = scope.launch {
            delay(uploadDelayMs)
            sync(download = false)
        }
    }

    fun syncInBackground() {
        scope.launch { sync(download = true) }
    }

    /** Completes sign-in with the token from the AniList redirect, then runs a full sync. */
    suspend fun signIn(token: String): Result<AniListAccount> = runCatching {
        val user = api.viewer(token)
        if (auth.lastUserId() != null && auth.lastUserId() != user.id) {
            // A different AniList account than last time: the stored entry ids belong to the old one.
            dao.forgetRemoteIds()
        }
        val account = AniListAccount(token, user.id, user.name, user.avatar?.medium)
        auth.save(account)
        // Everything entered on the phone so far goes up to AniList.
        dao.markUnsyncedAsPending()
        account
    }.onSuccess { sync(download = true) }

    suspend fun signOut() {
        uploadJob?.cancel()
        mutex.withLock {
            auth.clear()
            db.withTransaction {
                dao.deleteUntracked()
                dao.forgetRemoteIds()
            }
            _state.value = SyncState.Idle
        }
    }

    /** Runs one sync. Safe to call concurrently: calls are serialized. */
    suspend fun sync(download: Boolean) {
        val account = auth.currentAccount() ?: return
        mutex.withLock {
            _state.value = SyncState.Syncing
            try {
                if (download) download(account)
                upload(account)
                auth.setLastSync(now())
                _state.value = SyncState.Idle
            } catch (e: CancellationException) {
                _state.value = SyncState.Idle
                throw e
            } catch (e: AuthExpiredException) {
                auth.clear()
                _state.value = SyncState.Error(e.message ?: "Sign-in expired")
            } catch (e: Exception) {
                _state.value = SyncState.Error(friendly(e))
            }
        }
    }

    // ---------------------------------------------------------------- download

    private suspend fun download(account: AniListAccount) {
        val remote = mutableListOf<AniListListEntry>()
        var chunk = 1
        while (true) {
            val (entries, more) = api.listChunk(account.token, account.userId, chunk)
            remote += entries
            if (!more || chunk >= MAX_CHUNKS) break
            chunk++
        }
        applyRemote(remote)
    }

    /** Merges the complete remote list into the database (one transaction). */
    internal suspend fun applyRemote(remote: List<AniListListEntry>) = db.withTransaction {
        val remoteIds = HashSet<Int>()
        for (entry in remote) {
            remoteIds += entry.mediaId
            val status = WatchStatus.fromAniList(entry.status)
            val progress = (entry.progress ?: 0).coerceAtLeast(0)
            val local = dao.getAnimeByAniListId(entry.mediaId)

            if (local == null) {
                val media = entry.media ?: continue
                val anime = mapMedia(media).copy(
                    watchStatus = status,
                    watchedEpisodes = progress,
                    remoteEntryId = entry.id
                )
                dao.insertAnime(AnimeEntity.fromDomain(anime))
                continue
            }

            val takeRemote = !local.pendingSync ||
                // First sync of a show that was on both sides: keep whichever is further along.
                (local.remoteEntryId == null && progress > local.watchedEpisodes)

            val refreshed = local.withMedia(entry.media)
            dao.insertAnime(
                if (takeRemote) {
                    refreshed.copy(
                        watchStatus = status?.name,
                        watchedEpisodes = progress,
                        remoteEntryId = entry.id,
                        pendingSync = false
                    )
                } else {
                    refreshed.copy(remoteEntryId = entry.id)
                }
            )
        }

        // Removed on AniList (e.g. from the PC or the website) and not changed here since: remove.
        for (local in dao.getAllSavedAnime()) {
            if (local.remoteEntryId != null && !local.pendingSync && local.aniListId !in remoteIds) {
                dao.deleteAnimeByAniListId(local.aniListId)
            }
        }
    }

    /** Refreshes metadata that changes while a show airs (episode count, score, cover). */
    private fun AnimeEntity.withMedia(media: AniListMedia?): AnimeEntity {
        if (media == null) return this
        return copy(
            episodes = media.episodes ?: episodes,
            averageScore = media.averageScore ?: averageScore,
            coverImageUrl = media.coverImage?.large ?: coverImageUrl,
            bannerImageUrl = media.bannerImage ?: bannerImageUrl
        )
    }

    // ---------------------------------------------------------------- upload

    private suspend fun upload(account: AniListAccount) {
        for (row in dao.getPendingSync()) {
            val status = row.watchStatus?.let { runCatching { WatchStatus.valueOf(it) }.getOrNull() }
            val tracked = status != null || row.watchedEpisodes > 0
            if (tracked) {
                val remoteStatus = (status ?: WatchStatus.WATCHING).toAniList()
                val entryId = api.saveEntry(account.token, row.aniListId, remoteStatus, row.watchedEpisodes)
                dao.markSynced(row.aniListId, entryId, row.localUpdatedAt)
            } else {
                row.remoteEntryId?.let { api.deleteEntry(account.token, it) }
                dao.deleteIfUnchanged(row.aniListId, row.localUpdatedAt)
            }
        }
    }

    private fun friendly(e: Exception): String = when (e) {
        is java.net.UnknownHostException, is java.net.SocketTimeoutException, is java.net.ConnectException ->
            "No internet connection. Changes are saved and will sync later."
        else -> e.message ?: "Sync failed"
    }

    private companion object {
        const val MAX_CHUNKS = 20 // 20 x 500 entries
    }
}
