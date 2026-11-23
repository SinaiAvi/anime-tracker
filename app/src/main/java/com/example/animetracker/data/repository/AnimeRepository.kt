package com.example.animetracker.data.repository

import com.example.animetracker.domain.model.Anime
import com.example.animetracker.domain.model.WatchStatus
import kotlinx.coroutines.flow.Flow

interface AnimeRepository {
    suspend fun getTrendingAnime(): List<Anime>
    suspend fun searchAniList(query: String): List<Anime>
    suspend fun getAnimeDetails(aniListId: Int): Anime?
    suspend fun getAnimeWithRelations(aniListId: Int): Pair<Anime?, List<Anime>>
    
    fun getSavedAnimeFlow(): Flow<List<Anime>>
    fun getAnimeByIdLocalFlow(aniListId: Int): Flow<Anime?>
    suspend fun getLocalAnime(aniListId: Int): Anime?
    
    suspend fun saveAnime(anime: Anime)
    suspend fun deleteAnime(aniListId: Int)
    suspend fun updateWatchedEpisodes(aniListId: Int, watchedCount: Int)
    suspend fun updateWatchStatus(aniListId: Int, status: WatchStatus?)
    suspend fun updateWatchUrl(aniListId: Int, url: String?, confidence: Double?)
    suspend fun updateEpisodeUrl(aniListId: Int, url: String?)
}
