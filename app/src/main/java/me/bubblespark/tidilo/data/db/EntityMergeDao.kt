package me.bubblespark.tidilo.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import me.bubblespark.tidilo.data.VocabularyEntry

/** A bookmark's text for mention extraction; [id] and [updatedAt] key the extraction cache. */
data class EvidenceText(
    val id: String,
    val isPrivate: Boolean,
    val updatedAt: Long,
    val title: String,
    val description: String,
    val url: String
)

/** One keyword on the Keywords screen: its canonical spelling and visible bookmark count. */
data class KeywordRow(val key: String, val value: String, val count: Int)

/** One alias as the Keywords screen shows it: `fromValue → toValue`, the target's live spelling when a bookmark holds it. */
data class AliasRow(val fromKey: String, val fromValue: String, val toValue: String)

/** One dismissed pair with the live spelling of each key. */
data class DismissalRow(val firstKey: String, val secondKey: String, val firstValue: String, val secondValue: String, val reason: String)

/** Entity aliases and merge dismissals: the storage behind merge suggestions and merges. */
@Dao
interface EntityMergeDao {
    @Query(
        """SELECT e.bookmarkId AS bookmarkId, e.skeletonKey AS `key`, e.value AS value, b.domain AS domain,
            b.createdAt AS createdAt, b.isPrivate AS isPrivate
            FROM bookmark_entities e JOIN bookmarks b ON b.id = e.bookmarkId ORDER BY e.bookmarkId, e.position"""
    )
    suspend fun vocabulary(): List<VocabularyEntry>

    /** The library's entity spellings, most frequent first; Private rows count only while Private content is shown. */
    @Query("""SELECT MIN(e.value) FROM bookmark_entities e JOIN bookmarks b ON b.id = e.bookmarkId
        WHERE (:showPrivate OR NOT b.isPrivate)
        GROUP BY e.skeletonKey ORDER BY COUNT(*) DESC, MIN(e.value)""")
    suspend fun entitiesByFrequency(showPrivate: Boolean): List<String>

    @Query("SELECT id, isPrivate, updatedAt, title, description, url FROM bookmarks")
    suspend fun evidenceTexts(): List<EvidenceText>

    @Query(
        """SELECT e.skeletonKey AS `key`,
            (SELECT c.value FROM bookmark_entities c WHERE c.skeletonKey = e.skeletonKey ORDER BY c.bookmarkId, c.position LIMIT 1) AS value,
            COUNT(DISTINCT e.bookmarkId) AS count
            FROM bookmark_entities e JOIN bookmarks b ON b.id = e.bookmarkId
            WHERE :showPrivate OR b.isPrivate = 0
            GROUP BY e.skeletonKey ORDER BY value COLLATE NOCASE"""
    )
    fun observeKeywords(showPrivate: Boolean): Flow<List<KeywordRow>>

    /** Hidden while Private is hidden: sources that were Private-only, and targets held only by Private bookmarks. */
    @Query(
        """SELECT fromKey, fromValue,
            COALESCE((SELECT c.value FROM bookmark_entities c WHERE c.skeletonKey = a.toKey ORDER BY c.bookmarkId, c.position LIMIT 1), a.toValue) AS toValue
            FROM entity_aliases a
            WHERE :showPrivate OR (a.fromPrivateOnly = 0 AND (
                NOT EXISTS (SELECT 1 FROM bookmark_entities e WHERE e.skeletonKey = a.toKey)
                OR EXISTS (SELECT 1 FROM bookmark_entities e JOIN bookmarks b ON b.id = e.bookmarkId WHERE e.skeletonKey = a.toKey AND b.isPrivate = 0)))
            ORDER BY fromValue COLLATE NOCASE"""
    )
    fun observeAliases(showPrivate: Boolean): Flow<List<AliasRow>>

    /** Titles of bookmarks holding [key], newest first; feeds the AI closed choice. */
    @Query(
        """SELECT b.title FROM bookmark_entities e JOIN bookmarks b ON b.id = e.bookmarkId
            WHERE e.skeletonKey = :key AND (:showPrivate OR b.isPrivate = 0)
            ORDER BY b.createdAt DESC LIMIT :limit"""
    )
    suspend fun titlesFor(key: String, showPrivate: Boolean, limit: Int): List<String>

    @Query("SELECT * FROM entity_aliases ORDER BY fromKey")
    suspend fun allAliases(): List<EntityAliasEntity>

    @Query("SELECT * FROM entity_aliases WHERE fromKey = :fromKey")
    suspend fun alias(fromKey: String): EntityAliasEntity?

    /** Re-points a chain; `fromValue` and `fromPrivateOnly` stay as they were. */
    @Query("UPDATE entity_aliases SET toKey = :toKey, toValue = :toValue WHERE toKey = :oldToKey")
    suspend fun repoint(oldToKey: String, toKey: String, toValue: String)

    @Upsert
    suspend fun upsertAlias(row: EntityAliasEntity)

    @Upsert
    suspend fun upsertAliases(rows: List<EntityAliasEntity>)

    @Query("DELETE FROM entity_aliases WHERE fromKey = :fromKey")
    suspend fun deleteAlias(fromKey: String)

    @Query("DELETE FROM entity_aliases")
    suspend fun deleteAllAliases()

    @Query("DELETE FROM entity_merge_dismissals")
    suspend fun deleteAllDismissals()

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertDismissals(rows: List<EntityMergeDismissalEntity>): List<Long>

    @Query("SELECT * FROM entity_merge_dismissals ORDER BY firstKey, secondKey")
    suspend fun dismissedPairs(): List<EntityMergeDismissalEntity>

    @Query("DELETE FROM entity_merge_dismissals WHERE firstKey = :key OR secondKey = :key")
    suspend fun deleteDismissalsMentioning(key: String)

    @Query("DELETE FROM entity_merge_dismissals WHERE firstKey = :firstKey AND secondKey = :secondKey")
    suspend fun deleteDismissal(firstKey: String, secondKey: String)

    /** Rows whose two keys both have a holder visible under [showPrivate]; values are live canonical spellings. */
    @Query(
        """SELECT d.firstKey AS firstKey, d.secondKey AS secondKey, d.reason AS reason,
            (SELECT c.value FROM bookmark_entities c WHERE c.skeletonKey = d.firstKey ORDER BY c.bookmarkId, c.position LIMIT 1) AS firstValue,
            (SELECT c.value FROM bookmark_entities c WHERE c.skeletonKey = d.secondKey ORDER BY c.bookmarkId, c.position LIMIT 1) AS secondValue
            FROM entity_merge_dismissals d
            WHERE EXISTS (SELECT 1 FROM bookmark_entities e JOIN bookmarks b ON b.id = e.bookmarkId WHERE e.skeletonKey = d.firstKey AND (:showPrivate OR b.isPrivate = 0))
            AND EXISTS (SELECT 1 FROM bookmark_entities e JOIN bookmarks b ON b.id = e.bookmarkId WHERE e.skeletonKey = d.secondKey AND (:showPrivate OR b.isPrivate = 0))
            ORDER BY d.createdAt DESC"""
    )
    fun observeDismissals(showPrivate: Boolean): Flow<List<DismissalRow>>
}
