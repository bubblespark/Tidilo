package me.bubblespark.tidilo.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.onConsumedWindowInsetsChanged
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Edge-to-edge body, independent header (pinned or 1:1 scroll-away), then optional foreground overlays. */
@Composable
fun TidiloScreenScaffold(
    header: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    headerScrollState: ScrollableState? = null,
    headerScrollActive: () -> Boolean = { true },
    headerVisible: Boolean = true,
    bottomContentPadding: Dp = 0.dp,
    bodyModifier: Modifier = Modifier,
    overlay: (@Composable BoxScope.() -> Unit)? = null,
    contentWindowInsets: WindowInsets = screenSystemInsets(),
    avoidIme: Boolean = false,
    headerExtraHeight: Dp = 0.dp,
    content: @Composable BoxScope.(PaddingValues) -> Unit
) {
    var consumedInsets by remember { mutableStateOf<WindowInsets>(WindowInsets(0, 0, 0, 0)) }
    val remaining = contentWindowInsets.exclude(consumedInsets)
    val bodyInsets = if (avoidIme) remaining.exclude(WindowInsets.ime) else remaining
    val safePadding = bodyInsets.asPaddingValues()
    val headerInsets = remaining.asPaddingValues()
    val isScrollAway = headerScrollState != null
    val headerClearance = HeaderDefaults.rowHeight() +
        (if (isScrollAway) 0.dp else HeaderDefaults.FadeHeight) +
        HeaderDefaults.ClearanceGap + headerExtraHeight
    // Keep inset reads in layout, and never consume app-specific header or action spacing.
    val padding = remember(safePadding, headerInsets, headerClearance, bottomContentPadding) { object : PaddingValues {
        override fun calculateLeftPadding(layoutDirection: LayoutDirection) =
            HeaderDefaults.HorizontalPadding + safePadding.calculateLeftPadding(layoutDirection)
        override fun calculateRightPadding(layoutDirection: LayoutDirection) =
            HeaderDefaults.HorizontalPadding + safePadding.calculateRightPadding(layoutDirection)
        override fun calculateTopPadding() = headerClearance + headerInsets.calculateTopPadding()
        override fun calculateBottomPadding() = bottomContentPadding + safePadding.calculateBottomPadding()
    } }
    ScreenBackdropScope { backdrop ->
        Box(modifier.fillMaxSize().onConsumedWindowInsetsChanged { consumedInsets = it }) {
            Box(Modifier.fillMaxSize().screenBackdropSource(backdrop).then(bodyModifier)) {
                Box(Modifier.fillMaxSize()
                    .then(if (avoidIme) Modifier.imePadding() else Modifier)
                    .consumeWindowInsets(bodyInsets)) { content(padding) }
            }
            ScaffoldHeaderLayer(
                header = header,
                headerScrollState = headerScrollState,
                headerScrollActive = headerScrollActive,
                headerVisible = headerVisible
            )
            overlay?.invoke(this)
        }
    }
}

/** Isolates scroll-offset and scrim state reads from the scaffold body. */
@Composable
private fun BoxScope.ScaffoldHeaderLayer(
    header: @Composable () -> Unit,
    headerScrollState: ScrollableState?,
    headerScrollActive: () -> Boolean,
    headerVisible: Boolean
) {
    val fadeSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    if (headerScrollState == null) {
        AnimatedVisibility(
            visible = headerVisible,
            enter = fadeIn(fadeSpec),
            exit = fadeOut(fadeSpec),
            modifier = Modifier.align(Alignment.TopCenter)
        ) { header() }
        return
    }
    val currentScrollActive = rememberUpdatedState(headerScrollActive)
    var headerHeightPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val scrimThresholdPx = with(density) { HeaderDefaults.ScrimThreshold.toPx() }
    val scrolledPastScrim by remember(headerScrollState, scrimThresholdPx) {
        computedStateOf {
            currentScrollActive.value() && headerScrollState.isScrolledPast(scrimThresholdPx)
        }
    }
    AnimatedVisibility(
        visible = headerVisible,
        enter = fadeIn(fadeSpec),
        exit = fadeOut(fadeSpec),
        modifier = Modifier
            .align(Alignment.TopCenter)
            .onSizeChanged { headerHeightPx = it.height }
            .offset {
                val offsetY = if (currentScrollActive.value()) {
                    -headerScrollState.headerScrollOffsetPx(headerHeightPx.toFloat()).roundToInt()
                } else 0
                IntOffset(0, offsetY)
            }
            .forwardHeaderScroll(headerScrollState)
    ) { header() }
    StatusBarScrim(
        visible = headerVisible && scrolledPastScrim,
        scrimTestTag = "header_status_bar_scrim",
        modifier = Modifier.align(Alignment.TopCenter)
    )
}
