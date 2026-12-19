package me.bubblespark.tidilo.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.data.InMemoryLibrary
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.engagement.EngagementSurface
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Moving between related Details in the real [TidiloNavGraph]. */
class DetailStackTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()
    private lateinit var nav: NavHostController

    private fun card(id: String) = run {
        composeRule.waitUntil(8_000) { composeRule.onAllNodesWithTag("related_card_$id").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithTag("related_card_$id")
    }

    private fun open(id: String) {
        card(id).performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(8_000) { current() == id }
        composeRule.waitForIdle()
    }

    private fun current(): String? = composeRule.runOnUiThread { nav.currentBackStackEntry?.arguments?.getString("bookmarkId") }
    private fun previousRoute(): String? = composeRule.runOnUiThread { nav.previousBackStackEntry?.destination?.route }

    /** Two Details for one bookmark would hold two drafts of its note, and the older one could overwrite the newer. */
    @Test fun openingABookmarkAlreadyInTheStackReturnsToItsEntry(): Unit = runBlocking {
        val library = withContext(Dispatchers.IO) {
            InMemoryLibrary(composeRule.activity.applicationContext).also { library ->
                library.awaitReady()
                fun row(id: String, vararg entities: String, description: String = "") = BookmarkEntity(id, "Title $id",
                    "https://$id.invalid/", description, entities = entities.toList(), createdAt = 1, updatedAt = 1)
                library.db.bookmarkDao().insertAll(List(30) { row("filler$it") } +
                    row("a", "Kotlin", description = "Long summary. ".repeat(250)) + row("b", "Kotlin") + row("c", "Kotlin"))
            }
        }
        try {
            val model = library.viewModel()
            composeRule.setContent {
                TidiloTheme(blurEnabled = false, dynamicColor = false) {
                    nav = rememberNavController()
                    TidiloNavGraph(navController = nav, importViewModel = viewModel(), libraryViewModel = model)
                }
            }
            // Opened with another surface than the related row uses, so only the id can match.
            composeRule.runOnUiThread { nav.navigate(Screen.BookmarkDetail.createRoute("a", EngagementSurface.DISCOVER_HERO)) }
            card("b").performScrollTo()
            composeRule.waitForIdle()
            val before = card("b").fetchSemanticsNode().boundsInRoot

            open("b")
            assertEquals(Screen.BookmarkDetail.route, previousRoute())
            open("c")
            open("a")

            assertEquals("a, b and c collapse to the first entry of a", Screen.Discover.route, previousRoute())
            assertEquals(before, card("b").fetchSemanticsNode().boundsInRoot)
            val views = withContext(Dispatchers.IO) {
                library.db.openHelper.readableDatabase.query("SELECT bookmarkId FROM engagement_events WHERE type = 2 ORDER BY id").use { cursor ->
                    buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
                }
            }
            assertEquals(listOf("a", "b", "c"), views)
        } finally {
            library.close()
        }
    }
}
