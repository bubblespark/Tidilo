package me.bubblespark.tidilo.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.RawQuery
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow

/** How many active bookmarks carry [key]. */
data class EntityKeyFrequency(val key: String, val df: Int)

/** Reads behind Detail's related bookmarks. */
@Dao
interface RelatedBookmarkDao {
    /**
     * Emits whenever bookmarks or their entities change; the value means nothing. Room runs it on every write, so it
     * reads next to nothing and the real reads can wait for the writes to settle.
     */
    @Query("SELECT EXISTS (SELECT 1 FROM bookmarks) + EXISTS (SELECT 1 FROM bookmark_entities)")
    fun observeChanges(): Flow<Int>

    /** Frequencies of [keys], hidden Private bookmarks included. */
    @Query("SELECT skeletonKey AS `key`, COUNT(*) AS df FROM bookmark_entities WHERE skeletonKey IN (:keys) GROUP BY skeletonKey")
    suspend fun keyFrequencies(keys: List<String>): List<EntityKeyFrequency>

    /** Runs [BookmarkQueries.related]. */
    @RawQuery
    suspend fun ranked(query: SupportSQLiteQuery): List<BookmarkEntity>

    @Query("""SELECT * FROM bookmarks WHERE domain = :domain AND id <> :excludeId AND (:showPrivate OR NOT isPrivate)
        ORDER BY createdAt DESC, id LIMIT :limit""")
    suspend fun sameDomain(domain: String, excludeId: String, showPrivate: Boolean, limit: Int): List<BookmarkEntity>
}
