package com.example.animetracker.data.repository

import com.example.animetracker.domain.model.Anime
import kotlinx.coroutines.flow.Flow

interface AnimeRepository {
    suspend fun getTrendingAnime(): List<Anime>
    suspend fun searchAniList(query: String): List<Anime>
    suspend fun getAnimeDetails(aniListId: Int): Anime?
    suspend fun getAnimeWithRelations(aniListId: Int): Pair<Anime?, List<Anime>>

    fun getSavedAnimeFlow(): Flow<List<Anime>>
    fun getAnimeByIdLocalFlow(aniListId: Int): Flow<Anime?>
    suspend fun getLocalAnime(aniListId: Int): Anime?

    /** Updates only the franchise grouping of an already stored anime. */
    suspend fun updateGroup(aniListId: Int, groupId: String?, groupTitle: String?)

    /**
     * Moves the watched-episode count by [delta] (+1 / -1) in one database transaction,
     * based on the stored count (not the possibly stale [anime] copy shown on screen).
     * Returns the updated anime, or null when the move is out of range.
     */
    suspend fun stepEpisode(anime: Anime, delta: Int): Anime?

    /**
     * Reads the stored user state of [anime], applies [transform] and writes it back, all in one
     * transaction. With [prune], an entry left with no status and 0 watched episodes is removed.
     * Status/progress changes are queued for AniList sync.
     */
    suspend fun updateUserState(anime: Anime, prune: Boolean, transform: (Anime) -> Anime): Anime?

    /** Cached AniList relation graph (franchise grouping). */
    fun franchiseNodesFlow(): kotlinx.coroutines.flow.Flow<List<com.example.animetracker.data.franchise.FranchiseNode>>

    /** Loads relation data for [listIds] and their whole main line (only what is missing or stale). */
    suspend fun refreshFranchises(listIds: Collection<Int>)

    /** Called after every status/progress change (wired to the sync manager's debounced upload). */
    var onUserStateChanged: (() -> Unit)?
}
