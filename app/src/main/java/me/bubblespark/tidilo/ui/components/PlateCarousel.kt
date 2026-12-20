package me.bubblespark.tidilo.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

private const val PLATE_CARD = "plate_card"
private val CardGap = 8.dp
private val MinCardWidth = 160.dp
private val MaxScrollingCardWidth = 240.dp
private val MaxFittingCardWidth = 380.dp
private const val MAX_PLANNED_CARDS = 3
private const val PEEK_FRACTION = 0.3f
private const val MAX_DRAWN_DOTS = 12

/** Card width of a row and its page dots, one per snap position; a row with one dot does not scroll. */
internal data class PlateRowFit(val cardWidth: Dp, val dots: Int) {
    val scrolls: Boolean get() = dots > 1
}

/**
 * Fits [count] cards into a row [width] wide with [margin] on both ends: up to three whole cards plus part of the next
 * one, or, when every card fits, cards that widen to fill the row.
 */
internal fun plateRowFit(width: Dp, count: Int, margin: Dp): PlateRowFit {
    fun peekingWidth(whole: Int): Dp = (width - margin - CardGap * whole) / (whole + PEEK_FRACTION)
    val planned = (MAX_PLANNED_CARDS downTo 2).firstOrNull { peekingWidth(it) >= MinCardWidth } ?: 1
    val filling = (width - margin * 2 - CardGap * (count - 1)) / count
    val cardWidth = peekingWidth(planned).coerceIn(0.dp, MaxScrollingCardWidth)
    // Capped cards leave room for more of them than planned in a wide window.
    val whole = maxOf(planned, ((width - margin + CardGap) / (cardWidth + CardGap)).toInt())
    if (count <= whole) return PlateRowFit(filling.coerceIn(0.dp, MaxFittingCardWidth), dots = 1)
    return PlateRowFit(cardWidth, dots = count - whole + 1)
}

/** The snap position nearest to the scroll offset. The last cards cannot reach the start, so the end is the last dot. */
internal fun currentPlateDot(firstIndex: Int, firstOffsetPx: Int, pitchPx: Int, dots: Int, atEnd: Boolean): Int =
    if (atEnd) dots - 1 else (firstIndex + if (firstOffsetPx * 2 >= pitchPx) 1 else 0).coerceAtMost(dots - 1)

/** The dot drawn for snap position [position]. Rows with more than [MAX_DRAWN_DOTS] positions spread them over that many dots. */
internal fun drawnPlateDot(position: Int, dots: Int): Int =
    if (dots <= MAX_DRAWN_DOTS) position else position * (MAX_DRAWN_DOTS - 1) / (dots - 1)

/** The card to scroll to the start so that cut-off card [index] comes into view, one page on; null when it shows whole. */
internal fun platePageTarget(index: Int, itemOffset: Int, itemSize: Int, viewportStart: Int, viewportEnd: Int, whole: Int): Int? = when {
    itemOffset + itemSize > viewportEnd -> index
    itemOffset < viewportStart -> (index - whole + 1).coerceAtLeast(0)
    else -> null
}

/** How much of an item shows before the viewport's end edge, 0 to 1. */
internal fun peekVisibility(itemOffset: Int, itemSize: Int, viewportEnd: Int): Float =
    if (itemSize <= 0) 1f else ((viewportEnd - itemOffset).toFloat() / itemSize).coerceIn(0f, 1f)

/**
 * Uncontained, fixed-width carousel that never masks the 1.91:1 plates. Cards announce their position, the card peeking
 * at the end edge recedes (only fades under [reducedMotion]), and a scrolling row shows page dots.
 * [content] applies the given modifier to its card and opens it through the given function, which scrolls the row by a
 * page instead when the card is cut off at either end.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun <T> PlateCarousel(
    items: List<T>,
    key: (T) -> String,
    margin: Dp,
    modifier: Modifier = Modifier,
    fit: PlateRowFit,
    reducedMotion: Boolean,
    contentType: (T) -> Any? = { PLATE_CARD },
    content: @Composable (T, Modifier, (open: () -> Unit) -> Unit) -> Unit
) {
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val whole = items.size - fit.dots + 1
    fun openOrPage(index: Int, open: () -> Unit) {
        val layout = state.layoutInfo
        val target = layout.visibleItemsInfo.firstOrNull { it.index == index }?.let {
            platePageTarget(index, it.offset, it.size, layout.viewportStartOffset, layout.viewportEndOffset, whole)
        }
        if (target == null) open()
        else scope.launch { if (reducedMotion) state.scrollToItem(target) else state.animateScrollToItem(target) }
    }
    Column(modifier.fillMaxWidth()) {
        LazyRow(
            state = state,
            // Dots count cards from the start edge.
            flingBehavior = rememberSnapFlingBehavior(state, SnapPosition.Start),
            contentPadding = PaddingValues(horizontal = margin),
            horizontalArrangement = Arrangement.spacedBy(CardGap),
            modifier = Modifier.fillMaxWidth()
        ) {
            itemsIndexed(items, key = { _, item -> key(item) }, contentType = { _, item -> contentType(item) }) { index, item ->
                content(item, Modifier.plateInRow(state, index, reducedMotion)) { open -> openOrPage(index, open) }
            }
        }
        if (fit.scrolls) {
            val pitch = with(LocalDensity.current) { (fit.cardWidth + CardGap).roundToPx() }
            val current = remember(state, fit, pitch) {
                computedStateOf {
                    // Before the first layout nothing can scroll, which is not the end of the row.
                    val atEnd = state.layoutInfo.totalItemsCount > 0 && !state.canScrollForward
                    currentPlateDot(state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset, pitch, fit.dots, atEnd)
                }
            }
            PlateRowIndicator(fit.dots, { current.value }, Modifier.padding(top = 8.dp))
        }
    }
}

/** Position for accessibility, and the end-edge depth, read in the draw phase so scrolling never recomposes the card. */
private fun Modifier.plateInRow(state: LazyListState, index: Int, reducedMotion: Boolean): Modifier =
    semantics { collectionItemInfo = CollectionItemInfo(rowIndex = 0, rowSpan = 1, columnIndex = index, columnSpan = 1) }
        .graphicsLayer {
            val layout = state.layoutInfo
            val item = layout.visibleItemsInfo.firstOrNull { it.index == index } ?: return@graphicsLayer
            val shown = peekVisibility(item.offset, item.size, layout.viewportEndOffset)
            alpha = 0.7f + 0.3f * shown
            if (!reducedMotion) {
                transformOrigin = TransformOrigin(0f, 0.5f)
                scaleX = 0.9f + 0.1f * shown
                scaleY = scaleX
            }
        }

/** Page dots under a scrolling row; the cards already announce their position, so accessibility skips the dots. */
@Composable
internal fun PlateRowIndicator(dots: Int, current: () -> Int, modifier: Modifier = Modifier) {
    val selected = drawnPlateDot(current(), dots)
    Row(
        modifier.fillMaxWidth().semantics { hideFromAccessibility() }.testTag("plate_row_indicator"),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
    ) {
        repeat(minOf(dots, MAX_DRAWN_DOTS)) { index ->
            val isCurrent = index == selected
            Box(
                Modifier
                    .width(if (isCurrent) 18.dp else 6.dp)
                    .height(6.dp)
                    .background(if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, CircleShape)
                    .testTag(if (isCurrent) "plate_dot_current" else "plate_dot")
            )
        }
    }
}
