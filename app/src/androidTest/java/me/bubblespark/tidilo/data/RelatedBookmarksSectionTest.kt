package me.bubblespark.tidilo.data

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.platform.app.InstrumentationRegistry
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.ui.screens.library.BookmarkItem
import me.bubblespark.tidilo.ui.screens.library.RelatedBookmarksSection
import me.bubblespark.tidilo.ui.screens.library.Tag
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The related row on its own: fit, reason line, page dots, announcements, and card actions. */
class RelatedBookmarksSectionTest {
    @get:Rule val composeRule = createComposeRule()
    private val resources get() = InstrumentationRegistry.getInstrumentation().targetContext.resources
    private var related by mutableStateOf<List<RelatedBookmark>>(emptyList())
    private var widthDp by mutableIntStateOf(412)
    private var fontScale by mutableFloatStateOf(1f)
    private val opened = mutableListOf<String>()
    private val peeked = mutableListOf<String>()

    private fun card(id: String, reason: RelatedReason = RelatedReason.SameSite) =
        RelatedBookmark(BookmarkItem(id, "Title $id", "https://$id.example/", "", Tag.createEmpty(), createdAt = 1), reason)

    private fun show() = composeRule.setContent {
        TidiloTheme(dynamicColor = false, blurEnabled = false) {
            ViewportBox(widthDp, 800, fontScale) {
                Box { RelatedBookmarksSection(related, onOpen = { opened += it.id }, onPeek = { peeked += it.id }, reducedMotion = false) }
            }
        }
    }

    private fun bounds(tag: String) = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
    private fun indicators() = composeRule.onAllNodesWithTag("plate_row_indicator", useUnmergedTree = true)

    @Test fun isAbsentWithoutResultsAndASingleCardFillsAPhoneRow() {
        show()
        composeRule.onAllNodesWithTag("detail_related").assertCountEquals(0)
        related = listOf(card("a"))
        for (width in listOf(412, 360)) {
            widthDp = width
            composeRule.waitForIdle()
            val row = bounds(VIEWPORT_TAG)
            val card = bounds("related_card_a")
            assertEquals("same margins at ${width}dp", card.left - row.left, row.right - card.right, 2f)
            assertEquals(20f / width, (card.left - row.left) / row.width, 0.005f)
            indicators().assertCountEquals(0)
        }
    }

    @Test fun theReasonIsOneLineBetweenTitleAndByline() {
        val reason = resources.getQuantityString(R.plurals.related_reason_more, 3, "Jetpack Compose Multiplatform · Kotlin Symbol Processing", 3)
        related = List(3) { card("c$it", RelatedReason.Keywords("Jetpack Compose Multiplatform", "Kotlin Symbol Processing", 3)) }
        show()
        for (scale in listOf(1f, 2f)) {
            fontScale = scale
            composeRule.waitForIdle()
            val node = composeRule.onAllNodesWithTag("related_card_c0", useUnmergedTree = true)[0].fetchSemanticsNode()
            val texts = node.children.filter { it.config.contains(SemanticsProperties.Text) }
            assertEquals(listOf("Title c0", reason), texts.take(2).map { it.config[SemanticsProperties.Text].single().text })
            assertEquals("title, reason, byline", 3, texts.size)
            val layout = mutableListOf<TextLayoutResult>()
            composeRule.runOnIdle { texts[1].config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layout) }
            assertEquals(1, layout.single().lineCount)
            assertTrue(layout.single().isLineEllipsized(0))
            assertTrue(texts[0].boundsInRoot.bottom <= texts[1].boundsInRoot.top && texts[1].boundsInRoot.bottom <= texts[2].boundsInRoot.top)
        }
    }

    @Test fun theCurrentDotFollowsTheScrollToTheEnd() {
        related = List(5) { card("c$it") }
        show()
        composeRule.waitForIdle()
        val dots = { composeRule.onNodeWithTag("plate_row_indicator", useUnmergedTree = true).fetchSemanticsNode().children }
        fun current() = dots().indexOfFirst { it.config[SemanticsProperties.TestTag] == "plate_dot_current" }
        // 412dp shows two whole cards, so five cards have four snap positions.
        assertEquals(4, dots().size)
        assertEquals(0, current())
        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(1)
        composeRule.waitForIdle()
        assertEquals(1, current())
        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(4)
        composeRule.waitForIdle()
        assertEquals(3, current())
        assertTrue(dots().all { it.parent!!.config.contains(SemanticsProperties.HideFromAccessibility) })
    }

    @Test fun aSwipeSettlesWithACardAtTheStart() {
        related = List(6) { card("c$it") }
        show()
        val start = bounds("related_card_c0").left
        composeRule.onNode(hasScrollToIndexAction()).performTouchInput {
            swipe(center, center.copy(x = center.x - width * 0.35f), durationMillis = 400)
        }
        composeRule.waitForIdle()
        val settled = (1..3).map { composeRule.onAllNodesWithTag("related_card_c$it").fetchSemanticsNodes().singleOrNull()?.boundsInRoot?.left }
        assertTrue("card edges $settled, start $start", settled.any { it != null && kotlin.math.abs(it - start) < 2f })
    }

    @Test fun aCutOffCardPagesInsteadOfOpening() {
        related = List(6) { card("c$it") }
        show()
        val start = bounds("related_card_c0").left
        composeRule.onNodeWithTag("related_card_c2").performTouchInput { longClick(centerLeft.copy(x = 10f)) }
        composeRule.onNodeWithTag("related_card_c2").performTouchInput { click(centerLeft.copy(x = 10f)) }
        composeRule.waitForIdle()
        assertEquals("the next page starts with the tapped card", start, bounds("related_card_c2").left, 2f)
        // Only the last few dp of c1 show, in the start margin.
        composeRule.onNodeWithTag("related_card_c1").performTouchInput { click(centerRight.copy(x = right - 5f)) }
        composeRule.waitForIdle()
        assertEquals("the previous page ends with the tapped card", start, bounds("related_card_c0").left, 2f)
        assertEquals(emptyList<String>(), opened)
        assertEquals(listOf("c2"), peeked)

        composeRule.onNodeWithTag("related_card_c1").performClick()
        composeRule.runOnIdle { assertEquals(listOf("c1"), opened) }
    }

    /** Screen readers pick a card by focus and announce "Open", so their action never pages. */
    @Test fun theAccessibilityActionOpensACutOffCard() {
        related = List(6) { card("c$it") }
        show()
        composeRule.onNodeWithTag("related_card_c2").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.runOnIdle { assertEquals(listOf("c2"), opened) }
    }

    @Test fun aCardAnnouncesOnceWithItsPositionAndOpensOrPeeks() {
        related = listOf(card("a", RelatedReason.Keywords("Kotlin", null, 0)), card("b"))
        show()
        val config = composeRule.onNodeWithTag("related_card_b").fetchSemanticsNode().config
        assertEquals("Title b, ${resources.getString(R.string.related_reason_same_site)}, b.example", config[SemanticsProperties.ContentDescription].single())
        assertEquals(1, config[SemanticsProperties.CollectionItemInfo].columnIndex)
        val row = composeRule.onNode(hasScrollToIndexAction()).fetchSemanticsNode().config[SemanticsProperties.CollectionInfo]
        assertEquals(1 to 2, row.rowCount to row.columnCount)

        composeRule.onNodeWithTag("related_card_a").performClick()
        composeRule.onNodeWithTag("related_card_b").performTouchInput { longClick() }
        composeRule.runOnIdle {
            assertEquals(listOf("a"), opened)
            assertEquals(listOf("b"), peeked)
        }
    }
}
