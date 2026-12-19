package me.bubblespark.tidilo.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.RawQuery
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow

/** How many of the [total] active bookmarks carry [key]. */
data class EntityKeyFrequency(val key: String, val df: Int, val total: Int)

/** Reads behind Detail's related bookmarks. */
@Dao
interface RelatedBookmarkDao {
    /**
     * Frequencies of the keys on bookmark [id], hidden Private bookmarks included. It reads both tables, so Room emits
     * again whenever bookmarks or their entities change, even while [id] has no entity.
     */
    @Query("""SELECT e.skeletonKey AS `key`, COUNT(*) AS df, (SELECT COUNT(*) FROM bookmarks) AS total
        FROM bookmark_entities e
        WHERE e.skeletonKey IN (SELECT skeletonKey FROM bookmark_entities WHERE bookmarkId = :id)
        GROUP BY e.skeletonKey""")
    fun observeKeyFrequencies(id: String): Flow<List<EntityKeyFrequency>>

    /** Runs [BookmarkQueries.related]. */
    @RawQuery
    suspend fun ranked(query: SupportSQLiteQuery): List<BookmarkEntity>

    @Query("""SELECT * FROM bookmarks WHERE domain = :domain AND id <> :excludeId AND (:showPrivate OR NOT isPrivate)
        ORDER BY createdAt DESC, id LIMIT :limit""")
    suspend fun sameDomain(domain: String, excludeId: String, showPrivate: Boolean, limit: Int): List<BookmarkEntity>
}
