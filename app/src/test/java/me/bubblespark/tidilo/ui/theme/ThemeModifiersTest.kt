package me.bubblespark.tidilo.ui.theme

import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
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
            // The last one is the plain chip, as at the end of a tagging session.
            for (style in listOf(unmatched, matched, surfaces.resolve(chip.role))) {
                for (fill in listOfNotNull(style.gradient?.top, style.containerColor, style.gradient?.bottom)) {
                    val contrast = contrastRatio(style.contentColor, fill.compositeOver(card))
                    assertTrue("$theme $chip: $contrast", contrast >= 4.5f)
                }
            }
            // A bevel is drawn instead of the border, so there only the container can show the match.
            val borderShows = matched.bevel == null && matched.borderWidth > 0.dp &&
                contrastRatio(matched.borderColor, matched.containerColor) >= 3f
            assertTrue("$theme $chip: no visible match", borderShows || matched.containerColor != unmatched.containerColor)
        }
    }
}
