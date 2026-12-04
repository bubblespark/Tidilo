package me.bubblespark.tidilo.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.LinearGradientShader
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import me.bubblespark.tidilo.ui.theme.currentThemeSurfaces
import me.bubblespark.tidilo.ui.theme.SurfaceRole
import me.bubblespark.tidilo.ui.theme.themeSurfaceBlur

// 14-stop fine-grained Hermite / Smootherstep (6t^5 - 15t^4 + 10t^3) decay curve
// Both first and second derivatives are zero at start and end to eliminate Mach bands
private val SMOOTHERSTEP_CURVE = listOf(
    0.00f to 1.000f,
    0.08f to 0.994f,
    0.16f to 0.970f,
    0.25f to 0.916f,
    0.35f to 0.835f,
    0.45f to 0.720f,
    0.55f to 0.582f,
    0.65f to 0.437f,
    0.75f to 0.297f,
    0.84f to 0.178f,
    0.91f to 0.093f,
    0.96f to 0.035f,
    0.99f to 0.008f,
    1.00f to 0.000f
)

/**
 * Translucent frosted header container with organic, fine-grained gradient dissolution.
 *
 * Eliminates harsh boundary lines in Edge-to-Edge screens by applying a neutral
 * translucent frosted background (default alpha 0.85f) and a 14-stop smootherstep
 * attenuation curve that begins right at the bottom edge of the header text and melts
 * seamlessly into the underlying screen content.
 */
@Composable
fun FrostedHeaderContainer(
    modifier: Modifier = Modifier,
    contentAlpha: Float = currentThemeSurfaces().resolve(SurfaceRole.HEADER).opacity,
    fadeHeight: Dp = HeaderDefaults.FadeHeight,
    decayOverlap: Dp = HeaderDefaults.DecayOverlap,
    scrollState: ScrollableState? = null,
    content: @Composable () -> Unit
) {
    val headerStyle = currentThemeSurfaces().resolve(SurfaceRole.HEADER)
    val bgColor = headerStyle.containerColor

    Box(
        modifier = modifier.fillMaxWidth()
    ) {
        // Isolated background frosted layer with smootherstep attenuation and theme surface blur
        if (rememberScreenBackdropInput() != null) {
            HeaderBackdrop(bgColor.copy(alpha = contentAlpha), fadeHeight, decayOverlap, Modifier.matchParentSize())
        } else Box(
            modifier = Modifier
                .matchParentSize()
                .themeSurfaceBlur(headerStyle.selfBlurRadius)
                .drawWithCache {
                    val totalHeight = size.height
                    if (totalHeight <= 0f) {
                        onDrawBehind {}
                    } else {
                        val fadeHeightPx = fadeHeight.toPx()
                        val decayOverlapPx = decayOverlap.toPx()
                        val contentHeight = totalHeight - fadeHeightPx

                        // Point where attenuation begins (grazing / touching the header text)
                        val decayStartY = (contentHeight - decayOverlapPx).coerceAtLeast(0f)
                        val decayDistance = totalHeight - decayStartY

                        if (decayDistance > 0f) {
                            val startProgress = (decayStartY / totalHeight).coerceIn(0f, 1f)
                            val remainingProgress = 1f - startProgress

                            val bgStops = ArrayList<Pair<Float, Color>>(SMOOTHERSTEP_CURVE.size + 1)
                            if (startProgress > 0.001f) {
                                bgStops.add(0.0f to bgColor.copy(alpha = contentAlpha))
                            }

                            for ((t, factor) in SMOOTHERSTEP_CURVE) {
                                val p = (startProgress + t * remainingProgress).coerceIn(0f, 1f)
                                bgStops.add(p to bgColor.copy(alpha = contentAlpha * factor))
                            }

                            // Theme background frost with fine-grained smootherstep decay
                            val bgBrush = Brush.verticalGradient(
                                colorStops = bgStops.toTypedArray(),
                                startY = 0f,
                                endY = totalHeight
                            )
                            onDrawBehind {
                                drawRect(brush = bgBrush)
                            }
                        } else {
                            onDrawBehind {}
                        }
                    }
                }
        )

        // Foreground content Column kept completely unblurred
        Column(
            modifier = Modifier.fillMaxWidth()
        ) {
            // The overlay owns the hit path. Reuse the body's state for header-origin drags.
            Box(modifier = Modifier.fillMaxWidth().forwardHeaderScroll(scrollState)) {
                content()
            }

            // Dissolve zone spacer allowing smooth attenuation without intercepting touches
            Spacer(modifier = Modifier.height(fadeHeight))
        }
    }
}

/** Forwards vertical drags starting on a header to [scrollState] while blocking taps to underlying content. */
@Composable
internal fun Modifier.forwardHeaderScroll(scrollState: ScrollableState?): Modifier {
    val headerScrollState = scrollState?.let { remember(it) { HeaderScrollState(it) } }
    return this
        .then(if (headerScrollState != null) Modifier.scrollable(
            state = headerScrollState,
            orientation = Orientation.Vertical,
            reverseDirection = true
        ) else Modifier)
        .pointerInput(Unit) { detectTapGestures {} }
}

@Composable
private fun HeaderBackdrop(color: Color, fadeHeight: Dp, decayOverlap: Dp, modifier: Modifier) {
    val density = LocalDensity.current
    val mask = remember(density, fadeHeight, decayOverlap) {
        with(density) { headerBackdropMask(fadeHeight.toPx(), decayOverlap.toPx()) }
    }
    ChromeBlurBackground(RectangleShape, color, modifier, mask, outline = false)
}

/** Resolve and cache geometry at draw time, without a layout-to-composition feedback frame. */
internal fun headerBackdropMask(fadeHeightPx: Float, decayOverlapPx: Float): Brush = object : ShaderBrush() {
    override fun createShader(size: Size): Shader {
        val total = size.height
        val decayStart = (total - fadeHeightPx - decayOverlapPx).coerceAtLeast(0f)
        val start = if (total > 0) (decayStart / total).coerceIn(0f, 1f) else 0f
        val stops = buildList {
            if (start > .001f) add(0f to Color.White)
            SMOOTHERSTEP_CURVE.forEach { (t, factor) -> add((start + t * (1f - start)) to Color.White.copy(alpha = factor)) }
        }
        return LinearGradientShader(Offset.Zero, Offset(0f, total.coerceAtLeast(1f)),
            stops.map { it.second }, stops.map { it.first })
    }
}

/** Body animations must not make the header intercept title/button downs as immediate drags. */
private class HeaderScrollState(private val body: ScrollableState) : ScrollableState by body {
    override var isScrollInProgress by mutableStateOf(false)
        private set

    override suspend fun scroll(scrollPriority: MutatePriority, block: suspend ScrollScope.() -> Unit) {
        body.scroll(scrollPriority) {
            isScrollInProgress = true
            try { block() } finally { isScrollInProgress = false }
        }
    }
}
