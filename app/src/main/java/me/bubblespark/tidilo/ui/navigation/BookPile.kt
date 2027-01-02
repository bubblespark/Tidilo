package me.bubblespark.tidilo.ui.navigation

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import java.time.Instant
import java.time.ZoneId
import kotlin.math.sqrt
import me.bubblespark.tidilo.data.db.SavedPageRow
import me.bubblespark.tidilo.ui.theme.contrastRatio

/**
 * One book of the pile: the pages saved in a month, or in a whole year when [month] is null.
 *
 * [until] marks the lowest book when it also holds everything older, because the pile had no room for more books.
 */
internal data class PileBook(
    val year: Int,
    val month: Int?,
    val until: Boolean,
    val sites: Map<String, Int>,
    val opened: Int
) {
    val pages: Int = sites.values.sum()

    /** The site with most pages, or "" when most pages have none. */
    val site: String = sites.entries.minWithOrNull(compareBy({ -it.value }, { it.key.isEmpty() }, { it.key }))?.key.orEmpty()
}

/** Books from the newest to the oldest: months for this year and last year, whole years before that. */
internal fun pileBooks(pages: List<SavedPageRow>, zone: ZoneId, thisYear: Int): List<PileBook> =
    pages.groupBy { page ->
        val date = Instant.ofEpochMilli(page.createdAt).atZone(zone)
        date.year to date.monthValue.takeIf { date.year >= thisYear - 1 }
    }.map { (period, saved) ->
        PileBook(period.first, period.second, until = false,
            sites = saved.groupingBy { it.domain.orEmpty() }.eachCount(), opened = saved.count { it.opened })
    }.sortedWith(compareByDescending<PileBook> { it.year }.thenByDescending { it.month ?: 0 })

private const val MONTH_MAX_HEIGHT = 56f
private const val VOLUME_MAX_HEIGHT = 72f

/** Space between two books, in dp. */
internal const val BOOK_GAP = 1.5f

/** Thickness in dp. It stops growing at a cap, so that one busy month cannot push the others out. */
internal fun bookHeight(book: PileBook, minHeight: Float): Float {
    val cap = if (book.month == null || book.until) VOLUME_MAX_HEIGHT else MONTH_MAX_HEIGHT
    return (18f + 3.5f * sqrt(book.pages.toFloat())).coerceAtMost(cap).coerceAtLeast(minHeight)
}

internal fun pileHeight(books: List<PileBook>, minHeight: Float): Float =
    books.fold(0f) { sum, book -> sum + bookHeight(book, minHeight) + BOOK_GAP }

/** Joins the two oldest books until the pile is at most [room] dp high. A last single book gets thinner in the layout. */
internal fun fitBooks(books: List<PileBook>, room: Float, minHeight: Float): List<PileBook> {
    val fitted = books.toMutableList()
    while (fitted.size > 1 && pileHeight(fitted, minHeight) > room) {
        val older = fitted.removeAt(fitted.lastIndex)
        val newer = fitted.removeAt(fitted.lastIndex)
        fitted += newer.copy(
            until = true,
            sites = (newer.sites.keys + older.sites.keys).associateWith { (newer.sites[it] ?: 0) + (older.sites[it] ?: 0) },
            opened = newer.opened + older.opened
        )
    }
    return fitted
}

/** Lettering and lines on the cloth. */
internal val PileGold = Color(0xFFEED390)
private val PlainCloth = Color(0xFF78736C)

/** The color of a site as book cloth: duller when few of its pages were opened, and dark enough for [PileGold]. */
internal fun bookCloth(accent: Color, openedShare: Float): Color {
    val base = if (accent == Color.Unspecified) PlainCloth else accent
    var cloth = lerp(base, PlainCloth, 0.55f - 0.5f * openedShare)
    while (contrastRatio(PileGold, cloth) < 5f) {
        cloth = Color(cloth.red * 0.96f, cloth.green * 0.96f, cloth.blue * 0.96f)
    }
    return cloth
}

private val LOADS = intArrayOf(3, 2, 4)
private const val FALL_MS = 230f
private const val BOUNCE_MS = 55f
private const val DROP_MS = 340
private const val FALL_DP = 120f
private const val BOUNCE_DP = 4f
private val Fall = CubicBezierEasing(0.42f, 0f, 1f, 1f)
private val Rebound = CubicBezierEasing(0f, 0f, 0.58f, 1f)

/** When each book starts to fall, in ms and from the lowest one up. Books come in loads of two to four. */
internal fun dropStarts(count: Int): List<Int> {
    val loads = buildList {
        var placed = 0
        while (placed < count) {
            val load = LOADS[size % LOADS.size].coerceAtMost(count - placed)
            add(load)
            placed += load
        }
    }
    val pause = if (loads.isEmpty()) 0 else minOf(170, 620 / loads.size)
    return loads.flatMapIndexed { index, load -> List(load) { index * pause + it * 22 } }
}

internal fun dropDuration(count: Int): Int = (dropStarts(count).lastOrNull() ?: return 0) + DROP_MS

/** Distance of a book from its place, in dp, [elapsed] ms into its fall: it lands, bounces once, and stays. */
internal fun dropOffset(elapsed: Float): Float = when {
    elapsed <= 0f -> -FALL_DP
    elapsed < FALL_MS -> -FALL_DP * (1f - Fall.transform(elapsed / FALL_MS))
    elapsed < FALL_MS + BOUNCE_MS -> -BOUNCE_DP * Rebound.transform((elapsed - FALL_MS) / BOUNCE_MS)
    elapsed < DROP_MS -> -BOUNCE_DP * (1f - Fall.transform((elapsed - FALL_MS - BOUNCE_MS) / (DROP_MS - FALL_MS - BOUNCE_MS)))
    else -> 0f
}

/** A book appears in the first 50 ms of its fall. */
internal fun dropAlpha(elapsed: Float): Float = (elapsed / 50f).coerceIn(0f, 1f)
