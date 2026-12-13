package me.bubblespark.tidilo.ui.screens.settings

import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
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
import me.bubblespark.tidilo.data.db.AliasRow
import me.bubblespark.tidilo.data.db.DismissalRow
import me.bubblespark.tidilo.data.db.EntityMergeDismissalEntity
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

    private val suggestion = SuggestionUi(MergeSuggestion(MergeSide("コトリン", "コトリン", 1, 1, 0), MergeSide("kotlin", "Kotlin", 3, 1, 0),
        MergeReason.TEXT))
    private val subset = SuggestionUi(MergeSuggestion(MergeSide("compose", "Compose", 1, 1, 0), MergeSide("jetpackcompose", "Jetpack Compose", 4, 1, 0),
        MergeReason.SUBSET))
    private val emptyTables = MergeTables(emptyList(), emptySet(), emptyList())

    private fun show(state: KeywordsUiState, actions: KeywordsActions = KeywordsActions()) = composeRule.setContent {
        TidiloTheme(blurEnabled = false, dynamicColor = false) { KeywordsContent(state, {}, actions) }
    }

    @Test fun confirmDialogShowsBothSpellingsAndFlip() {
        var flips = 0
        show(KeywordsUiState(loading = false, confirm = MergeRequest("コトリン", "コトリン", "kotlin", "Kotlin")),
            KeywordsActions(flipConfirm = { flips++ }))
        composeRule.onNodeWithText(string(R.string.keywords_confirm_body, "コトリン", "Kotlin")).assertExists()
        composeRule.onNodeWithTag("keywords_confirm_flip").performClick()
        assertEquals(1, flips)
    }

    @Test fun undoSnackbarCallsUndo() {
        val undo = MergeUndo("コトリン", "kotlin", "コトリン", "Kotlin", emptyList(), emptyMap(), emptyTables, emptyTables)
        val notice = KeywordsNotice.Merged("コトリン", "Kotlin", undo)
        var undone: KeywordsNotice.Merged? = null
        var state by mutableStateOf(KeywordsUiState(loading = false))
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
        show(KeywordsUiState(loading = false, suggestions = listOf(suggestion, subset), aiReady = false))
        composeRule.onNodeWithText("コトリン → Kotlin").assertExists()
        composeRule.onNodeWithText(string(R.string.keywords_ai_check)).assertDoesNotExist()
    }

    @Test fun aiButtonShownOnEverySuggestionWhenReady() {
        val asked = mutableListOf<String>()
        show(KeywordsUiState(loading = false, suggestions = listOf(suggestion, subset), aiReady = true),
            KeywordsActions(askAi = { asked += it.from.key }))
        val buttons = composeRule.onAllNodesWithText(string(R.string.keywords_ai_check))
        buttons.assertCountEquals(2)
        buttons[0].performClick()
        buttons[1].performClick()
        assertEquals(listOf("コトリン", "compose"), asked)
    }

    @Test fun aliasRowShowsFromValueToValue() {
        var deleted: String? = null
        show(KeywordsUiState(loading = false, aliases = listOf(AliasRow("googlellc", "Google LLC", "Google"))),
            KeywordsActions(deleteAlias = { deleted = it }))
        composeRule.onNodeWithTag("keywords_aliases_toggle").assert(hasText("1")).performClick()
        composeRule.onNodeWithText("Google LLC → Google").assertExists()
        composeRule.onNode(hasContentDescription(string(R.string.keywords_delete_alias))).performClick()
        assertEquals("googlellc", deleted)
    }

    @Test fun dismissedRowShowsReasonAndRestore() {
        val row = DismissalRow("apple", "りんご", "Apple", "りんご", EntityMergeDismissalEntity.AI)
        var restored: DismissalRow? = null
        show(KeywordsUiState(loading = false, dismissals = listOf(row)), KeywordsActions(restoreDismissal = { restored = it }))
        composeRule.onNodeWithTag("keywords_dismissed_toggle").assert(hasText("1")).performClick()
        composeRule.onNodeWithText("Apple / りんご").assertExists()
        composeRule.onNodeWithText(string(R.string.keywords_dismissed_by_ai)).assertExists()
        composeRule.onNodeWithText(string(R.string.keywords_restore)).performClick()
        assertEquals(row, restored)
    }

    @Test fun collapsibleSectionsShowCountsToggleAndAnnounceState() {
        val aliases = listOf(AliasRow("googlellc", "Google LLC", "Google"), AliasRow("msft", "MSFT", "Microsoft"))
        val manyKeywords = (1..20).map { KeywordRow("kw$it", "Keyword $it", it) }
        show(KeywordsUiState(loading = false, aliases = aliases, dismissals = emptyList(), keywords = manyKeywords))

        val aliasesToggle = composeRule.onNodeWithTag("keywords_aliases_toggle")
        val dismissedToggle = composeRule.onNodeWithTag("keywords_dismissed_toggle")
        val keywordsTitle = composeRule.onNodeWithText(string(R.string.keywords_list))

        aliasesToggle.assert(hasText("2")).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).assertHeightIsAtLeast(48.dp)
        dismissedToggle.assert(hasText("0")).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).assertHeightIsAtLeast(48.dp)
        assertEquals(string(R.string.common_collapsed),
            aliasesToggle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
        assertEquals(string(R.string.common_collapsed),
            dismissedToggle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
        // Aliases and Dismissed appear above Merge any keywords without scrolling past the keyword list.
        assertTrue(aliasesToggle.fetchSemanticsNode().boundsInRoot.top < dismissedToggle.fetchSemanticsNode().boundsInRoot.top)
        assertTrue(dismissedToggle.fetchSemanticsNode().boundsInRoot.top < keywordsTitle.fetchSemanticsNode().boundsInRoot.top)
        composeRule.onNodeWithText("Google LLC → Google").assertDoesNotExist()

        aliasesToggle.performClick()
        assertEquals(string(R.string.common_expanded),
            aliasesToggle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
        composeRule.onNodeWithText("Google LLC → Google").assertExists()

        aliasesToggle.performClick()
        assertEquals(string(R.string.common_collapsed),
            aliasesToggle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
        composeRule.onNodeWithText("Google LLC → Google").assertDoesNotExist()

        dismissedToggle.performClick()
        assertEquals(string(R.string.common_expanded),
            dismissedToggle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
        composeRule.onNodeWithText(string(R.string.keywords_no_dismissed)).assertExists()
    }

    @Test fun expandedSectionsSurviveStateRestoration() {
        val alias = AliasRow("googlellc", "Google LLC", "Google")
        val dismissed = DismissalRow("apple", "りんご", "Apple", "りんご", EntityMergeDismissalEntity.USER)
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent {
            TidiloTheme(blurEnabled = false, dynamicColor = false) {
                KeywordsContent(KeywordsUiState(loading = false, aliases = listOf(alias), dismissals = listOf(dismissed)),
                    {}, KeywordsActions())
            }
        }
        composeRule.onNodeWithTag("keywords_aliases_toggle").performClick()
        composeRule.onNodeWithTag("keywords_dismissed_toggle").performClick()
        composeRule.onNodeWithText("Google LLC → Google").assertExists()
        composeRule.onNodeWithText("Apple / りんご").assertExists()

        restoration.emulateSavedInstanceStateRestore()

        assertEquals(string(R.string.common_expanded),
            composeRule.onNodeWithTag("keywords_aliases_toggle").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
        assertEquals(string(R.string.common_expanded),
            composeRule.onNodeWithTag("keywords_dismissed_toggle").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
        composeRule.onNodeWithText("Google LLC → Google").assertExists()
        composeRule.onNodeWithText("Apple / りんご").assertExists()
    }

    private val twoKeywords = listOf(KeywordRow("kotlin", "Kotlin", 3), KeywordRow("コトリン", "コトリン", 1))

    @Test fun selectionBarHiddenWithoutSelection() {
        show(KeywordsUiState(loading = false, keywords = twoKeywords))
        composeRule.onNodeWithTag("keywords_selection_bar").assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.keywords_list_hint)).assertExists()
    }

    @Test fun selectionBarShowsCountAndChipUnchecks() {
        var unchecked: String? = null
        show(KeywordsUiState(loading = false, keywords = twoKeywords, selected = listOf("コトリン")),
            KeywordsActions(toggleSelection = { unchecked = it }))
        composeRule.onNodeWithText(string(R.string.keywords_selected_count, 1, MAX_MANUAL_SELECTION)).assertExists()
        composeRule.onNodeWithText(string(R.string.keywords_merge_selected)).assertIsNotEnabled()
        composeRule.onNodeWithContentDescription(string(R.string.keywords_unselect, "コトリン")).performClick()
        assertEquals("コトリン", unchecked)
    }

    @Test fun selectionBarMergesWhenTwoAreSelected() {
        var requested = 0
        show(KeywordsUiState(loading = false, keywords = twoKeywords, selected = listOf("kotlin", "コトリン")),
            KeywordsActions(requestManualMerge = { requested++ }))
        composeRule.onNodeWithText(string(R.string.keywords_selected_count, 2, MAX_MANUAL_SELECTION)).assertExists()
        composeRule.onNodeWithText(string(R.string.keywords_merge_selected)).assertIsEnabled().performClick()
        assertEquals(1, requested)
    }

    @Test fun keywordRowIsOneCheckboxToggledAnywhere() {
        var toggled: String? = null
        show(KeywordsUiState(loading = false, keywords = twoKeywords), KeywordsActions(toggleSelection = { toggled = it }))
        val row = composeRule.onNode(hasText("Kotlin") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
        row.assert(hasText(composeRule.activity.resources.getQuantityString(R.plurals.keywords_bookmark_count, 3, 3)))
        row.assertHeightIsAtLeast(48.dp)
        row.performClick()
        assertEquals("kotlin", toggled)
    }

    @Test fun filterNarrowsKeywordList() {
        show(KeywordsUiState(loading = false,
            keywords = listOf(KeywordRow("kotlin", "Kotlin", 3), KeywordRow("swift", "Swift", 1))))
        composeRule.onNodeWithText("Swift").assertExists()
        composeRule.onNodeWithTag("keywords_filter").performTextInput("KOT")
        composeRule.onNodeWithText("Kotlin").assertExists()
        composeRule.onNodeWithText("Swift").assertDoesNotExist()
    }

    @Test fun filterFocusScrollsFilterToTopWithExpandedSections() {
        val suggestions = listOf(suggestion, subset)
        val aliases = listOf(AliasRow("googlellc", "Google LLC", "Google"), AliasRow("msft", "MSFT", "Microsoft"))
        val dismissals = listOf(DismissalRow("apple", "りんご", "Apple", "りんご", EntityMergeDismissalEntity.USER))
        val keywords = (1..20).map { KeywordRow("kw$it", "Keyword $it", it) }
        show(KeywordsUiState(loading = false, suggestions = suggestions, aliases = aliases, dismissals = dismissals, keywords = keywords))

        composeRule.onNodeWithTag("keywords_list").performScrollToNode(hasTestTag("keywords_aliases_toggle"))
        composeRule.onNodeWithTag("keywords_aliases_toggle").performClick()
        composeRule.onNodeWithTag("keywords_list").performScrollToNode(hasTestTag("keywords_dismissed_toggle"))
        composeRule.onNodeWithTag("keywords_dismissed_toggle").performClick()
        composeRule.onNodeWithTag("keywords_list").performScrollToNode(hasTestTag("keywords_filter"))
        composeRule.onNodeWithTag("keywords_filter").performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()

        val filterBounds = composeRule.onNodeWithTag("keywords_filter").fetchSemanticsNode().boundsInRoot
        val firstKeyword = composeRule.onNodeWithText("Keyword 1").fetchSemanticsNode().boundsInRoot
        val listBounds = composeRule.onNodeWithTag("keywords_list").fetchSemanticsNode().boundsInRoot
        assertTrue("Filter $filterBounds should sit near top of list $listBounds",
            filterBounds.top < listBounds.top + listBounds.height / 2f)
        assertTrue("First keyword $firstKeyword should appear below filter $filterBounds",
            firstKeyword.top >= filterBounds.bottom - 1f)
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
            composeRule.waitUntil("IME must appear", 5_000) { imeVisible() }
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

    @Test fun mergeUndoSnackbarStaysForTenSecondsAndDismissesWhenBusy() {
        val undo = MergeUndo("コトリン", "kotlin", "コトリン", "Kotlin", emptyList(), emptyMap(), emptyTables, emptyTables)
        val notice = KeywordsNotice.Merged("コトリン", "Kotlin", undo)
        var state by mutableStateOf(KeywordsUiState(loading = false))
        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.setContent {
                TidiloTheme(blurEnabled = false, dynamicColor = false) {
                    KeywordsContent(state, {}, KeywordsActions(noticeShown = { state = state.copy(notice = null) }))
                }
            }
            composeRule.mainClock.advanceTimeByFrame()
            state = state.copy(notice = notice)
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.mainClock.advanceTimeBy(200)
            composeRule.onNodeWithText(string(R.string.keywords_undo)).assertExists()

            // Still visible past the old 4-second Short duration.
            composeRule.mainClock.advanceTimeBy(9_000)
            composeRule.onNodeWithText(string(R.string.keywords_undo)).assertExists()

            // A later mutation (busy) still drops the pending Undo snackbar immediately.
            state = state.copy(busy = true)
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.mainClock.advanceTimeBy(200)
            composeRule.onNodeWithText(string(R.string.keywords_undo)).assertDoesNotExist()
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test fun loadingStateShowsCenteredIndicatorWithTalkBackAndAllowsBack() {
        var backClicks = 0
        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.setContent {
                TidiloTheme(blurEnabled = false, dynamicColor = false) {
                    KeywordsContent(KeywordsUiState(loading = true), { backClicks++ }, KeywordsActions())
                }
            }
            composeRule.mainClock.advanceTimeByFrame()

            val indicator = composeRule.onNodeWithTag("keywords_loading")
            indicator.assertExists()
            val config = indicator.fetchSemanticsNode().config
            assertEquals(listOf(string(R.string.keywords_loading)), config.getOrNull(SemanticsProperties.ContentDescription))
            assertEquals(LiveRegionMode.Polite, config.getOrNull(SemanticsProperties.LiveRegion))
            assertEquals(ProgressBarRangeInfo.Indeterminate, config.getOrNull(SemanticsProperties.ProgressBarRangeInfo))

            composeRule.onNodeWithTag("keywords_list").assertDoesNotExist()
            composeRule.onNodeWithText(string(R.string.keywords_no_keywords)).assertDoesNotExist()
            composeRule.onNodeWithText(string(R.string.keywords_no_suggestions)).assertDoesNotExist()
            composeRule.onNodeWithTag("keywords_aliases_toggle").assertDoesNotExist()
            composeRule.onNodeWithTag("keywords_dismissed_toggle").assertDoesNotExist()

            composeRule.onNodeWithContentDescription(string(R.string.common_back)).performClick()
            composeRule.mainClock.advanceTimeByFrame()
            assertEquals(1, backClicks)
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test fun emptySuggestionsShowsEmptyTextWithoutSpinner() {
        show(KeywordsUiState(loading = false))
        composeRule.onNodeWithTag("keywords_loading").assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.keywords_no_suggestions)).assertExists()
        composeRule.onNodeWithText(string(R.string.keywords_no_keywords)).assertExists()
    }

    private fun mountNavHost(
        stateProvider: () -> KeywordsUiState,
        onNavigateBack: () -> Unit = {}
    ): NavHostController {
        lateinit var controller: NavHostController
        composeRule.setContent {
            TidiloTheme(blurEnabled = false, dynamicColor = false) {
                val nav = rememberNavController()
                controller = nav
                val slideSpec = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>()
                NavHost(
                    navController = nav,
                    startDestination = "start",
                    modifier = Modifier.fillMaxSize(),
                    enterTransition = { slideIntoContainer(AnimatedContentTransitionScope.SlideDirection.Start, slideSpec) },
                    exitTransition = { slideOutOfContainer(AnimatedContentTransitionScope.SlideDirection.Start, slideSpec) },
                    popEnterTransition = { slideIntoContainer(AnimatedContentTransitionScope.SlideDirection.End, slideSpec) },
                    popExitTransition = { slideOutOfContainer(AnimatedContentTransitionScope.SlideDirection.End, slideSpec) }
                ) {
                    composable("start") { Box(Modifier.fillMaxSize()) }
                    composable("keywords") {
                        CompositionLocalProvider(LocalNavAnimatedScope provides this) {
                            KeywordsContent(stateProvider(), onNavigateBack, KeywordsActions())
                        }
                    }
                }
            }
        }
        composeRule.mainClock.advanceTimeByFrame()
        return controller
    }

    @Test fun navTransitionHoldsLoadingUntilSlideEndsEvenForEmptyLibrary() {
        composeRule.mainClock.autoAdvance = false
        try {
            val nav = mountNavHost(stateProvider = { KeywordsUiState(loading = false) })
            composeRule.runOnUiThread { nav.navigate("keywords") }
            // NavHost starts SeekableTransitionState.animateTo in LaunchedEffect on the next frame.
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.mainClock.advanceTimeByFrame()

            // Frame 1 of Keywords: indicator is shown and empty texts / counts are absent even though data is already ready.
            composeRule.onNodeWithTag("keywords_loading").assertExists()
            composeRule.onNodeWithText(string(R.string.keywords_no_keywords)).assertDoesNotExist()
            composeRule.onNodeWithText(string(R.string.keywords_no_suggestions)).assertDoesNotExist()
            composeRule.onNodeWithTag("keywords_aliases_toggle").assertDoesNotExist()
            composeRule.onNodeWithTag("keywords_dismissed_toggle").assertDoesNotExist()

            // Mid-slide: still showing only the loading indicator while NavHost is transitioning.
            composeRule.mainClock.advanceTimeBy(150L)
            composeRule.mainClock.advanceTimeByFrame()
            assertEquals(Lifecycle.State.STARTED, nav.currentBackStackEntry?.lifecycle?.currentState)
            composeRule.onNodeWithTag("keywords_loading").assertExists()
            composeRule.onNodeWithTag("keywords_list").assertDoesNotExist()

            // After slide-in and crossfade settle: empty texts and counts appear once and indicator is gone.
            repeat(30) {
                composeRule.mainClock.advanceTimeBy(100L)
                composeRule.mainClock.advanceTimeByFrame()
            }
            composeRule.onNodeWithTag("keywords_loading").assertDoesNotExist()
            composeRule.onNodeWithTag("keywords_list").assertExists()
            composeRule.onNodeWithText(string(R.string.keywords_no_suggestions)).assertExists()
            composeRule.onNodeWithText(string(R.string.keywords_no_keywords)).assertExists()
            composeRule.onNodeWithTag("keywords_aliases_toggle").assert(hasText("0"))
            composeRule.onNodeWithTag("keywords_dismissed_toggle").assert(hasText("0"))
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test fun loadingStaysUntilBothSlideAndDataFinishAndBackWorks() {
        var state by mutableStateOf(KeywordsUiState(loading = true))
        var backClicks = 0
        composeRule.mainClock.autoAdvance = false
        try {
            val nav = mountNavHost(stateProvider = { state }, onNavigateBack = { backClicks++ })
            composeRule.runOnUiThread { nav.navigate("keywords") }
            repeat(25) {
                composeRule.mainClock.advanceTimeBy(100L)
                composeRule.mainClock.advanceTimeByFrame()
            }
            // Slide-in has finished, but data is still loading.
            composeRule.onNodeWithTag("keywords_loading").assertExists()
            composeRule.onNodeWithTag("keywords_list").assertDoesNotExist()

            composeRule.onNodeWithContentDescription(string(R.string.common_back)).performClick()
            composeRule.mainClock.advanceTimeByFrame()
            assertEquals(1, backClicks)

            // Data arrives: content fades in once.
            state = KeywordsUiState(loading = false, keywords = twoKeywords)
            repeat(15) {
                composeRule.mainClock.advanceTimeBy(100L)
                composeRule.mainClock.advanceTimeByFrame()
            }
            composeRule.onNodeWithTag("keywords_loading").assertDoesNotExist()
            composeRule.onNodeWithTag("keywords_list").assertExists()
            composeRule.onNodeWithText("Kotlin").assertExists()
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test fun popBackAfterLoadDoesNotShowLoading() {
        composeRule.mainClock.autoAdvance = false
        try {
            val nav = mountNavHost(stateProvider = { KeywordsUiState(loading = false, keywords = twoKeywords) })
            composeRule.runOnUiThread { nav.navigate("keywords") }
            repeat(30) {
                composeRule.mainClock.advanceTimeBy(100L)
                composeRule.mainClock.advanceTimeByFrame()
            }
            composeRule.onNodeWithTag("keywords_list").assertExists()
            composeRule.onNodeWithTag("keywords_loading").assertDoesNotExist()

            // Start popping back: exit transition runs, loading indicator must stay absent.
            composeRule.runOnUiThread { nav.popBackStack() }
            composeRule.mainClock.advanceTimeBy(100L)
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.onNodeWithTag("keywords_loading").assertDoesNotExist()
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test fun restorationAfterLoadDoesNotBringBackLoading() {
        val restoration = StateRestorationTester(composeRule)
        composeRule.mainClock.autoAdvance = false
        try {
            restoration.setContent {
                TidiloTheme(blurEnabled = false, dynamicColor = false) {
                    AnimatedVisibility(visible = true) {
                        CompositionLocalProvider(LocalNavAnimatedScope provides this) {
                            KeywordsContent(KeywordsUiState(loading = false, keywords = twoKeywords), {}, KeywordsActions())
                        }
                    }
                }
            }
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.onNodeWithTag("keywords_list").assertExists()
            composeRule.onNodeWithTag("keywords_loading").assertDoesNotExist()

            restoration.emulateSavedInstanceStateRestore()
            composeRule.mainClock.advanceTimeByFrame()

            composeRule.onNodeWithTag("keywords_list").assertExists()
            composeRule.onNodeWithTag("keywords_loading").assertDoesNotExist()
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    private fun imeVisible() =
        ViewCompat.getRootWindowInsets(composeRule.activity.window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true

    private fun imeBottom() =
        requireNotNull(ViewCompat.getRootWindowInsets(composeRule.activity.window.decorView))
            .getInsets(WindowInsetsCompat.Type.ime()).bottom
}
