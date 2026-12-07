package me.bubblespark.tidilo.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import me.bubblespark.tidilo.data.entitySkeletonKey

/**
 * A publisher page tag waiting for library evidence before it becomes an entity of its bookmark.
 * Rows cascade with the bookmark, so Trash, purge, and RSS expiry remove them.
 */
@Entity(
    tableName = "entity_candidates",
    primaryKeys = ["bookmarkId", "position"],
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
    val skeletonKey: String = entitySkeletonKey(value)
)
