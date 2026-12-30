package me.bubblespark.tidilo.data

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTextExactly
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import me.bubblespark.tidilo.data.discover.DiscoverPick
import me.bubblespark.tidilo.data.discover.DiscoverReason
import me.bubblespark.tidilo.data.discover.DiscoverShelf
import me.bubblespark.tidilo.data.discover.DiscoverSnapshot
import me.bubblespark.tidilo.data.discover.MapBubble
import me.bubblespark.tidilo.data.discover.OnThisDayPeriod
import me.bubblespark.tidilo.data.discover.RisingGroup
import me.bubblespark.tidilo.data.engagement.EngagementSurface
import me.bubblespark.tidilo.data.keywordmodel.KeywordRunCard
import me.bubblespark.tidilo.data.keywordmodel.KeywordRunPlace
import me.bubblespark.tidilo.data.keywordmodel.KeywordRuns
import me.bubblespark.tidilo.ui.components.LocalCacheVisualSource
import me.bubblespark.tidilo.ui.screens.discover.DiscoverScreen
import me.bubblespark.tidilo.ui.screens.discover.DiscoverSource
import me.bubblespark.tidilo.ui.screens.discover.DiscoverViewModel
import me.bubblespark.tidilo.ui.screens.library.BookmarkItem
import me.bubblespark.tidilo.ui.screens.library.Tag
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** The Discover screen from a fake source (no database). Cards and buttons are touched as a user would. */
class DiscoverShelvesTest {
    @get:Rule val composeRule = createComposeRule()
    private val domain = "${UUID.randomUUID().toString().take(8)}.example"
    private lateinit var caches: TestMediaCache

    @Before fun images() {
        caches = TestMediaCache(InstrumentationRegistry.getInstrumentation().targetContext, ogImage = { tinyPng(16, 9) })
    }

    @After fun restore() {
        caches.close()
    }

    private fun item(id: String) = BookmarkItem(
        id, "Title of $id", "https://$domain/$id", "", Tag.createEmpty(),
        createdAt = System.currentTimeMillis() - 40L * 86_400_000,
        ogImageUrl = "https://$domain/$id.png"
    )
    private fun pick(id: String, reason: DiscoverReason? = null) = DiscoverPick(item(id), reason)

    private fun fullSnapshot() = DiscoverSnapshot(
        day = 1, libraryCount = 120,
        hero = pick("hero", DiscoverReason.DormantNeverOpened(94)),
        onThisDay = listOf(pick("otd", DiscoverReason.OnThisDay(OnThisDayPeriod.ONE_YEAR))),
        sleepingGems = listOf(pick("gem", DiscoverReason.DormantNeverOpened(41))),
        rising = listOf(RisingGroup("AI", "ai", listOf(pick("rise", DiscoverReason.Rising(4))))),
        connection = pick("left", DiscoverReason.Connection("Rust")) to pick("right", DiscoverReason.Connection("Rust")),
        connectionEntity = "Rust",
        map = listOf(MapBubble("Kotlin", "kotlin", 1f))
    )

