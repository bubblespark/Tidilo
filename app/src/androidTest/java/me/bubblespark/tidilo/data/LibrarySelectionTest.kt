package me.bubblespark.tidilo.data

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.rules.ActivityScenarioRule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.CollectionEntity
import me.bubblespark.tidilo.ui.screens.library.LibraryFilterMode
import me.bubblespark.tidilo.ui.screens.library.LibraryScreen
import me.bubblespark.tidilo.ui.screens.library.LibraryViewModel
import me.bubblespark.tidilo.ui.screens.library.SearchScreen
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private typealias SelectionRule = AndroidComposeTestRule<ActivityScenarioRule<ComponentActivity>, ComponentActivity>

@Composable
private fun Library(model: LibraryViewModel, onOpen: (String) -> Unit = {}) = TidiloTheme(dynamicColor = false, blurEnabled = false) {
    LibraryScreen(viewModel = model, onNavigateToDetail = onOpen)
}

private fun SelectionRule.await(tag: String) = onNodeWithTag(tag).also {
    waitUntil(8_000) { onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
}

private fun SelectionRule.awaitGone(tag: String) = waitUntil(8_000) { onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty() }

private fun SelectionRule.awaitCount(count: Int) {
    val text = activity.resources.getQuantityString(R.plurals.selection_count, count, count)
    waitUntil(8_000) { onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }
}

/** [ids] newest first on one site, all in collection "c"; the list opens on that site's drill-down. */
private fun SelectionRule.withLibrary(vararg ids: String, block: suspend (InMemoryLibrary, LibraryViewModel) -> Unit): Unit = runBlocking {
    val library = withContext(Dispatchers.IO) {
        InMemoryLibrary(activity.applicationContext).also { library ->
            library.awaitReady()
            library.db.bookmarkDao().insertAll(ids.mapIndexed { index, id ->
                BookmarkEntity(id, "Title $id", "https://site.invalid/$id", "Summary", createdAt = 1_000L - index, updatedAt = 1)
            })
            library.db.collectionDao().insert(CollectionEntity("c", "Shelf", "", "folder", null, 0, 1, 1))
            library.db.bookmarkSelectionDao().addMembers(ids.toList(), "c")
        }
    }
    try {
        val model = library.viewModel()
        runOnUiThread { model.setFilterMode(LibraryFilterMode.DOMAIN); model.selectDomainFilter("site.invalid") }
        block(library, model)
    } finally {
        library.close()
    }
}

/** Selecting bookmarks in Library, over an in-memory database. */
class LibrarySelectionTest {
    // Focus returns to buttons and cards only with keys or a screen reader; a touch moves it nowhere.
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>(ComposeUiTestConfig(inputMode = InputMode.Keyboard))
    private fun string(id: Int) = composeRule.activity.getString(id)

    @Test fun cardsToggleAndBackStaysInTheDrillDown() = composeRule.withLibrary("a", "b", "d") { _, model ->
        val opened = mutableListOf<String>()
        composeRule.setContent { Library(model) { opened += it } }
        composeRule.await("library_select").performClick()
        composeRule.awaitCount(0)
        composeRule.onNodeWithTag("selection_count").assertIsFocused()
        composeRule.onAllNodesWithTag("library_select").assertCountEquals(0)

        composeRule.onNodeWithTag("library_row_a").assertIsOff()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)).performClick()
        composeRule.onNodeWithTag("library_row_b").performTouchInput { longClick() }
        composeRule.awaitCount(2)
        composeRule.onNodeWithTag("library_row_b").assertIsOn()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, string(R.string.selection_selected)))
        composeRule.onNodeWithTag("library_row_d").assertIsOff()
        composeRule.onAllNodesWithTag("discover_peek_sheet").assertCountEquals(0)

        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.awaitGone("selection_panel")
        assertEquals("site.invalid", model.selectedDomainFilter.value)
        composeRule.await("library_select").assertIsFocused()
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
        assertEquals(null, model.selectedDomainFilter.value)
        assertEquals(emptyList<String>(), opened)
    }

    @Test fun selectFromPeekStartsWithThatCard() = composeRule.withLibrary("a", "b") { _, model ->
        composeRule.setContent { Library(model) }
        composeRule.await("library_row_b").performTouchInput { longClick() }
        composeRule.await("discover_peek_select").performClick()
        composeRule.awaitCount(1)
        composeRule.onNodeWithTag("library_row_b").assertIsOn()
        composeRule.onNodeWithTag("library_row_a").assertIsOff()
        composeRule.onNodeWithTag("selection_cancel").performClick()
        composeRule.awaitGone("selection_panel")
        composeRule.onNodeWithTag("library_row_b").assertIsFocused()
    }

    @Test fun navigationIsDisabledAndSelectAllIsForDrillDowns() = composeRule.withLibrary("a", "b") { _, model ->
        composeRule.setContent { Library(model) }
        composeRule.await("library_select").performClick()
        composeRule.await("selection_all").performClick()
        composeRule.awaitCount(2)
        composeRule.onNodeWithTag("selection_all").assertTextEquals(string(R.string.selection_deselect_all)).performClick()
        composeRule.awaitCount(0)
        composeRule.onNode(hasContentDescription(string(R.string.library_back_to_domains))).assertIsNotEnabled()
        composeRule.onNodeWithTag("library_view_toggle").assertIsEnabled()
        composeRule.onNodeWithTag("selection_cancel").performClick()

        composeRule.runOnUiThread { model.clearDomainFilter() }
        composeRule.awaitGone("library_select")
        composeRule.runOnUiThread { model.setFilterMode(LibraryFilterMode.NEWEST_FIRST) }
        composeRule.await("library_select").performClick()
        composeRule.await("selection_panel")
        composeRule.onAllNodesWithTag("selection_all").assertCountEquals(0)
        composeRule.onNodeWithTag("library_tab_RSS").assertIsNotEnabled()
        composeRule.onNode(hasContentDescription(string(R.string.navigation_open))).assertIsNotEnabled()
        composeRule.onNode(hasText(string(R.string.library_include_rss_chip))).assertIsNotEnabled()
    }

    @Test fun deleteMovesToTrashAndClosesThePanel() = composeRule.withLibrary("a", "b", "d") { library, model ->
        composeRule.setContent { Library(model) }
        composeRule.await("library_select").performClick()
        composeRule.await("library_row_a").performClick()
        composeRule.onNodeWithTag("library_row_d").performClick()
        composeRule.await("selection_delete").performClick()
        composeRule.await("selection_delete_confirm").performClick()
        composeRule.awaitGone("library_row_a")
        composeRule.awaitGone("selection_panel")
        composeRule.onNodeWithTag("library_row_b").assertExists()
        val trash = withContext(Dispatchers.IO) { withTimeout(5_000) { library.db.trashDao().observeTrash(true).first { it.size == 2 } } }
        assertEquals(listOf("a", "d"), trash.map { it.item.id })
    }

    @Test fun undoSitsAboveThePanelAndRestoresMemberships() = composeRule.withLibrary("a", "b") { library, model ->
        composeRule.runOnUiThread { model.setFilterMode(LibraryFilterMode.COLLECTION); model.selectCollectionFilter("c") }
        composeRule.setContent { Library(model) }
        composeRule.await("library_select").performClick()
        composeRule.await("library_row_a").performClick()
        composeRule.await("selection_remove").performClick()
        composeRule.awaitGone("library_row_a")
        composeRule.awaitCount(0)
        val undo = hasText(string(R.string.keywords_undo))
        composeRule.waitUntil(8_000) { composeRule.onAllNodes(undo).fetchSemanticsNodes().isNotEmpty() }
        fun assertClear() {
            val panel = composeRule.onAllNodesWithTag("selection_panel").fetchSemanticsNodes().singleOrNull()?.boundsInRoot ?: return
            val snackbar = composeRule.onNode(undo).fetchSemanticsNode().boundsInRoot
            assertTrue("$snackbar over $panel", snackbar.bottom <= panel.top)
        }
        assertClear()
        composeRule.mainClock.autoAdvance = false
        for (button in listOf("selection_cancel", "library_select")) {
            composeRule.onNodeWithTag(button).performClick()
            repeat(40) { composeRule.mainClock.advanceTimeByFrame(); assertClear() }
        }
        composeRule.mainClock.autoAdvance = true
        composeRule.onNode(undo).performClick()
        composeRule.await("library_row_a").assertIsOff()
        withContext(Dispatchers.IO) { assertEquals(listOf("c"), library.db.collectionDao().observeMembershipIds("a").first()) }
    }

    @Test fun collectionSheetsFollowTheSelection() = composeRule.withLibrary("a", "b") { library, model ->
        composeRule.setContent { Library(model) }
        suspend fun members(id: String, size: Int) = withContext(Dispatchers.IO) {
            withTimeout(5_000) { library.db.collectionDao().observeMembershipIds(id).first { it.size == size } }
        }
        fun openSheet() {
            composeRule.await("selection_collections").performClick()
            composeRule.waitUntil(8_000) { composeRule.onAllNodes(hasText("Shelf")).fetchSemanticsNodes().isNotEmpty() }
        }
        fun closed() = composeRule.waitUntil(8_000) {
            composeRule.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() && model.selection.state.value?.overlay == null &&
                !model.selection.busy.value
        }
        composeRule.await("library_select").performClick()
        composeRule.await("library_row_a").performClick()
        openSheet()
        composeRule.onNode(hasText("Shelf")).assertIsOn().performClick()
        assertEquals(emptyList<String>(), members("a", 0))
        composeRule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss)).onFirst().performSemanticsAction(SemanticsActions.Dismiss)
        closed()

        composeRule.onNodeWithTag("library_row_a").performClick()
        composeRule.onNodeWithTag("library_row_b").performClick()
        repeat(2) { round ->
            openSheet()
            composeRule.onNode(hasText("Shelf")).assertIsOn()
            composeRule.onNode(hasText(string(R.string.collection_new_action))).performClick()
            val name = hasSetTextAction() and hasText(string(R.string.collection_name_label))
            composeRule.waitUntil(8_000) { composeRule.onAllNodes(name).fetchSemanticsNodes().isNotEmpty() }
            composeRule.onNode(name).performTextInput("New $round")
            // A touch can miss: the keyboard may still be moving the sheet.
            composeRule.onNode(hasText(string(R.string.collection_create_action))).assertIsEnabled()
                .performSemanticsAction(SemanticsActions.OnClick)
            assertEquals(2 + round, members("b", 2 + round).size)
            closed()
        }
        assertEquals(emptyList<String>(), members("a", 0))
        val titles = withContext(Dispatchers.IO) { library.db.collectionDao().observeCollections(true).first().map { it.collection.title } }
        assertEquals(setOf("Shelf", "New 0", "New 1"), titles.toSet())
    }

    @Test fun lastCardClearsThePanel() = composeRule.withLibrary(*Array(30) { "n${it + 10}" }) { _, model ->
        composeRule.setContent { Library(model) }
        composeRule.await("library_select").performClick()
        composeRule.await("selection_panel")
        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(29)
        val card = composeRule.await("library_row_n39").fetchSemanticsNode().boundsInRoot
        val panel = composeRule.onNodeWithTag("selection_panel").fetchSemanticsNode().boundsInRoot
        assertTrue("$card under $panel", card.bottom <= panel.top + 1f)
    }
}

