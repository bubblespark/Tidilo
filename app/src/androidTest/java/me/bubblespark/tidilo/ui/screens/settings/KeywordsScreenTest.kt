package me.bubblespark.tidilo.ui.screens.settings

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.MergeReason
import me.bubblespark.tidilo.data.MergeSide
import me.bubblespark.tidilo.data.MergeSuggestion
import me.bubblespark.tidilo.data.MergeTables
import me.bubblespark.tidilo.data.MergeUndo
import me.bubblespark.tidilo.data.db.AliasRow
import me.bubblespark.tidilo.data.db.DismissalRow
import me.bubblespark.tidilo.data.db.EntityMergeDismissalEntity
import me.bubblespark.tidilo.data.db.KeywordRow
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class KeywordsScreenTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun string(id: Int, vararg args: Any) = composeRule.activity.getString(id, *args)

    private val thin = SuggestionUi(MergeSuggestion(MergeSide("コトリン", "コトリン", 1, 1, 0), MergeSide("kotlin", "Kotlin", 3, 1, 0),
        MergeReason.TEXT, evidenceThin = true))
    private val emptyTables = MergeTables(emptyList(), emptySet(), emptyList())

    private fun show(state: KeywordsUiState, actions: KeywordsActions = KeywordsActions()) = composeRule.setContent {
        TidiloTheme(blurEnabled = false, dynamicColor = false) { KeywordsContent(state, {}, actions) }
    }

    private fun scrollTo(text: String) = composeRule.onNodeWithTag("keywords_list").performScrollToNode(hasText(text))

    @Test fun confirmDialogShowsBothSpellingsAndFlip() {
        var flips = 0
        show(KeywordsUiState(loadingSuggestions = false, confirm = MergeRequest("コトリン", "コトリン", "kotlin", "Kotlin")),
            KeywordsActions(flipConfirm = { flips++ }))
        composeRule.onNodeWithText(string(R.string.keywords_confirm_body, "コトリン", "Kotlin")).assertExists()
        composeRule.onNodeWithTag("keywords_confirm_flip").performClick()
        assertEquals(1, flips)
    }

    @Test fun undoSnackbarCallsUndo() {
        val undo = MergeUndo("コトリン", "kotlin", "コトリン", "Kotlin", emptyList(), emptyMap(), emptyTables, emptyTables)
        val notice = KeywordsNotice.Merged("コトリン", "Kotlin", undo)
        var undone: KeywordsNotice.Merged? = null
        var state by mutableStateOf(KeywordsUiState(loadingSuggestions = false))
        composeRule.setContent {
            TidiloTheme(blurEnabled = false, dynamicColor = false) {
                KeywordsContent(state, {}, KeywordsActions(undo = { undone = it }, noticeShown = { state = state.copy(notice = null) }))
            }
        }
        state = state.copy(notice = notice)
        composeRule.onNodeWithText(string(R.string.keywords_merged, "コトリン", "Kotlin")).assertExists()
        composeRule.onNodeWithText(string(R.string.keywords_undo)).performClick()
        composeRule.waitForIdle()
        assertEquals(notice, undone)
    }

    @Test fun aiButtonHiddenWhenNotReady() {
        show(KeywordsUiState(loadingSuggestions = false, suggestions = listOf(thin), aiReady = false))
        composeRule.onNodeWithText("コトリン → Kotlin").assertExists()
        composeRule.onNodeWithText(string(R.string.keywords_ai_check)).assertDoesNotExist()
    }

    @Test fun aiButtonShownWhenReadyAndThin() {
        var asked = 0
        show(KeywordsUiState(loadingSuggestions = false, suggestions = listOf(thin), aiReady = true), KeywordsActions(askAi = { asked++ }))
        composeRule.onNodeWithText(string(R.string.keywords_ai_check)).performClick()
        assertEquals(1, asked)
    }

    @Test fun aliasRowShowsFromValueToValue() {
        var deleted: String? = null
        show(KeywordsUiState(loadingSuggestions = false, aliases = listOf(AliasRow("googlellc", "Google LLC", "Google"))),
            KeywordsActions(deleteAlias = { deleted = it }))
        scrollTo("Google LLC → Google")
        composeRule.onNodeWithText("Google LLC → Google").assertExists()
        composeRule.onNode(hasContentDescription(string(R.string.keywords_delete_alias))).performClick()
        assertEquals("googlellc", deleted)
    }

    @Test fun dismissedRowShowsReasonAndRestore() {
        val row = DismissalRow("apple", "りんご", "Apple", "りんご", EntityMergeDismissalEntity.AI)
        var restored: DismissalRow? = null
        show(KeywordsUiState(loadingSuggestions = false, dismissals = listOf(row)), KeywordsActions(restoreDismissal = { restored = it }))
        scrollTo("Apple / りんご")
        composeRule.onNodeWithText(string(R.string.keywords_dismissed_by_ai)).assertExists()
        composeRule.onNodeWithText(string(R.string.keywords_restore)).performClick()
        assertEquals(row, restored)
    }

    private val twoKeywords = listOf(KeywordRow("kotlin", "Kotlin", 3), KeywordRow("コトリン", "コトリン", 1))

    @Test fun selectionBarHiddenWithoutSelection() {
        show(KeywordsUiState(loadingSuggestions = false, keywords = twoKeywords))
        composeRule.onNodeWithTag("keywords_selection_bar").assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.keywords_list_hint)).assertExists()
    }

    @Test fun selectionBarShowsCountAndChipUnchecks() {
        var unchecked: String? = null
        show(KeywordsUiState(loadingSuggestions = false, keywords = twoKeywords, selected = listOf("コトリン")),
            KeywordsActions(toggleSelection = { unchecked = it }))
        composeRule.onNodeWithText(string(R.string.keywords_selected_count, 1, MAX_MANUAL_SELECTION)).assertExists()
        composeRule.onNodeWithText(string(R.string.keywords_merge_selected)).assertIsNotEnabled()
        composeRule.onNodeWithContentDescription(string(R.string.keywords_unselect, "コトリン")).performClick()
        assertEquals("コトリン", unchecked)
    }

    @Test fun selectionBarMergesWhenTwoAreSelected() {
        var requested = 0
        show(KeywordsUiState(loadingSuggestions = false, keywords = twoKeywords, selected = listOf("kotlin", "コトリン")),
            KeywordsActions(requestManualMerge = { requested++ }))
        composeRule.onNodeWithText(string(R.string.keywords_selected_count, 2, MAX_MANUAL_SELECTION)).assertExists()
        composeRule.onNodeWithText(string(R.string.keywords_merge_selected)).assertIsEnabled().performClick()
        assertEquals(1, requested)
    }

    @Test fun keywordRowIsOneCheckboxToggledAnywhere() {
        var toggled: String? = null
        show(KeywordsUiState(loadingSuggestions = false, keywords = twoKeywords), KeywordsActions(toggleSelection = { toggled = it }))
        val row = composeRule.onNode(hasText("Kotlin") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
        row.assert(hasText(composeRule.activity.resources.getQuantityString(R.plurals.keywords_bookmark_count, 3, 3)))
        row.assertHeightIsAtLeast(48.dp)
        row.performClick()
        assertEquals("kotlin", toggled)
    }

    @Test fun filterNarrowsKeywordList() {
        show(KeywordsUiState(loadingSuggestions = false,
            keywords = listOf(KeywordRow("kotlin", "Kotlin", 3), KeywordRow("swift", "Swift", 1))))
        composeRule.onNodeWithText("Swift").assertExists()
        composeRule.onNodeWithTag("keywords_filter").performTextInput("KOT")
        composeRule.onNodeWithText("Kotlin").assertExists()
        composeRule.onNodeWithText("Swift").assertDoesNotExist()
    }
}
