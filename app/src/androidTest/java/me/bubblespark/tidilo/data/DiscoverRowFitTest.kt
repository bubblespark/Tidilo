package me.bubblespark.tidilo.data

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.discover.DiscoverPick
import me.bubblespark.tidilo.data.discover.DiscoverReason
import me.bubblespark.tidilo.data.discover.OnThisDayPeriod
import me.bubblespark.tidilo.ui.screens.discover.DiscoverActions
import me.bubblespark.tidilo.ui.screens.discover.JustSavedEntry
import me.bubblespark.tidilo.ui.screens.discover.JustSavedShelf
import me.bubblespark.tidilo.ui.screens.discover.OnThisDayShelf
import me.bubblespark.tidilo.ui.screens.library.BookmarkItem
import me.bubblespark.tidilo.ui.screens.library.Tag
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Discover's snapping rows on their own at 412dp: fit, import cards, page dots, and cut-off cards. */
class DiscoverRowFitTest {
    @get:Rule val composeRule = createComposeRule()
    private val opened = mutableListOf<String>()
    private val retried = mutableListOf<String>()
    private val actions = DiscoverActions(onOpen = { id, _ -> opened += id }, onImpression = { _, _ -> }, onEntity = {}, onSaveUrl = {},
        onRetryImport = { retried += it }, onToggleDeckLike = {}, onNextCard = {}, onDealAnother = {}, onPeek = { _, _ -> }, onMute = {})

    private fun item(id: String) = BookmarkItem(id, "Title $id", "https://$id.example/", "", Tag.createEmpty(), createdAt = 1)
    private fun saved(id: String) = JustSavedEntry.Saved(item(id))
    private fun task(id: String, status: TaskStatus) = ImportTask(id = id, url = "https://$id.example/", title = id, status = status, statusText = "")

    private fun show(fontScale: Float = 1f, content: @Composable () -> Unit) = composeRule.setContent {
        TidiloTheme(dynamicColor = false, blurEnabled = false) { ViewportBox(412, 800, fontScale) { Box { content() } } }
    }
    private fun showSaved(entries: List<JustSavedEntry>) = show { JustSavedShelf(entries, actions, 412.dp, reducedMotion = false) }

    private fun bounds(tag: String) = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
    private fun dots() = composeRule.onNodeWithTag("plate_row_indicator", useUnmergedTree = true).fetchSemanticsNode().children
    private fun current() = dots().indexOfFirst { it.config[SemanticsProperties.TestTag] == "plate_dot_current" }

    @Test fun aRowThatFitsHasEqualMarginsAndNoDots() {
        showSaved(listOf(saved("a"), saved("b")))
        val row = bounds(VIEWPORT_TAG)
        assertEquals(16f / 412, (bounds("discover_card_a").left - row.left) / row.width, 0.005f)
        assertEquals(bounds("discover_card_a").left - row.left, row.right - bounds("discover_card_b").right, 2f)
        composeRule.onAllNodesWithTag("plate_row_indicator", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test fun importCardsShareTheSavedCardWidthAndACutOffCardStillRetries() {
        showSaved(listOf(JustSavedEntry.InProgress(task("run", TaskStatus.PROCESSING)), saved("a"),
            JustSavedEntry.Failed(task("bad", TaskStatus.ERROR)), saved("b")))
        val start = bounds("discover_task_run").left
        assertEquals(bounds("discover_task_run").width, bounds("discover_card_a").width, 1f)
        // Retry sits at the start of the failed card, inside the part that shows.
        val retry = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.discover_retry)
        composeRule.onNode(hasText(retry)).performTouchInput { click(centerLeft.copy(x = 20f)) }
        composeRule.runOnIdle { assertEquals(listOf("bad"), retried) }
        assertEquals("Retry leaves the row in place", start, bounds("discover_task_run").left, 1f)
        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(2)
        composeRule.waitForIdle()
        assertEquals(bounds("discover_task_bad").width, bounds("discover_card_b").width, 1f)
    }

    @Test fun manyImportsKeepTheDotsInsideTheRowAndCutOffCardsPage() {
        showSaved(List(30) { saved("c$it") })
        val row = bounds(VIEWPORT_TAG)
        assertEquals(12, dots().size)
        assertTrue(dots().all { it.boundsInRoot.left >= row.left && it.boundsInRoot.right <= row.right })
        assertEquals(0, current())

        val start = bounds("discover_card_c0").left
        composeRule.onNodeWithTag("discover_card_c2").performTouchInput { click(centerLeft.copy(x = 10f)) }
        composeRule.waitForIdle()
        assertEquals(start, bounds("discover_card_c2").left, 2f)
        assertEquals(emptyList<String>(), opened)
        composeRule.onNodeWithTag("discover_card_c4").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.runOnIdle { assertEquals("a screen reader opens the cut-off card it focuses", listOf("c4"), opened) }

        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(29)
        composeRule.waitForIdle()
        assertEquals(11, current())
    }

    @Test fun onThisDayPlatesLineUpAtDoubleFont() {
        show(fontScale = 2f) {
            OnThisDayShelf(OnThisDayPeriod.entries.map { DiscoverPick(item(it.name), DiscoverReason.OnThisDay(it)) }, actions, 412.dp, reducedMotion = false)
        }
        // The poster draws the title too; the second one is the caption under the plate, so equal tops mean aligned plates.
        val tops = OnThisDayPeriod.entries.take(2).map {
            composeRule.onAllNodes(hasText("Title ${it.name}"), useUnmergedTree = true).fetchSemanticsNodes().last().boundsInRoot.top
        }
        assertEquals(tops[0], tops[1], 1f)
    }
}
