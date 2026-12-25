package me.bubblespark.tidilo.data

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.config.AppTheme
import me.bubblespark.tidilo.data.cache.MediaColorPalette
import me.bubblespark.tidilo.ui.components.IconWatermark
import me.bubblespark.tidilo.ui.screens.library.DomainGroupItem
import me.bubblespark.tidilo.ui.screens.library.LibraryDeckCard
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import me.bubblespark.tidilo.ui.theme.contrastRatio
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Library text over a publisher color stays readable against the pixels it is really drawn on. */
class LibraryPublisherContrastTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** A theme configuration with the icon color and icon that leave the least contrast for `onSurface`. */
    private data class Case(val theme: AppTheme, val dark: Boolean, val iconColor: Color, val icon: Color) {
        /** The publisher color the app derives from [iconColor]. */
        val accent = MediaColorPalette.ensureDarkThemeLegibility(iconColor)
    }

    // The palest color icon analysis still accepts is the brightest accent, and this violet the darkest one.
    private val cases = listOf(
        Case(AppTheme.DEFAULT, dark = false, VIOLET, icon = Color.Black),
        Case(AppTheme.DEFAULT, dark = true, PALE_YELLOW, icon = Color.White),
        Case(AppTheme.MODERN, dark = false, VIOLET, icon = Color.Black),
        Case(AppTheme.MODERN, dark = true, PALE_YELLOW, icon = Color.White)
    )

    @Test fun deckCountAndPublisherLineAreReadableOverTheWash(): Unit = runBlocking {
        val current = mutableStateOf(cases.first())
        composeRule.setContent {
            val case = current.value
            TidiloTheme(darkTheme = case.dark, dynamicColor = false, theme = case.theme, blurEnabled = false) {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.safeDrawingPadding()) {
                        // A two-line title puts the publisher line at its lowest, next to the watermark.
                        LibraryDeckCard(DomainGroupItem(PUBLISHER, "Publisher\nName", 3), case.accent, {},
                            Modifier.width(180.dp), gallery = true) { IconWatermark(solidIcon(case.icon), it) }
                    }
                }
            }
        }
        val count = composeRule.activity.resources.getQuantityString(R.plurals.domain_card_item_count, 3, 3)
        for (case in cases) {
            composeRule.runOnUiThread { current.value = case }
            assertReadable("$case", count, PUBLISHER)
        }
    }

    /** The [color] of a text on screen, and points around its glyphs: beside both ends, and along the bottom of its line. */
    private class Sample(val text: String, val color: Color, val points: List<Pair<Int, Int>>)

    /** Compares the color of each text with the pixels beside it. */
    private suspend fun assertReadable(case: String, vararg texts: String) {
        composeRule.waitForIdle()
        val gap = with(composeRule.density) { 2.dp.roundToPx() }
        val samples = texts.map { text ->
            val node = composeRule.awaitNode(hasText(text))
            val layouts = mutableListOf<TextLayoutResult>()
            composeRule.runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) }
            val left = node.positionOnScreen.x.roundToInt()
            val top = node.positionOnScreen.y.roundToInt()
            val right = left + node.size.width
            val middle = top + node.size.height / 2
            val points = listOf(left - gap to middle, right + gap to middle) +
                (left until right step gap).map { it to top + node.size.height - 1 }
            Sample(text, layouts.single().layoutInput.style.color, points)
        }
        // The compositor can present the new state a frame late, so wait for two equal captures.
        var backgrounds = capture(samples)
        for (retake in 1..3) {
            delay(100)
            val next = capture(samples)
            val settled = next == backgrounds
            backgrounds = next
            if (settled) break
        }
        for ((sample, background) in samples.zip(backgrounds)) {
            val contrast = background.minOf { contrastRatio(sample.color, it) }
            assertTrue("\"${sample.text}\" has contrast $contrast: $case", contrast >= 4.5f)
        }
    }

    private fun capture(samples: List<Sample>): List<List<Color>> {
        val screen = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        return try {
            samples.map { sample -> sample.points.map { (x, y) -> Color(screen.getPixel(x, y)) } }
        } finally {
            screen.recycle()
        }
    }

    private fun solidIcon(color: Color) = ImageBitmap(4, 4).also { Canvas(it).drawRect(Rect(0f, 0f, 4f, 4f), Paint().apply { this.color = color }) }

    private companion object {
        val VIOLET = Color(0xFF8000CC)
        val PALE_YELLOW = Color(0xFFFFFFC6)
        const val PUBLISHER = "publisher.example"
    }
}
