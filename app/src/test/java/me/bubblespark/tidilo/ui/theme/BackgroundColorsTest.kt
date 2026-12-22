package me.bubblespark.tidilo.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import me.bubblespark.tidilo.config.AppTheme
import me.bubblespark.tidilo.config.BackgroundPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class BackgroundColorsTest {
    private val primary = Color(0xFF6650A4)
    private val cards = listOf(0xFFE8C020, 0xFF808080, 0xFF101010, 0xFFFFFFFF, 0xFF2266FF, 0xFFFF0000).map { Color(it) }

    @Test
    fun textStaysLegibleOnEveryPalette() {
        val palettes = (BackgroundPalette.entries - BackgroundPalette.CARDS).map { it.colors(null, primary) } +
            cards.map { BackgroundPalette.CARDS.colors(it, primary) }
        for (theme in AppTheme.entries) for (dark in listOf(false, true)) {
            val style = AppThemeStyle.forTheme(theme)
            val scheme = resolveMaterialColors(if (dark) darkColorScheme() else lightColorScheme(), dark, style)
            val canvas = resolveThemeSurfaces(theme, dark, scheme, style).canvasColor
            for (colors in palettes) {
                val requested = if (dark) 0.40f else 0.50f
                val strength = legibleStrength(colors.mixes(), scheme, canvas, dark, requested)
                val case = "$theme dark=$dark $colors at $strength"
                assertTrue(case, strength in 0.1f..requested)
                for (mix in colors.mixes()) for (part in listOf(0.25f, 0.5f, 0.75f, 1f)) {
                    val behind = backgroundAt(mix, strength * part, canvas, dark)
                    assertTrue(case, contrastRatio(scheme.onSurfaceVariant, behind) >= 4.5f)
                    assertTrue(case, contrastRatio(scheme.primary, behind) >= 3f)
                }
            }
        }
    }

    @Test
    fun aWeakRequestIsKept() {
        val scheme = darkColorScheme()
        val colors = BackgroundPalette.DEEP_SEA.colors(null, primary)
        assertEquals(0.05f, legibleStrength(colors.mixes(), scheme, scheme.background, true, 0.05f), 0f)
        assertEquals(0f, legibleStrength(colors.mixes(), scheme, scheme.background, true, 0f), 0f)
    }

    @Test
    fun cardPaletteStartsFromTheCardColor() {
        val colors = BackgroundPalette.CARDS.colors(Color(0xFF2FA866), primary)
        assertEquals(47 / 255f, colors.a.red, 0.01f)
        assertEquals(168 / 255f, colors.a.green, 0.01f)
        assertEquals(102 / 255f, colors.a.blue, 0.01f)
        assertTrue(colors.a != colors.b && colors.b != colors.c && colors.a != colors.c)
    }

    @Test
    fun missingCardColorUsesPrimary() {
        val expected = BackgroundPalette.CARDS.colors(primary, primary)
        for (card in listOf(null, Color.Unspecified, Color.Transparent)) {
            assertEquals(expected, BackgroundPalette.CARDS.colors(card, primary))
        }
    }

    @Test
    fun blackAndWhiteCardsStillShow() {
        val dark = Color(0xFF1D1F20)
        val light = Color(0xFFF5F1E9)
        val onDark = backgroundAt(BackgroundPalette.CARDS.colors(Color.Black, primary).a, 0.3f, dark, true)
        val onLight = backgroundAt(BackgroundPalette.CARDS.colors(Color.White, primary).a, 0.3f, light, false)
        assertTrue(onDark.green - dark.green > 0.05f)
        assertTrue(light.green - onLight.green > 0.05f)
    }

    @Test
    fun everyRandomMixKeepsTextLegible_onEveryTheme() {
        val random = Random(7)
        val samples = List(300) { RandomBackgroundColors(random.nextInt()).at(random.nextFloat() * 1_000f) }
        for (theme in AppTheme.entries) for (dark in listOf(false, true)) {
            val style = AppThemeStyle.forTheme(theme)
            val scheme = resolveMaterialColors(if (dark) darkColorScheme() else lightColorScheme(), dark, style)
            val canvas = resolveThemeSurfaces(theme, dark, scheme, style).canvasColor
            val strength = legibleStrength(randomMixes(dark), scheme, canvas, dark, if (dark) 0.40f else 0.50f)
            assertTrue("$theme dark=$dark at $strength", strength >= 0.1f)
            for (colors in samples) for (mix in colors.mixes()) {
                val behind = backgroundAt(mix, strength, canvas, dark)
                val case = "$theme dark=$dark $colors at $strength"
                assertTrue(case, contrastRatio(scheme.onSurfaceVariant, behind) >= 4.5f)
                assertTrue(case, contrastRatio(scheme.primary, behind) >= 3f)
            }
        }
    }

    @Test
    fun randomColorsChangeSmoothly_andDifferEachTime() {
        val colors = RandomBackgroundColors(1)
        // Compared as the eye sees them: near black, an RGB value moves far without a visible change.
        fun channels(at: Float) = colors.at(at).run { listOf(a, b, c) }.map { it.convert(ColorSpaces.Oklab) }.flatMap { listOf(it.red, it.green, it.blue) }
        var last = channels(0f)
        for (i in 1..3_000) {
            val now = channels(i / 30f)
            assertTrue("a jump at frame $i", now.zip(last).all { (x, y) -> abs(x - y) < 0.01f })
            last = now
        }
        assertEquals(10, List(10) { colors.at(it * RANDOM_COLOR_SECONDS) }.toSet().size)
        assertNotEquals(colors.at(0f), RandomBackgroundColors(2).at(0f))
        assertEquals(colors.at(20f), RandomBackgroundColors(1).at(20f))
    }
}
