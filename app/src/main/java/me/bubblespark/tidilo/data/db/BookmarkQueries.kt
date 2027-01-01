package me.bubblespark.tidilo.data.db

import androidx.sqlite.db.SimpleSQLiteQuery
import me.bubblespark.tidilo.data.BookmarkListFilter
import me.bubblespark.tidilo.data.BookmarkSource
import me.bubblespark.tidilo.data.Category
import me.bubblespark.tidilo.data.RELATED_KEYWORD_CARDS
import me.bubblespark.tidilo.data.RELATED_MIN_SCORE
import me.bubblespark.tidilo.data.RELATED_PER_DOMAIN
import me.bubblespark.tidilo.data.Subcategory
import me.bubblespark.tidilo.data.entitySkeletonKey

/** Compiles bound, literal substring predicates shared by results and tag aggregates. */
internal object BookmarkQueries {
    fun count(query: String, showPrivate: Boolean, domain: String? = null, source: BookmarkSource = BookmarkSource.ALL, rssFeedId: String? = null): SimpleSQLiteQuery {
        val (where, args) = predicate(BookmarkSearchTerms.parse(query), showPrivate, domain, emptySet(), source, rssFeedId)
        return SimpleSQLiteQuery("SELECT COUNT(*) FROM bookmarks b WHERE $where", args.toTypedArray())
    }
    fun results(query: String, showPrivate: Boolean, domain: String? = null, source: BookmarkSource = BookmarkSource.ALL, rssFeedId: String? = null): SimpleSQLiteQuery {
        return results(BookmarkSearchTerms.parse(query), showPrivate, domain, source, rssFeedId)
    }

    fun results(query: BookmarkSearchTerms, showPrivate: Boolean, domain: String? = null, source: BookmarkSource = BookmarkSource.ALL, rssFeedId: String? = null): SimpleSQLiteQuery {
        val (where, args) = predicate(query, showPrivate, domain, emptySet(), source, rssFeedId)
        return SimpleSQLiteQuery("SELECT b.* FROM bookmarks b WHERE $where ORDER BY b.createdAt DESC, b.id DESC", args.toTypedArray())
    }

    /** Ids of every bookmark in [filter]'s list, in the order its pages show them. */
    fun listIds(filter: BookmarkListFilter): SimpleSQLiteQuery {
        val (where, args) = predicate(filter)
        return SimpleSQLiteQuery("SELECT b.id FROM bookmarks b WHERE $where ORDER BY b.createdAt DESC, b.id DESC", args.toTypedArray())
    }

    /** The [SelectedRow]s of those [ids] that are in [filter]'s list. */
    fun selected(filter: BookmarkListFilter, ids: List<String>): SimpleSQLiteQuery {
        val (where, args) = predicate(filter)
        return SimpleSQLiteQuery(
            "SELECT b.id, b.isLiked, b.isPrivate FROM bookmarks b WHERE b.id IN (${ids.joinToString(",") { "?" }}) AND $where",
            (ids + args).toTypedArray()
        )
    }

    /** Counts occurrences over the AND-selected active set, without loading bookmark objects. */
    fun tags(selected: Set<String>, showPrivate: Boolean, kind: TagKind): SimpleSQLiteQuery {
        val (where, args) = predicate(BookmarkSearchTerms.parse(""), showPrivate, null, selected)
        val sql = when (kind) {
            TagKind.CATEGORY -> "SELECT COALESCE(b.category,'None') AS value, COUNT(*) AS count FROM bookmarks b WHERE $where AND b.searchCategory IS NOT NULL GROUP BY b.category, b.searchCategory"
            TagKind.SUBCATEGORY -> "SELECT COALESCE(b.subcategory,'None') AS value, COUNT(*) AS count FROM bookmarks b WHERE $where AND b.searchSubcategory IS NOT NULL GROUP BY b.subcategory, b.searchSubcategory"
            TagKind.ENTITY -> "SELECT e.value AS value, COUNT(*) AS count FROM bookmarks b JOIN bookmark_entities e ON e.bookmarkId=b.id WHERE $where GROUP BY e.value"
        }
        return SimpleSQLiteQuery(sql, args.toTypedArray())
    }

