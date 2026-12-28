package me.bubblespark.tidilo.data.db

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
    val inRun: Boolean = false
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

    /** Tagging was switched off. Reaches bookmarks in Trash too. */
    @Query("UPDATE keyword_tagging SET state = 'LEFT_OVER' WHERE state = 'WAITING'")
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

    @Query("UPDATE keyword_tagging SET state = 'LEFT_OVER' WHERE state = 'WAITING' AND inRun")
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
