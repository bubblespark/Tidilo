package me.bubblespark.tidilo.ui.screens.discover

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import me.bubblespark.tidilo.data.TestMediaCache
import me.bubblespark.tidilo.data.discover.DiscoverPick
import me.bubblespark.tidilo.ui.components.LocalCacheVisualSource
import me.bubblespark.tidilo.ui.screens.library.BookmarkItem
import me.bubblespark.tidilo.ui.screens.library.Tag
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** With animations on, "Unread from RSS" keeps a leaving row by itself until its exit ends; a row just made Private must not stay. */
class FreshRssShelfMotionTest {
    @get:Rule
    val composeRule = createComposeRule(
        ComposeUiTestConfig(effectContext = object : MotionDurationScale { override val scaleFactor = 1f })
    )

    private val domain = "${UUID.randomUUID().toString().take(8)}.example"
    private lateinit var caches: TestMediaCache
    private val picks = mutableStateOf(listOf(pick("a"), pick("b"), pick("c")))

    @Before
    fun setupCache() {
        caches = TestMediaCache(InstrumentationRegistry.getInstrumentation().targetContext)
    }

    @After
    fun teardownCache() {
        caches.close()
    }

    private fun pick(id: String) = DiscoverPick(
        BookmarkItem(id = id, title = "Title $id", url = "https://$domain/$id", description = "", tag = Tag.createEmpty(), createdAt = 1),
        null
    )

    private val actions = DiscoverActions(
        onOpen = { _, _ -> }, onImpression = { _, _ -> }, onEntity = {}, onSaveUrl = {}, onRetryImport = {},
        onToggleDeckLike = {}, onNextCard = {}, onDealAnother = {}, onPeek = { _, _ -> }, onMute = {}
    )

    private fun present(id: String) =
        composeRule.onAllNodes(hasTestTag("discover_card_$id"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test fun aRowThatLeavesIsRemovedAfterItsExit() {
        composeRule.setContent {
            TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) {
                CompositionLocalProvider(LocalCacheVisualSource provides caches.source) {
                    Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
                        FreshRssShelf(picks.value, actions, reducedMotion = false)
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertTrue(present("b"))
        composeRule.runOnIdle { picks.value = listOf(pick("a"), pick("c")) }
        composeRule.waitUntil(5_000) { !present("b") }
        assertTrue(present("a"))
        assertTrue(present("c"))
    }
}
