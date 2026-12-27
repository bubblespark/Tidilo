package me.bubblespark.tidilo.data

import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.BookmarkDao
import me.bubblespark.tidilo.data.db.CandidateHolder
import me.bubblespark.tidilo.data.db.EntityCandidateDao
import me.bubblespark.tidilo.data.db.EntityCandidateEntity

/**
 * Bookmark ids among [holders] of one candidate key that the library corroborates: the key is a
 * candidate on at least two bookmarks or already an entity. A non-Private bookmark counts only
 * non-Private evidence; a bookmark at [EntityTagPolicy.MAX_ENTITIES] is skipped.
 * [entityPrivacy] holds the Private flag of every bookmark that has the key as an entity.
 */
fun promotionTargets(holders: List<CandidateHolder>, entityPrivacy: List<Boolean>): List<String> {
    val publicHolders = holders.count { !it.isPrivate }
    val publicEntity = entityPrivacy.any { !it }
    return holders.filter { holder ->
        val corroborated = if (holder.isPrivate) holders.size >= 2 || entityPrivacy.isNotEmpty()
            else publicHolders >= 2 || publicEntity
        corroborated && holder.entityCount < EntityTagPolicy.MAX_ENTITIES
    }.map { it.bookmarkId }
}

/**
 * Stores page tags as entity candidates and promotes them through the canonical entity write path.
 * Callers run each call inside their own database transaction.
 */
class EntityCandidateStore(
    private val candidates: EntityCandidateDao,
    private val bookmarks: BookmarkDao,
    private val clock: () -> Long = System::currentTimeMillis
) {
    constructor(database: AppDatabase, clock: () -> Long = System::currentTimeMillis) :
        this(database.entityCandidateDao(), database.bookmarkDao(), clock)

    /**
     * Replaces [bookmarkId]'s candidates with [rawPageTags] it does not already hold, then promotes them. Empty keeps them.
     * Of two forms of one name only one is stored, and none that gives way to an entity of the bookmark.
     * Aliased tags are stored as their target, so promotion counts the target's evidence.
     * With [promoteSelf] false, [bookmarkId] itself gains no entity here and keeps the candidate.
     */
    suspend fun collect(bookmarkId: String, rawPageTags: List<String>, promoteSelf: Boolean = true) {
        if (rawPageTags.isEmpty()) return
        val bookmark = bookmarks.getBookmarkById(bookmarkId) ?: return
        val pageTags = bookmarks.resolveAliasSpellings(rawPageTags)
        val owned = bookmark.entities.mapTo(mutableSetOf(), ::entitySkeletonKey)
        val rows = EntityTagPolicy.dropWeakerForms(pageTags)
            .filter { entitySkeletonKey(it).let { key -> key.isNotEmpty() && key !in owned } }
            .filterNot { tag -> bookmark.entities.any { EntityTagPolicy.givesWayTo(tag, it) } }
            .distinctBy(::entitySkeletonKey)
            .mapIndexed { position, value -> EntityCandidateEntity(bookmarkId, position, value) }
        candidates.deleteForBookmark(bookmarkId)
        if (rows.isNotEmpty()) candidates.insertAll(rows)
        // Keys this bookmark already owns are evidence for other holders, so they are promoted too.
        promote(pageTags.map(::entitySkeletonKey).filter { it.isNotEmpty() }, except = bookmarkId.takeUnless { promoteSelf })
    }

    /** Promotes every corroborated holder of [keys]; promoted rows are deleted, rows skipped at the limit or beside a stronger form, and rows of [except], stay. */
    suspend fun promote(keys: Collection<String>, except: String? = null) {
        for (key in keys.distinct()) {
            val holders = candidates.holders(key).filterNot { EntityTagPolicy.isAutomaticNoise(it.value) }
            if (holders.isEmpty()) continue
            for (id in promotionTargets(holders, candidates.entityPrivacy(key))) {
                if (id == except) continue
                val current = bookmarks.getBookmarkById(id) ?: continue
                // In the spelling the write below stores: "Switch2" of the page may be the library's "Switch 2".
                val value = bookmarks.canonicalizeEntities(listOf(holders.first { it.bookmarkId == id }.value)).single()
                if (current.entities.any { EntityTagPolicy.givesWayTo(value, it) }) continue
                bookmarks.updateTagAndPrivate(id, current.category, current.subcategory,
                    current.entities + value, current.isPrivate, clock())
                candidates.deleteKeys(id, listOf(key))
            }
        }
    }

    /** Daily pass: promotes candidates whose key has since become an entity on some bookmark. */
    suspend fun promoteMatchingEntities() = promote(candidates.keysMatchingEntities())
}
