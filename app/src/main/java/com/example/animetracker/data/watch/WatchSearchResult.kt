package com.example.animetracker.data.watch

data class WatchSearchResult(
    val title: String,
    val url: String,
    val year: Int?,
    val confidence: Double,
    val providerName: String
)
