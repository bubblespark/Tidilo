package me.bubblespark.tidilo.data

import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onRoot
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
import me.bubblespark.tidilo.ui.components.CacheVisualSource
import java.util.concurrent.atomic.AtomicInteger
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.runtime.remember
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import me.bubblespark.tidilo.R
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** A `NavHost` wrapped like the app's, with fixture images and time stepped by frame. */
abstract class PlateTransitionHost {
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

    private fun item(id: String, image: Boolean) = BookmarkItem(
        id, "Title of $id", "https://$domain/$id",
        // c is long enough to push its related row below the screen.
        if (id == "c") "Long summary. ".repeat(250) else "Summary of $id", Tag.createEmpty(),
        createdAt = System.currentTimeMillis() - 86_400_000,
        ogImageUrl = if (image) "https://$domain/wide-$id.png" else null
    )

    private class FakeStore(items: List<BookmarkItem>) : LibraryStore {
        override val isInitialized = MutableStateFlow(true)
        override val initializationFailure = MutableStateFlow<Throwable?>(null)
        override val selection = unusedSelectionStore()
        private val items = MutableStateFlow(items)
        private val done = LoadStates(LoadState.NotLoading(true), LoadState.NotLoading(true), LoadState.NotLoading(true))
        override fun retryInitialization() = Unit
        override fun pagedBookmarks(domain: String?, showPrivate: Boolean, source: BookmarkSource, rssFeedId: String?): Flow<PagingData<BookmarkItem>> =
            // b, c and d are reached only from the related rows.
            items.map { list -> PagingData.from(list.filter { it.id in setOf("a", "p") }, done) }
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
        /**
         * a - b - c - d: each lists its neighbors, so b's and c's rows also hold the card of the Detail they opened from.
         * a lists p too, so b's card is not row-wide.
         */
        override fun observeRelated(id: String, showPrivate: Boolean) = items.map { list ->
            val neighbors = when (id) { "a" -> listOf("b", "p"); "c" -> listOf("b", "d"); "b" -> listOf("a", "c"); else -> emptyList() }
            list.filter { it.id in neighbors }.map { RelatedBookmark(it, RelatedReason.SameSite) }
        }
        override fun observeTagCounts(selected: Set<String>, showPrivate: Boolean, kind: TagKind) = flowOf(emptyList<TagCount>())
        override fun observeEntityLibrary() = flowOf(emptyMap<String, String>())
        override suspend fun toggleLike(id: String, surface: EngagementSurface) = Unit
        override suspend fun recordBrowserOpen(id: String, surface: EngagementSurface) = Unit
        override suspend fun recordDetailView(id: String, surface: EngagementSurface) = Unit
        override suspend fun recordSummaryPeek(id: String, surface: EngagementSurface) = Unit
        override suspend fun saveNote(id: String, note: String) = Unit
        override suspend fun updateBookmarkTags(id: String, tag: Tag, isPrivate: Boolean, replacements: Map<String, String>) = Unit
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

