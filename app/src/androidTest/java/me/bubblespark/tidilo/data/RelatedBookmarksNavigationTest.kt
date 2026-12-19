package me.bubblespark.tidilo.data

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.test.ext.junit.rules.ActivityScenarioRule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.engagement.EngagementSurface
import me.bubblespark.tidilo.ui.navigation.Screen
import me.bubblespark.tidilo.ui.screens.library.BookmarkDetailScreen
import me.bubblespark.tidilo.ui.screens.library.LibraryViewModel
import me.bubblespark.tidilo.ui.screens.library.LocalDetailSeed
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

private typealias ActivityRule = AndroidComposeTestRule<ActivityScenarioRule<ComponentActivity>, ComponentActivity>

/** Six bookmarks share "Kotlin" with `a`, which is tall enough to scroll. */
private suspend fun relatedLibrary(activity: ComponentActivity) = withContext(Dispatchers.IO) {
    InMemoryLibrary(activity.applicationContext).also { library ->
        library.awaitReady()
        fun row(id: String, vararg entities: String, description: String = "") = BookmarkEntity(id, "Title $id", "https://$id.invalid/",
            description, entities = entities.toList(), createdAt = 1, updatedAt = 1)
        library.db.bookmarkDao().insertAll(
            List(40) { row("filler$it") } + row("a", "Kotlin", description = "Long summary. ".repeat(250)) + List(6) { row("r$it", "Kotlin") })
    }
}

@Composable
private fun DetailHost(model: LibraryViewModel) = TidiloTheme(dynamicColor = false, blurEnabled = false) {
    val nav = rememberNavController()
    CompositionLocalProvider(LocalDetailSeed provides model.detailSeed) {
        NavHost(nav, startDestination = Screen.BookmarkDetail.route) {
            composable(Screen.BookmarkDetail.route, arguments = listOf(
                navArgument("bookmarkId") { type = NavType.StringType; defaultValue = "a" },
                navArgument("surface") { type = NavType.IntType; defaultValue = EngagementSurface.DETAIL.code }
            )) { entry ->
                BookmarkDetailScreen(
                    bookmarkId = entry.arguments?.getString("bookmarkId").orEmpty(),
                    viewModel = model,
                    openSurface = EngagementSurface.fromCode(entry.arguments!!.getInt("surface"))!!,
                    onNavigateBack = { nav.popBackStack() },
                    onNavigateToRelated = { nav.navigate(Screen.BookmarkDetail.createRoute(it, EngagementSurface.DETAIL_RELATED)) }
                )
            }
        }
    }
}

private fun ActivityRule.awaitCard(id: String): SemanticsNodeInteraction {
    waitUntil(8_000) { onAllNodesWithTag("related_card_$id").fetchSemanticsNodes().isNotEmpty() }
    return onNodeWithTag("related_card_$id")
}

/** Invokes the card's own action: the floating toolbar can cover the place a touch would land on. */
private fun ActivityRule.open(id: String) = awaitCard(id).performSemanticsAction(SemanticsActions.OnClick)

/** Scrolls the page to the related row and the row to its end; returns where the last card is. */
private fun ActivityRule.scrollToLastCard(): Rect {
    awaitCard("r0").performScrollTo()
    onNode(hasScrollToIndexAction() and hasAnyAncestor(hasTestTag("detail_related"))).performScrollToIndex(5)
    return awaitCard("r5").fetchSemanticsNode().boundsInRoot.also { waitForIdle() }
}

/** Every recorded (bookmark, surface), oldest first; read from the test thread, never the main thread. */
private fun InMemoryLibrary.events(): List<Pair<String, Int>> =
    db.openHelper.readableDatabase.query("SELECT bookmarkId, surface FROM engagement_events ORDER BY id").use { cursor ->
        buildList { while (cursor.moveToNext()) add(cursor.getString(0) to cursor.getInt(1)) }
    }

/** Opening a related bookmark from Detail and coming back. */
class RelatedBookmarksNavigationTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test fun backRestoresBothScrollPositionsAndDropsADeletedBookmark(): Unit = runBlocking {
        val library = relatedLibrary(composeRule.activity)
        try {
            val model = library.viewModel()
            composeRule.setContent { DetailHost(model) }
            val before = composeRule.scrollToLastCard()

            composeRule.open("r5")
            // r5 lists the others, including a, so its own row proves the page changed.
            composeRule.awaitCard("a")
            composeRule.onNodeWithTag("detail_back").performClick()
            assertEquals(before, composeRule.awaitCard("r5").fetchSemanticsNode().boundsInRoot)

            composeRule.open("r5")
            composeRule.awaitCard("a")
            // The event is written apart from the related row, and a trashed bookmark records none.
            withContext(Dispatchers.IO) {
                withTimeout(8_000) { while (library.events().count { it.first == "r5" } < 2) delay(100) }
                library.repository.moveToTrash("r5")
            }
            // r5's page turns into "not found" with a new Back button; a click during the switch would be lost.
            composeRule.waitUntil(8_000) { composeRule.onAllNodesWithTag("detail_related").fetchSemanticsNodes().isEmpty() }
            composeRule.onNodeWithTag("detail_back").performClick()
            composeRule.awaitCard("r4")
            composeRule.waitUntil(8_000) { composeRule.onAllNodesWithTag("related_card_r5").fetchSemanticsNodes().isEmpty() }
            assertEquals(listOf("a" to 3, "r5" to 14, "r5" to 14), library.events())
        } finally {
            library.close()
        }
    }
}

/** The related row across one Activity recreation; the Library ViewModel lives outside the Activity. */
class RelatedBookmarksRecreationTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test fun recreationKeepsBothScrollPositions(): Unit = runBlocking {
        val library = relatedLibrary(composeRule.activity)
        try {
            val model = library.viewModel()
            fun render() = composeRule.activityRule.scenario.onActivity { it.setContent { DetailHost(model) } }
            render()
            val before = composeRule.scrollToLastCard()
            composeRule.activityRule.scenario.recreate()
            render()
            assertEquals(before, composeRule.awaitCard("r5").fetchSemanticsNode().boundsInRoot)
        } finally {
            library.close()
        }
    }
}
