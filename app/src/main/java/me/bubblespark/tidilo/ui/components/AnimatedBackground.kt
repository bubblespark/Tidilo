package me.bubblespark.tidilo.ui.components

import android.graphics.RuntimeShader
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.EaseInOutCubic
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.IntSize
import me.bubblespark.tidilo.config.BackgroundMotion
import me.bubblespark.tidilo.config.BackgroundPalette
import me.bubblespark.tidilo.ui.theme.BackgroundColors
import me.bubblespark.tidilo.ui.theme.RandomBackgroundColors
import me.bubblespark.tidilo.ui.theme.colors
import me.bubblespark.tidilo.ui.theme.currentThemeSurfaces
import me.bubblespark.tidilo.ui.theme.legibleStrength
import me.bubblespark.tidilo.ui.theme.mixes
import me.bubblespark.tidilo.ui.theme.randomMixes
import kotlin.math.ceil
import kotlin.random.Random

/** The screens with a moving background: strongest on Discover, calmest on Search. */
internal enum class BackgroundPlace { DISCOVER, LIBRARY, SEARCH }

/** The strength the design asks for; [legibleStrength] lowers it where text would suffer. */
internal fun BackgroundMotion.requestedStrength(place: BackgroundPlace, isDark: Boolean): Float {
    fun pick(discover: Float, library: Float, search: Float) = when (place) {
        BackgroundPlace.DISCOVER -> discover
        BackgroundPlace.LIBRARY -> library
        BackgroundPlace.SEARCH -> search
    }
    return when (this) {
        BackgroundMotion.NONE -> 0f
        BackgroundMotion.AURORA -> if (isDark) pick(0.34f, 0.29f, 0.24f) else pick(0.50f, 0.42f, 0.34f)
        BackgroundMotion.LIQUID -> if (isDark) pick(0.33f, 0.27f, 0.22f) else pick(0.46f, 0.38f, 0.32f)
        BackgroundMotion.WATER -> if (isDark) pick(0.32f, 0.28f, 0.24f) else pick(0.40f, 0.33f, 0.28f)
        BackgroundMotion.STARDUST -> if (isDark) pick(0.40f, 0.36f, 0.32f) else pick(0.46f, 0.40f, 0.34f)
        BackgroundMotion.RAYS -> if (isDark) pick(0.34f, 0.29f, 0.25f) else pick(0.46f, 0.38f, 0.32f)
    }
}

/** How many times smaller than the screen a motion is drawn. Stars are too small for a quarter-size picture. */
private val BackgroundMotion.downscale: Float get() = if (this == BackgroundMotion.STARDUST) 2f else 4f

/**
 * The moving background, drawn over the canvas as far as [presence] says a page with it is shown. [place] is
 * the current one, or null on other screens.
 *
 * [cardColor] is the theme-adjusted color of the card in view, used by the card palette. Colors, strength,
 * and time are read while drawing, so a running background never recomposes.
 */
@Composable
internal fun AnimatedBackground(
    motion: BackgroundMotion,
    palette: BackgroundPalette,
    place: BackgroundPlace?,
    cardColor: Color?,
    clock: BackgroundMotionClock,
    presence: BackgroundPresence,
    modifier: Modifier = Modifier
) {
    val source = motion.shader ?: return
    val surfaces = currentThemeSurfaces()
    val canvas = surfaces.canvasColor
    val isDark = surfaces.isDark
    val scheme = MaterialTheme.colorScheme

    // Other screens keep the colors last shown, for the fade there and back. A plain holder: it is only read here.
    val lastColors = remember(palette, scheme) { arrayOfNulls<BackgroundColors>(1) }
    val kept = lastColors[0]
    val colors = if (place == null && kept != null) kept else {
        // Only one palette follows the card; for the others a new card must not start the work below again.
        val card = cardColor.takeIf { palette == BackgroundPalette.CARDS }
        remember(palette, card, scheme) { palette.colors(card, scheme.primary) }
    }
    SideEffect { lastColors[0] = colors }
    val mixes = remember(palette, colors, isDark) {
        if (palette == BackgroundPalette.RANDOM) randomMixes(isDark) else colors.mixes()
    }

    // On a list the whole screen changes color after a scroll, so it changes gently.
    val fade = if (place == BackgroundPlace.LIBRARY || place == BackgroundPlace.SEARCH) 900 else 350
    val strengths = BackgroundPlace.entries.map { page ->
        val target = remember(motion, page, mixes, scheme, canvas, isDark) {
            legibleStrength(mixes, scheme, canvas, isDark, motion.requestedStrength(page, isDark))
        }
        animateFloatAsState(target, colorCrossfade(fade), label = "backgroundStrength")
    }
    val a = animateColorAsState(colors.a, colorCrossfade(fade), label = "backgroundColorA")
    val b = animateColorAsState(colors.b, colorCrossfade(fade), label = "backgroundColorB")
    val c = animateColorAsState(colors.c, colorCrossfade(fade), label = "backgroundColorC")
    val random = remember { RandomBackgroundColors(Random.nextInt()) }
    val randomShare = animateFloatAsState(if (palette == BackgroundPalette.RANDOM) 1f else 0f, colorCrossfade(fade), label = "backgroundRandom")

    val downscale = motion.downscale
    val shader = remember(source) { RuntimeShader(source) }
    val brush = remember(shader) { ShaderBrush(shader) }
    Box(
        modifier.fillMaxSize().drawWithCache {
            // Drawn small and scaled up: at full size the shader misses frames on a phone. As its own offscreen
            // layer it is also reused while only the content above it moves.
            val small = IntSize(ceil(size.width / downscale).toInt(), ceil(size.height / downscale).toInt())
            val layer = obtainGraphicsLayer().apply { compositingStrategy = CompositingStrategy.Offscreen }
            shader.setFloatUniform("resolution", size.width / downscale, size.height / downscale)
            shader.setFloatUniform("light", if (isDark) 0f else 1f)
            shader.setColor("canvas", canvas)
            onDrawBehind {
                // Two pages crossfading add up to one background.
                var visible = 0f
                for (page in BackgroundPlace.entries) {
                    val shown = presence.of(page)
                    if (shown > 0f) visible += shown * strengths[page.ordinal].value
                }
                if (visible < MIN_VISIBLE_STRENGTH) return@onDrawBehind
                shader.setFloatUniform("strength", visible)
                shader.setFloatUniform("time", clock.seconds.floatValue)
                val share = randomShare.value
                val shifting = if (share > 0f) random.at(clock.seconds.floatValue) else null
                shader.setColor("colorA", if (shifting == null) a.value else lerp(a.value, shifting.a, share))
                shader.setColor("colorB", if (shifting == null) b.value else lerp(b.value, shifting.b, share))
                shader.setColor("colorC", if (shifting == null) c.value else lerp(c.value, shifting.c, share))
                layer.record(size = small) { drawRect(brush) }
                scale(downscale, pivot = Offset.Zero) { drawLayer(layer) }
            }
        }
    )
}

private fun <T> colorCrossfade(millis: Int) = tween<T>(millis, easing = EaseInOutCubic)
private const val MIN_VISIBLE_STRENGTH = 0.002f

private fun RuntimeShader.setColor(name: String, color: Color) = setFloatUniform(name, color.red, color.green, color.blue)
