package me.bubblespark.tidilo.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

@Dao
interface EngagementDao {
    @Insert
    suspend fun insert(event: EngagementEventEntity)

    @Insert
    suspend fun insertAll(events: List<EngagementEventEntity>)

    @Query("SELECT * FROM engagement_events WHERE bookmarkId = :bookmarkId ORDER BY at, id")
    suspend fun eventsFor(bookmarkId: String): List<EngagementEventEntity>

    /**
     * Deletes events older than [cutoff], except each bookmark's latest Detail view or browser open
     * (types 2 and 3), which Discover needs to tell "never opened" apart from "opened long ago".
     */
    @Query("""DELETE FROM engagement_events WHERE at < :cutoff AND id NOT IN (
        SELECT MAX(id) FROM engagement_events WHERE type IN (2, 3) GROUP BY bookmarkId)""")
    suspend fun deleteOlderThan(cutoff: Long): Int

    /** Deletes events whose bookmark is neither active nor in Trash. */
    @Query("DELETE FROM engagement_events WHERE bookmarkId NOT IN (SELECT id FROM bookmarks UNION SELECT id FROM trashed_bookmarks)")
    suspend fun deleteOrphans(): Int
}
