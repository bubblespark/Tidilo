package me.bubblespark.tidilo.ui.components

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Shared geometry is independent of the current title and its animation state. */
object HeaderDefaults {
    val ContentHeight = 80.dp
    val FadeHeight = 18.dp
    val DecayOverlap = 6.dp
    val ClearanceGap = 6.dp
    val HorizontalPadding = 20.dp
    val ActionEdgePadding = 8.dp
    val NavigationTrailingGap = 4.dp
    val ScrimThreshold = 8.dp
    val FloatingNavigationHeight = 64.dp
    val FloatingNavigationOffset = 16.dp
    // Material 3 HorizontalFloatingToolbar with a FAB wraps the 64.dp pill in an 80.dp container (+8.dp top/bottom).
    val FloatingNavigationPillOffset = FloatingNavigationOffset + 8.dp
    val FloatingNavigationClearance = FloatingNavigationHeight + FloatingNavigationOffset + 16.dp
    val AiReviewActionSize = 86.dp
    val AiReviewActionClearance = AiReviewActionSize + 16.dp + 16.dp
    val DetailActionSize = 48.dp
    val DetailPrimaryActionSize = 56.dp
    val DetailToolbarPadding = 8.dp
    val DetailToolbarItemGap = 4.dp
    val DetailToolbarFabGap = 8.dp
    val DetailActionClearance = FloatingNavigationClearance
    val RssActionSize = 56.dp
    val RssActionClearance = RssActionSize + 16.dp + 16.dp

    @Composable
    fun rowHeight(): Dp {
        val measurer = rememberTextMeasurer()
        val title = measurer.measure("Agあ", style = MaterialTheme.typography.headlineMedium, maxLines = 1)
        val subtitle = measurer.measure("Agあ", style = MaterialTheme.typography.labelMedium, maxLines = 1)
        return with(LocalDensity.current) {
            maxOf(ContentHeight, (title.size.height + subtitle.size.height).toDp() + 8.dp)
        }
    }

    @Composable
    fun inlineBodyTopPadding(extraHeight: Dp = 0.dp): Dp =
        screenSystemInsets().asPaddingValues().calculateTopPadding() +
            rowHeight() + ClearanceGap + extraHeight
}

/** Optically aligns 48dp icon buttons with the 20dp body margin, preserving 20dp when no button is shown. */
internal fun headerRowStartPadding(hasNavigationIcon: Boolean): Dp =
    if (hasNavigationIcon) HeaderDefaults.ActionEdgePadding else HeaderDefaults.HorizontalPadding

internal fun headerRowEndPadding(hasActions: Boolean): Dp =
    if (hasActions) HeaderDefaults.ActionEdgePadding else HeaderDefaults.HorizontalPadding

internal fun calculateHeaderScrollOffsetPx(
    firstLayoutItemIndex: Int?,
    firstLayoutItemOffsetPx: Int,
    maxOffsetPx: Float
): Float {
    val max = maxOffsetPx.coerceAtLeast(0f)
    if (max == 0f || firstLayoutItemIndex == null) return 0f
    if (firstLayoutItemIndex > 0) return max
    return (-firstLayoutItemOffsetPx).toFloat().coerceIn(0f, max)
}

internal fun calculateIsScrolledPast(
    firstLayoutItemIndex: Int?,
    firstLayoutItemOffsetPx: Int,
    thresholdPx: Float
): Boolean {
    if (firstLayoutItemIndex == null) return false
    if (firstLayoutItemIndex > 0) return true
    return -firstLayoutItemOffsetPx > thresholdPx
}

/**
 * Reads `layoutInfo.visibleItemsInfo` rather than `firstVisibleItemIndex`: Compose keeps items
 * intersecting `-beforeContentPadding` in `visibleItemsInfo`, so item 0 remains first across a
 * `beforeContentPadding >= headerHeight` span even when item 0 is shorter than the header.
 * Before the first layout (a screen recreated by a Back return) it falls back to the restored
 * scroll position, so the scrim and header offset are right on the first frame.
 */
private fun ScrollableState.firstLayoutItemIndexAndOffset(): Pair<Int?, Int> = when (this) {
    is LazyListState -> layoutInfo.visibleItemsInfo.firstOrNull()?.let { it.index to it.offset }
        ?: (firstVisibleItemIndex to -firstVisibleItemScrollOffset)
    is LazyGridState -> layoutInfo.visibleItemsInfo.firstOrNull()?.let { it.index to it.offset.y }
        ?: (firstVisibleItemIndex to -firstVisibleItemScrollOffset)
    else -> null to 0
}

internal fun ScrollableState.headerScrollOffsetPx(maxOffsetPx: Float): Float {
    val (index, offset) = firstLayoutItemIndexAndOffset()
    return calculateHeaderScrollOffsetPx(index, offset, maxOffsetPx)
}

internal fun ScrollableState.isScrolledPast(thresholdPx: Float): Boolean {
    val (index, offset) = firstLayoutItemIndexAndOffset()
    return calculateIsScrolledPast(index, offset, thresholdPx)
}
