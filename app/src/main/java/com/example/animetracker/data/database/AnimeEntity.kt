package com.example.animetracker.data.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.animetracker.domain.model.Anime
import com.example.animetracker.domain.model.WatchStatus

@Entity(tableName = "saved_anime")
data class AnimeEntity(
    @PrimaryKey val aniListId: Int,
    val titleRomaji: String,
    val titleEnglish: String?,
    val alternativeTitles: String, // Combined with delimiter "|||"
    val description: String?,
    val coverImageUrl: String?,
    val bannerImageUrl: String?,
    val episodes: Int?,
    val watchedEpisodes: Int,
    val watchStatus: String?, // Enum name
    val seasonYear: Int?,
    val season: String?,
    val averageScore: Int?,
    val relationType: String?,
    val groupId: String?,
    val customGroupId: String?,
    val groupTitle: String?,
    val seasonIndex: Int?,
    val watchUrl: String?,
    val watchLinkConfidence: Double?,
    val episodeUrl: String?,
    val format: String?,
    // --- AniList sync bookkeeping (schema v3) ---
    /** AniList MediaList entry id once this row exists on the user's AniList list. */
    val remoteEntryId: Int? = null,
    /** True when status/progress changed locally and is not on AniList yet. */
    @ColumnInfo(defaultValue = "0") val pendingSync: Boolean = false,
    /** Time of the last local status/progress change (ms); guards against races with a running sync. */
    @ColumnInfo(defaultValue = "0") val localUpdatedAt: Long = 0
) {
    fun toDomain(): Anime {
        val altList = if (alternativeTitles.isEmpty()) {
            emptyList()
        } else {
            alternativeTitles.split("|||").filter { it.isNotBlank() }
        }
        return Anime(
            aniListId = aniListId,
            titleRomaji = titleRomaji,
            titleEnglish = titleEnglish,
            alternativeTitles = altList,
            description = description,
            coverImageUrl = coverImageUrl,
            bannerImageUrl = bannerImageUrl,
            episodes = episodes,
            watchedEpisodes = watchedEpisodes,
            watchStatus = watchStatus?.let {
                try {
                    WatchStatus.valueOf(it)
                } catch (e: Exception) {
                    null
                }
            },
            seasonYear = seasonYear,
            season = season,
            averageScore = averageScore,
            relationType = relationType,
            groupId = groupId,
            customGroupId = customGroupId,
            groupTitle = groupTitle,
            seasonIndex = seasonIndex,
            watchUrl = watchUrl,
            watchLinkConfidence = watchLinkConfidence,
            episodeUrl = episodeUrl,
            format = format,
            remoteEntryId = remoteEntryId
        )
    }

    companion object {
        fun fromDomain(anime: Anime): AnimeEntity {
            return AnimeEntity(
                aniListId = anime.aniListId,
                titleRomaji = anime.titleRomaji,
                titleEnglish = anime.titleEnglish,
                alternativeTitles = anime.alternativeTitles.joinToString("|||"),
                description = anime.description,
                coverImageUrl = anime.coverImageUrl,
                bannerImageUrl = anime.bannerImageUrl,
                episodes = anime.episodes,
                watchedEpisodes = anime.watchedEpisodes,
                watchStatus = anime.watchStatus?.name,
                seasonYear = anime.seasonYear,
                season = anime.season,
                averageScore = anime.averageScore,
                relationType = anime.relationType,
                groupId = anime.groupId,
                customGroupId = anime.customGroupId,
                groupTitle = anime.groupTitle,
                seasonIndex = anime.seasonIndex,
                watchUrl = anime.watchUrl,
                watchLinkConfidence = anime.watchLinkConfidence,
                episodeUrl = anime.episodeUrl,
                format = anime.format,
                remoteEntryId = anime.remoteEntryId
            )
        }
    }
}
