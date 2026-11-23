package com.example.animetracker.data.database

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import com.example.animetracker.data.franchise.FranchiseNode
import kotlinx.coroutines.flow.Flow

/** Cached AniList relation data (one row per anime, including seasons that aren't on the list). */
@Entity(tableName = "franchise_node")
data class FranchiseNodeEntity(
    @PrimaryKey val id: Int,
    val format: String?,
    val status: String?,
    val episodes: Int?,
    val titleRomaji: String?,
    val titleEnglish: String?,
    val startYear: Int?,
    val startMonth: Int?,
    val startDay: Int?,
    /** "TYPE:id:FORMAT;TYPE:id:FORMAT;..." */
    val relations: String,
    val fetchedAt: Long
) {
    fun toNode() = FranchiseNode(
        id, format, status, episodes, titleRomaji, titleEnglish, startYear, startMonth, startDay,
        relations.split(';').filter { it.isNotBlank() }.mapNotNull { part ->
            val bits = part.split(':')
            bits.getOrNull(1)?.toIntOrNull()?.let { FranchiseNode.Relation(bits[0], it, bits.getOrNull(2)?.ifBlank { null }) }
        },
        fetchedAt
    )

    companion object {
        fun from(n: FranchiseNode) = FranchiseNodeEntity(
            n.id, n.format, n.status, n.episodes, n.titleRomaji, n.titleEnglish, n.startYear, n.startMonth, n.startDay,
            n.relations.joinToString(";") { "${it.type}:${it.id}:${it.format ?: ""}" }, n.fetchedAt
        )
    }
}

@Dao
interface FranchiseDao {
    @Query("SELECT * FROM franchise_node")
    fun allFlow(): Flow<List<FranchiseNodeEntity>>

    @Query("SELECT * FROM franchise_node")
    suspend fun all(): List<FranchiseNodeEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(nodes: List<FranchiseNodeEntity>)
}