    /**
     * The keyword cards for [id]: bookmarks sharing its keys, best first, capped per domain before the limit so one site
     * never crowds out the others. The weights are bound because SQLite's `ln()` is not guaranteed on Android; the
     * tolerance and rounding keep the order floats are summed in from moving a threshold or breaking a tie.
     */
    fun related(id: String, weights: Map<String, Double>, showPrivate: Boolean): SimpleSQLiteQuery {
        val args = mutableListOf<Any>()
        val cases = weights.entries.joinToString(" ") { (key, weight) -> args.add(key); args.add(weight); "WHEN ? THEN ?" }
        val keys = weights.keys.joinToString(",") { args.add(it); "?" }
        args.add(id)
        args.add(RELATED_MIN_SCORE - 1e-9)
        val order = "score DESC, sharedKeys DESC, createdAt DESC, id"
        val scored = "SELECT b.*, ROUND(SUM(CASE e.skeletonKey $cases END),9) AS score, COUNT(*) AS sharedKeys " +
            "FROM bookmark_entities e JOIN bookmarks b ON b.id=e.bookmarkId " +
            "WHERE e.skeletonKey IN ($keys) AND b.id<>?${if (showPrivate) "" else " AND b.isPrivate=0"} GROUP BY b.id HAVING score>=?"
        return SimpleSQLiteQuery(
            "SELECT * FROM (SELECT *, ROW_NUMBER() OVER (PARTITION BY domain ORDER BY $order) AS domainRank FROM ($scored)) " +
                "WHERE domain IS NULL OR domainRank<=$RELATED_PER_DOMAIN ORDER BY $order LIMIT $RELATED_KEYWORD_CARDS",
            args.toTypedArray()
        )
    }

    private fun predicate(filter: BookmarkListFilter) = predicate(BookmarkSearchTerms.parse(filter.query), filter.showPrivate, filter.domain,
        emptySet(), filter.source, filter.rssFeedId, filter.collectionId)

    private fun predicate(query: BookmarkSearchTerms, showPrivate: Boolean, domain: String?, selected: Set<String>, source: BookmarkSource = BookmarkSource.ALL, rssFeedId: String? = null, collectionId: String? = null): Pair<String, MutableList<Any>> {
        val clauses = mutableListOf<String>()
        val args = mutableListOf<Any>()
        when (source) {
            BookmarkSource.MANUAL -> clauses.add("b.rssFeedId IS NULL")
            BookmarkSource.RSS -> clauses.add("b.rssFeedId IS NOT NULL")
            BookmarkSource.ALL -> Unit
        }
        if (!showPrivate) clauses.add("b.isPrivate=0")
        if (domain != null) { clauses.add("b.domain=?"); args.add(domain) }
        if (rssFeedId != null) { clauses.add("b.rssFeedId=?"); args.add(rssFeedId) }
        if (collectionId != null) {
            clauses.add("b.id IN (SELECT r.bookmarkId FROM bookmark_collection_cross_ref r WHERE r.collectionId=?)")
            args.add(collectionId)
        }
        for (tag in selected) {
            // The unary + keeps SQLite off the key's index, which would walk every holder of the tag for each bookmark.
            clauses.add("(b.searchCategory=? OR b.searchSubcategory=? OR EXISTS (SELECT 1 FROM bookmark_entities t WHERE t.bookmarkId=b.id AND +t.skeletonKey=?))")
            repeat(2) { args.add(bookmarkSearchKey(tag)) }
            args.add(entitySkeletonKey(tag))
        }
        for (term in query.terms) {
            if (!term.isTag) {
                clauses.add("(instr(b.searchTitle,?)>0 OR instr(b.searchDescription,?)>0 OR instr(b.searchUrl,?)>0)")
                repeat(3) { args.add(term.key) }
                continue
            }
            val alternatives = mutableListOf("instr(b.searchCategory,?)>0", "instr(b.searchSubcategory,?)>0")
            repeat(2) { args.add(term.key) }
            if (term.skeletonKey != null) {
                alternatives.add("EXISTS (SELECT 1 FROM bookmark_entities t WHERE t.bookmarkId=b.id AND instr(t.skeletonKey,?)>0)")
                args.add(term.skeletonKey)
                // An aliased spelling reaches its target; a Private-only source stays hidden with Private content.
                val privacy = if (showPrivate) "" else " AND a.fromPrivateOnly=0"
                alternatives.add("EXISTS (SELECT 1 FROM bookmark_entities t JOIN entity_aliases a ON a.toKey=t.skeletonKey WHERE t.bookmarkId=b.id AND instr(a.fromKey,?)>0$privacy)")
                args.add(term.skeletonKey)
            }
            for (key in term.categoryAliases) {
                alternatives.add("b.searchCategory=?")
                args.add(key)
            }
            for (key in term.subcategoryAliases) {
                alternatives.add("b.searchSubcategory=?")
                args.add(key)
            }
            clauses.add(alternatives.joinToString(" OR ", "(", ")"))
        }
        return (if (clauses.isEmpty()) "1" else clauses.joinToString(" AND ")) to args
    }
}

