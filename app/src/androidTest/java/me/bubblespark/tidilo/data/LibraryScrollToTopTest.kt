package me.bubblespark.tidilo.data

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.CollectionEntity
import me.bubblespark.tidilo.data.db.RssFeedEntity
import me.bubblespark.tidilo.ui.screens.library.LibraryFilterMode
import me.bubblespark.tidilo.ui.screens.library.LibraryScreen
import me.bubblespark.tidilo.ui.screens.library.LibraryViewMode
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LibraryScrollToTopTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun collectionListShowsTheTopAfterASortChangeOrAPin() = InMemoryLibrary(context).use { library ->
        runBlocking {
            library.awaitReady()
            library.db.collectionDao().insertAll((0 until 10).map {
                CollectionEntity("c$it", "Collection $it", "", "folder", null, 0, createdAt = 100L - it, updatedAt = 1)
            })
        }
        val sort = MutableStateFlow(CollectionSort.NEWEST)
        val vm = library.viewModel(sort)
        vm.setFilterMode(LibraryFilterMode.COLLECTION)
        composeRule.setContent {
            TidiloTheme(blurEnabled = false, dynamicColor = false) {
                Box(Modifier.size(320.dp, 500.dp)) { LibraryScreen(viewModel = vm) }
            }
        }
        val list = SemanticsMatcher("collection list") {
            it.config.getOrNull(SemanticsActions.ScrollBy) != null && it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null
        }
        fun offset() = composeRule.onAllNodes(list, useUnmergedTree = true).fetchSemanticsNodes()
            .firstOrNull()?.config?.get(SemanticsProperties.VerticalScrollAxisRange)?.value?.invoke()
        fun shows(title: String) = composeRule.onAllNodes(hasText(title), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

        composeRule.waitUntil(8_000) { shows("Collection 0") }
        runBlocking { CollectionRepository(library.db).setPinned("c9", true, 1) }
        composeRule.waitUntil(5_000) { shows("Collection 9") && offset() == 0f }

        composeRule.onAllNodes(list, useUnmergedTree = true)[0].performSemanticsAction(SemanticsActions.ScrollBy) { assertTrue(it(0f, 1500f)) }
        composeRule.waitUntil(5_000) { !shows("Collection 9") }
        sort.value = CollectionSort.NAME
        composeRule.waitUntil(5_000) { shows("Collection 9") && offset() == 0f }
    }

    @Test
    fun titleReturnsAllEightActiveLayoutsToTheBeginning() = run {
        val id = "header142-${UUID.randomUUID().toString().take(8)}"
        val feeds = (0 until 10).map { index ->
            RssFeedEntity("$id-$index", "https://$id-$index.invalid/rss", "0000 Header feed $index", enabled = false)
        }
        val baseTime = System.currentTimeMillis()
        // 10 feeds (first has 10 items, others 1) + 10 manual domains (first has 10 items, others 1) = 38 rows total.
        val rssBookmarks = feeds.flatMapIndexed { group, feed ->
            val count = if (group == 0) 10 else 1
            (0 until count).map { item ->
                BookmarkEntity(
                    "$id-r-$group-$item",
                    "Header rss $group $item",
                    "https://$id-r-$group.invalid/$item",
                    "Summary",
                    createdAt = baseTime + group * 20L + item,
                    updatedAt = 1,
                    rssFeedId = feed.id
                )
            }
        }
        val manualBookmarks = (0 until 10).flatMap { group ->
            val count = if (group == 0) 10 else 1
            (0 until count).map { item ->
                BookmarkEntity(
                    "$id-m-$group-$item",
                    "Header manual $group $item",
                    "https://$id-0.invalid".takeIf { group == 0 }?.let { "$it/$item" } ?: "https://$id-$group.invalid/$item",
                    "Summary",
                    createdAt = baseTime + 1_000L + group * 20L + item,
                    updatedAt = 1
                )
            }
        }

        InMemoryLibrary(context).use { library ->
            runBlocking {
                library.awaitReady()
                library.db.withTransaction {
                    feeds.forEach { library.db.rssDao().putFeed(it) }
                    library.db.bookmarkDao().insertAll(rssBookmarks + manualBookmarks)
                }
            }
            val vm = library.viewModel()
            val scrollTrigger = mutableIntStateOf(0)

            composeRule.setContent {
                TidiloTheme(blurEnabled = false, dynamicColor = false) {
                    Box(Modifier.size(320.dp, 260.dp)) {
                        LibraryScreen(viewModel = vm, scrollToTopTrigger = scrollTrigger.intValue)
                    }
                }
            }

            val variants = listOf(
                Triple(LibraryFilterMode.NEWEST_FIRST, false, LibraryViewMode.LIST),
                Triple(LibraryFilterMode.NEWEST_FIRST, false, LibraryViewMode.GRID),
                Triple(LibraryFilterMode.DOMAIN, false, LibraryViewMode.GRID),
                Triple(LibraryFilterMode.DOMAIN, true, LibraryViewMode.LIST),
                Triple(LibraryFilterMode.DOMAIN, true, LibraryViewMode.GRID),
                Triple(LibraryFilterMode.RSS, false, LibraryViewMode.GRID),
                Triple(LibraryFilterMode.RSS, true, LibraryViewMode.LIST),
                Triple(LibraryFilterMode.RSS, true, LibraryViewMode.GRID)
            )

            val scrollableMatcher = SemanticsMatcher("scrollable active layout") { node ->
                node.config.getOrNull(SemanticsActions.ScrollBy) != null &&
                    (node.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.maxValue?.invoke() ?: 0f) > 0f
            }

            for ((filter, detail, view) in variants) {
                try {
                    composeRule.runOnUiThread {
                        vm.setFilterMode(filter)
                        vm.selectDomainFilter(if (filter == LibraryFilterMode.DOMAIN && detail) "$id-0.invalid" else null)
                        vm.selectRssFeedFilter(if (filter == LibraryFilterMode.RSS && detail) feeds.first() else null)
                        vm.setViewMode(view)
                    }
                    composeRule.waitForIdle()
                    composeRule.waitUntil(8000) {
                        composeRule.onAllNodes(scrollableMatcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                    }
                    composeRule.onAllNodes(scrollableMatcher, useUnmergedTree = true)[0]
                        .performSemanticsAction(SemanticsActions.ScrollBy) { assertTrue(it(0f, 600f)) }

                    composeRule.waitUntil(5000) {
                        val nodes = composeRule.onAllNodes(scrollableMatcher, useUnmergedTree = true).fetchSemanticsNodes()
                        nodes.any { (it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.value() ?: 0f) > 0f }
                    }

                    val title = when (filter) {
                        LibraryFilterMode.NEWEST_FIRST -> context.getString(R.string.library_header_title)
                        LibraryFilterMode.DOMAIN -> if (detail) "$id-0.invalid" else context.getString(R.string.library_header_title)
                        // Tab roots keep the Library title.
                        LibraryFilterMode.RSS -> if (detail) feeds.first().title else context.getString(R.string.library_header_title)
                        LibraryFilterMode.COLLECTION -> context.getString(R.string.collection_title)
                    }
                    val titleMatcher = SemanticsMatcher("header title $title") { node ->
                        node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == title } == true &&
                            generateSequence(node.parent) { it.parent }.none {
                                it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null
                            }
                    }

                    // Active-tab re-tap trigger returns deeply scrolled layouts to 0 and restores the header.
                    composeRule.runOnUiThread { scrollTrigger.intValue += 1 }
                    composeRule.waitUntil(8000) {
                        val nodes = composeRule.onAllNodes(scrollableMatcher, useUnmergedTree = true).fetchSemanticsNodes()
                        nodes.any { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.value() == 0f }
                    }
                    val settledAxis = composeRule.onAllNodes(scrollableMatcher, useUnmergedTree = true)
                        .fetchSemanticsNodes().first().config[SemanticsProperties.VerticalScrollAxisRange]
                    assertEquals("Active layout returns to the exact start via trigger: $filter/$detail/$view", 0f, settledAxis.value(), 0f)
                    val restoredTitle = composeRule.onNode(titleMatcher, useUnmergedTree = true).fetchSemanticsNode()
                    assertTrue("Header must be visible after returning to top: $filter/$detail/$view", restoredTitle.boundsInRoot.top >= 0f)

                    // Partial scroll (header remains visible): title tap still returns to 0.
                    if (filter == LibraryFilterMode.NEWEST_FIRST && view == LibraryViewMode.LIST) {
                        composeRule.onAllNodes(scrollableMatcher, useUnmergedTree = true)[0]
                            .performSemanticsAction(SemanticsActions.ScrollBy) { assertTrue(it(0f, 30f)) }
                        composeRule.waitUntil(5000) {
                            val nodes = composeRule.onAllNodes(scrollableMatcher, useUnmergedTree = true).fetchSemanticsNodes()
                            nodes.any { (it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.value() ?: 0f) > 0f }
                        }
                        val titleNode = composeRule.onNode(titleMatcher, useUnmergedTree = true).fetchSemanticsNode()
                        assertTrue("Header title must stay visible on partial scroll", titleNode.boundsInRoot.top >= 0f)
                        composeRule.runOnUiThread {
                            var clickable = titleNode
                            while (clickable.config.getOrNull(SemanticsActions.OnClick) == null && clickable.parent != null) {
                                clickable = requireNotNull(clickable.parent)
                            }
                            clickable.config[SemanticsActions.OnClick].action?.invoke()
                        }
                        composeRule.waitUntil(8000) {
                            val nodes = composeRule.onAllNodes(scrollableMatcher, useUnmergedTree = true).fetchSemanticsNodes()
                            nodes.any { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.value() == 0f }
                        }
                    }
                } catch (t: Throwable) {
                    throw AssertionError("Failed at layout $filter / detail=$detail / view=$view", t)
                }
            }
        }
    }
}
