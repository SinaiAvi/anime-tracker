package com.example.animetracker.domain.model

enum class WatchStatus {
    WATCHING,
    COMPLETED,
    PLANNED,
    DROPPED;

    fun getDisplayName(): String {
        return when (this) {
            WATCHING -> "Watching"
            COMPLETED -> "Completed"
            PLANNED -> "Planned"
            DROPPED -> "Dropped"
        }
    }
}
