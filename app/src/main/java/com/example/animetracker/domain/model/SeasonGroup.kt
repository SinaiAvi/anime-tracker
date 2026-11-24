package com.example.animetracker.domain.model

import com.example.animetracker.data.franchise.FranchiseItem

data class SeasonGroup(
    val groupId: String,
    val groupTitle: String,
    /** Shows on the list, in watch (airing) order. */
    val seasons: List<Anime>,
    /** aniListId -> "Season 2 · Part 2", "Movie (2026)", "OVA (2025)"... */
    val labels: Map<Int, String> = emptyMap(),
    /** Main-line seasons before the furthest one on the list that aren't on it. */
    val earlierMissing: List<FranchiseItem> = emptyList(),
    /** Seasons after it: the next one to add, announced ones. */
    val nextMissing: List<FranchiseItem> = emptyList(),
    /** Movies of the franchise not on the list ("Movie (2024) · title — Add"). */
    val movies: List<FranchiseItem> = emptyList(),
    /** The last season on the list is completed and the next one is out. */
    val newSeason: Boolean = false
)
