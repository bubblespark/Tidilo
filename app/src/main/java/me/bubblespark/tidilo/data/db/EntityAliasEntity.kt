package me.bubblespark.tidilo.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A user-approved merge: the entity skeleton key [fromKey] resolves to [toKey] on every later write and
 * `#` search. Rows always point at the final target (no row's [toKey] is another row's [fromKey]).
 * [fromValue] and [fromPrivateOnly] are captured at merge time for display, since the merge rewrote every
 * bookmark that held the source. [toValue] is the target spelling used only while no active bookmark holds it.
 */
@Entity(tableName = "entity_aliases", indices = [Index("toKey")])
data class EntityAliasEntity(
    @PrimaryKey val fromKey: String,
    val fromValue: String,
    val fromPrivateOnly: Boolean,
    val toKey: String,
    val toValue: String,
    val createdAt: Long
)

/**
 * A pair of entity skeleton keys the user keeps separate ([USER]), or that an earlier version dismissed because AI
 * judged them different ([AI]; no longer written).
 * Keys are stored sorted ([firstKey] < [secondKey]), so either direction is one pair. Only keys are
 * stored, so a row reveals no Private spelling.
 */
@Entity(tableName = "entity_merge_dismissals", primaryKeys = ["firstKey", "secondKey"])
data class EntityMergeDismissalEntity(
    val firstKey: String,
    val secondKey: String,
    val reason: String,
    val createdAt: Long
) {
    companion object {
        const val USER = "USER"
        const val AI = "AI"

        fun of(a: String, b: String, reason: String, createdAt: Long): EntityMergeDismissalEntity {
            require(a != b) { "A dismissal needs two different keys" }
            return if (a < b) EntityMergeDismissalEntity(a, b, reason, createdAt)
            else EntityMergeDismissalEntity(b, a, reason, createdAt)
        }
    }
}
