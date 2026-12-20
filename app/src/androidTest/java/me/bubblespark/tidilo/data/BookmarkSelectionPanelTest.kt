package me.bubblespark.tidilo.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.ui.screens.library.BookmarkSelection
import me.bubblespark.tidilo.ui.screens.library.BookmarkSelectionPanel
import me.bubblespark.tidilo.ui.screens.library.SelectionActions
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The selection panel alone: what it says, what it allows, and that it fits. */
class BookmarkSelectionPanelTest {
    @get:Rule val composeRule = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val inCollection = BookmarkListFilter(showPrivate = true, collectionId = "c")
    private val tags = listOf("selection_delete", "selection_collections", "selection_like", "selection_private", "selection_remove")

    private fun plural(id: Int, count: Int) = context.resources.getQuantityString(id, count, count)

    @Test fun namesFollowTheSelectionAndAreReadOnce() {
        var selection by mutableStateOf(BookmarkSelection(inCollection, ids = setOf("a")))
        val liked = mutableListOf<Boolean>()
        composeRule.setContent {
            TidiloTheme(dynamicColor = false, blurEnabled = false) {
                BookmarkSelectionPanel(selection, busy = false, listCount = 2, SelectionActions(setLiked = { liked += it }))
            }
        }
        composeRule.onNodeWithTag("selection_count").assertTextEquals(plural(R.plurals.selection_count, 1))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        composeRule.onNodeWithTag("selection_all").assertTextEquals(context.getString(R.string.selection_select_all))
        composeRule.onNodeWithTag("selection_like").assertContentDescriptionEquals(plural(R.plurals.selection_like_description, 1))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Text)).performClick()

        composeRule.runOnIdle { selection = selection.copy(ids = setOf("a", "b"), allLiked = true, allPrivate = true) }
        composeRule.onNodeWithTag("selection_all").assertTextEquals(context.getString(R.string.selection_deselect_all))
        composeRule.onNodeWithTag("selection_private").assertContentDescriptionEquals(plural(R.plurals.selection_not_private_description, 2))
        composeRule.onNodeWithTag("selection_like").assertContentDescriptionEquals(plural(R.plurals.selection_unlike_description, 2)).performClick()
        composeRule.runOnIdle { assertEquals(listOf(true, false), liked) }
    }

    @Test fun actionsNeedASelectionAndNoRunningWrite() {
        var selection by mutableStateOf(BookmarkSelection(inCollection))
        var busy by mutableStateOf(false)
        composeRule.setContent {
            TidiloTheme(dynamicColor = false, blurEnabled = false) { BookmarkSelectionPanel(selection, busy, listCount = 2, SelectionActions()) }
        }
        tags.forEach { composeRule.onNodeWithTag(it).assertIsNotEnabled() }
        composeRule.onNodeWithTag("selection_cancel").assertIsEnabled()
        composeRule.runOnIdle { selection = selection.copy(ids = setOf("a")) }
        tags.forEach { composeRule.onNodeWithTag(it).assertIsEnabled() }
        composeRule.runOnIdle { busy = true }
        tags.forEach { composeRule.onNodeWithTag(it).assertIsNotEnabled() }
    }

    @Test fun fiveActionsFitAtDoubleFont() {
        composeRule.setContent {
            ViewportBox(360, 640, fontScale = 2f) {
                TidiloTheme(dynamicColor = false, blurEnabled = false) {
                    BookmarkSelectionPanel(BookmarkSelection(inCollection, ids = setOf("a")), busy = false, listCount = 2, SelectionActions())
                }
            }
        }
        val panel = composeRule.onNodeWithTag("selection_panel").fetchSemanticsNode().boundsInRoot
        val viewport = composeRule.onNodeWithTag(VIEWPORT_TAG).fetchSemanticsNode().boundsInRoot
        val buttons = tags.map { composeRule.onNodeWithTag(it).fetchSemanticsNode() }
        buttons.forEach { button ->
            val bounds = button.boundsInRoot
            assertTrue("${button.config} leaves $panel", bounds.left >= panel.left && bounds.right <= panel.right && bounds.bottom <= panel.bottom)
            assertTrue(bounds.height / viewport.height >= 48f / 640f - 0.001f)
        }
        assertTrue("The list keeps too little room: $panel of $viewport", panel.height <= viewport.height * 0.6f)
        assertEquals(0, composeRule.onAllNodes(hasText("…", substring = true)).fetchSemanticsNodes().size)
    }
}
