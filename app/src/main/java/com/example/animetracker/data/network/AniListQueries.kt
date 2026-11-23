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
}
