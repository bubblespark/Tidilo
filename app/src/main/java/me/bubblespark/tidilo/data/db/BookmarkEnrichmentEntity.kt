package me.bubblespark.tidilo.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * A bookmark added from a browser bookmark file whose page details are still to be fetched. Rows cascade with the
 * bookmark. Not `import_tasks`: those are URLs that are not bookmarks yet, and their failures appear in Needs attention.
 */
@Entity(
    tableName = "bookmark_enrichment_queue",
    foreignKeys = [ForeignKey(
        entity = BookmarkEntity::class, parentColumns = ["id"], childColumns = ["bookmarkId"],
        onDelete = ForeignKey.CASCADE
    )]
)
data class BookmarkEnrichmentEntity(
    @PrimaryKey val bookmarkId: String,
    val attempts: Int = 0,
    /** Epoch milliseconds; 0 means now. */
    val retryAt: Long = 0,
    val state: String = WAITING
) {
    companion object {
        const val WAITING = "WAITING"
        const val FAILED = "FAILED"
    }
}

@Dao
interface BookmarkEnrichmentDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(rows: List<BookmarkEnrichmentEntity>)

    @Query("SELECT * FROM bookmark_enrichment_queue ORDER BY bookmarkId")
    suspend fun all(): List<BookmarkEnrichmentEntity>
}
