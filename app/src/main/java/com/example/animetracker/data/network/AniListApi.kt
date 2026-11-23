package com.example.animetracker.data.network

import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.Body
import retrofit2.http.Headers
import retrofit2.http.POST

interface AniListApi {
    @Headers("Content-Type: application/json", "Accept: application/json")
    @POST("/")
    suspend fun getTrending(
        @Body request: AniListRequest
    ): Response<AniListResponse<PageWrapper>>

    @Headers("Content-Type: application/json", "Accept: application/json")
    @POST("/")
    suspend fun searchAnime(
        @Body request: AniListRequest
    ): Response<AniListResponse<PageWrapper>>

    @Headers("Content-Type: application/json", "Accept: application/json")
    @POST("/")
    suspend fun getAnimeDetails(
        @Body request: AniListRequest
    ): Response<AniListResponse<MediaSingleWrapper>>

    companion object {
        private const val BASE_URL = "https://graphql.anilist.co/"

        fun create(): AniListApi {
            val loggingInterceptor = HttpLoggingInterceptor().apply {
                level = HttpLoggingInterceptor.Level.BODY
            }

            val okHttpClient = OkHttpClient.Builder()
                .addInterceptor(loggingInterceptor)
                .build()

            val moshi = Moshi.Builder()
                .addLast(KotlinJsonAdapterFactory())
                .build()

            val retrofit = Retrofit.Builder()
                .baseUrl(BASE_URL)
                .client(okHttpClient)
                .addConverterFactory(MoshiConverterFactory.create(moshi))
                .build()

            return retrofit.create(AniListApi::class.java)
        }
    }
}
