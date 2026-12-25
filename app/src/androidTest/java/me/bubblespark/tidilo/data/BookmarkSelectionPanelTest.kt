package me.bubblespark.tidilo.data

import android.content.res.Configuration
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import java.util.Locale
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
        val labels = listOf(
            R.string.common_delete, R.string.selection_collection, R.string.bookmark_like, R.string.selection_private, R.string.selection_remove
        ).map(context::getString)
        var labelWidths = emptyList<Int>()
        var padding = 0f
        composeRule.setContent {
            ViewportBox(360, 640, fontScale = 2f) {
                TidiloTheme(dynamicColor = false, blurEnabled = false) {
                    val measurer = rememberTextMeasurer()
                    labelWidths = labels.map { measurer.measure(it, MaterialTheme.typography.labelMedium, maxLines = 1).size.width }
                    padding = with(LocalDensity.current) { 8.dp.toPx() }
                    BookmarkSelectionPanel(BookmarkSelection(inCollection, ids = setOf("a")), busy = false, listCount = 2, SelectionActions())
                }
            }
        }
        val panel = composeRule.onNodeWithTag("selection_panel").fetchSemanticsNode().boundsInRoot
        val viewport = composeRule.onNodeWithTag(VIEWPORT_TAG).fetchSemanticsNode().boundsInRoot
        tags.forEachIndexed { index, tag ->
            val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            assertTrue("$tag leaves $panel", bounds.left >= panel.left && bounds.right <= panel.right && bounds.bottom <= panel.bottom)
            assertTrue(bounds.height / viewport.height >= 48f / 640f - 0.001f)
            // The labels are not in the semantics tree, so their own width says whether the button cuts them off.
            assertTrue("${labels[index]} is cut off in $bounds", bounds.width - padding >= labelWidths[index] - 1)
        }
        assertTrue("The list keeps too little room: $panel of $viewport", panel.height <= viewport.height * 0.6f)
    }

    /** Kana and kanji come from a fallback font with taller lines than the Latin "Private". */
    @Test fun japaneseLabelsShareOneBaseline() {
        val japanese = context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(Locale.JAPAN) })
        var fontScale by mutableFloatStateOf(1f)
        composeRule.setContent {
            CompositionLocalProvider(LocalResources provides japanese.resources) {
                ViewportBox(400, 640, fontScale) {
                    TidiloTheme(dynamicColor = false, blurEnabled = false) {
                        BookmarkSelectionPanel(BookmarkSelection(inCollection, ids = setOf("a")), busy = false, listCount = 2, SelectionActions())
                    }
                }
            }
        }
        for (scale in listOf(1f, 2f)) {
            composeRule.runOnIdle { fontScale = scale }
            composeRule.onNodeWithTag("selection_delete")
                .assertContentDescriptionEquals(japanese.resources.getQuantityString(R.plurals.selection_delete_description, 1, 1))
            val baselines = tags.map { composeRule.onNodeWithTag(it).fetchSemanticsNode().getAlignmentLinePosition(FirstBaseline) }
            assertTrue("$baselines at font scale $scale", baselines.max() - baselines.min() <= 1)
        }
    }

    @Test fun japaneseActionsStayInOneRowWhenABookmarkBecomesPrivate() {
        val japanese = context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(Locale.JAPAN) })
        var private by mutableStateOf(false)
        composeRule.setContent {
            CompositionLocalProvider(LocalResources provides japanese.resources) {
                ViewportBox(411, 640, 1f) {
                    TidiloTheme(dynamicColor = false, blurEnabled = false) {
                        BookmarkSelectionPanel(BookmarkSelection(BookmarkListFilter(showPrivate = true), ids = setOf("a"), allPrivate = private),
                            busy = false, listCount = 2, SelectionActions())
                    }
                }
            }
        }
        for (value in listOf(false, true)) {
            composeRule.runOnIdle { private = value }
            val tops = tags.dropLast(1).map { composeRule.onNodeWithTag(it).fetchSemanticsNode().boundsInRoot.top }
            assertTrue("$tops when private is $value", tops.max() - tops.min() <= 1)
        }
    }
}
