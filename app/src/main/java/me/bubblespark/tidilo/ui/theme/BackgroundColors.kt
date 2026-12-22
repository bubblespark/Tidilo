package me.bubblespark.tidilo.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import me.bubblespark.tidilo.config.BackgroundPalette
import kotlin.math.cos
import kotlin.math.sin

/** The three colors a moving background mixes. */
@Immutable
internal data class BackgroundColors(val a: Color, val b: Color, val c: Color)

private val Sunset = BackgroundColors(Color(0xFFFF7A45), Color(0xFFE0457B), Color(0xFF7A4FD0))
private val DeepSea = BackgroundColors(Color(0xFF1B6FE0), Color(0xFF18B5C4), Color(0xFF4A46D0))
private val Forest = BackgroundColors(Color(0xFF2FA866), Color(0xFF9CCB3B), Color(0xFF138A7D))
private val Polar = BackgroundColors(Color(0xFF35D69B), Color(0xFF3FA7F0), Color(0xFF9A5BF0))

/** The palette's colors. [card] is the color of the card in view; without one, [primary] stands in for it. */
internal fun BackgroundPalette.colors(card: Color?, primary: Color): BackgroundColors = when (this) {
    BackgroundPalette.CARDS ->
        around(if (card == null || card == Color.Unspecified || card == Color.Transparent) primary else card)
    BackgroundPalette.SUNSET -> Sunset
    BackgroundPalette.DEEP_SEA -> DeepSea
    BackgroundPalette.FOREST -> Forest
    BackgroundPalette.POLAR -> Polar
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
 * The largest strength up to [requested] at which supporting text keeps 4.5:1 and `primary` labels keep 3:1
 * on every color the background can reach.
 */
internal fun legibleStrength(
    colors: BackgroundColors,
    scheme: ColorScheme,
    canvas: Color,
    isDark: Boolean,
    requested: Float
): Float {
    val mixes = colors.mixes()
    var strength = requested
    while (strength > 0f) {
        val legible = mixes.all {
            val behind = backgroundAt(it, strength, canvas, isDark)
            contrastRatio(scheme.onSurfaceVariant, behind) >= 4.5f && contrastRatio(scheme.primary, behind) >= 3f
        }
        if (legible) return strength
        strength -= STRENGTH_STEP
    }
    return 0f
}
