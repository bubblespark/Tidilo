package me.bubblespark.tidilo.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.ui.screens.howto.HowToPage
import me.bubblespark.tidilo.ui.screens.library.LibraryViewModel
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** The guide's page route in the real [TidiloNavGraph]. */
class HowToRouteTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()
    private lateinit var nav: NavHostController
    private lateinit var library: LibraryViewModel

    @Before fun openGuide() {
        composeRule.setContent {
            TidiloTheme(blurEnabled = false, dynamicColor = false) {
                nav = rememberNavController()
                library = viewModel()
                TidiloNavGraph(navController = nav, importViewModel = viewModel(), libraryViewModel = library)
            }
        }
        navigate(Screen.HowTo.route)
    }

    private fun navigate(route: String) {
        composeRule.runOnUiThread { nav.navigate(route) }
        composeRule.waitForIdle()
    }

    private fun routes() = composeRule.runOnUiThread {
        nav.previousBackStackEntry?.destination?.route to nav.currentBackStackEntry?.destination?.route
    }

    @Test fun unknownPageGivesWayToTheGuide() {
        navigate("how_to/GONE")
        composeRule.waitUntil(8_000) { routes().second == Screen.HowTo.route }
        assertEquals(Screen.Discover.route to Screen.HowTo.route, routes())
        composeRule.onNodeWithTag("how_to_list").assertExists()
    }

    @Test fun findOpensSearchOnceWithoutTheGuide() {
        navigate(Screen.HowToFeature.createRoute(HowToPage.FIND))
        assertEquals("The guide lies below its page", Screen.HowTo.route to Screen.HowToFeature.route, routes())
        val button = hasText(composeRule.activity.getString(R.string.how_to_find_open)) and hasClickAction()
        val click = composeRule.onNode(button).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        val requests = composeRule.runOnUiThread {
            val before = library.searchFocusTrigger.value
            repeat(2) { check(click()) }
            library.searchFocusTrigger.value - before
        }
        assertEquals("Focus requests of a double tap", 1L, requests)
        composeRule.waitForIdle()
        assertEquals(Screen.Discover.route to Screen.Search.route, routes())

        // A guide that was only covered would come back with the saved Discover stack.
        composeRule.runOnUiThread { nav.navigateTopLevel(TopLevelDestination.DISCOVER) }
        composeRule.waitForIdle()
        assertEquals(null to Screen.Discover.route, routes())
    }
}
