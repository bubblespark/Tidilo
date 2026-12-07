package me.bubblespark.tidilo.ui.screens.tagging

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.platform.app.InstrumentationRegistry
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.db.SessionBookmarkRow
import me.bubblespark.tidilo.parser.PreparedArticle
import me.bubblespark.tidilo.parser.StandardClassification
import me.bubblespark.tidilo.parser.WebArticle
import me.bubblespark.tidilo.service.InferenceOutcome
import me.bubblespark.tidilo.service.SessionModel
import me.bubblespark.tidilo.service.TaggingFeatures
import me.bubblespark.tidilo.service.TaggingPrompt
import me.bubblespark.tidilo.service.TaggingProposal
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TaggingSessionScreenTest {
    @get:Rule val composeRule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val row = SessionBookmarkRow("b1", "https://fixture.invalid/b1", "Card", "fixture.invalid", null, null, null)
    private val ready = SessionCard.Ready(
        row,
        listOf(TagChip("Kotlin", fromPage = false, selected = true), TagChip("Android", fromPage = true, selected = false)),
        AxisChoice("Reference", selected = true), null, parsed = true
    )

    private class Calls {
        val log = mutableListOf<String>()
        val actions = TaggingSessionActions(
            onBack = { log += "back" }, onToggleChip = { log += "chip:$it" }, onToggleCategory = { log += "category" },
            onToggleSubcategory = { log += "subcategory" }, onAccept = { log += "accept" }, onSkip = { log += "skip" },
            onNext = { log += "next" }, onResume = { log += "resume" }
        )
    }

    private fun show(state: TaggingSessionUiState, calls: Calls = Calls()): Calls {
        composeRule.setContent {
            TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) {
                TaggingSessionContent(state, calls.actions, reducedMotion = true)
            }
        }
        return calls
    }

    private fun state(card: SessionCard) = TaggingSessionUiState(starting = false, total = 3, card = card)

    @Test fun pageTagChipsAreMarkedFromThisPage() {
        show(state(ready))
        val fromPage = context.getString(R.string.tagging_from_page)
        composeRule.onNodeWithContentDescription("Android, $fromPage").assertIsNotSelected()
        composeRule.onNodeWithText("Kotlin").assertIsSelected()
        composeRule.onNodeWithText(context.getString(R.string.tagging_from_page_legend)).assertExists()
    }

    @Test fun acceptDisabledWithNothingSelected() {
        show(state(ready.copy(chips = ready.chips.map { it.copy(selected = false) }, category = ready.category?.copy(selected = false))))
        composeRule.onNodeWithTag(TAGGING_ACCEPT_TAG).assertIsNotEnabled()
    }

    @Test fun swipeSkipsOnlyReadyCards() {
        val card = mutableStateOf<SessionCard>(SessionCard.Loading(row))
        val calls = Calls()
        composeRule.setContent {
            TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) {
                TaggingSessionContent(state(card.value), calls.actions, reducedMotion = true)
            }
        }
        listOf(SessionCard.Loading(row), SessionCard.Failed(row, CardFailure.HTTP), SessionCard.Paused(row)).forEach {
            card.value = it
            composeRule.onNodeWithTag(TAGGING_CARD_TAG).performTouchInput { swipeLeft() }
        }
        assertTrue(calls.log.isEmpty())
        card.value = ready
        composeRule.onNodeWithTag(TAGGING_CARD_TAG).performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertEquals(listOf("skip"), calls.log)
        composeRule.onNodeWithTag(TAGGING_ACCEPT_TAG).performClick()
        assertEquals(listOf("skip", "accept"), calls.log)
    }

    @Test fun failedCardShowsReasonAndNext() {
        val calls = show(state(SessionCard.Failed(row, CardFailure.OFFLINE)))
        composeRule.onNodeWithText(context.getString(R.string.tagging_failure_offline)).assertExists()
        composeRule.onNodeWithText(context.getString(R.string.tagging_next)).performClick()
        assertEquals(listOf("next"), calls.log)
    }

    @Test fun emptyProposalSaysNoSuggestions() {
        show(state(ready.copy(chips = emptyList(), category = null, subcategory = null, parsed = false)))
        composeRule.onNodeWithText(context.getString(R.string.tagging_no_suggestions)).assertExists()
    }

    @Test fun selectionsSurviveRecreation() {
        val viewModel = TaggingSessionViewModel(OneCardSource())
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent {
            TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) {
                TaggingSessionScreen(onNavigateBack = {}, viewModel = viewModel)
            }
        }
        composeRule.waitUntil(5_000) { viewModel.state.value.card is SessionCard.Ready }
        composeRule.onNodeWithText("Kotlin").performClick()
        composeRule.onNodeWithText("Kotlin").assertIsNotSelected()
        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText("Kotlin").assertIsNotSelected()
    }

    /** One bookmark whose model proposes `Kotlin`; nothing touches the network or AICore. */
    private class OneCardSource : TaggingSessionSource {
        private val row = SessionBookmarkRow("b1", "https://fixture.invalid/b1", "Card", "fixture.invalid", null, null, null)
        override suspend fun start() = SessionStart(object : SessionModel {
            override val features = TaggingFeatures(structuredOutput = false, prefixCaching = false)
            override suspend fun propose(prompt: TaggingPrompt) =
                InferenceOutcome.Proposed(TaggingProposal(listOf("Kotlin"), null, null), parsed = true)
            override fun close() = Unit
        }, listOf(row), emptyList())
        override suspend fun fetch(url: String) =
            WebArticle(PreparedArticle(url, "Card", "Site", "", "Body", null, false), StandardClassification(), emptyList(), null, null, null)
        override suspend fun accept(id: String, entities: List<String>, category: String?, subcategory: String?) = true
        override fun skip(id: String) = Unit
    }
}
