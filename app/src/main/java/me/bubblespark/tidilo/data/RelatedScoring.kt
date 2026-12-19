package me.bubblespark.tidilo.data

import kotlin.math.ln
import me.bubblespark.tidilo.ui.screens.library.BookmarkItem

/** Keys on more bookmarks than this say too little about a topic, and would make the scoring query read too many rows. */
internal const val RELATED_MAX_DF = 500

/** One shared key held by a fifth of the library reaches this score; a more common key does not. */
internal val RELATED_MIN_SCORE = ln(6.0)

internal const val RELATED_SCORED_LIMIT = 40
private const val MAX_KEYWORD_CARDS = 6
private const val MAX_PER_DOMAIN = 2
private const val SAME_SITE_CARDS = 2

/** Same-site cards when fewer than this many keyword cards were found; the same number is the threshold. */
private const val SAME_SITE_CARDS_WHEN_FEW = 3

/** Enough same-site rows for the cards above plus the ones the keyword matches may already show. */
internal const val RELATED_SAME_SITE_LIMIT = SAME_SITE_CARDS_WHEN_FEW + MAX_PER_DOMAIN

/** Why a related bookmark is shown. */
internal sealed interface RelatedReason {
    /** The two rarest shared keywords, rarest first, and how many more are shared. */
    data class Keywords(val first: String, val second: String?, val more: Int) : RelatedReason
    data object SameSite : RelatedReason
}

internal data class RelatedBookmark(val item: BookmarkItem, val reason: RelatedReason)

/** Weight per skeleton key from its document frequency [df] among [total] bookmarks; keys that cannot score are left out. */
internal fun relatedWeights(df: Map<String, Int>, total: Int): Map<String, Double> =
    df.filter { (key, count) -> key.isNotEmpty() && count in 2..RELATED_MAX_DF }
        .mapValues { (_, count) -> ln(1 + total.toDouble() / count) }

/**
 * Picks the cards for [source]: [scored] (best first) capped per domain, then bookmarks from the same domain
 * ([sameDomain], newest first) that are not already shown.
 */
internal fun pickRelated(
    source: BookmarkItem,
    weights: Map<String, Double>,
    scored: List<BookmarkItem>,
    sameDomain: List<BookmarkItem>
): List<RelatedBookmark> {
    val perDomain = HashMap<String, Int>()
    val keywordCards = scored
        .filter { item -> item.domain == null || perDomain.merge(item.domain, 1, Int::plus)!! <= MAX_PER_DOMAIN }
        .take(MAX_KEYWORD_CARDS)
    // Stable sort: equally rare keywords keep the source's own order.
    val rarestFirst = source.tag.entities.map { entitySkeletonKey(it) to it }
        .filter { (key, _) -> key in weights }
        .sortedByDescending { (key, _) -> weights.getValue(key) }
    val related = keywordCards.mapNotNull { item ->
        val keys = item.tag.entities.mapTo(HashSet(), ::entitySkeletonKey)
        val shared = rarestFirst.filter { (key, _) -> key in keys }.map { (_, value) -> value }
        if (shared.isEmpty()) null
        else RelatedBookmark(item, RelatedReason.Keywords(shared[0], shared.getOrNull(1), (shared.size - 2).coerceAtLeast(0)))
    }
    val shown = related.mapTo(HashSet()) { it.item.id }
    val fill = if (related.size < SAME_SITE_CARDS_WHEN_FEW) SAME_SITE_CARDS_WHEN_FEW else SAME_SITE_CARDS
    return related + sameDomain.filter { it.id !in shown }.take(fill).map { RelatedBookmark(it, RelatedReason.SameSite) }
}