internal enum class BookmarkMatchField { TITLE, SUMMARY, URL, CLASSIFICATION, ENTITY_TAGS, ALIAS }

internal data class BookmarkSearchTerm(
    val key: String,
    val isTag: Boolean = false,
    val categoryAliases: Set<String> = emptySet(),
    val subcategoryAliases: Set<String> = emptySet(),
    /** `entitySkeletonKey` of a `#` term, matched by substring against entities and alias sources. Null when empty, which `instr` would find everywhere. */
    val skeletonKey: String? = null
)

internal class BookmarkSearchTerms private constructor(val terms: List<BookmarkSearchTerm>) {
    /** Alias sources that `#` terms match by substring, resolved once per query. */
    val aliasKeys: List<String> get() = terms.mapNotNull { it.skeletonKey }.distinct()

    /** [aliasTargets] are the target keys of the aliases whose source a `#` term matched. */
    fun matchingFields(bookmark: BookmarkEntity, aliasTargets: Set<String> = emptySet()): Set<BookmarkMatchField> {
        if (terms.isEmpty()) return emptySet()
        val entityKeys = if (terms.any { it.isTag }) bookmark.entities.map(::entitySkeletonKey) else emptyList()
        val aliased = aliasTargets.isNotEmpty() && entityKeys.any { it in aliasTargets }
        return buildSet {
            for (term in terms) {
                if (term.isTag) {
                    val category = bookmark.searchCategory
                    val subcategory = bookmark.searchSubcategory
                    if ((category != null && (category.contains(term.key) || category in term.categoryAliases)) ||
                        (subcategory != null && (subcategory.contains(term.key) || subcategory in term.subcategoryAliases))
                    ) {
                        add(BookmarkMatchField.CLASSIFICATION)
                    }
                    if (term.skeletonKey != null && entityKeys.any { it.contains(term.skeletonKey) }) add(BookmarkMatchField.ENTITY_TAGS)
                    if (aliased) add(BookmarkMatchField.ALIAS)
                } else {
                    if (bookmark.searchTitle.contains(term.key)) add(BookmarkMatchField.TITLE)
                    if (bookmark.searchDescription.contains(term.key)) add(BookmarkMatchField.SUMMARY)
                    if (bookmark.searchUrl.contains(term.key)) add(BookmarkMatchField.URL)
                }
            }
        }
    }

    companion object {
        fun parse(query: String): BookmarkSearchTerms = BookmarkSearchTerms(
            query.trim().replace('\u3000', ' ').split(' ').mapNotNull { token ->
                if (token.isBlank()) return@mapNotNull null
                if (!token.startsWith('#')) return@mapNotNull BookmarkSearchTerm(bookmarkSearchKey(token))
                val tag = token.removePrefix("#").trim()
                if (tag.isEmpty()) return@mapNotNull null
                // Legacy rows can store the ID or either localized name.
                val categories = Category.entries.filter { it.enLabel.contains(tag, true) || it.jaLabel.contains(tag, true) }
                    .flatMap { listOf(it.id, it.enLabel, it.jaLabel) }
                    .mapTo(mutableSetOf(), ::bookmarkSearchKey)
                val subcategories = Subcategory.entries.filter { it.enLabel.contains(tag, true) || it.jaLabel.contains(tag, true) }
                    .flatMap { listOf(it.id, it.enLabel, it.jaLabel) }
                    .mapTo(mutableSetOf(), ::bookmarkSearchKey)
                BookmarkSearchTerm(bookmarkSearchKey(tag), true, categories, subcategories, entitySkeletonKey(tag).ifEmpty { null })
            }
        )
    }
}

internal enum class TagKind { CATEGORY, SUBCATEGORY, ENTITY }

/** Merges legacy spellings into the exact, case-sensitive buckets displayed by Tag.create. */
internal fun normalizeTagCounts(rows: List<TagCount>, kind: TagKind): List<TagCount> =
    if (kind == TagKind.ENTITY) rows else rows.groupBy {
        it.value.trim().removePrefix("#").trim().ifBlank { "None" }
    }.map { (value, counts) -> TagCount(value, counts.sumOf { it.count }) }
