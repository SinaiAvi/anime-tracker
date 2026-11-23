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

    @Query("UPDATE saved_anime SET groupId = :groupId, groupTitle = :groupTitle WHERE aniListId = :aniListId")
    suspend fun updateGroup(aniListId: Int, groupId: String?, groupTitle: String?)

    // ---- AniList sync ----

    @Query("SELECT * FROM saved_anime WHERE pendingSync = 1")
    suspend fun getPendingSync(): List<AnimeEntity>

    /** Clears the dirty flag only if the row was not changed again while it was being uploaded. */
    @Query(
        "UPDATE saved_anime SET pendingSync = 0, remoteEntryId = :remoteEntryId " +
            "WHERE aniListId = :aniListId AND localUpdatedAt = :localUpdatedAt"
    )
    suspend fun markSynced(aniListId: Int, remoteEntryId: Int?, localUpdatedAt: Long)

    /** Removes a row that was removed from the list and whose removal reached AniList. */
    @Query("DELETE FROM saved_anime WHERE aniListId = :aniListId AND localUpdatedAt = :localUpdatedAt")
    suspend fun deleteIfUnchanged(aniListId: Int, localUpdatedAt: Long)

    /** After signing in: everything already on the phone but never synced must be uploaded. */
    @Query(
        "UPDATE saved_anime SET pendingSync = 1 WHERE remoteEntryId IS NULL " +
            "AND (watchStatus IS NOT NULL OR watchedEpisodes > 0)"
    )
    suspend fun markUnsyncedAsPending()

    /** After signing out: forget the account's entry ids and drop rows that only marked removals. */
    @Query("DELETE FROM saved_anime WHERE watchStatus IS NULL AND watchedEpisodes = 0")
    suspend fun deleteUntracked()

    @Query("UPDATE saved_anime SET remoteEntryId = NULL, pendingSync = 0")
    suspend fun forgetRemoteIds()
}
