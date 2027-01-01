package me.bubblespark.tidilo.data.db

import androidx.paging.PagingSource
import androidx.room.RawQuery
import androidx.room.Transaction
import androidx.sqlite.db.SupportSQLiteQuery
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import me.bubblespark.tidilo.data.EntityTagPolicy
import me.bubblespark.tidilo.data.entitySkeletonKey
import me.bubblespark.tidilo.ui.screens.library.Tag

/** What the book pile of the navigation rail needs to know of one saved page. */
data class SavedPageRow(val createdAt: Long, val domain: String?, val opened: Boolean)

/**
 * Canonicalizing persistence boundary for active bookmarks.
 * Entity lists contain display values cleaned once at raw input, never raw prefixed strings.
 */
@Dao
abstract class BookmarkDao {
    @Query("UPDATE bookmarks SET isLiked = NOT isLiked, lastInteractedAt = CASE WHEN isLiked = 0 THEN :now ELSE lastInteractedAt END WHERE id = :id")
    abstract suspend fun toggleLike(id: String, now: Long)

    /** Renews interest for retention; returns 0 when no active bookmark has [id]. */
    @Query("UPDATE bookmarks SET lastInteractedAt = :now WHERE id = :id")
    abstract suspend fun touch(id: String, now: Long): Int

    @Query("SELECT isLiked FROM bookmarks WHERE id = :id")
    abstract suspend fun isLiked(id: String): Boolean?

    @Query("SELECT (SELECT COUNT(*) FROM bookmarks) AS active, (SELECT COUNT(*) FROM trashed_bookmarks) AS trash")
    abstract fun observeCollectionCounts(): Flow<me.bubblespark.tidilo.data.CollectionCounts>

    @RawQuery(observedEntities = [BookmarkEntity::class, BookmarkEntityOccurrence::class, EntityAliasEntity::class])
    abstract fun observeCount(query: SupportSQLiteQuery): Flow<Int>

    @Query("SELECT * FROM bookmarks WHERE id = :id LIMIT 1")
    abstract suspend fun getBookmarkById(id: String): BookmarkEntity?

    @Query("SELECT * FROM bookmarks WHERE url = :url LIMIT 1")
    abstract suspend fun getBookmarkByUrl(url: String): BookmarkEntity?

    @Query("UPDATE bookmarks SET rssFeedId = NULL WHERE id = :id")
    abstract suspend fun clearRssFeedId(id: String)

    @Upsert
    protected abstract suspend fun insertRow(bookmark: BookmarkEntity)