    private class FakeSource(snapshot: DiscoverSnapshot) : DiscoverSource {
        override val privateVisible = MutableStateFlow(true)
        val keywordCard = MutableStateFlow<KeywordRunCard?>(null)
        val keywordCalls = CopyOnWriteArrayList<String>()
        override val keywordRuns = object : KeywordRuns {
            override fun card(place: KeywordRunPlace) = keywordCard
            override suspend fun start() { keywordCalls += "start" }
            override suspend fun stop() { keywordCalls += "stop" }
            override suspend fun close(card: KeywordRunCard) { keywordCalls += "close $card" }
        }
        val snapshot = MutableStateFlow(snapshot)
        val justSaved = MutableStateFlow<List<BookmarkItem>>(emptyList())
        val freshRss = MutableStateFlow<List<DiscoverPick>>(emptyList())
        var deck: List<BookmarkItem> = emptyList()
        val flicks = CopyOnWriteArrayList<String>()
        val likes = CopyOnWriteArrayList<String>()
        override fun snapshot() = snapshot
        override fun justSaved() = justSaved
        override fun freshRss(refreshes: Flow<Unit>) = freshRss
        override fun bookmark(id: String) = freshRss.map { picks -> picks.firstOrNull { it.item.id == id }?.item }
        override fun bookmarks(ids: List<String>) = flowOf(deck.filter { it.id in ids })
        override fun processingTasks() = flowOf(emptyList<ImportTask>())
        override fun errorTasks() = flowOf(emptyList<ImportTask>())
        override suspend fun dealDeck() = deck
        override suspend fun recordImpression(bookmarkId: String, surface: EngagementSurface) = Unit
        override suspend fun recordDeckFlick(bookmarkId: String, surface: EngagementSurface) { flicks += bookmarkId }
        override suspend fun toggleLike(bookmarkId: String, surface: EngagementSurface): Boolean {
            likes += bookmarkId
            return true
        }
        override fun seenShelves(): Set<DiscoverShelf> = DiscoverShelf.entries.toSet()
        override fun saveSeenShelves(shelves: Set<DiscoverShelf>) = Unit
        override suspend fun peek(bookmarkId: String) = Unit
        override suspend fun snooze(bookmarkId: String) = Unit
        override suspend fun neverAgain(bookmarkId: String) = Unit
        override suspend fun unsuppress(bookmarkId: String) = Unit
        override suspend fun muteTopic(skeletonKey: String) = Unit
        override suspend fun unmuteTopic(skeletonKey: String) = Unit
        override suspend fun reDeal() = Unit
        override fun entranceDay() = 1L // the fixture day, so no entrance plays
        override fun saveEntranceDay(day: Long) = Unit
    }

    private class Calls {
        val opened = CopyOnWriteArrayList<Pair<String, DiscoverShelf>>()
        val entities = CopyOnWriteArrayList<String>()
        val saves = AtomicInteger()
        val guides = AtomicInteger()
        val browserMoves = AtomicInteger()
    }

