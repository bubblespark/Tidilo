package me.bubblespark.tidilo.data

import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.paging.LoadState
import androidx.paging.LoadStates
import androidx.paging.PagingData
import java.util.UUID
import me.bubblespark.tidilo.ui.components.LocalCacheVisualSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import me.bubblespark.tidilo.data.RelatedBookmark
import me.bubblespark.tidilo.data.RelatedReason
import me.bubblespark.tidilo.data.db.CollectionWithCount
import me.bubblespark.tidilo.data.db.RssFeedGroup
import me.bubblespark.tidilo.data.db.TagCount
import me.bubblespark.tidilo.data.db.TagKind
import me.bubblespark.tidilo.data.engagement.EngagementSurface
import me.bubblespark.tidilo.ui.navigation.LocalNavAnimatedScope
import me.bubblespark.tidilo.ui.navigation.LocalSharedTransitionScope
import me.bubblespark.tidilo.ui.navigation.PlateNavTransitions
import me.bubblespark.tidilo.ui.navigation.PlateTransitionLayout
import me.bubblespark.tidilo.ui.navigation.Screen
import me.bubblespark.tidilo.ui.screens.library.BookmarkDetailScreen
import me.bubblespark.tidilo.ui.screens.library.BookmarkItem
import me.bubblespark.tidilo.ui.screens.library.DomainGroupItem
import me.bubblespark.tidilo.ui.screens.library.LibraryFilterMode
import me.bubblespark.tidilo.ui.screens.library.LibraryScreen
import me.bubblespark.tidilo.ui.screens.library.LibraryStore
import me.bubblespark.tidilo.ui.screens.library.LibraryViewMode
import me.bubblespark.tidilo.ui.screens.library.LibraryViewModel
import me.bubblespark.tidilo.ui.screens.library.Tag
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Back and related Details while the Library plate and the Detail hero share an element (§7.2), under a `NavHost`
 * wrapped like the app's. Shared elements are on whatever the system animation setting is.
 */
class PlateTransitionTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>(
        // Device animation scale must not decide the outcome; the test steps time itself.
        config = ComposeUiTestConfig(effectContext = object : MotionDurationScale { override val scaleFactor = 1f })
    )
    private val domain = "${UUID.randomUUID().toString().take(8)}.example"
    private val modelScope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private lateinit var caches: TestMediaCache
    private var scope: SharedTransitionScope? = null

    @Before fun images() {
        // A wide image, so Detail shows its hero banner.
        caches = TestMediaCache(InstrumentationRegistry.getInstrumentation().targetContext, ogImage = { tinyPng(191, 100) })
    }

    @After fun restore() {
        modelScope.cancel()
        caches.close()
    }

    private fun item(id: String) = BookmarkItem(
        id, "Title of $id", "https://$domain/$id", "Summary of $id", Tag.createEmpty(),
        createdAt = System.currentTimeMillis() - 86_400_000,
        ogImageUrl = "https://$domain/wide-$id.png"
    )

    private class FakeStore(items: List<BookmarkItem>) : LibraryStore {
        override val isInitialized = MutableStateFlow(true)
        override val initializationFailure = MutableStateFlow<Throwable?>(null)
        override val selection = unusedSelectionStore()
        private val items = MutableStateFlow(items)
        private val done = LoadStates(LoadState.NotLoading(true), LoadState.NotLoading(true), LoadState.NotLoading(true))
        override fun retryInitialization() = Unit
        override fun pagedBookmarks(domain: String?, showPrivate: Boolean, source: BookmarkSource, rssFeedId: String?): Flow<PagingData<BookmarkItem>> =
            // b and c are reached only from the related rows.
            items.map { list -> PagingData.from(list.filter { it.id == "a" }, done) }
        override fun pagedCollectionBookmarks(collectionId: String, showPrivate: Boolean): Flow<PagingData<BookmarkItem>> = flowOf(PagingData.empty())
        override fun pagedSearchResults(query: String, showPrivate: Boolean): Flow<PagingData<BookmarkSearchResult>> = flowOf(PagingData.empty())
        override fun observeCount(query: String, domain: String?, showPrivate: Boolean, source: BookmarkSource, rssFeedId: String?) = items.map { it.size }
        override fun observeCollectionCount(collectionId: String, showPrivate: Boolean) = flowOf(0)
        override fun observeDomainGroups(showPrivate: Boolean) = flowOf(emptyList<DomainGroupItem>())
        override fun observeRssFeedGroups(showPrivate: Boolean) = flowOf(emptyList<RssFeedGroup>())
        override fun observeRssFeedCount() = flowOf(0)
        override fun observeCollections(showPrivate: Boolean) = flowOf(emptyList<CollectionWithCount>())
        override fun observeMembershipIds(bookmarkId: String) = flowOf(emptyList<String>())
        override fun observeBookmark(id: String) = items.map { list -> list.firstOrNull { it.id == id } }
        /** a - b - c: each lists its neighbors, so b's and c's rows also hold the card of the Detail they opened from. */
        override fun observeRelated(id: String, showPrivate: Boolean) = items.map { list ->
            val neighbors = if (id == "b") listOf("a", "c") else listOf("b")
            list.filter { it.id in neighbors }.map { RelatedBookmark(it, RelatedReason.SameSite) }
        }
        override fun observeTagCounts(selected: Set<String>, showPrivate: Boolean, kind: TagKind) = flowOf(emptyList<TagCount>())
        override fun observeEntityLibrary() = flowOf(emptyMap<String, String>())
        override suspend fun toggleLike(id: String, surface: EngagementSurface) = Unit
        override suspend fun recordBrowserOpen(id: String, surface: EngagementSurface) = Unit
        override suspend fun recordDetailView(id: String, surface: EngagementSurface) = Unit
        override suspend fun recordSummaryPeek(id: String, surface: EngagementSurface) = Unit
        override suspend fun saveNote(id: String, note: String) = Unit
        override suspend fun updateBookmarkTags(id: String, tag: Tag, isPrivate: Boolean, replacements: Map<String, String>, opened: List<String>) = Unit
        override suspend fun applyAiProposal(id: String, description: String?, category: String?, subcategory: String?,
            entities: List<String>?, pageTags: List<String>, added: List<String>, declined: List<String>) = true
        override suspend fun moveToTrash(id: String) = true
        override fun loadFilterMode() = LibraryFilterMode.NEWEST_FIRST
        override suspend fun saveFilterMode(mode: LibraryFilterMode) = Unit
        override fun loadViewMode() = LibraryViewMode.GRID
        override fun saveViewMode(mode: LibraryViewMode) = Unit
        override fun loadIncludeRssInNewestFirst() = false
        override fun saveIncludeRssInNewestFirst(include: Boolean) = Unit
        override suspend fun loadSearchHistory() = emptyList<String>()
        override suspend fun saveSearchHistory(history: List<String>) = Unit
        override suspend fun clearSearchHistory() = Unit
    }

    private fun show() {
        val store = FakeStore(listOf(item("a"), item("b"), item("c")))
        lateinit var model: LibraryViewModel
        composeRule.runOnUiThread { model = LibraryViewModel(store, SavedStateHandle(), MutableStateFlow(true), modelScope) }
        composeRule.setContent {
            TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) {
                CompositionLocalProvider(LocalCacheVisualSource provides caches.source) {
                val nav = rememberNavController()
                // The same page transitions TidiloNavGraph uses between plate screens and Detail.
                val plate = PlateNavTransitions(MaterialTheme.motionScheme.defaultEffectsSpec(), reducedMotion = false)
                PlateTransitionLayout(reducedMotion = false) { hostModifier ->
                    scope = LocalSharedTransitionScope.current
                    NavHost(nav, Screen.Library.route, hostModifier,
                        enterTransition = { plate.enter },
                        exitTransition = { plate.exit },
                        popEnterTransition = { plate.enter },
                        popExitTransition = { plate.popExit }
                    ) {
                        composable(Screen.Library.route) {
                            CompositionLocalProvider(LocalNavAnimatedScope provides this) {
                                LibraryScreen(
                                    viewModel = model,
                                    onNavigateToDetail = { nav.navigate(Screen.BookmarkDetail.createRoute(it)) { launchSingleTop = true } }
                                )
                            }
                        }
                        composable(
                            Screen.BookmarkDetail.route,
                            arguments = listOf(
                                navArgument("bookmarkId") { type = NavType.StringType },
                                navArgument("surface") { type = NavType.IntType; defaultValue = EngagementSurface.DETAIL.code },
                                navArgument("from") { type = NavType.StringType; nullable = true }
                            )
                        ) { entry ->
                            CompositionLocalProvider(LocalNavAnimatedScope provides this) {
                                val id = entry.arguments?.getString("bookmarkId").orEmpty()
                                BookmarkDetailScreen(
                                    bookmarkId = id,
                                    viewModel = model,
                                    openSurface = EngagementSurface.fromCode(entry.arguments!!.getInt("surface"))!!,
                                    openedFrom = entry.arguments?.getString("from"),
                                    onNavigateBack = { nav.popBackStack() },
                                    onNavigateToRelated = {
                                        nav.navigate(Screen.BookmarkDetail.createRoute(it, EngagementSurface.DETAIL_RELATED, from = id))
                                    }
                                )
                            }
                        }
                    }
                }
                }
            }
        }
    }

    private fun nodes(matcher: SemanticsMatcher): List<SemanticsNode> =
        composeRule.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes()
    private fun await(matcher: SemanticsMatcher): SemanticsNode {
        composeRule.waitUntil(8_000) { nodes(matcher).isNotEmpty() }
        return nodes(matcher).first()
    }
    private fun awaitAbsent(matcher: SemanticsMatcher) = composeRule.waitUntil(8_000) { nodes(matcher).isEmpty() }
    private val hero = hasTestTag("detail_hero")
    private fun card(id: String) = hasTestTag("library_card_$id")
    private fun rootWidth() = composeRule.activity.window.decorView.width.toFloat()
    private fun heroWidth(): Float? = nodes(hero).firstOrNull()?.boundsInRoot?.width
    private fun active() = scope?.isTransitionActive == true

    private fun relatedCard(id: String) = hasTestTag("related_card_$id")

    private fun tap(id: String, target: SemanticsMatcher = card(id)) {
        val node = await(target)
        composeRule.runOnUiThread { check(node.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true) }
    }
    private fun back() = composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }

    private fun settle() {
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        composeRule.waitUntil(8_000) { !active() }
    }

    private fun openSettled(id: String, target: SemanticsMatcher = card(id)) {
        tap(id, target)
        await(hero)
        composeRule.waitUntil(8_000) { !active() && heroWidth()?.let { it > rootWidth() * 0.95f } == true }
    }

    @Test fun predictiveBackCancelKeepsDetailAndCommitReturnsToCard() {
        show()
        openSettled("a")
        val dispatcher = composeRule.activity.onBackPressedDispatcher
        composeRule.mainClock.autoAdvance = false
        composeRule.runOnUiThread {
            dispatcher.dispatchOnBackStarted(BackEventCompat(10f, 800f, 0f, BackEventCompat.EDGE_LEFT))
            dispatcher.dispatchOnBackProgressed(BackEventCompat(200f, 800f, 0.5f, BackEventCompat.EDGE_LEFT))
        }
        repeat(10) { composeRule.mainClock.advanceTimeByFrame() }
        composeRule.runOnUiThread { dispatcher.dispatchOnBackCancelled() }
        settle()
        composeRule.waitUntil(8_000) { heroWidth()?.let { it > rootWidth() * 0.95f } == true }

        composeRule.runOnUiThread {
            dispatcher.dispatchOnBackStarted(BackEventCompat(10f, 800f, 0f, BackEventCompat.EDGE_LEFT))
            dispatcher.dispatchOnBackProgressed(BackEventCompat(200f, 800f, 0.5f, BackEventCompat.EDGE_LEFT))
            dispatcher.onBackPressed()
        }
        settle()
        awaitAbsent(hero)
        await(card("a"))
    }

    @Test fun backDuringOpenSettlesOnLibrary() {
        show()
        await(card("a"))
        composeRule.mainClock.autoAdvance = false
        tap("a")
        repeat(3) { composeRule.mainClock.advanceTimeByFrame() }
        back()
        settle()
        awaitAbsent(hero)
        await(card("a"))
    }

    @Test fun relatedDetailOpensAndBackReturns() {
        show()
        openSettled("a")
        assertFalse("only a card on screen is shared", await(relatedCard("b")).boundsInRoot.isEmpty)
        tap("b", relatedCard("b"))
        // Only b lists c.
        await(relatedCard("c"))
        settle()
        back()
        awaitAbsent(relatedCard("c"))
        settle()
        await(relatedCard("b"))
    }
}
