package com.example.animetracker.domain.model

enum class WatchStatus {
    WATCHING,
    COMPLETED,
    PLANNED,
    PAUSED,
    DROPPED;

    fun getDisplayName(): String {
        return when (this) {
            WATCHING -> "Watching"
            COMPLETED -> "Completed"
            PLANNED -> "Planned"
            PAUSED -> "Paused"
            DROPPED -> "Dropped"
        }
    }

    /** AniList MediaListStatus value. */
    fun toAniList(): String = when (this) {
        WATCHING -> "CURRENT"
        COMPLETED -> "COMPLETED"
        PLANNED -> "PLANNING"
        PAUSED -> "PAUSED"
        DROPPED -> "DROPPED"
    }

    companion object {
        /** Maps an AniList MediaListStatus; REPEATING (rewatching) counts as WATCHING. */
        fun fromAniList(value: String?): WatchStatus? = when (value) {
            "CURRENT", "REPEATING" -> WATCHING
            "COMPLETED" -> COMPLETED
            "PLANNING" -> PLANNED
            "PAUSED" -> PAUSED
            "DROPPED" -> DROPPED
            else -> null
        }
    }
}
