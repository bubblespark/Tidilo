package me.bubblespark.tidilo.ui.theme

import androidx.compose.ui.graphics.compositeOver
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeModifiersTest {
    @Test
    fun tagChipsAreReadableAndShowAMatch() {
        for (theme in themeCases) for (chip in TagChip.entries) {
            val surfaces = resolveThemeSurfaces(theme.style.theme, theme.dark, theme.scheme, theme.style)
            val card = surfaces.resolve(SurfaceRole.BOOKMARK_CARD).containerColor
            val (unmatched, matched) = listOf(false, true).map { isMatched ->
                surfaces.resolveBadge(chip.role, surfaces.tagChipColors(chip, isMatched), ThemeSurfaceState(selected = isMatched))
            }
            for (style in listOf(unmatched, matched)) {
                for (fill in listOfNotNull(style.gradient?.top, style.containerColor, style.gradient?.bottom)) {
                    val contrast = contrastRatio(style.contentColor, fill.compositeOver(card))
                    assertTrue("$theme $chip: $contrast", contrast >= 4.5f)
                }
            }
            assertNotEquals("$theme $chip", unmatched, matched)
        }
    }
}
