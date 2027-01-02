package me.bubblespark.tidilo.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import me.bubblespark.tidilo.ui.screens.share.indicatorColor
import org.junit.Assert.assertTrue
import org.junit.Test

/** The text colors `docs/ui_design.md` §1 approves for each surface. */
class TextContrastTest {
    private fun ColorScheme.surfacesUpToHigh(canvas: Color) = listOf(canvas, background, surface, surfaceContainerLowest,
        surfaceContainerLow, surfaceContainer, surfaceContainerHigh)

    private fun eachTheme(check: (case: String, scheme: ColorScheme, canvas: Color) -> Unit) {
        for (theme in themeCases) check("$theme", theme.scheme, theme.canvas)
    }

    private fun assertReadable(case: String, text: List<Color>, behind: List<Color>) {
        for ((i, color) in text.withIndex()) for ((j, surface) in behind.withIndex()) {
            val contrast = contrastRatio(color, surface)
            assertTrue("$case: text $i on surface $j has contrast $contrast", contrast >= 4.5f)
        }
    }

    @Test
    fun neutralTextIsReadableOnEverySurface() = eachTheme { case, scheme, canvas ->
        assertReadable(case, listOf(scheme.onSurface, scheme.onSurfaceVariant, scheme.onBackground),
            scheme.surfacesUpToHigh(canvas) + scheme.surfaceContainerHighest + scheme.surfaceVariant)
    }

    @Test
    fun accentTextIsReadableUpToContainerHigh() = eachTheme { case, scheme, canvas ->
        assertReadable(case, listOf(scheme.primary, scheme.secondary, scheme.tertiary, scheme.error), scheme.surfacesUpToHigh(canvas))
    }

    @Test
    fun contentIsReadableOnItsOwnColor() = eachTheme { case, scheme, _ ->
        with(scheme) {
            listOf(
                onPrimary to primary, onSecondary to secondary, onTertiary to tertiary, onError to error,
                onPrimaryContainer to primaryContainer, onSecondaryContainer to secondaryContainer,
                onTertiaryContainer to tertiaryContainer, onErrorContainer to errorContainer,
                inverseOnSurface to inverseSurface, inversePrimary to inverseSurface
            )
        }.forEachIndexed { i, (text, behind) ->
            val contrast = contrastRatio(text, behind)
            assertTrue("$case: pair $i has contrast $contrast", contrast >= 4.5f)
        }
    }

    @Test
    fun shareIndicatorIsVisibleOnItsBar() = eachTheme { case, scheme, _ ->
        val contrast = contrastRatio(indicatorColor(scheme.inverseSurface), scheme.inverseSurface)
        assertTrue("$case: indicator has contrast $contrast", contrast >= 3f)
    }

    @Test
    fun likedHeartIsVisibleOnTonalButton() = eachTheme { case, scheme, _ ->
        val contrast = contrastRatio(scheme.error, scheme.secondaryContainer)
        assertTrue("$case: liked heart on tonal button has contrast $contrast", contrast >= 3f)
    }
}
