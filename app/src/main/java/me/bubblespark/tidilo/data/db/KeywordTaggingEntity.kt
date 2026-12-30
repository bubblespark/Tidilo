package me.bubblespark.tidilo.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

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
    /** Belongs to the open run over existing bookmarks. */
    val inRun: Boolean = false,
    /** How often the model began to read the bookmark without a result. */
    @ColumnInfo(defaultValue = "0") val attempts: Int = 0,
    /** Had no keyword when the run started. */
    @ColumnInfo(defaultValue = "0") val emptyAtStart: Boolean = false
)

/** A keyword the open run added, also on a bookmark outside the run through promotion. */
@Entity(tableName = "keyword_run_additions", primaryKeys = ["bookmarkId", "skeletonKey"])
data class KeywordRunAddition(val bookmarkId: String, val skeletonKey: String)

/**
 * What the last finished run did, until the user closes it; at most one row. [emptyBefore] of its bookmarks had no
 * keyword at the start, and [emptyAfter] of these had none at the end.
 */
@Entity(tableName = "keyword_run_result")
data class KeywordRunResult(@PrimaryKey val id: Int = 1, val added: Int, val emptyBefore: Int, val emptyAfter: Int)

/** [total] and [done] are the open run's bookmarks outside Trash, 0 without a run. [offer] is 0 during a run, uncounted. */
data class KeywordRunState(val total: Int, val done: Int, val offer: Int, @Embedded val result: KeywordRunResult?)

/** The bookmarks a run would cover: left over, or without a state and a keyword. Not while page details are on the way. */
private const val OFFERED = """FROM bookmarks b LEFT JOIN keyword_tagging t ON t.bookmarkId = b.id
    WHERE (:showPrivate OR NOT b.isPrivate)
    AND (t.state = 'LEFT_OVER' OR (t.bookmarkId IS NULL AND NOT EXISTS (SELECT 1 FROM bookmark_entities e WHERE e.bookmarkId = b.id)))
    AND NOT EXISTS (SELECT 1 FROM bookmark_enrichment_queue q WHERE q.bookmarkId = b.id AND q.state = 'WAITING')"""

/** The model does not read bookmarks in Trash, so they hold up no run. */
private const val RUN_IS_OPEN =
    "EXISTS (SELECT 1 FROM keyword_tagging t JOIN bookmarks b ON b.id = t.bookmarkId WHERE t.inRun AND t.state = 'WAITING')"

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

    /** Tagging was switched off, which also stops a run. Reaches bookmarks in Trash too. */
    @Transaction
    suspend fun leaveAllOver() {
        stopRun()
        leaveWaitingOver()
    }

    @Query("UPDATE keyword_tagging SET state = 'LEFT_OVER', attempts = 0 WHERE state = 'WAITING'")
    suspend fun leaveWaitingOver()

    /** One statement, so that nobody sees a run that ended without its result or its rest. It skips the count during a run. */
    @Query("""SELECT r.total, r.done, CASE WHEN r.total > 0 THEN 0 ELSE (SELECT COUNT(*) $OFFERED) END AS offer, f.*
        FROM (SELECT COUNT(*) AS total, COALESCE(SUM(t.state != 'WAITING'), 0) AS done
            FROM keyword_tagging t JOIN bookmarks b ON b.id = t.bookmarkId WHERE t.inRun) r
        LEFT JOIN keyword_run_result f""")
    fun observeRun(showPrivate: Boolean): Flow<KeywordRunState>

    /** Starts a run over the offered bookmarks. Does nothing while one is open. */
    @Transaction
    suspend fun startRun(showPrivate: Boolean) {
        if (isRunOpen()) return
        leaveRun()
        deleteRunResult()
        joinRun(showPrivate)
    }

    @Query("SELECT $RUN_IS_OPEN")
    suspend fun isRunOpen(): Boolean

    @Query("""INSERT OR REPLACE INTO keyword_tagging (bookmarkId, state, inRun, attempts, emptyAtStart)
        SELECT b.id, 'WAITING', 1, 0, NOT EXISTS (SELECT 1 FROM bookmark_entities k WHERE k.bookmarkId = b.id) $OFFERED""")
    suspend fun joinRun(showPrivate: Boolean)

    /** What was not read is left over. Does nothing when everything was read, because the run is about to finish. */
    @Transaction
    suspend fun stopRun() {
        if (isRunOpen()) leaveRun()
    }

    /** Whether a run waits for [finishRun]. */
    @Query("SELECT EXISTS (SELECT 1 FROM keyword_tagging WHERE inRun) AND NOT $RUN_IS_OPEN")
    fun observeRunIsOver(): Flow<Boolean>

    /** Fixes the numbers of a run that is over. Without a bookmark outside Trash there is nothing to report. */
    @Transaction
    suspend fun finishRun() {
        if (isRunOpen()) return
        insertRunResult()
        leaveRun()
    }

    @Query("""INSERT OR REPLACE INTO keyword_run_result (id, added, emptyBefore, emptyAfter)
        SELECT 1, (SELECT COUNT(*) FROM keyword_run_additions a JOIN bookmarks o ON o.id = a.bookmarkId), r.emptyBefore, r.emptyAfter
        FROM (SELECT COUNT(*) AS total, SUM(t.emptyAtStart) AS emptyBefore,
                SUM(t.emptyAtStart AND NOT EXISTS (SELECT 1 FROM bookmark_entities e WHERE e.bookmarkId = b.id)) AS emptyAfter
            FROM keyword_tagging t JOIN bookmarks b ON b.id = t.bookmarkId WHERE t.inRun) r
        WHERE r.total > 0""")
    suspend fun insertRunResult()

    @Query("DELETE FROM keyword_run_result")
    suspend fun deleteRunResult()

    /** No bookmark is in a run any more, and what waits in one, also in Trash, is left over. */
    @Transaction
    suspend fun leaveRun() {
        leaveRunOver()
        deleteAdditions()
    }

    @Query("""UPDATE keyword_tagging SET state = CASE state WHEN 'WAITING' THEN 'LEFT_OVER' ELSE state END,
        attempts = 0, inRun = 0, emptyAtStart = 0 WHERE inRun""")
    suspend fun leaveRunOver()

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