    @Upsert
    protected abstract suspend fun insertRows(bookmarks: List<BookmarkEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun insertOccurrences(rows: List<BookmarkEntityOccurrence>)

    @Query("DELETE FROM bookmark_entities WHERE bookmarkId = :id")
    protected abstract suspend fun deleteOccurrences(id: String)

    @Query("DELETE FROM bookmark_entities WHERE bookmarkId IN (:bookmarkIds)")
    protected abstract suspend fun deleteOccurrencesForBookmarks(bookmarkIds: List<String>)

    @Query("SELECT value FROM bookmark_entities WHERE skeletonKey = :skeletonKey ORDER BY bookmarkId, position LIMIT 1")
    abstract suspend fun canonicalEntityValue(skeletonKey: String): String?

    @Query("SELECT skeletonKey, value FROM bookmark_entities WHERE skeletonKey IN (:keys) ORDER BY bookmarkId, position")
    abstract suspend fun findSpellingsForKeys(keys: List<String>): List<BookmarkEntitySpelling>

    @Query("SELECT * FROM entity_aliases WHERE fromKey = :key")
    abstract suspend fun aliasFor(key: String): EntityAliasEntity?

    @Query("SELECT * FROM entity_aliases WHERE fromKey IN (:keys)")
    abstract suspend fun aliasesFor(keys: List<String>): List<EntityAliasEntity>

    @Query("UPDATE entity_aliases SET toValue = :value WHERE toKey = :key")
    protected abstract suspend fun updateAliasTargetValue(key: String, value: String)

    /**
     * Returns input skeletonKey -> canonical display value; first row per key wins, like [canonicalEntityValue].
     * An aliased key maps to its target's live spelling, or the alias's stored target spelling when no bookmark holds it.
     */
    open suspend fun findCanonicalEntitySpellings(keys: Collection<String>): Map<String, String> {
        if (keys.isEmpty()) return emptyMap()
        val result = mutableMapOf<String, String>()
        keys.chunked(500).forEach { chunk ->
            val aliases = aliasesFor(chunk).associateBy { it.fromKey }
            val lookup = chunk.map { aliases[it]?.toKey ?: it }.distinct()
            val spellings = mutableMapOf<String, String>()
            for (row in findSpellingsForKeys(lookup)) spellings.putIfAbsent(row.skeletonKey, row.value)
            for (key in chunk) {
                val alias = aliases[key]
                val spelling = if (alias != null) spellings[alias.toKey] ?: alias.toValue else spellings[key]
                if (spelling != null) result.putIfAbsent(key, spelling)
            }
        }
        return result
    }

    /** Maps each value whose key is aliased to its target spelling; other values are returned unchanged. */
    open suspend fun resolveAliasSpellings(values: List<String>): List<String> {
        if (values.isEmpty()) return values
        val keys = values.map(::entitySkeletonKey).filter { it.isNotEmpty() }.distinct()
        val aliases = keys.chunked(500).flatMap { aliasesFor(it) }.associateBy { it.fromKey }
        if (aliases.isEmpty()) return values
        return values.map { value ->
            val alias = aliases[entitySkeletonKey(value)] ?: return@map value
            canonicalEntityValue(alias.toKey) ?: alias.toValue
        }
    }

    /** Resolves already-cleaned display values; never strip a canonical leading hash again. */
    @Transaction
    open suspend fun canonicalizeEntities(entities: List<String>): List<String> =
        resolveEntities(entities, mutableMapOf())

    /**
     * [canonical] caches source key -> resolved (key, spelling) for one transaction, and the target key -> its own
     * resolution, so an aliased source and its target written in one bulk chunk share one spelling.
     */
    private suspend fun resolveEntities(entities: List<String>, canonical: MutableMap<String, Pair<String, String>>): List<String> {
        val seen = mutableSetOf<String>()
        val result = mutableListOf<String>()
        for (value in entities) {
            val sourceKey = entitySkeletonKey(value)
            if (sourceKey.isEmpty()) continue
            val (key, spelling) = canonical[sourceKey] ?: resolveEntity(sourceKey, value, canonical).also { canonical[sourceKey] = it }
            if (!seen.add(key)) continue
            if (result.size == EntityTagPolicy.MAX_ENTITIES) break
            result += spelling
        }
        return result
    }

    private suspend fun resolveEntity(sourceKey: String, value: String, canonical: MutableMap<String, Pair<String, String>>): Pair<String, String> {
        val alias = aliasFor(sourceKey)
        val key = alias?.toKey ?: sourceKey
        canonical[key]?.let { return it }
        return (key to (canonicalEntityValue(key) ?: alias?.toValue ?: value)).also { canonical[key] = it }
    }

    @Transaction
    open suspend fun insertOrUpdate(bookmark: BookmarkEntity) {
        val normalized = bookmark.copy(entities = canonicalizeEntities(bookmark.entities)).withSearchFields()
        insertRow(normalized)
        deleteOccurrences(bookmark.id)
        insertOccurrences(occurrences(normalized))
    }

    @Transaction
    open suspend fun insertAll(bookmarks: List<BookmarkEntity>) {
        val canonical = mutableMapOf<String, Pair<String, String>>()
        bookmarks.chunked(500).forEach { chunk ->
            val normalized = chunk.associateBy { it.id }.values.map {
                it.copy(entities = resolveEntities(it.entities, canonical)).withSearchFields()
            }
            insertRows(normalized)
            deleteOccurrencesForBookmarks(normalized.map { it.id })
            val occurrences = normalized.flatMap { occurrences(it) }
            if (occurrences.isNotEmpty()) insertOccurrences(occurrences)
        }
    }

    private fun occurrences(bookmark: BookmarkEntity): List<BookmarkEntityOccurrence> =
        bookmark.entities.mapIndexed { index, value ->
            BookmarkEntityOccurrence(bookmark.id, index, value, bookmarkSearchKey(value))
        }

    /** Resolves while the previous URL owner still contributes its canonical spelling. */
    @Transaction
    open suspend fun insertReplacingUrl(bookmark: BookmarkEntity) {
        val canonical = bookmark.copy(entities = canonicalizeEntities(bookmark.entities))
        val collections = collectionsForReplacement(bookmark.id, bookmark.url)
        deleteByIdOrUrl(bookmark.id, bookmark.url)
        insertOrUpdate(canonical)
        collections.forEach { insertCollectionMembership(BookmarkCollectionCrossRef(bookmark.id, it)) }
    }

    @Query("SELECT DISTINCT r.collectionId FROM bookmark_collection_cross_ref r JOIN bookmarks b ON b.id = r.bookmarkId WHERE b.id = :id OR b.url = :url")
    protected abstract suspend fun collectionsForReplacement(id: String, url: String): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insertCollectionMembership(row: BookmarkCollectionCrossRef)

    @Query("SELECT id, entities FROM bookmarks WHERE id IN (SELECT bookmarkId FROM bookmark_entities WHERE skeletonKey = :skeletonKey) AND (:afterId IS NULL OR id > :afterId) ORDER BY id LIMIT 500")
    protected abstract suspend fun entityRowsForReplacement(skeletonKey: String, afterId: String?): List<BookmarkEntityTags>

    @Update(entity = BookmarkEntity::class)
    protected abstract suspend fun updateEntityRows(rows: List<BookmarkEntityTagUpdate>)

    /** Replacements contain cleaned display spellings, including any meaningful leading hash. */
    @Transaction
    open suspend fun replaceEntitySpellings(replacements: Map<String, String>, updatedAt: Long) {
        for ((key, value) in replacements) {
            require(value == value.trim() && key.isNotEmpty() && entitySkeletonKey(value) == key) {
                "Replacement spelling must match its entity key"
            }
        }
        for ((key, value) in replacements) {
            rewriteKey(key, value, updatedAt)
            updateAliasTargetValue(key, value)
        }
    }

    /**
     * Merges [fromKey] into [toValue]'s key on every active bookmark, hidden Private ones included, without
     * resolving aliases. Returns each changed bookmark's entities before and after, for Undo.
     */
    @Transaction
    open suspend fun rewriteEntityKey(fromKey: String, toValue: String, updatedAt: Long): List<EntityRewrite> {
        require(fromKey.isNotEmpty() && entitySkeletonKey(toValue) != fromKey) { "A merge needs two different keys" }
        return rewriteKey(fromKey, toValue, updatedAt)
    }

    /** Writes [EntityRewrite.before] back, without resolving aliases, only where entities still equal [EntityRewrite.after]. */
    @Transaction
    open suspend fun restoreEntities(rows: List<EntityRewrite>, updatedAt: Long): Int {
        val restorable = rows.filter { getBookmarkById(it.id)?.entities == it.after }
        restorable.chunked(500).forEach { chunk ->
            updateEntityRows(chunk.map { BookmarkEntityTagUpdate(it.id, it.before, updatedAt) })
            deleteOccurrencesForBookmarks(chunk.map { it.id })
            val occurrences = chunk.flatMap { row ->
                row.before.mapIndexed { position, entity -> BookmarkEntityOccurrence(row.id, position, entity, bookmarkSearchKey(entity)) }
            }
            if (occurrences.isNotEmpty()) insertOccurrences(occurrences)
        }
        return restorable.size
    }

    /** Respells [key] as [value] in bounded batches, deduplicating by key; returns the rewritten rows. */
    private suspend fun rewriteKey(key: String, value: String, updatedAt: Long): List<EntityRewrite> {
        val rewrites = mutableListOf<EntityRewrite>()
        var afterId: String? = null
        while (true) {
            val rows = entityRowsForReplacement(key, afterId)
            if (rows.isEmpty()) break
            val occurrences = mutableListOf<BookmarkEntityOccurrence>()
            val updates = mutableListOf<BookmarkEntityTagUpdate>()
            for (row in rows) {
                val entities = row.entities.map { if (entitySkeletonKey(it) == key) value else it }
                    .distinctBy(::entitySkeletonKey)
                if (entities == row.entities) continue
                updates += BookmarkEntityTagUpdate(row.id, entities, updatedAt)
                rewrites += EntityRewrite(row.id, row.entities, entities)
                entities.forEachIndexed { position, entity ->
                    occurrences += BookmarkEntityOccurrence(row.id, position, entity, bookmarkSearchKey(entity))
                }
            }
            if (updates.isNotEmpty()) {
                updateEntityRows(updates)
                deleteOccurrencesForBookmarks(updates.map { it.id })
                insertOccurrences(occurrences)
            }
            afterId = rows.last().id
        }
        return rewrites
    }

    @Transaction
    open suspend fun update(bookmark: BookmarkEntity) {
        if (getBookmarkById(bookmark.id) != null) insertOrUpdate(bookmark)
    }

    @Query("UPDATE bookmarks SET note = :note, updatedAt = :updatedAt WHERE id = :id")
    abstract suspend fun updateNote(id: String, note: String, updatedAt: Long)

    @Update(entity = BookmarkEntity::class)
    protected abstract suspend fun updateTagPrivateRow(row: BookmarkTagPrivateUpdate)

    @Update(entity = BookmarkEntity::class)
    protected abstract suspend fun updateDescriptionTagRow(row: BookmarkDescriptionTagUpdate)

    /**
     * Writes only classification, Private, derived search columns, and entity occurrences.
     * Note, Like, description, and engagement columns are never rewritten from a snapshot.
     */
    @Transaction
    open suspend fun updateTagAndPrivate(
        id: String, category: String?, subcategory: String?,
        entities: List<String>, isPrivate: Boolean, updatedAt: Long
    ): Boolean {
        val current = getBookmarkById(id) ?: return false
        val next = current.copy(category = category, subcategory = subcategory,
            entities = canonicalizeEntities(entities), isPrivate = isPrivate, updatedAt = updatedAt).withSearchFields()
        updateTagPrivateRow(BookmarkTagPrivateUpdate(next.id, next.category, next.subcategory, next.entities,
            next.isPrivate, next.searchCategory, next.searchSubcategory, next.updatedAt))
        replaceOccurrences(next)
        return true
    }

    /** Applies an AI proposal; a null field keeps its stored value and its columns untouched. */
    @Transaction
    open suspend fun updateDescriptionAndTag(id: String, description: String?, tag: Tag?, updatedAt: Long): Boolean {
        val current = getBookmarkById(id) ?: return false
        if (description == null && tag == null) return true
        val next = current.copy(
            description = description ?: current.description,
            category = if (tag != null) tag.category else current.category,
            subcategory = if (tag != null) tag.subcategory else current.subcategory,
            entities = if (tag != null) canonicalizeEntities(tag.entities) else current.entities,
            updatedAt = updatedAt
        ).withSearchFields()
        updateDescriptionTagRow(BookmarkDescriptionTagUpdate(next.id, next.description, next.searchDescription,
            next.category, next.subcategory, next.entities, next.searchCategory, next.searchSubcategory, next.updatedAt))
        if (tag != null) replaceOccurrences(next)
        return true
    }

    private suspend fun replaceOccurrences(bookmark: BookmarkEntity) {
        deleteOccurrences(bookmark.id)
        val rows = occurrences(bookmark)
        if (rows.isNotEmpty()) insertOccurrences(rows)
    }

    @Query("DELETE FROM bookmarks WHERE id = :id")
    abstract suspend fun deleteById(id: String)

    @Query("DELETE FROM bookmarks WHERE id = :id OR url = :url")
    abstract suspend fun deleteByIdOrUrl(id: String, url: String)

    @Query("SELECT COUNT(*) FROM bookmarks")
    abstract suspend fun getCount(): Int

    @Query("DELETE FROM bookmarks")
    abstract suspend fun deleteAll()
    @Query("SELECT * FROM bookmarks WHERE (:showPrivate OR NOT isPrivate) ORDER BY createdAt DESC, id DESC")
    abstract fun timeline(showPrivate: Boolean): PagingSource<Int, BookmarkEntity>

    @Query("SELECT * FROM bookmarks WHERE domain = :domain AND (:showPrivate OR NOT isPrivate) ORDER BY createdAt DESC, id DESC")
    abstract fun byDomain(domain: String, showPrivate: Boolean): PagingSource<Int, BookmarkEntity>

    @RawQuery(observedEntities = [BookmarkEntity::class, BookmarkEntityOccurrence::class, EntityAliasEntity::class])
    abstract fun search(query: SupportSQLiteQuery): PagingSource<Int, BookmarkEntity>

    /** Target keys of aliases whose source contains [key]; Private-only sources are skipped while Private is hidden. */
    @Query("SELECT DISTINCT toKey FROM entity_aliases WHERE instr(fromKey, :key) > 0 AND (:showPrivate OR fromPrivateOnly = 0)")
    abstract suspend fun aliasTargetsMatching(key: String, showPrivate: Boolean): List<String>

    @RawQuery(observedEntities = [BookmarkEntity::class, BookmarkEntityOccurrence::class])
    abstract fun tagCounts(query: SupportSQLiteQuery): Flow<List<TagCount>>

    @Query("SELECT * FROM bookmarks WHERE id = :id")
    abstract fun observeById(id: String): Flow<BookmarkEntity?>

    @Query("SELECT domain, COUNT(*) AS count FROM bookmarks WHERE domain IS NOT NULL AND (:showPrivate OR NOT isPrivate) AND (:source=0 OR (:source=1 AND rssFeedId IS NULL) OR (:source=2 AND rssFeedId IS NOT NULL)) GROUP BY domain")
    abstract fun domainCounts(showPrivate: Boolean, source: Int = 0): Flow<List<DomainCount>>

    /** Pages the user saved, without articles that came from a feed. */
    @Query("""SELECT createdAt, domain, lastInteractedAt IS NOT NULL AS opened FROM bookmarks
        WHERE rssFeedId IS NULL AND (:showPrivate OR NOT isPrivate)""")
    abstract suspend fun savedPages(showPrivate: Boolean): List<SavedPageRow>

    @Query("SELECT DISTINCT domain FROM bookmarks WHERE domain IS NOT NULL ORDER BY domain")
    abstract suspend fun distinctDomains(): List<String>

    @Query("SELECT DISTINCT domain FROM bookmarks WHERE domain IS NOT NULL ORDER BY domain")
    abstract fun observeDistinctDomains(): Flow<List<String>>

    @Query("UPDATE bookmarks SET isPrivate = :isPrivate WHERE domain = :domain")
    abstract suspend fun updateDomainPrivate(domain: String, isPrivate: Boolean)

}

/** One bookmark's entities before and after an entity merge, kept in memory for Undo. */
data class EntityRewrite(val id: String, val before: List<String>, val after: List<String>)

/** Narrow projection for targeted entity rewrites; no bookmark content is loaded. */
data class BookmarkEntityTags(val id: String, val entities: List<String>)

/** Narrow projection for bulk entity spelling lookup; no bookmark content is loaded. */
data class BookmarkEntitySpelling(val skeletonKey: String, val value: String)

/** Partial Room update preserves every column unrelated to entity spelling. */
data class BookmarkEntityTagUpdate(val id: String, val entities: List<String>, val updatedAt: Long)

/** Partial Room update for the tag dialog; unrelated columns such as note and Like stay intact. */
data class BookmarkTagPrivateUpdate(
    val id: String, val category: String?, val subcategory: String?, val entities: List<String>,
    val isPrivate: Boolean, val searchCategory: String?, val searchSubcategory: String?, val updatedAt: Long
)

/** Partial Room update for AI proposal Apply; note, Private, and Like stay intact. */
data class BookmarkDescriptionTagUpdate(
    val id: String, val description: String, val searchDescription: String,
    val category: String?, val subcategory: String?, val entities: List<String>,
    val searchCategory: String?, val searchSubcategory: String?, val updatedAt: Long
)
