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
data class AniListFuzzyDate(
    val year: Int? = null,
    val month: Int? = null,
    val day: Int? = null
)

@JsonClass(generateAdapter = true)
data class AniListMedia(
    val id: Int,
    val type: String? = null,
    val status: String? = null,
    val startDate: AniListFuzzyDate? = null,
    val title: AniListTitle? = null,
    val synonyms: List<String>? = null,
    val description: String? = null,
    val coverImage: AniListCoverImage? = null,
    val bannerImage: String? = null,
    val episodes: Int? = null,
    val format: String? = null,
    val seasonYear: Int? = null,
    val season: String? = null,
    val averageScore: Int? = null,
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

// ---------------- AniList account & list sync ----------------

@JsonClass(generateAdapter = true)
data class AniListAvatar(
    val medium: String?
)

@JsonClass(generateAdapter = true)
data class AniListUser(
    val id: Int,
    val name: String,
    val avatar: AniListAvatar? = null
)

@JsonClass(generateAdapter = true)
data class ViewerWrapper(
    val Viewer: AniListUser?
)

@JsonClass(generateAdapter = true)
data class AniListListEntry(
    val id: Int,
    val mediaId: Int,
    val status: String?,
    val progress: Int?,
    val updatedAt: Long? = null,
    val media: AniListMedia? = null
)

@JsonClass(generateAdapter = true)
data class AniListListGroup(
    val entries: List<AniListListEntry>?
)

@JsonClass(generateAdapter = true)
data class AniListListCollection(
    val lists: List<AniListListGroup>?,
    val hasNextChunk: Boolean? = null
)

@JsonClass(generateAdapter = true)
data class ListCollectionWrapper(
    val MediaListCollection: AniListListCollection?
)

@JsonClass(generateAdapter = true)
data class SaveEntryWrapper(
    val SaveMediaListEntry: AniListListEntry?
)

@JsonClass(generateAdapter = true)
data class AniListDeleted(
    val deleted: Boolean?
)

@JsonClass(generateAdapter = true)
data class DeleteEntryWrapper(
    val DeleteMediaListEntry: AniListDeleted?
)
