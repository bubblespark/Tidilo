package me.bubblespark.tidilo.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import me.bubblespark.tidilo.config.AppTheme
import org.junit.Assert.assertTrue
import org.junit.Test

/** The text colors `docs/ui_design.md` §1 approves for each surface. */
class TextContrastTest {
    private fun ColorScheme.surfacesUpToHigh(canvas: Color) = listOf(canvas, background, surface, surfaceContainerLowest,
        surfaceContainerLow, surfaceContainer, surfaceContainerHigh)

    private fun eachTheme(check: (case: String, scheme: ColorScheme, canvas: Color) -> Unit) {
        for (theme in AppTheme.entries) for (dark in listOf(false, true)) {
            val style = AppThemeStyle.forTheme(theme)
            val scheme = resolveMaterialColors(if (dark) darkColorScheme() else lightColorScheme(), dark, style)
            check("$theme dark=$dark", scheme, resolveThemeSurfaces(theme, dark, scheme, style).canvasColor)
        }
    }

    private fun assertReadable(case: String, text: List<Color>, behind: List<Color>) {
        for ((i, color) in text.withIndex()) for ((j, surface) in behind.withIndex()) {
            val contrast = contrastRatio(color, surface)
            assertTrue("$case: text $i on surface $j has contrast $contrast", contrast >= 4.5f)
        }
    }

    @Test
    fun neutralTextIsReadableOnEverySurface() = eachTheme { case, scheme, canvas ->
        assertReadable(case, listOf(scheme.onSurface, scheme.onSurfaceVariant),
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
}
