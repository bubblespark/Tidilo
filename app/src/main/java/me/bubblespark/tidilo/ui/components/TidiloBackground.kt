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
import me.bubblespark.tidilo.config.BackgroundMotion
import me.bubblespark.tidilo.config.BackgroundPalette
import me.bubblespark.tidilo.ui.theme.currentThemeSurfaces

/**
 * Root-level centralized background layer for Tidilo.
 *
 * Renders the active theme's background layer while remaining stationary during
 * screen-to-screen slide transitions. Dynamic ambient lighting is rendered centrally
 * here so it does not slide during navigation. See [BackgroundLight] for the parameters.
 */
@Composable
internal fun TidiloBackground(
    modifier: Modifier = Modifier,
    lightOwners: Map<BackgroundPlace, String> = emptyMap(),
    motion: BackgroundMotion = BackgroundMotion.NONE,
    palette: BackgroundPalette = BackgroundPalette.CARDS,
    place: BackgroundPlace? = null,
    clock: BackgroundMotionClock = remember { BackgroundMotionClock() },
    presence: BackgroundPresence = LocalBackgroundPresence.current
) {
    Box(modifier.screenCanvasSource().fillMaxSize().background(currentThemeSurfaces().canvasColor)) {
        BackgroundLight(lightOwners, motion, palette, place, clock, presence)
    }
}

/**
 * The light on the canvas: the ambient light of the cards, or the moving background once a [motion] is selected.
 *
 * Each page is lit as far as [presence] says it is shown, only by its own owner in [lightOwners], so requests
 * kept for back-stack screens never leak. [place] is the current page, or null on screens without this light.
 */
@Composable
internal fun BackgroundLight(
    lightOwners: Map<BackgroundPlace, String>,
    motion: BackgroundMotion,
    palette: BackgroundPalette,
    place: BackgroundPlace?,
    clock: BackgroundMotionClock,
    presence: BackgroundPresence
) {
    val lightingState = LocalAmbientLighting.current
    val themeStyle = currentThemeSurfaces().preset
    val scheme = MaterialTheme.colorScheme
    fun cardColor(page: BackgroundPlace?): Color? = lightOwners[page]?.let(lightingState::colorOf)
        ?.takeIf { it != Color.Transparent }?.let { themeStyle.resolveAmbient(scheme, it) }
    if (motion == BackgroundMotion.NONE) {
        for (page in BackgroundPlace.entries) AmbientLight(cardColor(page)) { presence.of(page) }
    } else {
        AnimatedBackground(motion, palette, place, cardColor(place), clock, presence)
    }
}

/** A beam and a corner glow in [color], as strong as [shown] (0 to 1); null fades the light out. */
@Composable
private fun AmbientLight(color: Color?, shown: () -> Float) {
    var lastActiveColor by remember { mutableStateOf(Color.Transparent) }
    val lit = color != null
    val targetColor = if (lit) {
        lastActiveColor = color
        color
    } else {
        lastActiveColor.copy(alpha = 0f)
    }
    // [shown] follows the page fade, so a page that paints its own light (Detail) and this one never light the
    // screen twice. Turning the light on or off within a page (a Library drill-down) is as quick as that fade;
    // color changes on a lit page keep their slow crossfade.
    // A plain holder: the committed value is only compared here, so recording it must not recompose.
    val shownLit = remember { booleanArrayOf(lit) }
    val switching = lit != shownLit[0]
    SideEffect { shownLit[0] = lit }
    val animatedColor = animateColorAsState(
        targetValue = targetColor,
        animationSpec = if (switching) MaterialTheme.motionScheme.defaultEffectsSpec() else tween(350, easing = EaseInOutCubic),
        label = "ambientLightingColor"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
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
                    val light = animatedColor.value
                    val currentColor = light.copy(alpha = light.alpha * shown().coerceIn(0f, 1f))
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
