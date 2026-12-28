package me.bubblespark.tidilo.ui.screens.settings

import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.MergeReason
import me.bubblespark.tidilo.data.MergeSide
import me.bubblespark.tidilo.data.MergeSuggestion
import me.bubblespark.tidilo.data.MergeTables
import me.bubblespark.tidilo.data.MergeUndo
import me.bubblespark.tidilo.data.db.KeywordRow
import me.bubblespark.tidilo.ui.navigation.LocalNavAnimatedScope
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class KeywordsScreenTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>(
        // Keep transitions deterministic regardless of the device animation scale.
        config = ComposeUiTestConfig(effectContext = object : MotionDurationScale { override val scaleFactor = 1f })
    )

    private fun string(id: Int, vararg args: Any) = composeRule.activity.getString(id, *args)

    private fun setThemedContent(content: @Composable () -> Unit) = composeRule.setContent {
        TidiloTheme(blurEnabled = false, dynamicColor = false, content = content)
    }

    @Test fun suggestionMergesAfterConfirmationAndCanBeUndone() {
        val suggestion = SuggestionUi(MergeSuggestion(MergeSide("コトリン", "コトリン", 1, 1, 0), MergeSide("kotlin", "Kotlin", 3, 1, 0),
            MergeReason.TEXT))
        val emptyTables = MergeTables(emptyList(), emptySet(), emptyList())
        var state by mutableStateOf(KeywordsUiState(loading = false, suggestions = listOf(suggestion)))
        var merged: MergeRequest? = null
        var undone: KeywordsNotice.Merged? = null
        val actions = KeywordsActions(
            requestMerge = { state = state.copy(confirm = MergeRequest(it.from.key, it.from.value, it.to.key, it.to.value)) },
            flipConfirm = { state = state.copy(confirm = state.confirm?.flipped()) },
            confirmMerge = {
                val request = requireNotNull(state.confirm)
                merged = request
                state = state.copy(confirm = null, notice = KeywordsNotice.Merged(request.fromValue, request.toValue,
                    MergeUndo(request.fromKey, request.toKey, request.fromValue, request.toValue, emptyList(), emptyMap(), emptyTables, emptyTables)))
            },
            undo = { undone = it },
            noticeShown = { state = state.copy(notice = null) }
        )
        setThemedContent { KeywordsContent(state, {}, actions) }

        composeRule.onNodeWithText(string(R.string.keywords_merge)).performClick()
        composeRule.onNodeWithText(string(R.string.keywords_confirm_body, "コトリン", "Kotlin")).assertExists()
        composeRule.onNode(hasContentDescription(string(R.string.keywords_flip)) and hasAnyAncestor(isDialog())).performClick()
        composeRule.onNodeWithText(string(R.string.keywords_confirm_body, "Kotlin", "コトリン")).assertExists()
        composeRule.onNode(hasText(string(R.string.keywords_merge)) and hasAnyAncestor(isDialog())).performClick()
        composeRule.waitForIdle()
        assertEquals(MergeRequest("kotlin", "Kotlin", "コトリン", "コトリン"), merged)

        composeRule.onNodeWithText(string(R.string.keywords_merged, "Kotlin", "コトリン")).assertExists()
        composeRule.onNodeWithText(string(R.string.keywords_undo)).performClick()
        composeRule.waitForIdle()
        assertEquals("kotlin" to "コトリン", undone?.undo?.let { it.fromKey to it.toKey })
    }

    @Test fun twoCheckedKeywordsMergeFromTheSelectionBar() {
        var state by mutableStateOf(KeywordsUiState(loading = false,
            keywords = listOf(KeywordRow("kotlin", "Kotlin", 3), KeywordRow("コトリン", "コトリン", 1), KeywordRow("swift", "Swift", 1))))
        var requested: List<String>? = null
        val actions = KeywordsActions(
            toggleSelection = { state = state.copy(selected = state.selected + it) },
            requestManualMerge = { requested = state.selected }
        )
        setThemedContent { KeywordsContent(state, {}, actions) }
        fun row(keyword: String) =
            composeRule.onNode(hasText(keyword) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
        val merge = composeRule.onNodeWithText(string(R.string.keywords_merge_selected))

        merge.assertDoesNotExist()
        row("コトリン").performClick()
        merge.assertIsNotEnabled()
        composeRule.onNodeWithTag("keywords_filter").performTextInput("KOT")
        row("Swift").assertDoesNotExist()
        row("Kotlin").performClick()
        merge.assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("コトリン", "kotlin"), requested)
    }

    /** The content waits for the navigation animation to end, so a missed end would leave the screen loading. */
    @Test fun contentAppearsOnceTheScreenHasOpened() {
        lateinit var controller: NavHostController
        setThemedContent {
            controller = rememberNavController()
            NavHost(controller, startDestination = "start") {
                composable("start") { Box(Modifier.fillMaxSize()) }
                composable("keywords") {
                    CompositionLocalProvider(LocalNavAnimatedScope provides this) {
                        KeywordsContent(KeywordsUiState(loading = false, keywords = listOf(KeywordRow("kotlin", "Kotlin", 3))), {}, KeywordsActions())
                    }
                }
            }
        }
        composeRule.runOnIdle { controller.navigate("keywords") }
        composeRule.waitUntil("The keywords must appear", 5_000) {
            composeRule.onAllNodesWithText("Kotlin").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun filterFocusKeepsMatchingKeywordAboveIme() {
        val suggestions = (1..3).map { i ->
            SuggestionUi(MergeSuggestion(MergeSide("src$i", "Source $i", 1, 1, 0), MergeSide("dst$i", "Target $i", 3, 1, 0),
                MergeReason.TEXT))
        }
        val keywords = (1..19).map { KeywordRow("item$it", "Item $it", it) } + KeywordRow("kotlin", "Kotlin", 5)
        var keyboard: SoftwareKeyboardController? = null
        composeRule.runOnUiThread { composeRule.activity.enableEdgeToEdge() }
        composeRule.setContent {
            TidiloTheme(blurEnabled = false, dynamicColor = false) {
                keyboard = LocalSoftwareKeyboardController.current
                KeywordsContent(KeywordsUiState(loading = false, suggestions = suggestions, keywords = keywords), {}, KeywordsActions())
            }
        }
        try {
            composeRule.onNodeWithTag("keywords_list").performScrollToNode(hasTestTag("keywords_filter"))
            composeRule.waitUntil(5_000) { composeRule.activity.hasWindowFocus() }
            composeRule.onNodeWithTag("keywords_filter").performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.runOnUiThread { keyboard?.show() }
            // The first keyboard after the device starts has taken 7.5 s on CI.
            composeRule.waitUntil("IME must appear", 15_000) { imeVisible() }
            composeRule.onNodeWithTag("keywords_filter").performTextInput("kot")
            composeRule.waitUntil("Filter must settle above IME", 5_000) {
                var imeTop = 0
                composeRule.runOnUiThread { imeTop = composeRule.activity.window.decorView.height - imeBottom() }
                val filterNode = composeRule.onAllNodes(hasTestTag("keywords_filter")).fetchSemanticsNodes().firstOrNull()
                    ?: return@waitUntil false
                imeVisible() && filterNode.boundsInWindow.height > 0 && filterNode.boundsInWindow.bottom <= imeTop + 1f
            }
            composeRule.waitForIdle()
            var imeTop = 0
            composeRule.runOnUiThread { imeTop = composeRule.activity.window.decorView.height - imeBottom() }
            val filterBounds = composeRule.onNodeWithTag("keywords_filter").fetchSemanticsNode().boundsInWindow
            val matchNodes = composeRule.onAllNodes(hasText("Kotlin")).fetchSemanticsNodes()
            assertTrue("Expected matching keyword Kotlin (filter=$filterBounds, imeTop=$imeTop)", matchNodes.isNotEmpty())
            val matchBounds = matchNodes.first().boundsInWindow
            assertTrue("Filter $filterBounds must fit above IME $imeTop", filterBounds.bottom <= imeTop + 1f)
            assertTrue("Matching keyword $matchBounds must fit above IME $imeTop (filter=$filterBounds)",
                matchBounds.height > 0 && matchBounds.bottom <= imeTop + 1f)
            assertTrue("Matching keyword $matchBounds must appear below filter $filterBounds",
                matchBounds.top >= filterBounds.bottom - 1f)
        } finally {
            composeRule.runOnUiThread { keyboard?.hide() }
        }
    }

    private fun imeVisible() =
        ViewCompat.getRootWindowInsets(composeRule.activity.window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true

    private fun imeBottom() =
        requireNotNull(ViewCompat.getRootWindowInsets(composeRule.activity.window.decorView))
            .getInsets(WindowInsetsCompat.Type.ime()).bottom
}
