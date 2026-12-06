package me.bubblespark.tidilo.data

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import me.bubblespark.tidilo.ui.components.LocalCacheVisualSource
import me.bubblespark.tidilo.ui.screens.library.BookmarkItem
import me.bubblespark.tidilo.ui.screens.library.LibraryPlateCard
import me.bubblespark.tidilo.ui.screens.library.Tag
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class OgImageCardTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun finishingOneCardDoesNotRestartItsSiblingAndFallbackRenders() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val domain = "issue74-card.example"
        val entered = Channel<String>(Channel.UNLIMITED)
        val gates = mapOf("a" to CompletableDeferred<Unit>(), "b" to CompletableDeferred<Unit>())
        val calls = ConcurrentHashMap<String, AtomicInteger>()
        val bitmap = Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.BLUE)
        val bytes = ByteArrayOutputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            bitmap.recycle()
            it.toByteArray()
        }
        val suffix = System.nanoTime()
        fun bookmark(id: String, image: Boolean = true) = BookmarkItem(
            id = id, title = "Preview $id", url = "https://$domain/$id",
            description = "", tag = Tag.create("Article", "Tech"),
            ogImageUrl = if (image) "https://$domain/$id.png?$suffix" else null
        )
        val a = bookmark("a")
        val b = bookmark("b")
        val fallback = mutableStateOf(false)
        val caches = TestMediaCache(context, ogImage = { url ->
            val id = if (url.contains("/a.png")) "a" else "b"
            calls.computeIfAbsent(id) { AtomicInteger() }.incrementAndGet()
            entered.send(id)
            gates.getValue(id).await()
            bytes
        })
        val generation = caches.store.revisionBus.getOgGeneration()
        try {
            composeRule.setContent {
                TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) {
                    CompositionLocalProvider(LocalCacheVisualSource provides caches.source) {
                        Column {
                            if (fallback.value) Plate(bookmark("link", false)) else {
                                Plate(a)
                                Plate(b)
                            }
                        }
                    }
                }
            }
            assertEquals(setOf("a", "b"), withTimeout(5000) { setOf(entered.receive(), entered.receive()) })
            gates.getValue("a").complete(Unit)
            composeRule.waitUntil(5_000) { caches.store.ogImages.getCachedOgImageBitmap(domain, a.ogImageFilename) != null }
            composeRule.waitForIdle()
            assertEquals(1, calls.getValue("b").get())
            gates.getValue("b").complete(Unit)
            composeRule.waitUntil(5_000) { caches.store.ogImages.getCachedOgImageBitmap(domain, b.ogImageFilename) != null }
            // A notification for the same image on another domain must not erase A's displayed bitmap.
            // Sample A's own artwork, not a fixed screen point, so the check holds on any display size.
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodes(hasTestTag("library_card_a"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            val artwork = composeRule.onNode(hasTestTag("library_card_a"), useUnmergedTree = true).fetchSemanticsNode()
            val sampleX = (artwork.positionOnScreen.x + artwork.size.width / 2f).roundToInt()
            // The card's plate is its top 1.91:1 region; sample that, not the caption below it.
            val sampleY = (artwork.positionOnScreen.y + artwork.size.width / 1.91f / 2f).roundToInt()
            fun screenPixel(): Int {
                val screenshot = instrumentation.uiAutomation.takeScreenshot()
                return try { screenshot.getPixel(sampleX, sampleY) } finally { screenshot.recycle() }
            }
            fun isBlue(color: Int) = android.graphics.Color.blue(color) > 240 &&
                android.graphics.Color.red(color) < 10 && android.graphics.Color.green(color) < 10
            // Idle covers Compose, not the presented frame: sample at most 10 screenshots 100ms apart.
            var displayedColor = screenPixel()
            repeat(9) { if (!isBlue(displayedColor)) { delay(100); displayedColor = screenPixel() } }
            assertTrue("The image must be visible before the notification", isBlue(displayedColor))
            caches.store.ogImages.clearMemoryCache()
            caches.store.layout.ogImageFile(a.ogImageFilename!!).delete()
            assertNotNull(caches.store.ogImages.loadOrFetchOgImage(
                "https://other.example/a", "other.example", a.ogImageUrl
            ))
            composeRule.waitForIdle()
            // The notification makes A reload from disk off the main thread, which idle does not cover; the
            // placeholder may show until that load lands, so sample again the same way as above.
            var reloadedColor = screenPixel()
            repeat(9) { if (reloadedColor != displayedColor) { delay(100); reloadedColor = screenPixel() } }
            val artworkPresent = composeRule.onAllNodes(hasTestTag("library_card_a"), useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
            assertEquals("A missing domain cache entry must not erase the rendered image (artwork node present=$artworkPresent)",
                displayedColor, reloadedColor)
            assertEquals(generation, caches.store.revisionBus.getOgGeneration())
            composeRule.runOnUiThread { fallback.value = true }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Preview link").assertExists()
            assertEquals(3, calls.values.sumOf { it.get() })
        } finally {
            gates.values.forEach { it.complete(Unit) }
            caches.close()
        }
    }

    /** A Library card, whose plate composes the shared og:image and domain-visual loaders. */
    @Composable
    private fun Plate(item: BookmarkItem) = LibraryPlateCard(item, showRssSource = false, onOpen = {}, onPeek = {},
        modifier = Modifier.width(200.dp))
}
