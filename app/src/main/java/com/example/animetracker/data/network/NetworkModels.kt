package com.example.animetracker.data.network

import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class AniListRequest(
    val query: String,
    val variables: Map<String, Any?> = emptyMap()
)

@JsonClass(generateAdapter = true)
data class AniListError(
    val message: String
)

@JsonClass(generateAdapter = true)
data class AniListTitle(
    val romaji: String?,
    val english: String?
)

@JsonClass(generateAdapter = true)
data class AniListCoverImage(
    val large: String?
)

@JsonClass(generateAdapter = true)
data class AniListMedia(
    val id: Int,
    val title: AniListTitle?,
    val synonyms: List<String>?,
    val description: String?,
    val coverImage: AniListCoverImage?,
    val bannerImage: String?,
    val episodes: Int?,
    val format: String? = null,
    val seasonYear: Int?,
    val season: String?,
    val averageScore: Int?,
    val relations: AniListRelations? = null
)

@JsonClass(generateAdapter = true)
data class AniListRelationEdge(
    val relationType: String?,
    val node: AniListMedia?
)

@JsonClass(generateAdapter = true)
data class AniListRelations(
    val edges: List<AniListRelationEdge>?
)

@JsonClass(generateAdapter = true)
data class AniListPage(
    val media: List<AniListMedia>?
)

@JsonClass(generateAdapter = true)
data class PageWrapper(
    val Page: AniListPage?
)

@JsonClass(generateAdapter = true)
data class MediaSingleWrapper(
    val Media: AniListMedia?
)

@JsonClass(generateAdapter = true)
data class AniListResponse<T>(
    val data: T? = null,
    val errors: List<AniListError>? = null
)
