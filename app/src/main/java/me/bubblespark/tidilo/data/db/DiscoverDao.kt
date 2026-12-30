package me.bubblespark.tidilo.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * Discover storage: engine input, daily snapshot and weekly map, suppressions, topic mutes, and the
 * live shelves. Event type literals: 2 DETAIL, 3 BROWSER_OPEN, 8 IMPRESSION, 9 DECK_FLICK.
 */
@Dao
interface DiscoverDao {
    // ---- Engine input ----

    /** The characters are tab, line breaks, space, and the full-width space: a plain TRIM removes only spaces. */
    @Query("""SELECT b.id, b.createdAt, b.lastInteractedAt, b.isPrivate, b.ogImageUrl IS NOT NULL AS hasOgImage,
        b.domain, b.subcategory, b.rssFeedId,
        (b.isLiked OR EXISTS (SELECT 1 FROM bookmark_collection_cross_ref r WHERE r.bookmarkId = b.id)) AS isProtected,
        TRIM(b.note, char(9, 10, 13, 32, 12288)) <> '' AS hasNote
        FROM bookmarks b""")
    suspend fun candidates(): List<DiscoverCandidateProjection>

    @Query("SELECT bookmarkId, skeletonKey, value FROM bookmark_entities ORDER BY bookmarkId, position")
    suspend fun entityRefs(): List<DiscoverEntityProjection>

    /** Events inside the retention window plus the latest open of each bookmark at any age. */
    @Query("SELECT bookmarkId, type, at FROM engagement_events WHERE at >= :cutoff OR type IN (2, 3)")
    suspend fun events(cutoff: Long): List<DiscoverEventProjection>

    @Query("SELECT DISTINCT bookmarkId FROM engagement_events WHERE type = 9 AND at >= :since")
    suspend fun flickedSince(since: Long): List<String>

    @Query("SELECT EXISTS (SELECT 1 FROM engagement_events WHERE bookmarkId = :bookmarkId AND type = :type AND at >= :since)")
    suspend fun hasEventSince(bookmarkId: String, type: Int, since: Long): Boolean

    // ---- Snapshot ----

    /** Set by an entity merge or its Undo; every row, since refresh only reads today's day and this week. */
    @Query("UPDATE discover_snapshot_meta SET stale = 1")
    suspend fun markAllStale()

    @Query("SELECT * FROM discover_snapshot_meta WHERE scope = :scope AND day = :day")
    suspend fun meta(scope: Int, day: Long): DiscoverSnapshotMetaEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMeta(meta: DiscoverSnapshotMetaEntity)

    @Query("DELETE FROM discover_snapshot WHERE day = :day")
    suspend fun deleteSnapshotDay(day: Long)

    @Insert
    suspend fun insertSnapshot(rows: List<DiscoverSnapshotEntity>)

    @Query("DELETE FROM discover_map WHERE week = :week")
    suspend fun deleteMapWeek(week: Long)

    @Insert
    suspend fun insertMap(rows: List<DiscoverMapEntity>)

    @Query("SELECT bookmarkId FROM discover_snapshot WHERE shelf = 1 AND day >= :sinceDay AND day < :beforeDay")
    suspend fun heroIds(sinceDay: Long, beforeDay: Long): List<String>

    @Query("SELECT * FROM discover_snapshot WHERE shelf = 8 AND day >= :sinceDay AND day < :beforeDay ORDER BY day, position")
    suspend fun connectionRows(sinceDay: Long, beforeDay: Long): List<DiscoverSnapshotEntity>

    @Query("SELECT * FROM discover_snapshot WHERE day = :day ORDER BY shelf, position")
    fun observeSnapshot(day: Long): Flow<List<DiscoverSnapshotEntity>>

    @Query("SELECT * FROM bookmarks WHERE id IN (SELECT bookmarkId FROM discover_snapshot WHERE day = :day)")
    fun observeSnapshotBookmarks(day: Long): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM discover_map WHERE week = :week ORDER BY position")
    fun observeMap(week: Long): Flow<List<DiscoverMapEntity>>

