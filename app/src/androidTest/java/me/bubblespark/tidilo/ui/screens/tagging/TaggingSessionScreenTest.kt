package me.bubblespark.tidilo.ui.screens.tagging

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import java.time.Instant
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.SessionVocabulary
import me.bubblespark.tidilo.data.db.SessionBookmarkRow
import me.bubblespark.tidilo.parser.PreparedArticle
import me.bubblespark.tidilo.parser.StandardClassification
import me.bubblespark.tidilo.parser.WebArticle
import me.bubblespark.tidilo.service.InferenceOutcome
import me.bubblespark.tidilo.service.SessionModel
import me.bubblespark.tidilo.service.TaggingFeatures
import me.bubblespark.tidilo.service.TaggingPrompt
import me.bubblespark.tidilo.service.TaggingProposal
import me.bubblespark.tidilo.ui.components.AxisChoice
import me.bubblespark.tidilo.ui.components.TagChip
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TaggingSessionScreenTest {
    @get:Rule val composeRule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val row = SessionBookmarkRow("b1", "https://fixture.invalid/b1", "Card", "fixture.invalid", null, "Reference", null, 1L, null)
    private val ready = SessionCard.Ready(
        row, "An excerpt from the page.",
        listOf(TagChip("Kotlin", fromPage = false, selected = true), TagChip("Android", fromPage = true, selected = false)),
        AxisChoice("Tool", selected = false), AxisChoice("Tech", selected = true), parsed = true
    )

    private class Calls {
        val log = mutableListOf<String>()
        val actions = TaggingSessionActions(
            onBack = { log += "back" }, onToggleChip = { log += "chip:$it" }, onToggleCategory = { log += "category" },
            onToggleSubcategory = { log += "subcategory" }, onAccept = { log += "accept" }, onSkip = { log += "skip" },
            onNext = { log += "next" }, onResume = { log += "resume" }, onContinue = { log += "continue" }, onOpenPage = { log += "open:$it" }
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
        show(state(ready.copy(chips = ready.chips.map { it.copy(selected = false) }, subcategory = ready.subcategory?.copy(selected = false))))
        composeRule.onNodeWithTag(TAGGING_ACCEPT_TAG).assertIsNotEnabled()
    }

    @Test fun buttonsSkipAndAccept() {
        val calls = show(state(ready))
        composeRule.onNodeWithTag(TAGGING_SKIP_TAG).performClick()
        composeRule.onNodeWithTag(TAGGING_ACCEPT_TAG).performClick()
        assertEquals(listOf("skip", "accept"), calls.log)
    }

    @Test fun swipeDoesNothing() {
        val calls = show(state(ready))
        composeRule.onNodeWithTag(TAGGING_PAGE_TAG).performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertTrue(calls.log.isEmpty())
    }

    @Test fun classificationShowsStoredAndProposed() {
        val calls = show(state(ready))
        composeRule.onNodeWithText(context.getString(R.string.category_reference)).assertExists()
        composeRule.onNodeWithContentDescription(
            context.getString(R.string.tagging_axis_change, context.getString(R.string.category_tool), context.getString(R.string.category_reference))
        ).assertIsNotSelected().performClick()
        composeRule.onNodeWithContentDescription(
            context.getString(R.string.tagging_axis_change, context.getString(R.string.subcategory_tech), context.getString(R.string.tagging_axis_not_set))
        ).assertIsSelected()
        assertEquals(listOf("category"), calls.log)
    }

    @Test fun articleSectionShowsExcerptAndOpenAction() {
        val calls = show(state(ready))
        composeRule.onNodeWithText("An excerpt from the page.").assertExists()
        composeRule.onNodeWithText(context.getString(R.string.bookmark_open_in_browser)).performClick()
        assertEquals(listOf("open:https://fixture.invalid/b1"), calls.log)
    }

    @Test fun savedTodaySaysToday() {
        show(state(ready.copy(bookmark = row.copy(createdAt = System.currentTimeMillis()))))
        composeRule.onNodeWithText(context.getString(R.string.tagging_saved_today_never_opened), substring = true).assertExists()
    }

    @Test fun chipsAreDisabledWhileCommitting() {
        show(state(ready).copy(committing = true))
        composeRule.onNodeWithText("Kotlin").assertIsNotEnabled()
        composeRule.onNodeWithContentDescription(
            context.getString(R.string.tagging_axis_change, context.getString(R.string.subcategory_tech), context.getString(R.string.tagging_axis_not_set))
        ).assertIsNotEnabled()
    }

    @Test fun axisChipStaysOnScreenAtDoubleFontOnANarrowPhone() {
        val card = ready.copy(
            bookmark = row.copy(subcategory = "Education"),
            subcategory = AxisChoice("Entertainment", selected = false)
        )
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) {
                    Box(Modifier.width(320.dp).testTag("narrow")) {
                        TaggingSessionContent(state(card), Calls().actions, reducedMotion = true)
                    }
                }
            }
        }
        val description = context.getString(R.string.tagging_axis_change,
            context.getString(R.string.subcategory_entertainment), context.getString(R.string.subcategory_education))
        composeRule.onNodeWithTag(TAGGING_PAGE_TAG).performScrollToNode(hasContentDescription(description))
        val chip = composeRule.onNodeWithContentDescription(description).fetchSemanticsNode().boundsInRoot
        val box = composeRule.onNodeWithTag("narrow").fetchSemanticsNode().boundsInRoot
        assertTrue("$chip must stay inside $box", chip.left >= box.left && chip.right <= box.right + 0.5f)
        // A squeezed chip stays in bounds but clips or wraps its label; the label must lay out on one unclipped line.
        val label = composeRule.onNodeWithText(context.getString(R.string.subcategory_entertainment), useUnmergedTree = true)
            .fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        label.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val layout = layouts.single()
        val fits = layout.lineCount == 1 && layout.getLineRight(0) <= layout.size.width + 1f
        assertTrue("label must lay out on one unclipped line: lines=${layout.lineCount} lineRight=${layout.getLineRight(0)} box=${layout.size}", fits)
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

    @Test fun endScreenShowsAddedCountsKeywordsAndContinueAction() {
        val summary = SessionSummary(bookmarksTagged = 3, keywords = listOf("Kotlin", "Android"))
        val calls = show(TaggingSessionUiState(starting = false, finished = SessionEnd.Completed(10, remaining = 12), summary = summary))
        val kwPart = context.resources.getQuantityString(R.plurals.tagging_end_added_keywords, 2, 2)
        val expectedSummary = context.resources.getQuantityString(R.plurals.tagging_end_added_summary, 3, kwPart, 3)
        composeRule.onNodeWithText(expectedSummary).assertExists()
        composeRule.onNodeWithText(context.getString(R.string.tagging_end_keywords_label)).assertExists()
        composeRule.onNodeWithText("Kotlin").assertExists()
        composeRule.onNodeWithText("Android").assertExists()
        composeRule.onNodeWithTag(TAGGING_CONTINUE_TAG).performClick()
        composeRule.onNodeWithTag(TAGGING_DONE_TAG).performClick()
        assertEquals(listOf("continue", "back"), calls.log)
    }

    @Test fun endScreenSaysNothingAddedAndHidesContinueWhenIneligible() {
        var current by mutableStateOf(TaggingSessionUiState(starting = false, finished = SessionEnd.Completed(10, remaining = 0)))
        composeRule.setContent {
            TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) {
                TaggingSessionContent(current, Calls().actions, reducedMotion = true)
            }
        }
        val nothingAdded = context.getString(R.string.tagging_end_no_keywords)
        val ends = listOf(
            Triple(SessionEnd.Completed(10, remaining = 0), 10, true),
            Triple(SessionEnd.NothingLeft(2), 2, true),
            Triple(SessionEnd.TooManyFailures(1), 1, true),
            Triple(SessionEnd.Quota(1, Instant.now().plusSeconds(3600)), 1, true),
            Triple(SessionEnd.Unavailable, 0, false),
            Triple(SessionEnd.Unavailable, 2, true)
        )
        ends.forEach { (end, reviewed, expectsNothingAdded) ->
            current = TaggingSessionUiState(starting = false, reviewed = reviewed, finished = end)
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(TAGGING_CONTINUE_TAG).assertDoesNotExist()
            composeRule.onNodeWithTag(TAGGING_DONE_TAG).assertExists()
            if (expectsNothingAdded) composeRule.onNodeWithText(nothingAdded).assertExists()
            else composeRule.onNodeWithText(nothingAdded).assertDoesNotExist()
        }
        composeRule.onNodeWithText(context.resources.getQuantityString(R.plurals.tagging_end_reviewed, 2, 2)).assertExists()
    }

    @Test fun endScreenWrapsButtonsAndChipsAtDoubleFontOnNarrowPhone() {
        val summary = SessionSummary(bookmarksTagged = 4, keywords = listOf("Kotlin", "Jetpack Compose", "Material 3", "Android"))
        val endState = TaggingSessionUiState(starting = false, finished = SessionEnd.Completed(10, remaining = 10), summary = summary)
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) {
                    Box(Modifier.width(320.dp).testTag("narrow_end")) {
                        TaggingSessionContent(endState, Calls().actions, reducedMotion = true)
                    }
                }
            }
        }
        val box = composeRule.onNodeWithTag("narrow_end").fetchSemanticsNode().boundsInRoot
        listOf(TAGGING_DONE_TAG, TAGGING_CONTINUE_TAG).forEach { tag ->
            val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            assertTrue("$tag ($bounds) must stay inside $box", bounds.left >= box.left && bounds.right <= box.right + 0.5f)
        }
        summary.keywords.forEach { keyword ->
            val bounds = composeRule.onNodeWithText(keyword).fetchSemanticsNode().boundsInRoot
            assertTrue("$keyword ($bounds) must stay inside $box", bounds.left >= box.left && bounds.right <= box.right + 0.5f)
        }
    }

    @Test fun endScreenExposesHeadingsAndNonInteractiveKeywords() {
        val summary = SessionSummary(bookmarksTagged = 1, keywords = listOf("Kotlin"))
        show(TaggingSessionUiState(starting = false, finished = SessionEnd.NothingLeft(1), summary = summary))
        val titleNode = composeRule.onNodeWithText(context.getString(R.string.tagging_end_title)).fetchSemanticsNode()
        val labelNode = composeRule.onNodeWithText(context.getString(R.string.tagging_end_keywords_label)).fetchSemanticsNode()
        val keywordNode = composeRule.onNodeWithText("Kotlin").fetchSemanticsNode()
        assertTrue(SemanticsProperties.Heading in titleNode.config)
        assertTrue(SemanticsProperties.Heading in labelNode.config)
        assertTrue(SemanticsActions.OnClick !in keywordNode.config)
    }

    /** One bookmark whose model proposes `Kotlin`; nothing touches the network or AICore. */
    private class OneCardSource : TaggingSessionSource {
        private val row = SessionBookmarkRow("b1", "https://fixture.invalid/b1", "Card", "fixture.invalid", null, null, null, 1L, null)
        override suspend fun start() = SessionStart(object : SessionModel {
            override val features = TaggingFeatures(structuredOutput = false, prefixCaching = false)
            override suspend fun propose(prompt: TaggingPrompt) =
                InferenceOutcome.Proposed(TaggingProposal(listOf("Kotlin"), null, null), parsed = true)
            override fun close() = Unit
        }, listOf(row), SessionVocabulary(emptyList(), emptyMap()))
        override suspend fun fetch(url: String) =
            WebArticle(PreparedArticle(url, "Card", "Site", "", "Kotlin body", null, false), StandardClassification(), emptyList(), null, null, null)
        override suspend fun accept(id: String, entities: List<String>, category: String?, subcategory: String?) = entities
        override fun skip(id: String) = Unit
    }
}
