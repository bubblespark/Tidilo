package me.bubblespark.tidilo.data

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.ui.components.AmbientLightingState
import me.bubblespark.tidilo.ui.components.CacheVisualSource
import me.bubblespark.tidilo.ui.components.LocalAmbientLighting
import me.bubblespark.tidilo.ui.components.LocalCacheVisualSource
import me.bubblespark.tidilo.ui.components.TidiloBackground
import me.bubblespark.tidilo.ui.screens.library.DomainGroupItem
import me.bubblespark.tidilo.ui.screens.library.LibraryDeckCard
import me.bubblespark.tidilo.ui.screens.library.LibraryFilterMode
import me.bubblespark.tidilo.ui.screens.library.LibraryScreen
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import me.bubblespark.tidilo.ui.theme.contrastRatio
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Library text over a publisher color stays readable against the pixels it is really drawn on. */
class LibraryPublisherContrastTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** One theme configuration with the publisher color that is hardest to read there. */
    private data class Case(val theme: AppTheme, val dark: Boolean, val accent: Color, val domain: String)

    private val cases = listOf(
        Case(AppTheme.DEFAULT, dark = false, Color(0xFFFF010E), "red.example"),
        Case(AppTheme.DEFAULT, dark = true, MediaColorPalette.PLATINUM_WHITE, "white.example"),
        Case(AppTheme.MODERN, dark = false, Color(0xFFFFD600), "yellow.example"),
        Case(AppTheme.MODERN, dark = true, MediaColorPalette.PLATINUM_WHITE, "pale.example")
    )

    @Test fun drillDownSubtitleIsReadableOverPublisherLight(): Unit = runBlocking {
        val context = composeRule.activity
        val library = InMemoryLibrary(context)
        val caches = TestMediaCache(context)
        try {
            library.awaitReady()
            library.db.bookmarkDao().insertAll(cases.mapIndexed { index, case ->
                BookmarkEntity("contrast-$index", "Article $index", "https://${case.domain}/a", "", createdAt = 1, updatedAt = 1)
            })
            val vm = library.viewModel()
            val visuals = PublisherColors(caches.source, cases.associate { it.domain to it.accent })
            val lighting = AmbientLightingState()
            val current = mutableStateOf(cases.first())
            composeRule.runOnUiThread {
                vm.setFilterMode(LibraryFilterMode.DOMAIN)
                vm.selectDomainFilter(current.value.domain)
            }
            composeRule.setContent {
                val case = current.value
                TidiloTheme(darkTheme = case.dark, dynamicColor = false, theme = case.theme, blurEnabled = false) {
                    CompositionLocalProvider(LocalAmbientLighting provides lighting, LocalCacheVisualSource provides visuals) {
                        Box(Modifier.fillMaxSize()) {
                            TidiloBackground(ambientOwner = AmbientLightingState.LIBRARY_DRILLDOWN_OWNER)
                            LibraryScreen(viewModel = vm)
                        }
                    }
                }
            }
            for ((index, case) in cases.withIndex()) {
                composeRule.runOnUiThread {
                    current.value = case
                    vm.selectDomainFilter(case.domain)
                }
                composeRule.awaitNode(hasText("Article $index"))
                assertReadable(case, context.getString(R.string.library_subtitle_domain_bookmarks, 1))
            }
        } finally {
            caches.close()
            library.close()
        }
    }

    @Test fun deckCountAndPublisherLineAreReadableOverTheWash(): Unit = runBlocking {
        val current = mutableStateOf(cases.first())
        composeRule.setContent {
            val case = current.value
            TidiloTheme(darkTheme = case.dark, dynamicColor = false, theme = case.theme, blurEnabled = false) {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.safeDrawingPadding()) {
                        LibraryDeckCard(DomainGroupItem(case.domain, "Publisher", 3), case.accent, {},
                            Modifier.width(180.dp), gallery = true) { }
                    }
                }
            }
        }
        val count = composeRule.activity.resources.getQuantityString(R.plurals.domain_card_item_count, 3, 3)
        for (case in cases) {
            composeRule.runOnUiThread { current.value = case }
            composeRule.awaitNode(hasText(case.domain))
            assertReadable(case, count, case.domain)
        }
    }

    /** The [color] of a text on screen, and one point just outside each end of it. */
    private class Sample(val text: String, val color: Color, val xs: List<Int>, val y: Int)

    /** Compares the color of each text with the pixels beside it. */
    private suspend fun assertReadable(case: Case, vararg texts: String) {
        composeRule.waitForIdle()
        val gap = with(composeRule.density) { 2.dp.roundToPx() }
        val samples = texts.map { text ->
            val node = composeRule.awaitNode(hasText(text))
            val layouts = mutableListOf<TextLayoutResult>()
            composeRule.runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) }
            val left = node.positionOnScreen.x.roundToInt()
            Sample(text, layouts.single().layoutInput.style.color, listOf(left - gap, left + node.size.width + gap),
                node.positionOnScreen.y.roundToInt() + node.size.height / 2)
        }
        // The compositor can present the new state a frame late, so wait for two equal captures.
        var backgrounds = capture(samples)
        for (retake in 1..4) {
            delay(100)
            val next = capture(samples)
            val settled = next == backgrounds
            backgrounds = next
            if (settled) break
        }
        for ((sample, background) in samples.zip(backgrounds)) {
            val contrast = background.minOf { contrastRatio(sample.color, it) }
            assertTrue("\"${sample.text}\" has contrast $contrast on $background: $case", contrast >= 4.5f)
        }
    }

    private fun capture(samples: List<Sample>): List<List<Color>> {
        val screen = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        return try {
            samples.map { sample -> sample.xs.map { Color(screen.getPixel(it, sample.y)) } }
        } finally {
            screen.recycle()
        }
    }

    /** Gives each publisher a fixed color, as if its icon had already been analyzed. */
    private class PublisherColors(source: CacheVisualSource, private val colors: Map<String, Color>) : CacheVisualSource by source {
        override fun getCachedDominantColor(domain: String): Color? = colors[domain]
        override suspend fun getDominantColor(context: Context?, domain: String): Color = colors.getValue(domain)
        override fun resolveInstantDomainAccentColor(domain: String): Color = colors.getValue(domain)
    }
}
