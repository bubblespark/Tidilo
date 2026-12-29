package me.bubblespark.tidilo.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction

/** What the keyword model has done with a bookmark; see `docs/keyword_model.md` §6. A bookmark without a row has no state. */
enum class TaggingState { WAITING, LEFT_OVER, CHECKED }

/**
 * Without a foreign key, like engagement events: the state outlives Trash and every write that builds the bookmark row
 * again. Daily maintenance deletes the rows of bookmarks that are gone.
 */
@Entity(tableName = "keyword_tagging")
data class KeywordTaggingEntity(
    @PrimaryKey val bookmarkId: String,
    val state: TaggingState,
    /** Belongs to the run of the Discover card, until Undo or Close. */
    val inRun: Boolean = false,
    /** How often the model began to read the bookmark without a result. */
    @ColumnInfo(defaultValue = "0") val attempts: Int = 0
)

/** A keyword the card's run added, also on a bookmark outside the run through promotion. */
@Entity(tableName = "keyword_run_additions", primaryKeys = ["bookmarkId", "skeletonKey"])
data class KeywordRunAddition(val bookmarkId: String, val skeletonKey: String)

@Dao
interface KeywordTaggingDao {
    @Query("SELECT * FROM keyword_tagging WHERE bookmarkId = :bookmarkId")
    suspend fun find(bookmarkId: String): KeywordTaggingEntity?

    /** Bookmarks that already have a state keep it. For new saves, pass only bookmarks that did not exist before. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertNew(rows: List<KeywordTaggingEntity>)

    @Query("""INSERT INTO keyword_tagging (bookmarkId, state, inRun) VALUES (:bookmarkId, 'CHECKED', 0)
        ON CONFLICT (bookmarkId) DO UPDATE SET state = 'CHECKED'""")
    suspend fun check(bookmarkId: String)

    /**
     * The next bookmark for the model: waiting, not in Trash, and without page details that are still on the way. One that
     * failed comes after all others.
     */
    @Query("""SELECT t.* FROM keyword_tagging t JOIN bookmarks b ON b.id = t.bookmarkId
        WHERE t.state = 'WAITING' AND NOT EXISTS (SELECT 1 FROM bookmark_enrichment_queue q WHERE q.bookmarkId = b.id AND q.state = 'WAITING')
        ORDER BY t.attempts, b.createdAt DESC, b.id LIMIT 1""")
    suspend fun nextWaiting(): KeywordTaggingEntity?

    @Query("UPDATE keyword_tagging SET attempts = attempts + 1 WHERE bookmarkId = :bookmarkId")
    suspend fun countAttempt(bookmarkId: String)

    @Query("UPDATE keyword_tagging SET attempts = MAX(attempts - 1, 0) WHERE bookmarkId = :bookmarkId")
    suspend fun takeBackAttempt(bookmarkId: String)

    /**
     * The stored name of the bookmark's site, else of its feed, or empty. A page without a site name stores its host.
     * Null when the bookmark was deleted or moved to Trash.
     */
    @Query("""SELECT COALESCE(
        (SELECT p.displayName FROM domain_policies p WHERE p.domain = b.domain AND LOWER(TRIM(p.displayName)) NOT IN ('', b.domain, 'www.' || b.domain)),
        (SELECT f.title FROM rss_feeds f WHERE f.id = b.rssFeedId), '')
        FROM bookmarks b WHERE b.id = :bookmarkId""")
    suspend fun siteName(bookmarkId: String): String?

    /** The newest titles of other bookmarks of the same site, few enough for a site with thousands of them. */
    @Query("""SELECT o.title FROM bookmarks b JOIN bookmarks o ON o.domain = b.domain AND o.id != b.id
        WHERE b.id = :bookmarkId ORDER BY o.createdAt DESC, o.id LIMIT 50""")
    suspend fun otherTitles(bookmarkId: String): List<String>

    /** Tagging was switched off. Reaches bookmarks in Trash too. */
    @Query("UPDATE keyword_tagging SET state = 'LEFT_OVER', attempts = 0 WHERE state = 'WAITING'")
    suspend fun leaveAllOver()

    /** Bookmarks that were checked meanwhile join the run but stay checked. */
    @Transaction
    suspend fun startRun(bookmarkIds: List<String>) {
        insertNew(bookmarkIds.map { KeywordTaggingEntity(it, TaggingState.WAITING) })
        bookmarkIds.chunked(500).forEach { joinRun(it) }
    }

    @Query("""UPDATE keyword_tagging SET inRun = 1, state = CASE state WHEN 'LEFT_OVER' THEN 'WAITING' ELSE state END
        WHERE bookmarkId IN (:bookmarkIds)""")
    suspend fun joinRun(bookmarkIds: List<String>)

    @Query("UPDATE keyword_tagging SET state = 'LEFT_OVER', attempts = 0 WHERE state = 'WAITING' AND inRun")
    suspend fun stopRun()

    /** After Undo or Close: the card never offers its bookmarks again, and the record is gone. */
    @Transaction
    suspend fun endRun() {
        checkRun()
        deleteAdditions()
    }

    @Query("UPDATE keyword_tagging SET state = 'CHECKED', inRun = 0 WHERE inRun")
    suspend fun checkRun()

    @Query("DELETE FROM keyword_run_additions")
    suspend fun deleteAdditions()

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAdditions(rows: List<KeywordRunAddition>)

    @Query("SELECT * FROM keyword_run_additions ORDER BY bookmarkId, skeletonKey")
    suspend fun additions(): List<KeywordRunAddition>

    /** Deletes states whose bookmark is neither active nor in Trash. */
    @Query("DELETE FROM keyword_tagging WHERE bookmarkId NOT IN (SELECT id FROM bookmarks UNION SELECT id FROM trashed_bookmarks)")
    suspend fun deleteOrphanStates()

    @Query("DELETE FROM keyword_run_additions WHERE bookmarkId NOT IN (SELECT id FROM bookmarks UNION SELECT id FROM trashed_bookmarks)")
    suspend fun deleteOrphanAdditions()
}
