package com.example.animetracker.data.network

object AniListQueries {

    val TRENDING_QUERY = """
        query (${'$'}page: Int, ${'$'}perPage: Int) {
          Page (page: ${'$'}page, perPage: ${'$'}perPage) {
            media (sort: [TRENDING_DESC, POPULARITY_DESC], type: ANIME) {
              id
              title {
                romaji
                english
              }
              synonyms
              description
              coverImage {
                large
              }
              bannerImage
              episodes
              format
              seasonYear
              season
              averageScore
            }
          }
        }
    """.trimIndent()

    val SEARCH_QUERY = """
        query (${'$'}search: String, ${'$'}page: Int, ${'$'}perPage: Int) {
          Page (page: ${'$'}page, perPage: ${'$'}perPage) {
            media (search: ${'$'}search, type: ANIME) {
              id
              title {
                romaji
                english
              }
              synonyms
              description
              coverImage {
                large
              }
              bannerImage
              episodes
              format
              seasonYear
              season
              averageScore
            }
          }
        }
    """.trimIndent()

    val DETAILS_QUERY = """
        query (${'$'}id: Int) {
          Media (id: ${'$'}id, type: ANIME) {
            id
            title {
              romaji
              english
            }
            synonyms
            description
            coverImage {
              large
            }
            bannerImage
            episodes
            format
            seasonYear
            season
            averageScore
            relations {
              edges {
                relationType
                node {
                  id
                  title {
                    romaji
                    english
                  }
                  synonyms
                  coverImage {
                    large
                  }
                  bannerImage
                  episodes
                  format
                  seasonYear
                  season
                  averageScore
                }
              }
            }
          }
        }
    """.trimIndent()

    val VIEWER_QUERY = """
        query {
          Viewer {
            id
            name
            avatar { medium }
          }
        }
    """.trimIndent()

    /** One chunk (up to 500 entries) of the user's whole anime list, with the media fields we store. */
    val LIST_COLLECTION_QUERY = """
        query (${'$'}userId: Int, ${'$'}chunk: Int, ${'$'}perChunk: Int) {
          MediaListCollection (userId: ${'$'}userId, type: ANIME, chunk: ${'$'}chunk, perChunk: ${'$'}perChunk) {
            hasNextChunk
            lists {
              entries {
                id
                mediaId
                status
                progress
                updatedAt
                media {
                  id
                  title { romaji english }
                  synonyms
                  description
                  coverImage { large }
                  bannerImage
                  episodes
                  format
                  seasonYear
                  season
                  averageScore
                }
              }
            }
          }
        }
    """.trimIndent()

    val SAVE_ENTRY_MUTATION = """
        mutation (${'$'}mediaId: Int, ${'$'}status: MediaListStatus, ${'$'}progress: Int) {
          SaveMediaListEntry (mediaId: ${'$'}mediaId, status: ${'$'}status, progress: ${'$'}progress) {
            id
            mediaId
            status
            progress
          }
        }
    """.trimIndent()

    val DELETE_ENTRY_MUTATION = """
        mutation (${'$'}id: Int) {
          DeleteMediaListEntry (id: ${'$'}id) {
            deleted
          }
        }
    """.trimIndent()

    /** Relation graph for franchise grouping (same query as the PC app). Up to 50 ids per request. */
    val FRANCHISE_QUERY = """
        query (${'$'}ids: [Int]) {
          Page (page: 1, perPage: 50) {
            media (id_in: ${'$'}ids, type: ANIME) {
              id
              format
              status
              episodes
              title { romaji english }
              startDate { year month day }
              relations { edges { relationType node { id type format } } }
            }
          }
        }
    """.trimIndent()
}
