package me.bubblespark.tidilo.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import me.bubblespark.tidilo.config.BackgroundPalette
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.random.Random

/** The three colors a moving background mixes. */
@Immutable
internal data class BackgroundColors(val a: Color, val b: Color, val c: Color)

private val Sunset = BackgroundColors(Color(0xFFFF7A45), Color(0xFFE0457B), Color(0xFF7A4FD0))
private val DeepSea = BackgroundColors(Color(0xFF1B6FE0), Color(0xFF18B5C4), Color(0xFF4A46D0))
private val Forest = BackgroundColors(Color(0xFF2FA866), Color(0xFF9CCB3B), Color(0xFF138A7D))
private val Polar = BackgroundColors(Color(0xFF35D69B), Color(0xFF3FA7F0), Color(0xFF9A5BF0))

/** The colors of a palette that always looks the same, or null for one that changes. */
internal val BackgroundPalette.fixedColors: BackgroundColors?
    get() = when (this) {
        BackgroundPalette.CARDS, BackgroundPalette.RANDOM -> null
        BackgroundPalette.SUNSET -> Sunset
        BackgroundPalette.DEEP_SEA -> DeepSea
        BackgroundPalette.FOREST -> Forest
        BackgroundPalette.POLAR -> Polar
    }

/**
 * The palette's colors apart from [RandomBackgroundColors]. [card] is the color of the card in view; without
 * one, [primary] stands in for it.
 */
internal fun BackgroundPalette.colors(card: Color?, primary: Color): BackgroundColors =
    fixedColors ?: around(if (card == null || card == Color.Unspecified || card == Color.Transparent) primary else card)

/**
 * Colors that turn into three new random ones every [RANDOM_COLOR_SECONDS]. The same [seed] and time always give
 * the same colors, so they rest and move on with the background's own clock.
 */
internal class RandomBackgroundColors(private val seed: Int) {
    private class Tone(val hue: Float, val lightness: Float)

    private var step = -1
    private var from = emptyList<Tone>()
    private var to = emptyList<Tone>()

    private fun tones(step: Int): List<Tone> {
        val random = Random(seed + step)
        return List(3) {
            Tone(random.nextFloat() * 360f, RANDOM_DARKEST + random.nextFloat() * (RANDOM_LIGHTEST - RANDOM_DARKEST))
        }
    }

    fun at(seconds: Float): BackgroundColors {
        val now = floor(seconds / RANDOM_COLOR_SECONDS).toInt()
        if (now != step) {
            step = now
            from = tones(now)
            to = tones(now + 1)
        }
        val progress = seconds / RANDOM_COLOR_SECONDS - now
        val share = progress * progress * (3f - 2f * progress)
        // The short way around the color wheel: a straight mix of opposite colors would pass through gray.
        fun color(slot: Int): Color {
            val turn = (to[slot].hue - from[slot].hue + 540f) % 360f - 180f
            return randomColor(from[slot].hue + turn * share, from[slot].lightness + (to[slot].lightness - from[slot].lightness) * share)
        }
        return BackgroundColors(color(0), color(1), color(2))
    }
}

internal const val RANDOM_COLOR_SECONDS = 7f
private const val RANDOM_DARKEST = 0.6f
private const val RANDOM_LIGHTEST = 0.78f
private const val RANDOM_CHROMA = 0.16f

private fun randomColor(hue: Float, lightness: Float): Color {
    val turn = Math.toRadians(hue.toDouble())
    return Color(lightness, (RANDOM_CHROMA * cos(turn)).toFloat(), (RANDOM_CHROMA * sin(turn)).toFloat(), 1f, ColorSpaces.Oklab)
        .convert(ColorSpaces.Srgb)
}

/** The hardest backgrounds for text that random colors can mix: the lightest on dark, the darkest on light. */
internal fun randomMixes(isDark: Boolean): List<Color> {
    val hues = List(24) { randomColor(it * 15f, if (isDark) RANDOM_LIGHTEST else RANDOM_DARKEST) }
    return hues.flatMapIndexed { i, a ->
        hues.drop(i).map { b -> Color((a.red + b.red) / 2, (a.green + b.green) / 2, (a.blue + b.blue) / 2) }
    }
}

/** [color] and the hues 45 degrees to each side. Near-black and near-white would not show, so they move inward. */
private fun around(color: Color): BackgroundColors {
    val lab = color.convert(ColorSpaces.Oklab) // red = L, green = a, blue = b
    val lightness = lab.red.coerceIn(0.5f, 0.8f)
    fun turned(degrees: Double): Color {
        val turn = Math.toRadians(degrees)
        val a = lab.green * cos(turn) - lab.blue * sin(turn)
        val b = lab.green * sin(turn) + lab.blue * cos(turn)
        return Color(lightness, a.toFloat(), b.toFloat(), 1f, ColorSpaces.Oklab).convert(ColorSpaces.Srgb)
    }
    return BackgroundColors(turned(0.0), turned(45.0), turned(-45.0))
}

/** The share of white mixed into the colors on a light canvas. The shaders repeat this value. */
private const val LIGHT_TINT = 0.12f

/** The canvas under a full-effect point of [color], as the shaders compute it. */
internal fun backgroundAt(color: Color, strength: Float, canvas: Color, isDark: Boolean): Color {
    fun channel(canvas: Float, color: Float) =
        if (isDark) (canvas + color * strength).coerceAtMost(1f)
        else canvas + (color + (1f - color) * LIGHT_TINT - canvas) * strength
    return Color(
        channel(canvas.red, color.red),
        channel(canvas.green, color.green),
        channel(canvas.blue, color.blue)
    )
}

/** Points across every mix of the three colors that a shader can output. */
internal fun BackgroundColors.mixes(): List<Color> {
    val colors = listOf(a, b, c)
    return buildList {
        for (i in 0..MIX_STEPS) for (j in 0..MIX_STEPS - i) {
            val weights = floatArrayOf(i / MIX_STEPS.toFloat(), j / MIX_STEPS.toFloat(), (MIX_STEPS - i - j) / MIX_STEPS.toFloat())
            fun mix(channel: (Color) -> Float) =
                colors.indices.sumOf { (weights[it] * channel(colors[it])).toDouble() }.toFloat().coerceIn(0f, 1f)
            add(Color(mix(Color::red), mix(Color::green), mix(Color::blue)))
        }
    }
}

private const val MIX_STEPS = 4
private const val STRENGTH_STEP = 0.01f

/**
 * The largest strength up to [requested] at which supporting text keeps 4.5:1 and `primary` / `error` icons keep 3:1
 * on every one of the [mixes] the background can reach.
 */
internal fun legibleStrength(
    mixes: List<Color>,
    scheme: ColorScheme,
    canvas: Color,
    isDark: Boolean,
    requested: Float
): Float {
    var strength = requested
    while (strength > 0f) {
        val legible = mixes.all {
            val behind = backgroundAt(it, strength, canvas, isDark)
            contrastRatio(scheme.onSurfaceVariant, behind) >= 4.5f &&
                contrastRatio(scheme.primary, behind) >= 3f &&
                contrastRatio(scheme.error, behind) >= 3f
        }
        if (legible) return strength
        strength -= STRENGTH_STEP
    }
    return 0f
}
