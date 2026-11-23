package com.example.animetracker.data.watch

import com.example.animetracker.domain.model.Anime

interface WatchProvider {
    suspend fun searchAnime(title: String, year: Int?, season: String?): List<WatchSearchResult>
    suspend fun findBestMatch(anime: Anime): WatchSearchResult?
}
