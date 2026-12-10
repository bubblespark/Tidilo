package me.bubblespark.tidilo.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.EaseInOutCubic
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import me.bubblespark.tidilo.ui.theme.currentThemeSurfaces

/**
 * Root-level centralized background layer for Tidilo.
 *
 * Renders the active theme's background layer while remaining stationary during
 * screen-to-screen slide transitions. Dynamic ambient lighting is rendered centrally
 * here so it does not slide during navigation.
 */
@Composable
fun TidiloBackground(
    modifier: Modifier = Modifier,
    isDestinationAllowed: Boolean = true,
    ambientOwner: String? = null
) {
    val themeStyle = currentThemeSurfaces().preset
    val lightingState = LocalAmbientLighting.current
    var lastActiveColor by remember { mutableStateOf(Color.Transparent) }
    // A destination shows only its own owner's light, so requests kept for back-stack screens never leak.
    val rawColor = when {
        !isDestinationAllowed -> null
        ambientOwner != null -> lightingState.colorOf(ambientOwner)
        else -> lightingState.effectiveActiveColor
    }
    val lit = rawColor != null && rawColor != Color.Transparent
    val targetColor = if (lit) {
        val resolved = themeStyle.resolveAmbient(MaterialTheme.colorScheme, rawColor)
        lastActiveColor = resolved
        resolved
    } else {
        lastActiveColor.copy(alpha = 0f)
    }
    // Turning the light on or off happens when the destination changes, so it follows the page fade
    // (PlateNavTransitions): a page that paints its own light (Detail) fades it in exactly as this one
    // fades out, and the screen is never lit twice. Color changes on a lit screen keep their slow crossfade.
    // A plain holder: the committed value is only compared here, so recording it must not recompose.
    val shownLit = remember { booleanArrayOf(lit) }
    val switching = lit != shownLit[0]
    SideEffect { shownLit[0] = lit }
    val animatedColor = animateColorAsState(
        targetValue = targetColor,
        animationSpec = if (switching) MaterialTheme.motionScheme.defaultEffectsSpec() else tween(350, easing = EaseInOutCubic),
        label = "ambientLightingColor"
    )

    val canvasColor = currentThemeSurfaces().canvasColor

    Box(
        modifier = modifier.screenCanvasSource()
            .fillMaxSize()
            .background(canvasColor)
            .drawWithCache {
                val ambientBeam = Brush.linearGradient(
                    colorStops = arrayOf(
                        0.00f to Color.White.copy(alpha = 0.32f),
                        0.22f to Color.White.copy(alpha = 0.22f),
                        0.45f to Color.White.copy(alpha = 0.13f),
                        0.68f to Color.White.copy(alpha = 0.05f),
                        0.84f to Color.White.copy(alpha = 0.015f),
                        1.00f to Color.Transparent
                    ),
                    start = Offset(size.width * 1.05f, -size.height * 0.02f),
                    end = Offset(-size.width * 0.15f, size.height * 0.90f)
                )
                val cornerGlow = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.00f to Color.White.copy(alpha = 0.22f),
                        0.30f to Color.White.copy(alpha = 0.13f),
                        0.60f to Color.White.copy(alpha = 0.05f),
                        0.82f to Color.White.copy(alpha = 0.012f),
                        1.00f to Color.Transparent
                    ),
                    center = Offset(size.width, 0f),
                    radius = size.height * 0.72f
                )
                var lastTintedColor = Color.Unspecified
                var cachedFilter: ColorFilter? = null
                onDrawBehind {
                    val currentColor = animatedColor.value
                    if (currentColor.alpha > 0.001f) {
                        val filter = if (currentColor == lastTintedColor && cachedFilter != null) {
                            cachedFilter!!
                        } else {
                            lastTintedColor = currentColor
                            ColorFilter.tint(currentColor, BlendMode.SrcIn).also { cachedFilter = it }
                        }
                        drawRect(brush = ambientBeam, colorFilter = filter)
                        drawRect(brush = cornerGlow, colorFilter = filter)
                    }
                }
            }
    )
}
