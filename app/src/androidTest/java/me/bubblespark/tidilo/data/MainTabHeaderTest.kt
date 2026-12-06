package me.bubblespark.tidilo.data

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.db.RssFeedEntity
import me.bubblespark.tidilo.ui.screens.library.LibraryFilterMode
import me.bubblespark.tidilo.ui.screens.library.LibraryScreen
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class MainTabHeaderTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test fun actionCentersStayFixedAcrossRootAndDrillDownTitles(): Unit = runBlocking {
        val context = composeRule.activity
        val library = withContext(Dispatchers.IO) { InMemoryLibrary(context.applicationContext).also { it.awaitReady() } }
        try {
            val vm = library.viewModel()
            var expectedHeadlineSp = 0f
            composeRule.setContent {
                TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) {
                    expectedHeadlineSp = MaterialTheme.typography.headlineMedium.fontSize.value
                    LibraryScreen(viewModel = vm)
                }
            }
            fun await(matcher: SemanticsMatcher) = composeRule.waitUntil(8_000) {
                composeRule.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            val centers = linkedMapOf<String, Float>()
            val viewStyle = hasTestTag("library_view_toggle")
            // Short titles only: an overflowing title starts a marquee animation.
            for (title in listOf<String?>(null, "IGN", "Tech")) {
                composeRule.runOnIdle {
                    vm.setFilterMode(if (title == null) LibraryFilterMode.NEWEST_FIRST else LibraryFilterMode.RSS)
                    vm.selectRssFeedFilter(title?.let { RssFeedEntity("header-test", "https://header.invalid/rss", it, enabled = false) })
                }
                val expectedTitle = title ?: context.getString(R.string.library_header_title)
                try {
                    await(hasText(expectedTitle))
                    await(viewStyle)
                } catch (error: Throwable) {
                    throw AssertionError("Missing title or view style action for $expectedTitle", error)
                }
                val action = composeRule.onAllNodes(viewStyle, useUnmergedTree = true).fetchSemanticsNodes().first()
                centers[expectedTitle] = action.boundsInRoot.center.y
            }
            assertEquals("Titles must not move the view style action vertically: $centers", centers.values.min(), centers.values.max(), 1f)

            val longTitle = "Long English Domain Title For Header"
            composeRule.runOnIdle {
                vm.setFilterMode(LibraryFilterMode.RSS)
                vm.selectRssFeedFilter(RssFeedEntity("header-long-test", "https://long.invalid/rss", longTitle, enabled = false))
            }
            await(hasText(longTitle))
            val titleNode = composeRule.onAllNodes(hasText(longTitle), useUnmergedTree = true).fetchSemanticsNodes().first()
            val layouts = mutableListOf<TextLayoutResult>()
            composeRule.runOnUiThread {
                titleNode.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            }
            assertEquals(1, layouts.single().lineCount)
            assertEquals(expectedHeadlineSp, layouts.single().layoutInput.style.fontSize.value, 0.1f)
        } finally {
            library.close()
        }
    }
}