    @Query("SELECT COUNT(*) FROM bookmarks WHERE (:showPrivate OR NOT isPrivate)")
    fun observeLibraryCount(showPrivate: Boolean): Flow<Int>

    // ---- Suppressions and mutes ----

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSuppression(suppression: RediscoverySuppressionEntity)

    @Query("DELETE FROM rediscovery_suppressions WHERE bookmarkId = :bookmarkId")
    suspend fun deleteSuppression(bookmarkId: String)

    @Query("SELECT bookmarkId FROM rediscovery_suppressions WHERE permanent OR until > :now")
    suspend fun activeSuppressedIds(now: Long): List<String>

    @Query("SELECT * FROM rediscovery_suppressions")
    fun observeSuppressions(): Flow<List<RediscoverySuppressionEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMute(mute: RediscoveryTopicMuteEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMutes(mutes: List<RediscoveryTopicMuteEntity>): List<Long>

    @Query("DELETE FROM rediscovery_topic_mutes WHERE axis = :axis AND `key` = :key")
    suspend fun deleteMute(axis: Int, key: String)

    @Query("SELECT EXISTS (SELECT 1 FROM rediscovery_topic_mutes WHERE axis = :axis AND `key` = :key)")
    suspend fun hasMute(axis: Int, key: String): Boolean

    @Query("SELECT * FROM rediscovery_topic_mutes")
    suspend fun mutes(): List<RediscoveryTopicMuteEntity>

    @Query("SELECT * FROM rediscovery_topic_mutes")
    fun observeMutes(): Flow<List<RediscoveryTopicMuteEntity>>

    // ---- Live shelves ----

    @Query("""SELECT * FROM bookmarks WHERE rssFeedId IS NULL AND createdAt >= :since AND (:showPrivate OR NOT isPrivate)
        AND id NOT IN (SELECT bookmarkId FROM rediscovery_suppressions WHERE permanent OR until > :now)
        ORDER BY createdAt DESC, id DESC LIMIT :limit""")
    fun observeJustSaved(since: Long, now: Long, showPrivate: Boolean, limit: Int): Flow<List<BookmarkEntity>>

    /** "Unread from RSS" members at this moment: unread RSS articles, newest first. */
    @Query("""SELECT b.id FROM bookmarks b WHERE b.rssFeedId IS NOT NULL AND b.lastInteractedAt IS NULL AND (:showPrivate OR NOT b.isPrivate)
        AND (b.createdAt > :unreadCutoff OR b.isLiked OR EXISTS (SELECT 1 FROM bookmark_collection_cross_ref r WHERE r.bookmarkId = b.id))
        AND b.id NOT IN (SELECT bookmarkId FROM rediscovery_suppressions WHERE permanent OR until > :now)
        ORDER BY b.createdAt DESC, b.id DESC LIMIT :limit""")
    suspend fun freshRssIds(now: Long, unreadCutoff: Long, showPrivate: Boolean, limit: Int): List<String>

    /** The selected [ids] that still satisfy the "Unread from RSS" rule, newest first. */
    @Query("""SELECT b.*, (b.isLiked OR EXISTS (SELECT 1 FROM bookmark_collection_cross_ref r WHERE r.bookmarkId = b.id)) AS isProtected
        FROM bookmarks b WHERE b.id IN (:ids) AND b.rssFeedId IS NOT NULL AND b.lastInteractedAt IS NULL AND (:showPrivate OR NOT b.isPrivate)
        AND (b.createdAt > :unreadCutoff OR b.isLiked OR EXISTS (SELECT 1 FROM bookmark_collection_cross_ref r WHERE r.bookmarkId = b.id))
        AND b.id NOT IN (SELECT bookmarkId FROM rediscovery_suppressions WHERE permanent OR until > :now)
        ORDER BY b.createdAt DESC, b.id DESC""")
    fun observeFreshRssIn(ids: List<String>, now: Long, unreadCutoff: Long, showPrivate: Boolean): Flow<List<FreshRssRow>>

    @Query("SELECT * FROM bookmarks WHERE id IN (:ids)")
    suspend fun bookmarksByIds(ids: List<String>): List<BookmarkEntity>

    @Query("SELECT * FROM bookmarks WHERE id IN (:ids)")
    fun observeBookmarksByIds(ids: List<String>): Flow<List<BookmarkEntity>>

    // ---- Maintenance and reset ----

    @Query("DELETE FROM discover_snapshot WHERE day < :beforeDay")
    suspend fun pruneSnapshot(beforeDay: Long): Int

    @Query("DELETE FROM discover_map WHERE week < :beforeWeek")
    suspend fun pruneMap(beforeWeek: Long): Int

    @Query("DELETE FROM discover_snapshot_meta WHERE (scope = 0 AND day < :beforeDay) OR (scope = 1 AND day < :beforeWeek)")
    suspend fun pruneMeta(beforeDay: Long, beforeWeek: Long): Int

    @Query("DELETE FROM rediscovery_suppressions WHERE NOT permanent AND (until IS NULL OR until <= :now)")
    suspend fun deleteExpiredSuppressions(now: Long): Int

    /** Suppressions whose bookmark is neither active nor in Trash. */
    @Query("DELETE FROM rediscovery_suppressions WHERE bookmarkId NOT IN (SELECT id FROM bookmarks UNION SELECT id FROM trashed_bookmarks)")
    suspend fun deleteOrphanSuppressions(): Int

    @Query("DELETE FROM discover_snapshot")
    suspend fun clearSnapshot()

    @Query("DELETE FROM discover_map")
    suspend fun clearMap()

    @Query("DELETE FROM discover_snapshot_meta")
    suspend fun clearMeta()

    @Query("DELETE FROM rediscovery_suppressions")
    suspend fun clearSuppressions()

    @Query("DELETE FROM rediscovery_topic_mutes")
    suspend fun clearMutes()

    @Query("DELETE FROM engagement_events")
    suspend fun clearEvents()

    // ---- Vocabulary health ----

    @Query("""
        WITH visible_bookmarks AS (
            SELECT id FROM bookmarks WHERE (:showPrivate OR NOT isPrivate)
        ),
        bookmark_entity_counts AS (
            SELECT vb.id, COUNT(DISTINCT be.skeletonKey) AS entityCount
            FROM visible_bookmarks vb
            LEFT JOIN bookmark_entities be ON be.bookmarkId = vb.id
            GROUP BY vb.id
        ),
        entity_df AS (
            SELECT be.skeletonKey, COUNT(DISTINCT be.bookmarkId) AS df
            FROM bookmark_entities be
            INNER JOIN visible_bookmarks vb ON vb.id = be.bookmarkId
            GROUP BY be.skeletonKey
        )
        SELECT
            (SELECT COUNT(*) FROM bookmark_entity_counts) AS totalBookmarks,
            COALESCE((SELECT SUM(CASE WHEN entityCount >= 1 THEN 1 ELSE 0 END) FROM bookmark_entity_counts), 0) AS bookmarksWithAtLeast1Entity,
            COALESCE((SELECT SUM(CASE WHEN entityCount >= 2 THEN 1 ELSE 0 END) FROM bookmark_entity_counts), 0) AS bookmarksWithAtLeast2Entities,
            (SELECT COUNT(*) FROM entity_df) AS totalEntities,
            COALESCE((SELECT SUM(CASE WHEN df BETWEEN 2 AND 5 THEN 1 ELSE 0 END) FROM entity_df), 0) AS connectionsPoolEntities,
            COALESCE((SELECT SUM(CASE WHEN df = 1 THEN 1 ELSE 0 END) FROM entity_df), 0) AS singletonEntities
    """)
    fun observeVocabularyHealth(showPrivate: Boolean): Flow<VocabularyHealthRow>
}

/** Narrow projection of active-library entity vocabulary health metrics. */
data class VocabularyHealthRow(
    val totalBookmarks: Int,
    val bookmarksWithAtLeast1Entity: Int,
    val bookmarksWithAtLeast2Entities: Int,
    val totalEntities: Int,
    val connectionsPoolEntities: Int,
    val singletonEntities: Int
)
