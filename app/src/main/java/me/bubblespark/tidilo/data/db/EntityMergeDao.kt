package me.bubblespark.tidilo.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert

/** Entity aliases and merge dismissals: the storage behind merge suggestions and merges. */
@Dao
interface EntityMergeDao {
    @Query("SELECT * FROM entity_aliases ORDER BY fromKey")
    suspend fun allAliases(): List<EntityAliasEntity>

    @Upsert
    suspend fun upsertAlias(row: EntityAliasEntity)

    @Upsert
    suspend fun upsertAliases(rows: List<EntityAliasEntity>)

    @Query("DELETE FROM entity_aliases WHERE fromKey = :fromKey")
    suspend fun deleteAlias(fromKey: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertDismissals(rows: List<EntityMergeDismissalEntity>)

    @Query("SELECT * FROM entity_merge_dismissals ORDER BY firstKey, secondKey")
    suspend fun dismissedPairs(): List<EntityMergeDismissalEntity>
}