    protected fun show(reducedMotion: Boolean = false) {
        val store = FakeStore(listOf(item("a", image = true), item("p", image = false), item("b", image = true), item("c", image = true), item("d", image = true)))
        lateinit var model: LibraryViewModel
        composeRule.runOnUiThread { model = LibraryViewModel(store, SavedStateHandle(), MutableStateFlow(true), modelScope) }
        composeRule.setContent {
            TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) {
                val visuals = caches.source
                CompositionLocalProvider(LocalCacheVisualSource provides remember(visuals) { CountingPalettes(visuals) }) {
                val nav = rememberNavController()
                // The same page transitions TidiloNavGraph uses between plate screens and Detail.
                val plate = PlateNavTransitions(MaterialTheme.motionScheme.defaultEffectsSpec(), reducedMotion)
                PlateTransitionLayout(reducedMotion = reducedMotion) { hostModifier ->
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

    /** Counts finished hero palette lookups, so a test can wait for the palette instead of sleeping. */
    protected val paletteLookups = AtomicInteger()

    private inner class CountingPalettes(private val base: CacheVisualSource) : CacheVisualSource by base {
        override suspend fun getDetailHeroPalette(domain: String, imageKey: String?, bitmap: ImageBitmap) =
            base.getDetailHeroPalette(domain, imageKey, bitmap).also { paletteLookups.incrementAndGet() }
    }

    protected fun nodes(matcher: SemanticsMatcher): List<SemanticsNode> =
        composeRule.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes()
    protected fun await(matcher: SemanticsMatcher): SemanticsNode {
        composeRule.waitUntil(8_000) { nodes(matcher).isNotEmpty() }
        return nodes(matcher).first()
    }
    protected fun awaitAbsent(matcher: SemanticsMatcher) = composeRule.waitUntil(8_000) { nodes(matcher).isEmpty() }
    protected val hero = hasTestTag("detail_hero")
    protected fun card(id: String) = hasTestTag("library_card_$id")
    protected fun rootWidth() = composeRule.activity.window.decorView.width.toFloat()
    protected fun heroWidth(): Float? = nodes(hero).firstOrNull()?.boundsInRoot?.width
    protected fun active() = scope?.isTransitionActive == true

    protected fun relatedCard(id: String) = hasTestTag("related_card_$id")

    protected fun tap(id: String, target: SemanticsMatcher = card(id)) {
        val node = await(target)
        composeRule.runOnUiThread { check(node.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true) }
    }
    protected fun back() = composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }

    /** Steps up to [frames] frames, returning every hero width seen while a shared transition ran. */
    protected fun stepAndSample(frames: Int = 60): List<Float> {
        val widths = mutableListOf<Float>()
        repeat(frames) {
            composeRule.mainClock.advanceTimeByFrame()
            if (active()) heroWidth()?.let { widths += it }
        }
        return widths
    }

    protected fun settle() {
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        composeRule.waitUntil(8_000) { !active() }
    }

    protected fun openSettled(id: String, target: SemanticsMatcher = card(id)) {
        tap(id, target)
        await(hero)
        composeRule.waitUntil(8_000) { !active() && heroWidth()?.let { it > rootWidth() * 0.95f } == true }
    }

    protected fun assertMorphed(widths: List<Float>, small: Float, large: Float) =
        assertTrue("hero widths during the transition $widths, card $small, full $large",
            widths.any { it > small + 1f && it < large - 1f })
}

/**
 * Library plate ↔ Detail hero (§7.2) under a `NavHost` wrapped like the app's: the morph on open and Back,
 * predictive back cancel/commit, an interrupted open, and the crossfade-only cases. Time is stepped by frame.
 */
class PlateTransitionTest : PlateTransitionHost() {
    @Test fun openMorphsPlateIntoHeroAndBackReturnsIt() {
        show()
        val cardWidth = await(card("a")).boundsInRoot.width
        composeRule.mainClock.autoAdvance = false
        tap("a")
        assertMorphed(stepAndSample(), cardWidth, rootWidth())
        settle()
        await(hero)

        composeRule.mainClock.autoAdvance = false
        back()
        assertMorphed(stepAndSample(), cardWidth, rootWidth())
        settle()
        awaitAbsent(hero)
        await(card("a"))
    }

    @Test fun backButtonDrawsAboveHeroDuringOpen() {
        show()
        await(card("a"))
        composeRule.mainClock.autoAdvance = false
        tap("a")
        // Step to the last frames of the morph, where the full-width hero covers Detail's top-left corner.
        var sampled = false
        repeat(60) {
            composeRule.mainClock.advanceTimeByFrame()
            val back = nodes(hasTestTag("detail_back")).firstOrNull()
            if (!sampled && active() && back != null && (heroWidth() ?: 0f) > rootWidth() * 0.95f) {
                sampled = true
                val center = back.boundsInRoot.center
                val pixel = composeRule.onRoot().captureToImage().toPixelMap()[center.x.toInt(), center.y.toInt()]
                // The hero fixture is pure green; the Back plate and its arrow are neutral.
                assertTrue("Back is hidden under the hero: $pixel", pixel.green - maxOf(pixel.red, pixel.blue) < 0.3f)
            }
        }
        assertTrue("no frame with an active transition and a full-width hero", sampled)
        settle()
    }

    @Test fun statusBarBandNeverDarkensWhileTheHeroPaletteFadesIn() {
        show()
        await(card("a"))
        val library = bandLuminance()
        val lookups = paletteLookups.get()
        composeRule.mainClock.autoAdvance = false
        tap("a")
        // The image and palette load off the main thread and resume on the paused composition clock, so
        // each poll steps one frame until the lookup lands; the edge fade starts after that.
        composeRule.waitUntil(8_000) {
            composeRule.mainClock.advanceTimeByFrame()
            paletteLookups.get() > lookups
        }
        // Ten samples, three frames apart, cover the 350 ms edge fade.
        val seen = (1..10).map {
            repeat(3) { composeRule.mainClock.advanceTimeByFrame() }
            bandLuminance()
        }
        settle()
        val settled = bandLuminance()
        val floor = minOf(settled, library) - 0.08f
        assertTrue("band luminance dipped to ${seen.min()} (library $library, settled $settled, seen $seen)", seen.all { it >= floor })
    }

    /** Luminance of the status-bar band's top-right corner, clear of the Back button. */
    private fun bandLuminance(): Float {
        val pixels = composeRule.onRoot().captureToImage().toPixelMap()
        return pixels[pixels.width - 20, 2].luminance()
    }

    @Test fun posterOpenFadesTheHeaderAndToolbarOnceWithThePage() {
        show()
        await(card("p"))
        val start = composeRule.onRoot().captureToImage().toPixelMap()
        tap("p")
        val backNode = await(hasTestTag("detail_back"))
        val deleteNode = await(hasContentDescription(composeRule.activity.getString(R.string.detail_action_delete)))
        settle()
        // Read once Library is gone: its card has the same title. The body fades only with the page.
        val titleNode = await(hasText("Title of p"))
        val final = composeRule.onRoot().captureToImage().toPixelMap()
        // The pixel in each node that changes most between Library and Detail tracks that node's fade.
        fun probe(node: SemanticsNode): Pair<Int, Int> {
            val b = node.boundsInRoot
            val candidates = (b.left.toInt() until b.right.toInt()).flatMap { x -> (b.top.toInt() until b.bottom.toInt()).map { y -> x to y } }
            return candidates.maxBy { (x, y) ->
                abs(final[x, y].red - start[x, y].red) + abs(final[x, y].green - start[x, y].green) + abs(final[x, y].blue - start[x, y].blue)
            }
        }
        val back = probe(backNode)
        val delete = probe(deleteNode)
        val title = probe(titleNode)
        back()
        settle()
        await(card("p"))

        composeRule.mainClock.autoAdvance = false
        tap("p")
        // The header's and toolbar's own fade starts one frame after the page's (child enter animation), so it is compared
        // with the page one frame earlier. A compounded fade would track page(k) × page(k - 1) instead.
        var compared = 0
        var previousPage = 0f
        // The page fade runs over the first dozen frames; ten consecutive frames keep the capture budget.
        repeat(10) {
            composeRule.mainClock.advanceTimeByFrame()
            val frame = composeRule.onRoot().captureToImage().toPixelMap()
            // Projection onto start → final in sRGB, where alpha blending is linear.
            fun progress(p: Pair<Int, Int>): Float {
                val (x, y) = p
                val from = start[x, y]
                val to = final[x, y]
                val now = frame[x, y]
                val d = floatArrayOf(to.red - from.red, to.green - from.green, to.blue - from.blue)
                val v = floatArrayOf(now.red - from.red, now.green - from.green, now.blue - from.blue)
                return (d[0] * v[0] + d[1] * v[1] + d[2] * v[2]) / (d[0] * d[0] + d[1] * d[1] + d[2] * d[2])
            }
            val page = progress(title)
            if (previousPage in 0.3f..0.8f) {
                compared++
                listOf("header" to back, "toolbar" to delete).forEach { (name, point) ->
                    val chrome = progress(point)
                    assertTrue("$name fade $chrome lags the page fade $previousPage", chrome >= previousPage - 0.05f)
                }
            }
            previousPage = page
        }
        assertTrue("no mid-fade frame sampled", compared > 0)
        settle()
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
        val mid = stepAndSample(10)
        assertTrue("hero follows the gesture: $mid", mid.any { it < rootWidth() - 1f })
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

    @Test fun gridListToggleOnlyCrossfades() {
        show()
        await(card("a"))
        composeRule.mainClock.autoAdvance = false
        val toggle = await(hasTestTag("library_view_toggle"))
        composeRule.runOnUiThread { check(toggle.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true) }
        var sawActive = false
        repeat(30) {
            composeRule.mainClock.advanceTimeByFrame()
            sawActive = sawActive || active()
        }
        assertFalse("outgoing and incoming plates must not share keys during the crossfade", sawActive)
        settle()
        await(hasTestTag("library_row_a"))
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

    @Test fun reducedMotionOnlyCrossfades() {
        show(reducedMotion = true)
        await(card("a"))
        composeRule.mainClock.autoAdvance = false
        tap("a")
        assertTrue(stepAndSample().isEmpty())
        assertFalse(active())
        settle()
        await(hero)
    }

    @Test fun posterCardOpensWithoutSharedHero() {
        show()
        await(card("p"))
        composeRule.mainClock.autoAdvance = false
        tap("p")
        var sawActive = false
        repeat(60) {
            composeRule.mainClock.advanceTimeByFrame()
            sawActive = sawActive || active()
        }
        assertFalse(sawActive)
        settle()
        awaitAbsent(card("p"))
    }
}

/** Related card ↔ next Detail hero, under the same host. */
class RelatedPlateTransitionTest : PlateTransitionHost() {
    /** Widths of every hero on screen for each frame of a running morph; two Details are on screen at once. */
    private fun sampleHeroes(): List<List<Float>> = buildList {
        repeat(60) {
            composeRule.mainClock.advanceTimeByFrame()
            if (active()) add(nodes(hero).map { it.boundsInRoot.width })
        }
    }

    /** Far smaller than the 0.9 scale a popped page shrinks to on its own. */
    private fun assertRelatedMorph(frames: List<List<Float>>, card: Float) =
        assertTrue("hero widths per frame $frames, card $card",
            frames.any { heroes -> heroes.any { it > card + 1f && it < rootWidth() * 0.8f } })

    @Test fun relatedPlateMorphsIntoTheNextHeroAndBack() {
        show()
        openSettled("a")
        val cardWidth = await(relatedCard("b")).boundsInRoot.width
        composeRule.mainClock.autoAdvance = false
        tap("b", relatedCard("b"))
        assertRelatedMorph(sampleHeroes(), cardWidth)
        settle()
        // Only b lists c.
        await(relatedCard("c"))

        composeRule.mainClock.autoAdvance = false
        back()
        assertRelatedMorph(sampleHeroes(), cardWidth)
        settle()
        awaitAbsent(relatedCard("c"))
        await(relatedCard("b"))
    }

    @Test fun theLeavingHeroNeverMorphsIntoItsOwnRelatedCard() {
        show()
        openSettled("a")
        openSettled("b", relatedCard("b"))
        await(relatedCard("c"))
        composeRule.mainClock.autoAdvance = false
        // c lists b too, so b's hero and a card for b are on screen together.
        tap("c", relatedCard("c"))
        val frames = sampleHeroes().filter { it.size == 2 }
        assertTrue("no frame with both heroes", frames.isNotEmpty())
        assertTrue("b's hero must stay full width: $frames", frames.all { it.max() > rootWidth() * 0.99f })
        settle()
    }

    @Test fun aRelatedCardOutsideTheViewportNeverMorphs() {
        show()
        openSettled("a")
        openSettled("b", relatedCard("b"))
        openSettled("c", relatedCard("c"))
        // Composed below the screen, as after a rotation that moved it there.
        assertTrue(await(relatedCard("d")).boundsInRoot.isEmpty)
        composeRule.mainClock.autoAdvance = false
        tap("d", relatedCard("d"))
        assertTrue("open", sampleHeroes().isEmpty())
        settle()
        awaitAbsent(relatedCard("d"))

        composeRule.mainClock.autoAdvance = false
        back()
        assertTrue("Back", sampleHeroes().isEmpty())
        settle()
        await(relatedCard("d"))
    }
}
