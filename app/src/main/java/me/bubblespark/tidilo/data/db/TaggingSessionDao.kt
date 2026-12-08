package me.bubblespark.tidilo.data.db

import androidx.room.Dao
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

private const val ELIGIBLE = """b.rssFeedId IS NULL AND (:showPrivate OR NOT b.isPrivate)
    AND NOT EXISTS (SELECT 1 FROM bookmark_entities e WHERE e.bookmarkId = b.id)
    AND b.id NOT IN (SELECT bookmarkId FROM rediscovery_suppressions WHERE permanent OR until > :now)"""

/** A bookmark a Tagging Session may review; narrow projection, no content columns. */
data class SessionBookmarkRow(
    val id: String,
    val url: String,
    val title: String,
    val domain: String?,
    val ogImageUrl: String?,
    val category: String?,
    val subcategory: String?,
    val createdAt: Long,
    val lastInteractedAt: Long?
)

/**
 * Tagging Session reads. Eligible: active, no entities, not RSS, not hidden from Discover, and not Private
 * while Private content is hidden. Recent skips are filtered by the caller, never bound as SQL variables.
 */
@Dao
interface TaggingSessionDao {
    @Query("""SELECT b.id FROM bookmarks b
        WHERE $ELIGIBLE""")
    fun observeEligibleIds(showPrivate: Boolean, now: Long): Flow<List<String>>

    @Query("""SELECT b.id, b.url, b.title, b.domain, b.ogImageUrl, b.category, b.subcategory, b.createdAt, b.lastInteractedAt FROM bookmarks b
        WHERE $ELIGIBLE
        ORDER BY b.lastInteractedAt IS NOT NULL, b.createdAt, b.id""")
    suspend fun eligible(showPrivate: Boolean, now: Long): List<SessionBookmarkRow>

    /** The library's most frequent entity spellings; Private rows count only while Private content is shown. */
    @Query("""SELECT MIN(e.value) FROM bookmark_entities e JOIN bookmarks b ON b.id = e.bookmarkId
        WHERE (:showPrivate OR NOT b.isPrivate)
        GROUP BY e.skeletonKey ORDER BY COUNT(*) DESC, MIN(e.value) LIMIT :limit""")
    suspend fun topEntities(showPrivate: Boolean, limit: Int): List<String>
}
