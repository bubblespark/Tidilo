package me.bubblespark.tidilo.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/** A bookmark's identity; no content is loaded. */
data class BookmarkIdentity(val id: String, val url: String)

/**
 * Queries of the library backup and its restore (`docs/backup_restore.md`). In the backup reads, with `includePrivate` false, a row is returned only
 * when nothing in it is known solely from Private content: a keyword, domain, or mute needs a saved bookmark
 * that is not Private.
 */
@Dao
interface BackupDao {
    @Query("SELECT COUNT(*) FROM bookmarks WHERE :includePrivate OR isPrivate = 0")
    suspend fun bookmarkCount(includePrivate: Boolean): Int

    @Query("SELECT * FROM bookmarks WHERE id > :after AND (:includePrivate OR isPrivate = 0) ORDER BY id LIMIT :limit")
    suspend fun bookmarks(after: String, includePrivate: Boolean, limit: Int): List<BookmarkEntity>

    @Query("SELECT * FROM bookmark_collection_cross_ref WHERE bookmarkId IN (:ids) ORDER BY bookmarkId, collectionId")
    suspend fun memberships(ids: List<String>): List<BookmarkCollectionCrossRef>

    @Query("SELECT * FROM entity_candidates WHERE bookmarkId IN (:ids) AND source = 'PAGE' ORDER BY bookmarkId, position")
    suspend fun pageTags(ids: List<String>): List<EntityCandidateEntity>

    @Query("SELECT * FROM entity_candidates WHERE bookmarkId IN (:ids) AND source = 'MODEL' ORDER BY bookmarkId, position")
    suspend fun modelCandidates(ids: List<String>): List<EntityCandidateEntity>

    @Query("SELECT * FROM keyword_tagging WHERE bookmarkId IN (:ids)")
    suspend fun taggingStates(ids: List<String>): List<KeywordTaggingEntity>

    @Query("SELECT * FROM engagement_events WHERE bookmarkId IN (:ids) ORDER BY bookmarkId, at, id")
    suspend fun events(ids: List<String>): List<EngagementEventEntity>

    @Query("SELECT * FROM rediscovery_suppressions WHERE bookmarkId IN (:ids)")
    suspend fun suppressions(ids: List<String>): List<RediscoverySuppressionEntity>

    @Query("SELECT * FROM collections ORDER BY id")
    suspend fun collections(): List<CollectionEntity>

    /** Subscriptions, and unsubscribed feeds that a saved bookmark still belongs to. */
    @Query(
        """SELECT * FROM rss_feeds f WHERE f.deleted = 0
            OR EXISTS (SELECT 1 FROM bookmarks b WHERE b.rssFeedId = f.id AND (:includePrivate OR b.isPrivate = 0))
            ORDER BY f.id"""
    )
    suspend fun feeds(includePrivate: Boolean): List<RssFeedEntity>

    @Query("SELECT domain FROM domain_policies WHERE isPrivate = 1")
    suspend fun privateDomains(): List<String>

    @Query(
        """SELECT * FROM domain_policies p WHERE :includePrivate OR (p.isPrivate = 0
            AND EXISTS (SELECT 1 FROM bookmarks b WHERE b.domain = p.domain AND b.isPrivate = 0))
            ORDER BY p.domain"""
    )
    suspend fun domains(includePrivate: Boolean): List<DomainPolicyEntity>

    /** Narrower than [EntityMergeDao.observeAliases]: a target no saved bookmark holds may come from a deleted Private one. */
    @Query(
        """SELECT * FROM entity_aliases a WHERE :includePrivate OR (a.fromPrivateOnly = 0
            AND EXISTS (SELECT 1 FROM bookmark_entities e JOIN bookmarks b ON b.id = e.bookmarkId WHERE e.skeletonKey = a.toKey AND b.isPrivate = 0))
            ORDER BY a.fromKey"""
    )
    suspend fun aliases(includePrivate: Boolean): List<EntityAliasEntity>

    @Query(
        """SELECT * FROM entity_merge_dismissals d WHERE :includePrivate OR (
            EXISTS (SELECT 1 FROM bookmark_entities e JOIN bookmarks b ON b.id = e.bookmarkId WHERE e.skeletonKey = d.firstKey AND b.isPrivate = 0)
            AND EXISTS (SELECT 1 FROM bookmark_entities e JOIN bookmarks b ON b.id = e.bookmarkId WHERE e.skeletonKey = d.secondKey AND b.isPrivate = 0))
            ORDER BY d.firstKey, d.secondKey"""
    )
    suspend fun dismissals(includePrivate: Boolean): List<EntityMergeDismissalEntity>

    /** Axis literals are `TopicAxis.code`: 1 ENTITY, 2 SUBCATEGORY, 3 DOMAIN. */
    @Query(
        """SELECT * FROM rediscovery_topic_mutes m WHERE :includePrivate
            OR (m.axis = 1 AND EXISTS (SELECT 1 FROM bookmark_entities e JOIN bookmarks b ON b.id = e.bookmarkId WHERE e.skeletonKey = m.`key` AND b.isPrivate = 0))
            OR (m.axis = 2 AND EXISTS (SELECT 1 FROM bookmarks b WHERE b.subcategory = m.`key` AND b.isPrivate = 0))
            OR (m.axis = 3 AND EXISTS (SELECT 1 FROM bookmarks b WHERE b.domain = m.`key` AND b.isPrivate = 0)
                AND NOT EXISTS (SELECT 1 FROM domain_policies p WHERE p.domain = m.`key` AND p.isPrivate = 1))
            ORDER BY m.axis, m.`key`"""
    )
    suspend fun topicMutes(includePrivate: Boolean): List<RediscoveryTopicMuteEntity>

    // ---- Restore. Callers pass at most 500 values. ----

    @Query("SELECT id, url FROM bookmarks WHERE url IN (:urls)")
    suspend fun identitiesByUrl(urls: List<String>): List<BookmarkIdentity>

    /** Moves RSS articles at these URLs into the Library, as a manual save of the URL does, so retention keeps them. */
    @Query("UPDATE bookmarks SET rssFeedId = NULL WHERE url IN (:urls) AND rssFeedId IS NOT NULL")
    suspend fun keepRssArticles(urls: List<String>)

    /** Active and trashed bookmarks. */
    @Query("SELECT id, url FROM bookmarks WHERE id IN (:ids) UNION ALL SELECT id, url FROM trashed_bookmarks WHERE id IN (:ids)")
    suspend fun identitiesById(ids: List<String>): List<BookmarkIdentity>

    @Query("DELETE FROM engagement_events WHERE bookmarkId IN (:ids)")
    suspend fun deleteEvents(ids: List<String>)

    @Query("DELETE FROM keyword_tagging WHERE bookmarkId IN (:ids)")
    suspend fun deleteTaggingStates(ids: List<String>)

    @Query("DELETE FROM keyword_run_additions WHERE bookmarkId IN (:ids)")
    suspend fun deleteRunAdditions(ids: List<String>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMissingSuppressions(rows: List<RediscoverySuppressionEntity>)

    @Query("SELECT EXISTS (SELECT 1 FROM bookmark_entities WHERE skeletonKey = :key)")
    suspend fun hasKeyword(key: String): Boolean

    @Query("SELECT EXISTS (SELECT 1 FROM entity_aliases WHERE toKey = :key)")
    suspend fun isAliasTarget(key: String): Boolean
}
