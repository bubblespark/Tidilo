package me.bubblespark.tidilo.data

import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.BookmarkDao
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.CandidateHolder
import me.bubblespark.tidilo.data.db.CandidateSource
import me.bubblespark.tidilo.data.db.EntityCandidateDao
import me.bubblespark.tidilo.data.db.EntityCandidateEntity
import me.bubblespark.tidilo.data.db.KeywordRunAddition
import me.bubblespark.tidilo.data.db.KeywordTaggingDao
import me.bubblespark.tidilo.data.db.TaggingState

/** From here a name of the keyword model is a keyword at once. */
private const val KEYWORD_PERCENTAGE = 0.95
/** From here it is promoted with support, and is support itself. */
private const val SUPPORT_PERCENTAGE = 0.7
/** From here it is stored, for the tag editor only. */
private const val SUGGESTION_PERCENTAGE = 0.5

/** A cleaned name of the keyword model with its percentage from 0 to 1, never rounded. */
data class ModelName(val value: String, val percentage: Double)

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
 * Stores page tags and names of the keyword model as entity candidates and promotes them through the canonical entity
 * write path. Automatic keywords leave the updated time alone. While [modelOn] is false, names of the model are neither
 * promoted nor counted as support. Callers run each call inside their own database transaction.
 */
class EntityCandidateStore(
    private val candidates: EntityCandidateDao,
    private val bookmarks: BookmarkDao,
    private val tagging: KeywordTaggingDao,
    private val modelOn: Boolean
) {
    constructor(database: AppDatabase, modelOn: Boolean) :
        this(database.entityCandidateDao(), database.bookmarkDao(), database.keywordTaggingDao(), modelOn)

    /**
     * Replaces [bookmarkId]'s page tag candidates with [rawPageTags] it does not already hold, then promotes them. Empty keeps them.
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
        candidates.deleteSource(bookmarkId, CandidateSource.PAGE)
        if (rows.isNotEmpty()) candidates.insertAll(rows)
        // Keys this bookmark already owns are evidence for other holders, so they are promoted too.
        promote(pageTags.map(::entitySkeletonKey).filter { it.isNotEmpty() }, except = bookmarkId.takeUnless { promoteSelf })
    }

    /**
     * Stores what the keyword model found in [bookmarkId], sure names as keywords and the rest as candidates, promotes them,
     * and marks the bookmark as checked. Replaces only the model's own candidates. Keywords that a bookmark of a
     * run over existing bookmarks brings are recorded for its result. Returns every keyword added, also on other bookmarks; null, changing
     * nothing, when the bookmark is gone, in Trash, or no longer waiting.
     */
    suspend fun saveModelNames(bookmarkId: String, names: List<ModelName>): List<KeywordRunAddition>? {
        val state = tagging.find(bookmarkId)?.takeIf { it.state == TaggingState.WAITING } ?: return null
        val bookmark = bookmarks.getBookmarkById(bookmarkId) ?: return null
        val stored = names.filter { it.percentage >= SUGGESTION_PERCENTAGE && entitySkeletonKey(it.value).isNotEmpty() }.sortedByDescending { it.percentage }
        val spellings = bookmarks.findCanonicalEntitySpellings(stored.map { entitySkeletonKey(it.value) })
        val percentages = stored.map { it.copy(value = spellings[entitySkeletonKey(it.value)] ?: it.value) }
            .distinctBy { entitySkeletonKey(it.value) }.associate { it.value to it.percentage }
        val found = EntityTagPolicy.dropWeakerForms(percentages.keys.toList()) { percentages.getValue(it) >= KEYWORD_PERCENTAGE }
        val owned = bookmark.entities.mapTo(mutableSetOf(), ::entitySkeletonKey)
        val new = found.filter { name -> entitySkeletonKey(name) !in owned && bookmark.entities.none { EntityTagPolicy.givesWayTo(name, it) } }
        val keywords = new.filter { percentages.getValue(it) >= KEYWORD_PERCENTAGE }
            .take((EntityTagPolicy.MAX_ENTITIES - bookmark.entities.size).coerceAtLeast(0))
        if (keywords.isNotEmpty()) addKeywords(bookmark, keywords)
        candidates.deleteSource(bookmarkId, CandidateSource.MODEL)
        val rows = (new - keywords.toSet()).mapIndexed { position, name ->
            EntityCandidateEntity(bookmarkId, position, name, source = CandidateSource.MODEL, percentage = percentages[name])
        }
        if (rows.isNotEmpty()) candidates.insertAll(rows)
        tagging.check(bookmarkId)
        val added = keywords.map { KeywordRunAddition(bookmarkId, entitySkeletonKey(it)) } + promote(found.map(::entitySkeletonKey))
        if (state.inRun) tagging.insertAdditions(added)
        return added
    }

    /** A name that became a keyword leaves both sources, or it could come back after the user removed it. */
    private suspend fun addKeywords(bookmark: BookmarkEntity, names: List<String>) {
        bookmarks.updateTagAndPrivate(bookmark.id, bookmark.category, bookmark.subcategory,
            bookmark.entities + names, bookmark.isPrivate, bookmark.updatedAt)
        candidates.deleteKeys(bookmark.id, names.map(::entitySkeletonKey))
    }

    /**
     * Promotes every corroborated holder of [keys] and returns the keywords added; promoted rows are deleted, rows skipped
     * at the limit or beside a stronger form, and rows of [except], stay.
     */
    suspend fun promote(keys: Collection<String>, except: String? = null): List<KeywordRunAddition> {
        val added = mutableListOf<KeywordRunAddition>()
        for (key in keys.distinct()) {
            val holders = candidates.holders(key).filterNot { EntityTagPolicy.isAutomaticNoise(it.value) }
                .filter { it.source == CandidateSource.PAGE || (modelOn && (it.percentage ?: 0.0) >= SUPPORT_PERCENTAGE) }
                .distinctBy { it.bookmarkId }
            if (holders.isEmpty()) continue
            for (id in promotionTargets(holders, candidates.entityPrivacy(key))) {
                if (id == except) continue
                val current = bookmarks.getBookmarkById(id) ?: continue
                // In the spelling the write below stores: "Switch2" of the page may be the library's "Switch 2".
                val value = bookmarks.canonicalizeEntities(listOf(holders.first { it.bookmarkId == id }.value)).single()
                if (current.entities.any { EntityTagPolicy.givesWayTo(value, it) }) continue
                addKeywords(current, listOf(value))
                candidates.deleteKeys(id, listOf(key))
                added += KeywordRunAddition(id, entitySkeletonKey(value))
            }
        }
        return added
    }

    /** Daily pass: promotes candidates whose key has since become an entity on some bookmark. */
    suspend fun promoteMatchingEntities() = promote(candidates.keysMatchingEntities())
}
