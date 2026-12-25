package me.bubblespark.tidilo.ui.screens.library

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import me.bubblespark.tidilo.ui.theme.ThemeCase
import me.bubblespark.tidilo.ui.theme.contrastRatio
import me.bubblespark.tidilo.ui.theme.themeCases
import org.junit.Assert.assertTrue
import org.junit.Test

/** The text of a Library deck and the count of a collection card stay readable over any accent color. */
class DeckTextContrastTest {
    /** Black and white stand for every accent: any other site color, collection color, or `primary` gives a background between theirs. */
    private fun assertReadable(behind: ThemeCase.(Color) -> Color) {
        for (theme in themeCases) for (accent in listOf(Color.Black, Color.White)) {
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