    private fun show(source: FakeSource, calls: Calls = Calls()) = composeRule.setContent {
        TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) {
            CompositionLocalProvider(LocalCacheVisualSource provides caches.source) {
                DiscoverScreen(
                    onOpenNavigation = {},
                    onOpenBookmark = { id, shelf -> calls.opened += id to shelf },
                    onOpenEntity = { calls.entities += it },
                    onSaveUrl = { calls.saves.incrementAndGet() },
                    onRetryImport = {},
                    onOpenKeywordModel = { source.keywordCalls += "open" },
                    onOpenHowTo = { calls.guides.incrementAndGet() },
                    onMoveFromBrowser = { calls.browserMoves.incrementAndGet() },
                    viewModel = remember { DiscoverViewModel(source) }
                )
            }
        }
    }

    private fun card(id: String) = hasTestTag("discover_card_$id")

    private fun await(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        composeRule.waitUntil(matcher.description, 8_000) { composeRule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        return composeRule.onNode(matcher)
    }

    /** Scrolls the node to the middle of the list, where it can be touched, and returns it. */
    private fun find(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        // Stops as soon as the node is composed, which can still be below the edge of the screen.
        val list = await(hasTestTag("discover_list")).performScrollToNode(matcher)
        val target = await(matcher)
        fun middle(node: SemanticsNode) = node.positionInRoot.y + node.size.height / 2f
        val distance = middle(target.fetchSemanticsNode()) - middle(list.fetchSemanticsNode())
        list.performSemanticsAction(SemanticsActions.ScrollBy) { val _ = it(0f, distance) }
        return target
    }

    private fun clickButton(label: String) = find(hasClickAction() and hasText(label)).performClick()

    @Test fun emptyLibraryShowsTheWallAndSaveUrl() {
        val calls = Calls()
        val source = FakeSource(fullSnapshot().copy(libraryCount = 0, hero = null, onThisDay = emptyList(), sleepingGems = emptyList(),
            rising = emptyList(), connection = null, map = emptyList()))
        show(source, calls)
        await(hasTestTag("discover_empty"))
        clickButton("Save URL")
        clickButton("Move from a browser")
        clickButton("See how to use Tidilo")
        assertEquals(listOf(1, 1, 1), listOf(calls.saves.get(), calls.browserMoves.get(), calls.guides.get()))
    }

    /** A card's accessibility action is separate from its tap, so only a real touch shows that the tap works. */
    @Test fun everyShelfShowsItsCardsAndTheyOpen() {
        val calls = Calls()
        val source = FakeSource(fullSnapshot())
        source.justSaved.value = listOf(item("new"))
        source.deck = listOf(item("deck"))
        source.freshRss.value = listOf(pick("rss", DiscoverReason.RssExpiring(2)))
        show(source, calls)
        await(card("hero"))

        val cards = listOf(
            "hero" to DiscoverShelf.HERO, "otd" to DiscoverShelf.ON_THIS_DAY, "new" to DiscoverShelf.JUST_SAVED,
            "deck" to DiscoverShelf.DECK, "gem" to DiscoverShelf.SLEEPING_GEMS, "rise" to DiscoverShelf.RISING,
            "rss" to DiscoverShelf.FRESH_RSS, "left" to DiscoverShelf.CONNECTIONS
        )
        for ((id, shelf) in cards) {
            find(card(id)).performClick()
            // The deck card waits for a possible double tap (Like) before it opens.
            composeRule.waitUntil("the $shelf card opens", 5_000) { calls.opened.lastOrNull() == id to shelf }
        }
        assertEquals(cards, calls.opened.toList())

        val topics = listOf("AI" to hasTestTag("discover_rising_ai"), "Rust" to hasTextExactly("Rust"), "Kotlin" to hasTestTag("discover_map_kotlin"))
        for ((name, topic) in topics) {
            find(topic).performClick()
            composeRule.waitUntil("the topic $name opens", 5_000) { calls.entities.lastOrNull() == name }
        }
        assertEquals(topics.map { it.first }, calls.entities.toList())
    }

    @Test fun deckAdvancesLikesAndDealsAgain() {
        val source = FakeSource(fullSnapshot().copy(hero = null, onThisDay = emptyList()))
        source.deck = listOf(item("d0"), item("d1"), item("d2"))
        show(source)
        val next = hasTestTag("discover_deck_next")
        val deal = hasTestTag("discover_deck_deal")

        find(next)
        find(hasTestTag("discover_deck_like")).performClick()
        composeRule.waitUntil("Like is stored", 5_000) { source.likes.toList() == listOf("d0") }
        await(next).performClick()

        await(card("d1")).performTouchInput { swipeLeft() }

        await(card("d2"))
        await(next).performClick()
        source.deck = listOf(item("d3"))
        await(deal).performClick()

        await(card("d3"))
        await(next).performClick()
        await(deal)
        assertEquals(listOf("d0", "d1", "d2", "d3"), source.flicks.toList())
    }

    /** Shows each card and taps its buttons, which are then expected to be all it has. */
    private fun tapKeywordCards(vararg cards: Pair<KeywordRunCard, List<Pair<String, String>>>) {
        val source = FakeSource(fullSnapshot())
        source.deck = listOf(item("deck"))
        show(source)
        await(card("hero"))
        val labels = listOf("Start", "Stop", "Close", "Open Keyword model", "Don’t show again")
        for ((card, buttons) in cards) {
            source.keywordCard.value = card
            for ((label, call) in buttons) {
                clickButton(label)
                composeRule.waitUntil("$label on $card", 5_000) { source.keywordCalls.toList() == listOf(call) }
                source.keywordCalls.clear()
            }
            for (label in labels - buttons.map { it.first }.toSet()) composeRule.onNode(hasClickAction() and hasText(label)).assertDoesNotExist()
        }
        source.keywordCard.value = null
        composeRule.waitForIdle()
        for (label in labels) composeRule.onNode(hasClickAction() and hasText(label)).assertDoesNotExist()
    }

    @Test fun theKeywordCardRunsAndCloses() {
        val offer = KeywordRunCard.Offer(120)
        val finished = KeywordRunCard.Finished(190, 120, 35)
        tapKeywordCards(
            offer to listOf("Start" to "start", "Close" to "close $offer"),
            KeywordRunCard.Running(48, 120) to listOf("Stop" to "stop"),
            finished to listOf("Close" to "close $finished")
        )
    }

    @Test fun theKeywordCardLeadsToTheModel() {
        val needed = KeywordRunCard.ModelNeeded(120, reload = false)
        tapKeywordCards(
            KeywordRunCard.NoModel to listOf("Open Keyword model" to "open", "Don’t show again" to "close ${KeywordRunCard.NoModel}"),
            needed to listOf("Open Keyword model" to "open", "Close" to "close $needed"),
            KeywordRunCard.Waiting(72, 120, reload = true) to listOf("Open Keyword model" to "open", "Stop" to "stop")
        )
    }
}
