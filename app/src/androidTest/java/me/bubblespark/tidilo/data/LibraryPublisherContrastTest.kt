package me.bubblespark.tidilo.data

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.config.AppTheme
import me.bubblespark.tidilo.data.cache.MediaColorPalette
import me.bubblespark.tidilo.data.db.BookmarkCollectionCrossRef
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.CollectionEntity
import me.bubblespark.tidilo.data.db.RssFeedEntity
import me.bubblespark.tidilo.ui.components.AmbientLightingState
import me.bubblespark.tidilo.ui.components.BackgroundPlace
import me.bubblespark.tidilo.ui.components.BackgroundPresence
import me.bubblespark.tidilo.ui.components.CacheVisualSource
import me.bubblespark.tidilo.ui.components.IconWatermark
import me.bubblespark.tidilo.ui.components.LocalAmbientLighting
import me.bubblespark.tidilo.ui.components.LocalCacheVisualSource
import me.bubblespark.tidilo.ui.components.RememberAmbientLighting
import me.bubblespark.tidilo.ui.components.TidiloBackground
import me.bubblespark.tidilo.ui.components.TidiloHeaderRow
import me.bubblespark.tidilo.ui.screens.library.DomainGroupItem
import me.bubblespark.tidilo.ui.screens.library.LibraryDeckCard
import me.bubblespark.tidilo.ui.screens.library.LibraryFilterMode
import me.bubblespark.tidilo.ui.screens.library.LibraryNavigationButton
import me.bubblespark.tidilo.ui.screens.library.LibraryScreen
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import me.bubblespark.tidilo.ui.theme.contrastRatio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Library text over a publisher color stays readable against the pixels it is really drawn on. */
class LibraryPublisherContrastTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val drillDownLight = mapOf(BackgroundPlace.LIBRARY to AmbientLightingState.LIBRARY_DRILLDOWN_OWNER)
    /** Library as it is lit once its page transition has ended. */
    private val libraryShown = BackgroundPresence().apply { show(BackgroundPlace.LIBRARY, mutableFloatStateOf(1f)) }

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

    /** Each drill-down uses the text color that [onSurfaceIsReadableInTheHeaderOverPublisherLight] measures. */
    @Test fun drillDownSubtitlesUseOnSurfaceAndAreReadable(): Unit = runBlocking {
        val context = composeRule.activity
        val library = InMemoryLibrary(context)
        val caches = TestMediaCache(context)
        try {
            library.awaitReady()
            val feed = RssFeedEntity("contrast-feed", "https://red.example/rss", "Red feed", enabled = false, siteUrl = "https://red.example/")
            library.db.withTransaction {
                library.db.rssDao().putFeed(feed)
                library.db.bookmarkDao().insertAll(listOf(
                    BookmarkEntity("contrast-domain", "Domain article", "https://red.example/a", "", createdAt = 1, updatedAt = 1),
                    BookmarkEntity("contrast-rss", "Feed article", "https://other.example/a", "", createdAt = 1, updatedAt = 1, rssFeedId = feed.id)
                ))
                library.db.collectionDao().insertAll(listOf(CollectionEntity("contrast-amber", "Amber", "", "folder", null, 6, 1, 1)))
                library.db.collectionDao().insertMembership(BookmarkCollectionCrossRef("contrast-domain", "contrast-amber"))
            }
            val vm = library.viewModel()
            val lighting = AmbientLightingState()
            var onSurface = Color.Unspecified
            composeRule.runOnUiThread {
                vm.setFilterMode(LibraryFilterMode.DOMAIN)
                vm.selectDomainFilter("red.example")
            }
            composeRule.setContent {
                TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) {
                    onSurface = MaterialTheme.colorScheme.onSurface
                    CompositionLocalProvider(LocalAmbientLighting provides lighting, LocalCacheVisualSource provides RedPublishers(caches.source)) {
                        Box(Modifier.fillMaxSize()) {
                            TidiloBackground(lightOwners = drillDownLight, presence = libraryShown)
                            LibraryScreen(viewModel = vm)
                        }
                    }
                }
            }
            suspend fun assertSubtitle(route: String, article: String, subtitle: String) {
                composeRule.awaitNode(hasText(article))
                composeRule.awaitNode(hasText(subtitle))
                val sample = assertReadable(route, subtitle).single()
                assertEquals("$route subtitle color", onSurface, sample.color)
            }
            val oneBookmark = context.resources.getQuantityString(R.plurals.rss_subtitle_bookmarks, 1, 1)
            assertSubtitle("Domain", "Domain article", context.getString(R.string.library_subtitle_domain_bookmarks, 1))
            composeRule.runOnUiThread {
                vm.setFilterMode(LibraryFilterMode.RSS)
                vm.selectRssFeedFilter(feed)
            }
            assertSubtitle("RSS", "Feed article", oneBookmark)
            composeRule.runOnUiThread {
                vm.setFilterMode(LibraryFilterMode.COLLECTION)
                vm.selectCollectionFilter("contrast-amber")
            }
            assertSubtitle("Collection", "Domain article", oneBookmark)
        } finally {
            caches.close()
            library.close()
        }
    }

    @Test fun onSurfaceIsReadableInTheHeaderOverPublisherLight(): Unit = runBlocking {
        val current = mutableStateOf(cases.first())
        val lighting = AmbientLightingState()
        composeRule.setContent {
            val case = current.value
            TidiloTheme(darkTheme = case.dark, dynamicColor = false, theme = case.theme, blurEnabled = false) {
                CompositionLocalProvider(LocalAmbientLighting provides lighting) {
                    RememberAmbientLighting(case.accent, ownerId = AmbientLightingState.LIBRARY_DRILLDOWN_OWNER)
                    Box(Modifier.fillMaxSize()) {
                        TidiloBackground(lightOwners = drillDownLight, presence = libraryShown)
                        TidiloHeaderRow(
                            title = {
                                Text("Publisher", style = MaterialTheme.typography.headlineMedium)
                                Text(SUBTITLE, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
                            },
                            // Puts the subtitle where a drill-down draws it; the light is stronger there than at the edge.
                            navigationIcon = { LibraryNavigationButton(isDrillDown = true, "Back", {}, {}) }
                        )
                    }
                }
            }
        }
        for (case in cases) {
            composeRule.runOnUiThread { current.value = case }
            assertReadable("$case", SUBTITLE)
        }
    }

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
    private suspend fun assertReadable(case: String, vararg texts: String): List<Sample> {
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
        return samples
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

    /** Makes every publisher red, as if its icon had already been analyzed. */
    private class RedPublishers(source: CacheVisualSource) : CacheVisualSource by source {
        private val red = Color(0xFFFF010E)
        override fun getCachedDominantColor(domain: String): Color = red
        override suspend fun getDominantColor(context: Context?, domain: String): Color = red
        override fun resolveInstantDomainAccentColor(domain: String): Color = red
    }

    private companion object {
        val VIOLET = Color(0xFF8000CC)
        val PALE_YELLOW = Color(0xFFFFFFC6)
        const val SUBTITLE = "Domain Bookmarks (12)"
        const val PUBLISHER = "publisher.example"
    }
}
