package me.bubblespark.tidilo.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import me.bubblespark.tidilo.data.entitySkeletonKey

/** Where a candidate comes from: the publisher's page tags, or the keyword model. */
enum class CandidateSource { PAGE, MODEL }

/**
 * A page tag or a name found by the keyword model that waits for library evidence before it becomes an entity of its bookmark.
 * Rows cascade with the bookmark, so Trash, purge, and RSS expiry remove them.
 */
@Entity(
    tableName = "entity_candidates",
    primaryKeys = ["bookmarkId", "source", "position"],
    foreignKeys = [ForeignKey(
        entity = BookmarkEntity::class, parentColumns = ["id"], childColumns = ["bookmarkId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index("bookmarkId"), Index("skeletonKey")]
)
data class EntityCandidateEntity(
    val bookmarkId: String,
    val position: Int,
    val value: String,
    val skeletonKey: String = entitySkeletonKey(value),
    val source: CandidateSource = CandidateSource.PAGE,
    /** From 0 to 1, only for names of the model. */
    val percentage: Double? = null
)
