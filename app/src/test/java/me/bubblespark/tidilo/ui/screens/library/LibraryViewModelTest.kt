package me.bubblespark.tidilo.ui.screens.library

import androidx.lifecycle.SavedStateHandle
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.bubblespark.tidilo.data.BookmarkListFilter
import me.bubblespark.tidilo.data.BookmarkSearchResult
import me.bubblespark.tidilo.data.engagement.EngagementSurface
import me.bubblespark.tidilo.data.BookmarkSource
import me.bubblespark.tidilo.data.RelatedBookmark
import me.bubblespark.tidilo.data.RelatedReason
import me.bubblespark.tidilo.data.CollectionSort
import me.bubblespark.tidilo.data.db.CollectionEntity
import me.bubblespark.tidilo.data.db.CollectionWithCount
import me.bubblespark.tidilo.data.db.RssFeedEntity
import me.bubblespark.tidilo.data.db.RssFeedGroup
import me.bubblespark.tidilo.data.db.TagCount
import me.bubblespark.tidilo.data.db.TagKind
import me.bubblespark.tidilo.data.entitySkeletonKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import kotlin.coroutines.ContinuationInterceptor

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryViewModelTest {

    private class FakeLibraryStore : LibraryStore {
        override val isInitialized = MutableStateFlow(true)
        override val initializationFailure = MutableStateFlow<Throwable?>(null)
        override val selection = FakeSelectionStore()
        val domainGroups = MutableStateFlow<List<DomainGroupItem>>(emptyList())
        val rssGroups = MutableStateFlow<List<RssFeedGroup>>(emptyList())
        val collectionRows = MutableStateFlow<List<CollectionWithCount>>(emptyList())

        var pagedBookmarkCalls = 0
        /** The collection and the private-content visibility of each request. */
        val pagedCollectionCalls = mutableListOf<Pair<String, Boolean>>()
        val pagedSearchQueries = mutableListOf<String>()
        var filterModeWrites = 0
        var viewModeWrites = 0
        var historyWrites = 0
        var savedFilterMode: LibraryFilterMode? = null
        var savedHistory: List<String>? = null
        var storedHistory: List<String> = emptyList()
        var storedIncludeRss = false
        var savedIncludeRss: Boolean? = null
        var includeRssWrites = 0
        var tagSaveGate: CompletableDeferred<Unit>? = null
        var tagSaveFailure: Throwable? = null
        var tagSaveCalls = 0
        var likeFailure: Throwable? = null
        var engagementFailure: Throwable? = null

        override fun retryInitialization() = Unit
        var pagedFlow: Flow<PagingData<BookmarkItem>>? = null
        override fun pagedBookmarks(domain: String?, showPrivate: Boolean, source: BookmarkSource, rssFeedId: String?): Flow<PagingData<BookmarkItem>> {
            pagedBookmarkCalls++
            return pagedFlow ?: flowOf(PagingData.empty())
        }
        override fun pagedCollectionBookmarks(collectionId: String, showPrivate: Boolean): Flow<PagingData<BookmarkItem>> {
            pagedCollectionCalls += collectionId to showPrivate
            return flowOf(PagingData.empty())
        }
        override fun pagedSearchResults(query: String, showPrivate: Boolean): Flow<PagingData<BookmarkSearchResult>> {
            pagedSearchQueries += query
            return flowOf(PagingData.empty())
        }
        override fun observeCount(query: String, domain: String?, showPrivate: Boolean, source: BookmarkSource, rssFeedId: String?) = flowOf(0)
        override fun observeCollectionCount(collectionId: String, showPrivate: Boolean) = flowOf(0)
        override fun observeDomainGroups(showPrivate: Boolean) = domainGroups
        override fun observeRssFeedGroups(showPrivate: Boolean) = rssGroups
        val feedCount = MutableStateFlow(0)
        override fun observeRssFeedCount() = feedCount
        override fun observeCollections(showPrivate: Boolean) = collectionRows
        override fun observeMembershipIds(bookmarkId: String) = flowOf(emptyList<String>())
        override fun observeBookmark(id: String) = flowOf<BookmarkItem?>(null)
        override fun observeTagCounts(selected: Set<String>, showPrivate: Boolean, kind: TagKind) = flowOf(emptyList<TagCount>())
        override fun observeEntityLibrary() = flowOf(emptyMap<String, String>())
        var related: (Boolean) -> Flow<List<RelatedBookmark>> = { flowOf(emptyList()) }
        override fun observeRelated(id: String, showPrivate: Boolean) = related(showPrivate)
        override suspend fun toggleLike(id: String, surface: EngagementSurface) { likeFailure?.let { throw it } }
        override suspend fun recordBrowserOpen(id: String, surface: EngagementSurface) { engagementFailure?.let { throw it } }
        override suspend fun recordDetailView(id: String, surface: EngagementSurface) { engagementFailure?.let { throw it } }
        override suspend fun recordSummaryPeek(id: String, surface: EngagementSurface) { engagementFailure?.let { throw it } }
        override suspend fun saveNote(id: String, note: String) = Unit
        override suspend fun updateBookmarkTags(id: String, tag: Tag, isPrivate: Boolean, replacements: Map<String, String>, opened: List<String>) {
            tagSaveCalls++
            tagSaveGate?.await()
            tagSaveFailure?.let { throw it }
        }
        override suspend fun applyAiProposal(id: String, description: String?, category: String?, subcategory: String?,
            entities: List<String>?, pageTags: List<String>, added: List<String>, declined: List<String>) = true
        override suspend fun moveToTrash(id: String) = true
        override fun loadFilterMode() = LibraryFilterMode.NEWEST_FIRST
        override suspend fun saveFilterMode(mode: LibraryFilterMode) {
            filterModeWrites++
            savedFilterMode = mode
        }
        override fun loadViewMode() = LibraryViewMode.LIST
        override fun saveViewMode(mode: LibraryViewMode) { viewModeWrites++ }
        override fun loadIncludeRssInNewestFirst() = storedIncludeRss
        override fun saveIncludeRssInNewestFirst(include: Boolean) {
            includeRssWrites++
            savedIncludeRss = include
            storedIncludeRss = include
        }
        override suspend fun loadSearchHistory() = storedHistory
        override suspend fun saveSearchHistory(history: List<String>) {
            historyWrites++
            savedHistory = history
        }
        override suspend fun clearSearchHistory() = Unit
    }

    private class Fixture(
        val model: LibraryViewModel,
        val store: FakeLibraryStore,
        val visible: MutableStateFlow<Boolean>,
        val events: MutableList<LibraryEvent>,
        val sort: MutableStateFlow<CollectionSort>
    )

    private suspend fun TestScope.fixture(
        store: FakeLibraryStore = FakeLibraryStore(),
        block: suspend TestScope.(Fixture) -> Unit
    ) {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val modelScope = CoroutineScope(SupervisorJob() + dispatcher)
        val visible = MutableStateFlow(true)
        val sort = MutableStateFlow(CollectionSort.NEWEST)
        val model = LibraryViewModel(store, SavedStateHandle(), visible, modelScope, dispatcher, sort)
        val events = mutableListOf<LibraryEvent>()
        backgroundScope.launch(dispatcher) { model.events.collect { events += it } }
        runCurrent()
        try {
            block(Fixture(model, store, visible, events, sort))
        } finally {
            modelScope.cancel()
        }
    }

    private fun feed(id: String, title: String) = RssFeedGroup(RssFeedEntity(id = id, url = "https://$id.example/feed", title = title), 1)

    @Test fun verifyConstructorSupportsSavedStateFactory() {
        val constructors = LibraryViewModel::class.java.constructors
        assertTrue(
            "LibraryViewModel must expose public (SavedStateHandle) constructor",
            constructors.any { it.parameterTypes.contentEquals(arrayOf(SavedStateHandle::class.java)) }
        )
        assertFalse(
            "LibraryViewModel must not expose a zero-arg constructor",
            constructors.any { it.parameterTypes.isEmpty() }
        )
    }

    @Test fun selectionFilterMatchesEachList() = runTest {
        fixture { f ->
            fun filter(): BookmarkListFilter? {
                f.model.selection.start()
                runCurrent()
                return f.model.selection.state.value?.filter
            }
            assertEquals(BookmarkListFilter(showPrivate = true, source = BookmarkSource.MANUAL), filter())
            f.model.setIncludeRssInNewestFirst(true)
            f.visible.value = false
            assertEquals(BookmarkListFilter(showPrivate = false, source = BookmarkSource.ALL), filter())
            for (mode in listOf(LibraryFilterMode.DOMAIN, LibraryFilterMode.RSS, LibraryFilterMode.COLLECTION)) {
                f.model.setFilterMode(mode)
                assertNull(filter())
            }
            f.model.selectCollectionFilter("c")
            // A collection can hold RSS articles, which Select all must include.
            assertEquals(BookmarkListFilter(showPrivate = false, source = BookmarkSource.ALL, collectionId = "c"), filter())
            f.model.setFilterMode(LibraryFilterMode.DOMAIN)
            f.model.selectDomainFilter("d")
            assertEquals(BookmarkListFilter(showPrivate = false, source = BookmarkSource.MANUAL, domain = "d"), filter())
            f.model.setFilterMode(LibraryFilterMode.RSS)
            f.model.selectRssFeedFilter(feed("f", "Feed").feed)
            assertEquals(BookmarkListFilter(showPrivate = false, source = BookmarkSource.RSS, rssFeedId = "f"), filter())
        }
    }

    @Test fun searchSelectionFollowsTheTrimmedQuery() = runTest {
        fixture { f ->
            val selection = f.model.searchSelection
            selection.start("x")
            runCurrent()
            assertNull("a blank query has no results to select", selection.state.value)
            f.model.onSearchQueryChanged(" cat ")
            selection.start()
            f.model.selection.start()
            runCurrent()
            assertEquals(BookmarkListFilter(showPrivate = true, source = BookmarkSource.ALL, query = "cat"), selection.state.value?.filter)
            f.model.onSearchQueryChanged("cat  ")
            runCurrent()
            assertTrue("the same results keep the selection", selection.state.value != null)
            f.model.onSearchQueryChanged("cats")
            runCurrent()
            assertNull(selection.state.value)
            assertTrue("typing ended it, so the input keeps focus", selection.endedByListChange)
            assertTrue("Library's selection does not depend on the query", f.model.selection.state.value != null)
            selection.start()
            runCurrent()
            selection.end()
            assertFalse(selection.endedByListChange)
            selection.start()
            runCurrent()
            f.visible.value = false
            runCurrent()
            assertNull(selection.state.value)
        }
    }

    @Test fun rssSubscriptionCountFollowsStore() = runTest {
        fixture { f ->
            val seen = mutableListOf<Int?>()
            backgroundScope.launch(StandardTestDispatcher(testScheduler)) { f.model.rssSubscriptionCount.collect { seen += it } }
            runCurrent()
            f.store.feedCount.value = 2
            runCurrent()
            assertEquals(listOf(null, 0, 2), seen)
        }
    }

    @Test fun debouncedQuerySwitchesGenerationAfter250ms() = runTest {
        fixture { f ->
            backgroundScope.launch { f.model.searchGeneration.collect {} }
            runCurrent()
            f.model.onSearchQueryChanged("kotlin")
            runCurrent()
            advanceTimeBy(249)
            runCurrent()
            assertEquals(buildSearchQueryKey("", true), f.model.searchGeneration.value.key)
            advanceTimeBy(1)
            runCurrent()
            assertEquals(buildSearchQueryKey("kotlin", true), f.model.searchGeneration.value.key)
        }
    }

    @Test fun blankQueryCancelsPendingDebounce() = runTest {
        fixture { f ->
            backgroundScope.launch { f.model.searchGeneration.collect {} }
            runCurrent()
            f.model.onSearchQueryChanged("kotlin")
            runCurrent()
            advanceTimeBy(100)
            f.model.clearSearchQuery()
            runCurrent()
            advanceTimeBy(300)
            runCurrent()
            assertFalse("kotlin" in f.store.pagedSearchQueries)
            assertEquals(buildSearchQueryKey("", true), f.model.searchGeneration.value.key)
        }
    }

    @Test fun privateVisibilityChangeForcesNewGeneration() = runTest {
        fixture { f ->
            backgroundScope.launch { f.model.searchGeneration.collect {} }
            runCurrent()
            val before = f.store.pagedSearchQueries.size
            f.visible.value = false
            runCurrent()
            assertEquals(buildSearchQueryKey("", false), f.model.searchGeneration.value.key)
            assertEquals(before + 1, f.store.pagedSearchQueries.size)
        }
    }

    @Test fun updateQueryWithSelectedTagsKeepsWordsAndRecordsHistory() = runTest {
        fixture { f ->
            f.model.onSearchQueryChanged("compose　#AI old")
            f.model.updateQueryWithSelectedTags(setOf("Model"))
            runCurrent()
            assertEquals("compose old #Model", f.model.searchQuery.value)
            assertEquals("compose old #Model", f.model.searchHistory.value.first())
            assertEquals(listOf("compose old #Model"), f.store.savedHistory)
        }
    }

    @Test fun searchEntityReplacesTheWholeQuery() = runTest {
        fixture { f ->
            f.model.onSearchQueryChanged("compose old #AI")
            f.model.searchEntity("Model")
            runCurrent()
            assertEquals("#Model", f.model.searchQuery.value)
            assertEquals("#Model", f.model.searchHistory.value.first())
        }
    }

    @Test fun tagOfSeveralWordsIsOneTokenInTheQuery() = runTest {
        fixture { f ->
            f.model.onSearchQueryChanged("compose")
            f.model.updateQueryWithSelectedTags(linkedSetOf("Android Studio", "Raspberry\u00A0Pi\u3000 5", "C++"))
            runCurrent()
            val query = "compose #Android_Studio #Raspberry_Pi__5 #C++"
            assertEquals(query, f.model.searchQuery.value)
            assertEquals(query, f.model.searchHistory.value.first())
            val selected = f.model.getSelectedTagsFromCurrentQuery()
            assertEquals(listOf("androidstudio", "raspberrypi5", "c++"), selected.map(::entitySkeletonKey))
            f.model.updateQueryWithSelectedTags(selected)
            assertEquals(query, f.model.searchQuery.value)

            f.model.searchEntity("Android Studio")
            assertEquals("#Android_Studio", f.model.searchQuery.value)
        }
    }

    @Test fun addSearchHistoryDoesNotRewriteUnchangedHistory() = runTest {
        fixture { f ->
            f.model.addSearchHistory("kotlin")
            runCurrent()
            val writes = f.store.historyWrites
            f.model.addSearchHistory("kotlin")
            runCurrent()
            assertEquals(writes, f.store.historyWrites)
        }
    }

    @Test fun searchHistoryLoadsFromStoreOnInit() = runTest {
        val store = FakeLibraryStore().apply { storedHistory = listOf("a", "b") }
        fixture(store) { f ->
            runCurrent()
            assertEquals(listOf("a", "b"), f.model.searchHistory.value)
        }
    }

    @Test fun domainGroupsSortAsciiFirstThenJapaneseCollator() = runTest {
        fixture { f ->
            backgroundScope.launch { f.model.domainGroups.collect {} }
            f.store.domainGroups.value = listOf(
                DomainGroupItem("あ.jp", "あいう", 1),
                DomainGroupItem("b.com", "Beta", 1),
                DomainGroupItem("a.com", "alpha", 1)
            )
            runCurrent()
            assertEquals(listOf("a.com", "b.com", "あ.jp"), f.model.domainGroups.value.map { it.domain })
            assertFalse(f.model.domainGroupsLoading.value)
        }
    }

    @Test fun domainGroupsResortOnStoreReemission() = runTest {
        fixture { f ->
            backgroundScope.launch { f.model.domainGroups.collect {} }
            f.store.domainGroups.value = listOf(
                DomainGroupItem("あ.jp", "あいう", 1),
                DomainGroupItem("b.com", "Beta", 1),
                DomainGroupItem("a.com", "alpha", 1)
            )
            runCurrent()
            f.store.domainGroups.value = f.store.domainGroups.value.map {
                if (it.domain == "a.com") it.copy(displayName = "zeta") else it
            }
            runCurrent()
            assertEquals(listOf("b.com", "a.com", "あ.jp"), f.model.domainGroups.value.map { it.domain })
        }
    }

    @Test fun changingTheSortReordersCollectionsWithoutReloading() = runTest {
        fixture { f ->
            val states = mutableListOf<CollectionLibraryState>()
            fun row(id: String, count: Int) = CollectionWithCount(CollectionEntity(id, id, "", null, null, 0, 1, 1), count)
            f.store.collectionRows.value = listOf(row("few", 1), row("many", 5))
            backgroundScope.launch { f.model.collectionState.collect { states += it } }
            runCurrent()
            assertEquals(listOf("few", "many"), states.last().rows.map { it.collection.id })
            states.clear()
            f.sort.value = CollectionSort.COUNT
            runCurrent()
            val state = states.single()
            assertEquals(listOf("many", "few"), state.rows.map { it.collection.id })
            assertEquals(CollectionSort.COUNT, state.sort)
            assertFalse(state.loading)
        }
    }

    @Test fun rssFeedGroupsSortAsciiFirstThenCollatorThenId() = runTest {
        fixture { f ->
            backgroundScope.launch { f.model.rssFeedGroups.collect {} }
            f.store.rssGroups.value = listOf(feed("j", "日本語"), feed("b2", "Same"), feed("b1", "Same"), feed("a", "alpha"))
            runCurrent()
            assertEquals(listOf("a", "b1", "b2", "j"), f.model.rssFeedGroups.value.map { it.feed.id })
            assertFalse(f.model.rssFeedGroupsLoading.value)
        }
    }

    @Test fun toggleLikeFailureEmitsOneEvent() = runTest {
        fixture { f ->
            f.store.likeFailure = IOException("write")
            f.model.toggleLike("a", EngagementSurface.LIBRARY)
            runCurrent()
            assertEquals(listOf<LibraryEvent>(LibraryEvent.SaveFailed), f.events)
        }
    }

    @Test fun toggleLikeCancellationEmitsNothing() = runTest {
        fixture { f ->
            f.store.likeFailure = CancellationException("cancelled")
            f.model.toggleLike("a", EngagementSurface.LIBRARY)
            runCurrent()
            assertTrue(f.events.isEmpty())
        }
    }

    @Test fun recordBrowserOpenFailureEmitsNothing() = runTest {
        fixture { f ->
            f.store.engagementFailure = IOException("write")
            f.model.recordBrowserOpen("a", EngagementSurface.LIBRARY)
            runCurrent()
            assertTrue(f.events.isEmpty())
        }
    }

    @Test fun setFilterModeResetsSubFiltersAndPersists() = runTest {
        fixture { f ->
            f.model.selectDomainFilter("a.com")
            f.model.selectRssFeedFilter(RssFeedEntity(id = "r", url = "https://r.example/feed", title = "R"))
            f.model.selectCollectionFilter("c1")
            f.model.setFilterMode(LibraryFilterMode.RSS)
            runCurrent()
            assertNull(f.model.selectedDomainFilter.value)
            assertNull(f.model.selectedRssFeedFilter.value)
            assertNull(f.model.selectedCollectionId.value)
            assertEquals(LibraryFilterMode.RSS, f.store.savedFilterMode)
        }
    }

    @Test fun setFilterModeSameModeKeepsSubFilters() = runTest {
        fixture { f ->
            f.model.selectDomainFilter("a.com")
            f.model.setFilterMode(f.model.filterMode.value)
            runCurrent()
            assertEquals("a.com", f.model.selectedDomainFilter.value)
            assertEquals(0, f.store.filterModeWrites)
        }
    }

    @Test fun setViewModeSkipsRedundantWrites() = runTest {
        fixture { f ->
            f.model.setViewMode(LibraryViewMode.LIST)
            f.model.setViewMode(LibraryViewMode.LIST)
            assertEquals(0, f.store.viewModeWrites)
            f.model.setViewMode(LibraryViewMode.GRID)
            assertEquals(1, f.store.viewModeWrites)
        }
    }

    @Test fun detailReturnReusesSelectedWindow() = runTest {
        fixture { f ->
            val first = f.model.libraryPages(LibraryFilterMode.NEWEST_FIRST, null, null, true)
            f.model.retainLibraryPages(first)
            f.model.releaseLibraryPages(first)
            val returned = f.model.libraryPages(LibraryFilterMode.NEWEST_FIRST, null, null, true)
            assertSame("Detail return must reuse the loaded Pager window", first, returned)
            assertTrue(first.isActive)
        }
    }

    @Test fun outgoingWindowLivesUntilExitDisposal() = runTest {
        fixture { f ->
            val first = f.model.libraryPages(LibraryFilterMode.NEWEST_FIRST, null, null, true)
            f.model.retainLibraryPages(first)
            f.model.setFilterMode(LibraryFilterMode.RSS)
            assertTrue("Outgoing session must remain alive until exit disposal", first.isActive)
            f.model.releaseLibraryPages(first)
            assertFalse("Retired windows must release their cache", first.isActive)
            f.model.setFilterMode(LibraryFilterMode.NEWEST_FIRST)
            assertNotSame("Retired windows cannot be reused", first,
                f.model.libraryPages(LibraryFilterMode.NEWEST_FIRST, null, null, true))
        }
    }

    @Test fun rapidReturnRetainsReusedWindow() = runTest {
        fixture { f ->
            val restored = f.model.libraryPages(LibraryFilterMode.NEWEST_FIRST, null, null, true)
            f.model.retainLibraryPages(restored)
            f.model.setFilterMode(LibraryFilterMode.DOMAIN)
            f.model.selectDomainFilter("transition120.example")
            val intermediate = f.model.libraryPages(LibraryFilterMode.DOMAIN, "transition120.example", null, true)
            f.model.retainLibraryPages(intermediate)
            f.model.setFilterMode(LibraryFilterMode.NEWEST_FIRST)
            f.model.activateLibraryPages(restored)
            f.model.releaseLibraryPages(intermediate)
            assertFalse(intermediate.isActive)
            f.model.releaseLibraryPages(restored)
            assertSame("A-to-B-to-A must retain A across later detail navigation", restored,
                f.model.libraryPages(LibraryFilterMode.NEWEST_FIRST, null, null, true))
        }
    }

    @Test fun replacementWhileAbsentCancelsRetainedWindow() = runTest {
        fixture { f ->
            val retained = f.model.libraryPages(LibraryFilterMode.NEWEST_FIRST, null, null, true)
            f.model.retainLibraryPages(retained)
            f.model.releaseLibraryPages(retained)
            assertTrue(retained.isActive)
            f.model.libraryPages(LibraryFilterMode.NEWEST_FIRST, null, null, false)
            assertFalse("Replacement while the screen is absent must not leak the retained cache", retained.isActive)
        }
    }

    private class CountingSource(private val onLoad: () -> Unit) : PagingSource<Int, BookmarkItem>() {
        override suspend fun load(params: LoadParams<Int>): LoadResult<Int, BookmarkItem> {
            onLoad()
            return LoadResult.Page(emptyList(), prevKey = null, nextKey = null)
        }
        override fun getRefreshKey(state: PagingState<Int, BookmarkItem>): Int? = null
    }

    @Test fun detachedRetainedWindowKeepsLoadingNewGenerations() = runTest {
        // Opening Detail writes the bookmark, so Room invalidates the list while Library is out of composition.
        var loads = 0
        var source: CountingSource? = null
        val store = FakeLibraryStore().apply {
            pagedFlow = Pager(PagingConfig(pageSize = 10)) { CountingSource { loads++ }.also { source = it } }.flow
        }
        fixture(store) { f ->
            val pages = f.model.libraryPages(LibraryFilterMode.NEWEST_FIRST, null, null, true)
            f.model.retainLibraryPages(pages)
            f.model.releaseLibraryPages(pages)
            runCurrent()
            assertEquals("The detached window must load its pages", 1, loads)
            source!!.invalidate()
            runCurrent()
            assertEquals("A generation created while Detail is shown must load before the return", 2, loads)

            f.model.retainLibraryPages(pages)
            source!!.invalidate()
            runCurrent()
            assertEquals("Once the screen retains the window again, it does the loading", 2, loads)
        }
    }

    @Test fun pagesWaitForInitialization() = runTest {
        val store = FakeLibraryStore().apply { isInitialized.value = false }
        fixture(store) { f ->
            val pages = f.model.libraryPages(LibraryFilterMode.NEWEST_FIRST, null, null, true)
            backgroundScope.launch { pages.flow.collect {} }
            runCurrent()
            assertEquals(0, store.pagedBookmarkCalls)
            store.isInitialized.value = true
            runCurrent()
            assertEquals(1, store.pagedBookmarkCalls)
        }
    }

    @Test fun collectionModeUsesCollectionPaging() = runTest {
        fixture { f ->
            for (visible in listOf(false, true)) {
                val pages = f.model.libraryPages(LibraryFilterMode.COLLECTION, null, null, visible, collectionId = "c1")
                backgroundScope.launch { pages.flow.collect {} }
                runCurrent()
            }
            assertEquals("Private bookmarks are requested only while visible", listOf("c1" to false, "c1" to true), f.store.pagedCollectionCalls)
            assertEquals(0, f.store.pagedBookmarkCalls)
        }
    }

    @Test fun consecutiveLikeFailuresEachEmitAnEvent() = runTest {
        fixture { f ->
            f.store.likeFailure = IOException("write")
            f.model.toggleLike("a", EngagementSurface.LIBRARY)
            f.model.toggleLike("b", EngagementSurface.LIBRARY)
            runCurrent()
            assertEquals(listOf<LibraryEvent>(LibraryEvent.SaveFailed, LibraryEvent.SaveFailed), f.events)
        }
    }

    @Test fun releasedSupersededWindowIsCancelledEvenWhenItsKeyIsSelected() = runTest {
        fixture { f ->
            val stale = f.model.libraryPages(LibraryFilterMode.NEWEST_FIRST, null, null, true)
            f.model.retainLibraryPages(stale)
            f.model.setFilterMode(LibraryFilterMode.DOMAIN)
            f.model.selectDomainFilter("other.example")
            val other = f.model.libraryPages(LibraryFilterMode.DOMAIN, "other.example", null, true)
            f.model.retainLibraryPages(other)
            f.model.setFilterMode(LibraryFilterMode.NEWEST_FIRST)
            val fresh = f.model.libraryPages(LibraryFilterMode.NEWEST_FIRST, null, null, true)
            assertNotSame(stale, fresh)
            f.model.retainLibraryPages(fresh)
            f.model.releaseLibraryPages(stale)
            assertFalse("A superseded window must not keep its cache after its last release", stale.isActive)
            assertTrue(fresh.isActive)
        }
    }

    @Test fun commitBookmarkTagsReportsSavingThenSavedOnceAndConsumeClears() = runTest {
        val gate = CompletableDeferred<Unit>()
        val store = FakeLibraryStore().apply { tagSaveGate = gate }
        fixture(store) { f ->
            val tag = Tag("Tool", "Tech", listOf("Kotlin"))
            f.model.commitBookmarkTags("b1", tag, isPrivate = true, replacements = emptyMap(), opened = emptyList())
            assertEquals(TagSaveStatus.Saving, f.model.tagSaves.value["b1"])
            // A duplicate commit while Saving must be ignored.
            f.model.commitBookmarkTags("b1", tag, isPrivate = true, replacements = emptyMap(), opened = emptyList())
            runCurrent()
            assertEquals(1, store.tagSaveCalls)
            assertEquals(TagSaveStatus.Saving, f.model.tagSaves.value["b1"])

            gate.complete(Unit)
            runCurrent()
            assertEquals(TagSaveStatus.Saved, f.model.tagSaves.value["b1"])

            f.model.consumeTagSave("b1")
            assertNull(f.model.tagSaves.value["b1"])
        }
    }

    @Test fun commitBookmarkTagsFailureReportsFailedAndConsumeClears() = runTest {
        val store = FakeLibraryStore().apply { tagSaveFailure = IOException("disk error") }
        fixture(store) { f ->
            f.model.commitBookmarkTags("b1", Tag("Tool", "Tech", listOf("Kotlin")), isPrivate = true, replacements = emptyMap(), opened = emptyList())
            runCurrent()
            assertEquals(TagSaveStatus.Failed, f.model.tagSaves.value["b1"])

            f.model.consumeTagSave("b1")
            assertNull(f.model.tagSaves.value["b1"])
        }
    }

    @Test fun commitBookmarkTagsCancellationPropagatesWithoutFailedState() = runTest {
        val store = FakeLibraryStore().apply { tagSaveFailure = CancellationException("cancelled") }
        fixture(store) { f ->
            f.model.commitBookmarkTags("b1", Tag("Tool", "Tech", listOf("Kotlin")), isPrivate = true, replacements = emptyMap(), opened = emptyList())
            runCurrent()
            assertEquals(TagSaveStatus.Saving, f.model.tagSaves.value["b1"])
        }
    }

    @Test fun relatedFollowsPrivateVisibilityAndAFailureGivesNoneUntilItReloads() = runTest {
        fun related(id: String) = RelatedBookmark(BookmarkItem(id, id, "https://$id.example", "", Tag.createEmpty(), createdAt = 1), RelatedReason.SameSite)
        val store = FakeLibraryStore()
        fixture(store) { f ->
            store.related = { visible -> if (visible) flowOf(listOf(related("open"), related("private"))) else flow { throw IOException() } }
            val seen = mutableListOf<List<String>>()
            backgroundScope.launch(StandardTestDispatcher(testScheduler)) {
                f.model.relatedBookmarks("a").collect { rows -> seen += rows.map { it.item.id } }
            }
            runCurrent()
            f.visible.value = false
            runCurrent()
            f.visible.value = true
            runCurrent()
            assertEquals(listOf(listOf("open", "private"), emptyList(), listOf("open", "private")), seen)
        }
    }

    @Test fun relatedWorkRunsOnTheComputeDispatcher() = runTest {
        val main = StandardTestDispatcher(testScheduler)
        val compute = StandardTestDispatcher(testScheduler)
        var ranOn: Any? = null
        val store = FakeLibraryStore().apply {
            related = { flow { ranOn = currentCoroutineContext()[ContinuationInterceptor]; emit(emptyList()) } }
        }
        val modelScope = CoroutineScope(SupervisorJob() + main)
        try {
            val model = LibraryViewModel(store, SavedStateHandle(), MutableStateFlow(true), modelScope, compute)
            backgroundScope.launch(main) { model.relatedBookmarks("a").collect {} }
            runCurrent()
            assertSame(compute, ranOn)
        } finally {
            modelScope.cancel()
        }
    }

    @Test fun includeRssPersistsAcrossViewModelsAndFilterModes() = runTest {
        val store = FakeLibraryStore().apply { storedIncludeRss = false }
        fixture(store) { f ->
            assertFalse(f.model.includeRssInNewestFirst.value)
            f.model.setIncludeRssInNewestFirst(true)
            f.model.setIncludeRssInNewestFirst(true)
            assertEquals(1, store.includeRssWrites)
            assertEquals(true, store.savedIncludeRss)

            f.model.setFilterMode(LibraryFilterMode.RSS)
            f.model.setFilterMode(LibraryFilterMode.NEWEST_FIRST)
            runCurrent()
            assertTrue(f.model.includeRssInNewestFirst.value)

            val recreatedScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                val recreated = LibraryViewModel(store, SavedStateHandle(), f.visible, recreatedScope)
                assertTrue(recreated.includeRssInNewestFirst.value)
            } finally {
                recreatedScope.cancel()
            }
        }
    }
}
