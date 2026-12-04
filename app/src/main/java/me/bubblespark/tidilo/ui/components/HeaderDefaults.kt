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
    val FloatingNavigationClearance = FloatingNavigationHeight + FloatingNavigationOffset + 16.dp
    val AiReviewActionSize = 86.dp
    val AiReviewActionClearance = AiReviewActionSize + 16.dp + 16.dp
    val DetailActionSize = 54.dp
    fun detailToolbarOffset(windowWidth: Dp, horizontalInsets: Dp): Dp = if (windowWidth - horizontalInsets >= 368.dp) 32.dp else 0.dp
    val DetailActionClearance = DetailActionSize + 31.dp + 16.dp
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
    fun bodyTopPadding(): Dp = screenSystemInsets().asPaddingValues().calculateTopPadding() +
        rowHeight() + FadeHeight + ClearanceGap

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
    firstVisibleIndex: Int?,
    firstVisibleOffsetPx: Int,
    maxOffsetPx: Float
): Float {
    val max = maxOffsetPx.coerceAtLeast(0f)
    if (max == 0f || firstVisibleIndex == null) return 0f
    if (firstVisibleIndex > 0) return max
    return (-firstVisibleOffsetPx).toFloat().coerceIn(0f, max)
}

internal fun calculateIsScrolledPast(
    firstVisibleIndex: Int?,
    firstVisibleOffsetPx: Int,
    thresholdPx: Float
): Boolean {
    if (firstVisibleIndex == null) return false
    if (firstVisibleIndex > 0) return true
    return -firstVisibleOffsetPx > thresholdPx
}

private fun ScrollableState.firstVisibleIndexAndOffset(): Pair<Int?, Int> = when (this) {
    is LazyListState -> layoutInfo.visibleItemsInfo.firstOrNull()?.let { it.index to it.offset } ?: (null to 0)
    is LazyGridState -> layoutInfo.visibleItemsInfo.firstOrNull()?.let { it.index to it.offset.y } ?: (null to 0)
    else -> null to 0
}

internal fun ScrollableState.headerScrollOffsetPx(maxOffsetPx: Float): Float {
    val (index, offset) = firstVisibleIndexAndOffset()
    return calculateHeaderScrollOffsetPx(index, offset, maxOffsetPx)
}

internal fun ScrollableState.isScrolledPast(thresholdPx: Float): Boolean {
    val (index, offset) = firstVisibleIndexAndOffset()
    return calculateIsScrolledPast(index, offset, thresholdPx)
}
