package me.bubblespark.tidilo.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onNodeWithTag
import androidx.paging.LoadState
import androidx.paging.LoadStates
import androidx.paging.PagingDataEvent
import androidx.paging.PagingDataPresenter
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.data.db.BookmarkCollectionCrossRef
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.CollectionEntity
import me.bubblespark.tidilo.ui.screens.library.BookmarkItem
import me.bubblespark.tidilo.ui.screens.library.LibraryFilterMode
import me.bubblespark.tidilo.ui.screens.library.LibraryScreen
import me.bubblespark.tidilo.ui.screens.library.LibraryViewMode
import me.bubblespark.tidilo.ui.screens.library.LibraryViewModel
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Back from Detail shows the bookmark the user left, beyond the initial load, after Detail wrote to it.
 * Library leaves the composition and comes back with its saved state, as under the app's NavHost.
 */
class LibraryDetailReturnPositionTest {
    @get:Rule val composeRule = createComposeRule()

    @Test fun newestListKeepsADeepPositionAcrossADetailWrite(): Unit = runBlocking {
        // Past maxSize (150), so the loaded window has dropped its front pages.
        returnsTo(count = 260, target = 200, mode = LibraryFilterMode.NEWEST_FIRST, viewMode = LibraryViewMode.LIST,
            tag = "library_row_return-200", like = true)
    }

    @Test fun collectionGridKeepsAPositionBeyondTheInitialLoad(): Unit = runBlocking {
        returnsTo(count = 100, target = 80, mode = LibraryFilterMode.COLLECTION, viewMode = LibraryViewMode.GRID,
            tag = "library_card_return-80", like = false)
    }

    private suspend fun returnsTo(count: Int, target: Int, mode: LibraryFilterMode, viewMode: LibraryViewMode, tag: String, like: Boolean) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val now = System.currentTimeMillis()
        val collectionId = "return-collection".takeIf { mode == LibraryFilterMode.COLLECTION }
        val library = withContext(Dispatchers.IO) {
            InMemoryLibrary(context).also { library ->
                library.awaitReady()
                val db = library.db
                db.withTransaction {
                    db.bookmarkDao().insertAll(List(count) { i ->
                        BookmarkEntity("return-$i", "Return item $i", "https://return.invalid/$i", "Summary",
                            createdAt = now - i, updatedAt = now)
                    })
                    if (collectionId != null) {
                        db.collectionDao().insert(CollectionEntity(collectionId, "Return", "", "folder", null, 0, 1, 1))
                        repeat(count) { db.collectionDao().insertMembership(BookmarkCollectionCrossRef("return-$it", collectionId)) }
                    }
                }
            }
        }
        val watchScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val oldPrivateVisible = AppConfig.isPrivateContentVisible.value
        try {
            val model = library.viewModel()
            composeRule.runOnUiThread {
                // The fixture ViewModel shows Private content; the screen's window key reads the app-wide flag.
                AppConfig.setPrivateContentVisible(true)
                model.setFilterMode(mode)
                collectionId?.let(model::selectCollectionFilter)
                model.setViewMode(viewMode)
            }
            var shown by mutableStateOf(true)
            composeRule.setContent {
                val holder = rememberSaveableStateHolder()
                ViewportBox(360, 780, 1f) {
                    TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) {
                        if (shown) holder.SaveableStateProvider("library") { LibraryScreen(viewModel = model) }
                    }
                }
            }
            // Step by key: before the fix, a dropped front page shifts every index.
            for (step in (10 until target step 10) + target) scrollToBookmark("return-$step")
            composeRule.onNodeWithTag(tag, useUnmergedTree = true).assertIsDisplayed()
            val generations = watchGenerations(model, mode, collectionId, watchScope)
            // The watcher runs off the UI thread; count the pre-write generation before the write.
            composeRule.waitUntil(10_000) { generations.value.first > 0 }

            composeRule.runOnUiThread { shown = false }
            composeRule.waitForIdle()
            val before = generations.value.first
            // Detail's writes: the view record, and a Like when [like] is set.
            withContext(Dispatchers.IO) {
                library.db.withTransaction {
                    library.db.bookmarkDao().touch("return-$target", now + 1)
                    if (like) library.db.bookmarkDao().toggleLike("return-$target", now + 1)
                }
            }
            // The detached loader has loaded the post-write generation, which the return replays.
            composeRule.waitUntil(10_000) {
                val (generation, states) = generations.value
                generation > before && states?.refresh is LoadState.NotLoading
            }
            composeRule.runOnUiThread { shown = true }

            runCatching {
                composeRule.waitUntil(10_000) {
                    composeRule.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
            }.onFailure { throw AssertionError("$tag is gone after the return; shown: ${shownPlates()}", it) }
            val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode()
            val viewport = composeRule.onNodeWithTag(VIEWPORT_TAG).fetchSemanticsNode().boundsInRoot
            // The bookmark scrolled to the top stays in the top third, not merely somewhere on screen.
            assertTrue("$tag at ${node.boundsInRoot.top} of ${viewport.height}",
                node.boundsInRoot.top - viewport.top < viewport.height / 3)
        } finally {
            composeRule.runOnUiThread { AppConfig.setPrivateContentVisible(oldPrivateVisible) }
            watchScope.cancel()
            library.close()
        }
    }

    /** Counts the window's generations and the load state of the latest, without sending viewport hints. */
    private fun watchGenerations(
        model: LibraryViewModel,
        mode: LibraryFilterMode,
        collectionId: String?,
        scope: CoroutineScope
    ): MutableStateFlow<Pair<Int, LoadStates?>> {
        // The key matches the composed window, so this returns that session instead of opening another.
        val includeRss = mode == LibraryFilterMode.NEWEST_FIRST && model.includeRssInNewestFirst.value
        val pages = model.libraryPages(mode, null, null, AppConfig.isPrivateContentVisible.value, collectionId, includeRss)
        check(pages.isActive) { "watched a window the screen does not show" }
        val generations = MutableStateFlow(0 to (null as LoadStates?))
        scope.launch {
            pages.flow.collectLatest { data ->
                val generation = generations.value.first + 1
                generations.value = generation to null
                val presenter = object : PagingDataPresenter<BookmarkItem>(EmptyCoroutineContext) {
                    override suspend fun presentPagingDataEvent(event: PagingDataEvent<BookmarkItem>) = Unit
                }
                launch { presenter.loadStateFlow.collect { generations.value = generation to it?.source } }
                presenter.collectFrom(data)
            }
        }
        return generations
    }

    private fun shownPlates() = composeRule.onAllNodes(SemanticsMatcher("plate") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("library_") == true
    }, useUnmergedTree = true).fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] }

    /** Scrolls the lazy layout that holds [id]; Library composes other scrollable nodes too. */
    private fun scrollToBookmark(id: String) {
        fun target() = composeRule.onAllNodes(hasScrollToIndexAction(), useUnmergedTree = true).fetchSemanticsNodes()
            .firstNotNullOfOrNull { node ->
                node.config.getOrNull(SemanticsProperties.IndexForKey)?.invoke(id)?.takeIf { it >= 0 }?.let { node to it }
            }
        composeRule.waitUntil(10_000) { target() != null }
        val (list, index) = requireNotNull(target())
        composeRule.runOnUiThread { list.config[SemanticsActions.ScrollToIndex].action?.invoke(index) }
        composeRule.waitForIdle()
    }
}
