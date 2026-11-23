package com.example.animetracker.domain.model

data class SeasonGroup(
    val groupId: String,
    val groupTitle: String,
    val seasons: List<Anime>
)
