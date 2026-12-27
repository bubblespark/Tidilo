package me.bubblespark.tidilo.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** An active bookmark holding one candidate key, with what the promotion rule needs to judge it. One row per source. */
data class CandidateHolder(
    val bookmarkId: String,
    val value: String,
    val isPrivate: Boolean,
    val entityCount: Int,
    val source: CandidateSource = CandidateSource.PAGE,
    val percentage: Double? = null
)

@Dao
interface EntityCandidateDao {
    @Query("SELECT * FROM entity_candidates WHERE bookmarkId = :bookmarkId ORDER BY source, position")
    fun observeForBookmark(bookmarkId: String): Flow<List<EntityCandidateEntity>>

    @Query("SELECT * FROM entity_candidates WHERE bookmarkId = :bookmarkId ORDER BY source, position")
    suspend fun forBookmark(bookmarkId: String): List<EntityCandidateEntity>

    @Insert
    suspend fun insertAll(rows: List<EntityCandidateEntity>)

    @Query("SELECT DISTINCT bookmarkId FROM entity_candidates WHERE skeletonKey = :key")
    suspend fun bookmarksWithKey(key: String): List<String>

    @Query("DELETE FROM entity_candidates WHERE bookmarkId = :bookmarkId")
    suspend fun deleteForBookmark(bookmarkId: String)

    @Query("DELETE FROM entity_candidates WHERE bookmarkId = :bookmarkId AND source = :source")
    suspend fun deleteSource(bookmarkId: String, source: CandidateSource)

    /** From both sources, or the name could come back from the other one. */
    @Query("DELETE FROM entity_candidates WHERE bookmarkId = :bookmarkId AND skeletonKey IN (:keys)")
    suspend fun deleteKeys(bookmarkId: String, keys: List<String>)

    @Query(
        """SELECT c.bookmarkId AS bookmarkId, c.value AS value, c.source AS source, c.percentage AS percentage, b.isPrivate AS isPrivate,
            (SELECT COUNT(*) FROM bookmark_entities e WHERE e.bookmarkId = c.bookmarkId) AS entityCount
            FROM entity_candidates c JOIN bookmarks b ON b.id = c.bookmarkId
            WHERE c.skeletonKey = :key ORDER BY c.bookmarkId"""
    )
    suspend fun holders(key: String): List<CandidateHolder>

    /** Private flags of the active bookmarks that already hold [key] as an entity. */
    @Query("SELECT b.isPrivate FROM bookmark_entities e JOIN bookmarks b ON b.id = e.bookmarkId WHERE e.skeletonKey = :key")
    suspend fun entityPrivacy(key: String): List<Boolean>

    @Query("SELECT DISTINCT c.skeletonKey FROM entity_candidates c WHERE EXISTS (SELECT 1 FROM bookmark_entities e WHERE e.skeletonKey = c.skeletonKey)")
    suspend fun keysMatchingEntities(): List<String>
}
