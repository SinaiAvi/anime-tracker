package com.example.animetracker.data.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface AnimeDao {
    @Query("SELECT * FROM saved_anime")
    fun getAllSavedAnimeFlow(): Flow<List<AnimeEntity>>

    @Query("SELECT * FROM saved_anime")
    suspend fun getAllSavedAnime(): List<AnimeEntity>

    @Query("SELECT * FROM saved_anime WHERE aniListId = :aniListId")
    suspend fun getAnimeByAniListId(aniListId: Int): AnimeEntity?

    @Query("SELECT * FROM saved_anime WHERE aniListId = :aniListId")
    fun getAnimeByAniListIdFlow(aniListId: Int): Flow<AnimeEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAnime(anime: AnimeEntity)

    @Query("DELETE FROM saved_anime WHERE aniListId = :aniListId")
    suspend fun deleteAnimeByAniListId(aniListId: Int)
}
