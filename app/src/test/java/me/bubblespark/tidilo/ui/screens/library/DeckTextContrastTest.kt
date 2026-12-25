package me.bubblespark.tidilo.ui.screens.library

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import me.bubblespark.tidilo.data.cache.MediaColorPalette
import me.bubblespark.tidilo.ui.theme.ThemeCase
import me.bubblespark.tidilo.ui.theme.contrastRatio
import me.bubblespark.tidilo.ui.theme.themeCases
import org.junit.Assert.assertTrue
import org.junit.Test

/** The text of a Library deck stays readable over the color of any site. */
class DeckTextContrastTest {
    private val accents = (0 until 360 step 5).flatMap { hue ->
        (0..10).flatMap { saturation -> (0..10).map { value -> Color.hsv(hue.toFloat(), saturation / 10f, value / 10f) } }
    }.plus(listOf(Color(0xFFFFFFC6), Color(0xFF8000CC))) // The brightest and the darkest accent.
        .map(MediaColorPalette::ensureDarkThemeLegibility) + MediaColorPalette.PLATINUM_WHITE + MediaColorPalette.SLATE_GRAY

    private fun assertReadable(behind: ThemeCase.(Color) -> Color) {
        for (theme in themeCases) for (accent in accents) {
            val contrast = contrastRatio(theme.scheme.onSurface, theme.behind(accent))
            assertTrue("$theme $accent has contrast $contrast", contrast >= 4.5f)
        }
    }

    @Test
    fun countIsReadableOnItsPill() = assertReadable { scheme.countPill(it) }

    @Test
    fun titleAndPublisherAreReadableOverTheWash() {
        // The wash fades from (0, 0) to (420, 300) px, and the text starts 14dp inside. At density 1 the least has faded.
        val left = 1f - 14f * (420f + 300f) / (420f * 420f + 300f * 300f)
        assertReadable { it.copy(alpha = DECK_WASH_ALPHA * left).compositeOver(scheme.surfaceContainerHigh) }
    }
}
