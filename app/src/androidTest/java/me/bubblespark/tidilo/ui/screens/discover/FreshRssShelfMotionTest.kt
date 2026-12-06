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
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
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

/** Row exits on "Unread from RSS" under virtual time: a leaving row collapses in place, or goes at once. */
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

    private fun mount(reducedMotion: Boolean) {
        composeRule.setContent {
            TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) {
                CompositionLocalProvider(LocalCacheVisualSource provides caches.source) {
                    Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
                        FreshRssShelf(picks.value, actions, reducedMotion)
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun top(id: String): Dp = composeRule.onNodeWithTag("discover_card_$id", useUnmergedTree = true).getUnclippedBoundsInRoot().top

    private fun present(id: String) =
        composeRule.onAllNodes(hasTestTag("discover_card_$id"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test fun aLeavingRowCollapsesInPlaceWhileTheRowsBelowSlideUp() {
        mount(reducedMotion = false)
        val bTop = top("b")
        val cTop = top("c")
        composeRule.mainClock.autoAdvance = false
        composeRule.runOnIdle { picks.value = listOf(pick("a"), pick("c")) }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(100)
        assertTrue("b is still shown mid-exit", present("b"))
        assertTrue("b keeps its slot", top("b") == bTop)
        val midTop = top("c")
        assertTrue("c moves up while b collapses: $midTop", midTop < cTop && midTop > bTop)
        composeRule.mainClock.autoAdvance = true
        composeRule.waitUntil(5_000) { !present("b") }
        assertTrue("c takes b's slot", top("c") == bTop)
    }

    @Test fun reducedMotionRemovesTheRowAtOnce() {
        mount(reducedMotion = true)
        val bTop = top("b")
        composeRule.mainClock.autoAdvance = false
        composeRule.runOnIdle { picks.value = listOf(pick("a"), pick("c")) }
        composeRule.mainClock.advanceTimeByFrame()
        assertTrue("b is gone in the first frame", !present("b"))
        assertTrue("c takes b's slot at once", top("c") == bTop)
    }
}
