package me.bubblespark.tidilo.ui.screens.settings

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.Locales
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.then
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import java.util.Locale
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.MergeReason
import me.bubblespark.tidilo.data.MergeSide
import me.bubblespark.tidilo.data.MergeSuggestion
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The AI row of a merge suggestion on a 360 dp wide screen. The first card is the one asked. */
class KeywordsAiCheckTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>(
        config = ComposeUiTestConfig(effectContext = object : MotionDurationScale { override val scaleFactor = 1f })
    )

    private val googleLlc = MergeSide("googlellc", "Google LLC", 1, 1, 0)
    private val other = SuggestionUi(MergeSuggestion(MergeSide("containers", "Containers", 1, 1, 0),
        MergeSide("container", "Container", 2, 1, 0), MergeReason.PLURAL))
    private var asked by mutableStateOf(SuggestionUi(MergeSuggestion(googleLlc, MergeSide("google", "Google", 3, 1, 0),
        MergeReason.CORPORATE_SUFFIX)))
    private var language = "en"

    private fun string(id: Int, vararg args: Any): String {
        val config = Configuration(composeRule.activity.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
        return composeRule.activity.createConfigurationContext(config).getString(id, *args)
    }

    /** The clock is stepped by hand because the running state's indicator never ends. */
    private fun show(language: String = "en", fontScale: Float = 1f, actions: KeywordsActions = KeywordsActions()) {
        this.language = language
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(DpSize(360.dp, 1200.dp)) then
                    DeviceConfigurationOverride.Locales(LocaleList(language)) then DeviceConfigurationOverride.FontScale(fontScale)
            ) {
                TidiloTheme(blurEnabled = false, dynamicColor = false) {
                    KeywordsContent(KeywordsUiState(loading = false, suggestions = listOf(asked, other), aiReady = true,
                        aiChecking = asked.ai == AiCheck.Running), {}, actions)
                }
            }
        }
        settle()
    }

    private fun settle() {
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(1_500)
    }

    private fun set(ai: AiCheck) {
        asked = asked.copy(ai = ai)
        settle()
    }

    private fun cards() = composeRule.onAllNodesWithTag("keywords_suggestion").fetchSemanticsNodes().map { it.boundsInRoot }
    private fun action(id: Int) = composeRule.onAllNodesWithText(string(id))[0].fetchSemanticsNode().boundsInRoot
    private fun actions() = listOf(action(R.string.keywords_not_same), action(R.string.keywords_merge))

    private fun assertOneRow(actions: List<Rect>) {
        assertEquals(actions[0].top, actions[1].top, 0.5f)
        assertTrue("Keep separate stays before Merge: $actions", actions[0].right <= actions[1].left)
    }

    private fun assertNotClipped(text: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        val node = composeRule.onAllNodesWithText(text, useUnmergedTree = true)[0].fetchSemanticsNode()
        assertTrue(node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) == true)
        // Not hasVisualOverflow or line widths: text that wraps is never cut at the end, yet both count the unused width
        // a wrapping button offers and the blank half of a closing 「。」.
        val layout = layouts.single()
        assertFalse("Cut off below: $text", layout.didOverflowHeight)
        assertFalse("Ellipsized: $text", (0 until layout.lineCount).any(layout::isLineEllipsized))
        val card = cards()[0]
        assertTrue("$text ${node.boundsInRoot} leaves the card $card", node.boundsInRoot.left >= card.left &&
            node.boundsInRoot.right <= card.right && node.boundsInRoot.bottom <= card.bottom)
    }

    @Test fun resultsReplaceTheButtonWithoutMovingAnything() {
        show()
        val idleCards = cards()
        val idleActions = actions()
        assertOneRow(idleActions)
        composeRule.onAllNodesWithText(string(R.string.keywords_ai_check)).assertCountEquals(2)
        for ((ai, text) in listOf(
            AiCheck.Running to string(R.string.keywords_ai_running),
            AiCheck.Same("google") to string(R.string.keywords_ai_same, "Google"),
            AiCheck.Different to string(R.string.keywords_ai_different),
            AiCheck.Failed to string(R.string.keywords_ai_failed)
        )) {
            set(ai)
            composeRule.onNodeWithText(text).assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            assertEquals("Cards at $ai", idleCards, cards())
            assertEquals("Actions at $ai", idleActions, actions())
            // Only the other card still offers the button.
            val button = composeRule.onNodeWithText(string(R.string.keywords_ai_check))
            if (ai == AiCheck.Running) button.assertIsNotEnabled() else button.assertIsEnabled()
        }
    }

    @Test fun failedCheckOffersRetry() {
        var retried = 0
        asked = asked.copy(ai = AiCheck.Failed)
        show(actions = KeywordsActions(askAi = { retried++ }))
        composeRule.onNodeWithText(string(R.string.common_retry)).performClick()
        assertEquals(1, retried)
    }

    @Test fun japaneseActionsShareOneRow() {
        show("ja")
        val idleCards = cards()
        assertOneRow(actions())
        for (ai in listOf(AiCheck.Same("google"), AiCheck.Different, AiCheck.Undecided)) {
            set(ai)
            assertEquals("Cards at $ai", idleCards, cards())
            assertOneRow(actions())
        }
    }

    @Test fun longKeywordGrowsOnlyItsCard() {
        val long = "International Organization for Standardization of Everything"
        asked = SuggestionUi(MergeSuggestion(googleLlc, MergeSide("long", long, 3, 1, 0), MergeReason.TEXT))
        show()
        val (idleAsked, idleOther) = cards()
        set(AiCheck.Same("long"))
        val (grownAsked, sameOther) = cards()
        assertNotClipped(string(R.string.keywords_ai_same, long))
        assertTrue("$idleAsked → $grownAsked", grownAsked.height > idleAsked.height)
        assertEquals(idleOther.height, sameOther.height, 0.5f)
    }

    @Test fun largeFontClipsNothing() {
        show("ja", fontScale = 2f)
        for ((ai, text) in listOf(
            AiCheck.Same("google") to string(R.string.keywords_ai_same, "Google"),
            AiCheck.Different to string(R.string.keywords_ai_different)
        )) {
            set(ai)
            assertNotClipped(text)
            assertNotClipped(string(R.string.keywords_not_same))
            assertNotClipped(string(R.string.keywords_merge))
        }
    }

    @Test fun swapIsLabelledAndOffDuringItsCheck() {
        show()
        val swaps = composeRule.onAllNodesWithContentDescription(string(R.string.keywords_flip))
        swaps.assertCountEquals(2)
        set(AiCheck.Running)
        swaps[0].assertIsNotEnabled()
        swaps[1].assertIsEnabled()
        set(AiCheck.Different)
        swaps[0].assertIsEnabled()
    }
}