/** Selecting search results. What ends with the query is in LibraryViewModelTest. */
class SearchSelectionTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>(ComposeUiTestConfig(inputMode = InputMode.Keyboard))
    private fun string(id: Int) = composeRule.activity.getString(id)
    private fun card(id: String) = hasText("Title $id") and hasClickAction()

    private fun show(model: LibraryViewModel, onOpen: (String) -> Unit = {}) = composeRule.setContent {
        TidiloTheme(dynamicColor = false, blurEnabled = false) { SearchScreen(model, onNavigateToDetail = onOpen) }
    }

    @Test fun resultsToggleAndBackKeepsTheQuery() = composeRule.withLibrary("a", "b", "d") { _, model ->
        val opened = mutableListOf<String>()
        show(model) { opened += it }
        val input = hasSetTextAction()
        composeRule.waitUntil(8_000) { composeRule.onAllNodes(input).fetchSemanticsNodes().isNotEmpty() }
        composeRule.onAllNodesWithTag("search_select").assertCountEquals(0)
        composeRule.onNode(input).performTextInput("nothing")
        val empty = hasText(string(R.string.search_empty_title))
        composeRule.waitUntil(8_000) { composeRule.onAllNodes(empty).fetchSemanticsNodes().isNotEmpty() }
        composeRule.onAllNodesWithTag("search_select").assertCountEquals(0)
        composeRule.onNode(input).performTextReplacement("title")
        composeRule.await("search_select")
        val title = hasText("Title a") and !hasClickAction()
        val before = composeRule.onNode(title, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

        composeRule.onNodeWithTag("search_select").performClick()
        composeRule.awaitCount(0)
        composeRule.onNodeWithTag("selection_count").assertIsFocused()
        composeRule.onNode(input).assertIsNotFocused()
        composeRule.onAllNodesWithTag("search_select").assertCountEquals(0)
        composeRule.onAllNodes(hasContentDescription(string(R.string.bookmark_not_liked))).assertCountEquals(0)
        assertEquals(before, composeRule.onNode(title, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot)
        composeRule.onNode(hasContentDescription(string(R.string.common_back))).assertIsNotEnabled()

        composeRule.onNode(card("a")).assertIsOff().assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)).performClick()
        composeRule.onNode(card("b")).performTouchInput { longClick() }
        composeRule.awaitCount(2)
        composeRule.onNode(card("b")).assertIsOn()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, string(R.string.selection_selected)))
        composeRule.onNode(card("d")).assertIsOff()
        composeRule.onAllNodesWithTag("discover_peek_sheet").assertCountEquals(0)

        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.awaitGone("selection_panel")
        composeRule.await("search_select").assertIsFocused()
        assertEquals("title", model.searchQuery.value)
        assertEquals(emptyList<String>(), opened)
        composeRule.onNode(card("a")).performClick()
        composeRule.runOnIdle { assertEquals(listOf("a"), opened) }
    }

    @Test fun selectFromPeekStartsWithThatCard() = composeRule.withLibrary("a", "b") { _, model ->
        composeRule.runOnUiThread { model.onSearchQueryChanged("title") }
        show(model)
        composeRule.await("search_select")
        composeRule.onNode(card("b")).performTouchInput { longClick() }
        composeRule.await("discover_peek_select").performClick()
        composeRule.awaitCount(1)
        composeRule.onNode(card("b")).assertIsOn()
        composeRule.onNode(card("a")).assertIsOff()
        composeRule.onNodeWithTag("selection_cancel").performClick()
        composeRule.awaitGone("selection_panel")
        composeRule.onNode(card("b")).assertIsFocused()
    }

    @Test fun typingEndsTheSelectionAndKeepsTheInput() = composeRule.withLibrary("a", "b") { _, model ->
        composeRule.runOnUiThread { model.onSearchQueryChanged("title") }
        show(model)
        val input = composeRule.onNode(hasSetTextAction())
        for ((fromPeek, typed) in listOf(false to "titl", true to "tit")) {
            composeRule.await("search_select")
            if (fromPeek) {
                composeRule.onNode(card("b")).performTouchInput { longClick() }
                composeRule.await("discover_peek_select").performClick()
            } else composeRule.onNodeWithTag("search_select").performClick()
            composeRule.await("selection_panel")
            input.performClick()
            input.assertIsFocused().performTextReplacement(typed)
            composeRule.awaitGone("selection_panel")
            composeRule.await("search_select")
            composeRule.waitForIdle()
            input.assertIsFocused()
            // Losing focus would save what is typed so far.
            assertFalse(typed in model.searchHistory.value)
        }
    }

    @Test fun selectWaitsForTheResultsOfTheCurrentQuery() = composeRule.withLibrary("a", "b") { _, model ->
        composeRule.runOnUiThread { model.onSearchQueryChanged("title") }
        show(model)
        composeRule.await("search_select")
        composeRule.runOnUiThread { model.onSearchQueryChanged("title a") }
        // Until the new results are in, the cards are still those of "title".
        composeRule.waitUntil(8_000) {
            val shown = composeRule.onAllNodesWithTag("search_select").fetchSemanticsNodes().isNotEmpty()
            if (shown) assertTrue("Select for the last query's cards", model.searchGeneration.value.key.startsWith("title a/"))
            shown
        }
    }

    @Test fun selectAllCoversUnloadedResultsAndTheLastCardClearsThePanel() =
        composeRule.withLibrary(*Array(70) { "n${it + 10}" }) { _, model ->
            composeRule.runOnUiThread { model.onSearchQueryChanged("title") }
            show(model)
            composeRule.await("search_select").performClick()
            composeRule.await("selection_all").performClick()
            composeRule.awaitCount(70)
            composeRule.onNodeWithTag("selection_all").assertTextEquals(string(R.string.selection_deselect_all))
            val list = composeRule.onNode(hasScrollToIndexAction())
            val last = card("n79")
            // Results load page by page, so the end moves until the last page is in.
            composeRule.waitUntil(8_000) {
                list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 20_000f) }
                composeRule.onAllNodes(last).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()
            val card = composeRule.onNode(last).assertIsOn().fetchSemanticsNode().boundsInRoot
            val panel = composeRule.onNodeWithTag("selection_panel").fetchSemanticsNode().boundsInRoot
            assertTrue("$card under $panel", card.bottom <= panel.top + 1f)
        }
}

/** One Activity recreation while selecting; the Library ViewModel lives outside the Activity. */
class LibrarySelectionRecreationTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test fun recreationKeepsTheSelectionAndItsSheet() = composeRule.withLibrary("a", "b") { _, model ->
        fun render() = composeRule.activityRule.scenario.onActivity { it.setContent { Library(model) } }
        render()
        composeRule.await("library_select").performClick()
        composeRule.await("library_row_b").performClick()
        composeRule.await("selection_collections").performClick()
        val sheet = hasText(composeRule.activity.getString(R.string.collection_assign_title))
        fun awaitSheet() = composeRule.waitUntil(8_000) { composeRule.onAllNodes(sheet).fetchSemanticsNodes().isNotEmpty() }
        awaitSheet()
        composeRule.activityRule.scenario.recreate()
        render()
        awaitSheet()
        composeRule.await("library_row_b").assertIsOn()
        composeRule.awaitCount(1)
    }
}
