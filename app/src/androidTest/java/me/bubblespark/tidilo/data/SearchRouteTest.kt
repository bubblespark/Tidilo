package me.bubblespark.tidilo.data

import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performScrollToIndex
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.TidiloApp
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.ui.screens.library.LibraryViewMode
import me.bubblespark.tidilo.ui.screens.library.LibraryViewModel
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Search reached through the app's routes: the toolbar, Tag Selection, and a result's Detail. */
class SearchRouteTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()
    private val activity get() = composeRule.activity

    private val focusedInput = SemanticsMatcher("focused editable text") {
        it.config.getOrNull(SemanticsProperties.EditableText) != null &&
            it.config.getOrNull(SemanticsProperties.Focused) == true
    }

    private fun nodes(matcher: SemanticsMatcher): List<SemanticsNode> =
        composeRule.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes()

    /** During a route transition no Compose root may be reachable for a moment; that reads as null, not empty. */
    private fun safeNodes(matcher: SemanticsMatcher) = runCatching { nodes(matcher) }.getOrNull()

    private fun await(matcher: SemanticsMatcher): SemanticsNode {
        composeRule.waitUntil(8_000) { safeNodes(matcher)?.isNotEmpty() == true }
        return nodes(matcher).first()
    }

    private fun awaitAbsent(matcher: SemanticsMatcher) {
        composeRule.waitUntil(8_000) { safeNodes(matcher)?.isEmpty() == true }
    }

    private fun imeVisible() = composeRule.runOnUiThread {
        ViewCompat.getRootWindowInsets(activity.window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true
    }

    private fun description(id: Int) = hasContentDescription(activity.getString(id))
    private fun text(id: Int) = hasText(activity.getString(id))

    private fun click(node: SemanticsNode) {
        var target = node
        while (target.config.getOrNull(SemanticsActions.OnClick) == null) target = requireNotNull(target.parent)
        composeRule.runOnUiThread { check(target.config[SemanticsActions.OnClick].action?.invoke() == true) }
        composeRule.waitForIdle()
    }

    private fun withLibrary(block: suspend (InMemoryLibrary) -> Unit): Unit = runBlocking {
        val library = withContext(Dispatchers.IO) { InMemoryLibrary(activity.applicationContext).also { it.awaitReady() } }
        try { block(library) } finally {
            library.close()
        }
    }

    private fun showApp(model: LibraryViewModel) {
        // MainActivity draws edge to edge; the shell's insets depend on it.
        composeRule.runOnUiThread { activity.enableEdgeToEdge() }
        composeRule.setContent {
            TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) {
                TidiloApp(libraryViewModel = model)
            }
        }
    }

    @Test
    fun toolbarAndTagSelectionReturnFocusTheSearchInput() = withLibrary { library ->
        showApp(library.viewModel())
        click(await(hasTestTag("floating_nav_search")))
        await(focusedInput)

        click(await(description(R.string.search_tag_selection_content_desc)))
        await(text(R.string.tag_selection_title))
        // Search's input must have left, so the focus found below belongs to the returning Search.
        awaitAbsent(description(R.string.search_tag_selection_content_desc))
        click(await(description(R.string.tag_selection_back_and_apply)))
        awaitAbsent(text(R.string.tag_selection_title))
        await(focusedInput)
    }

    @Test
    fun backFromResultDetailKeepsPositionWithoutFocus() = withLibrary { library ->
        val query = "Rtq"
        val now = System.currentTimeMillis()
        // Enough rows that the scrolled position stays clear of the list end once the IME closes.
        withContext(Dispatchers.IO) {
            library.db.bookmarkDao().insertAll((0 until 12).map {
                BookmarkEntity("route-$it", "$query $it", "https://route.invalid/$it", "Summary", createdAt = now + it, updatedAt = 1)
            })
        }
        val model = library.viewModel()
        composeRule.runOnUiThread {
            model.setViewMode(LibraryViewMode.LIST)
            model.onSearchQueryChanged(query)
        }
        showApp(model)
        click(await(hasTestTag("floating_nav_search")))
        withTimeout(5_000) { model.searchGeneration.first { it.key.startsWith("$query/") } }
        val result = SemanticsMatcher("result title") { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.any { it.text.startsWith("$query ") } == true
        }
        await(result)

        val results = SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex) and hasAnyDescendant(result)
        // Item 0 is the search input; jump to the fifth result without an animated scroll.
        composeRule.onNode(results, useUnmergedTree = true).performScrollToIndex(5)
        composeRule.waitForIdle()
        val scrolled = nodes(results).single().config[SemanticsProperties.VerticalScrollAxisRange].value()
        assertTrue("Search results must be scrolled before opening Detail", scrolled > 0f)

        val windowHeight = composeRule.runOnIdle { activity.window.decorView.height }
        val reference = nodes(result)
            .filter { it.boundsInRoot.top > 0f && it.boundsInRoot.bottom < windowHeight }
            .minBy { it.boundsInRoot.top }
        val referenceTitle = reference.config[SemanticsProperties.Text].single().text
        val referenceTop = reference.boundsInRoot.top

        click(reference)
        await(description(R.string.detail_edit_tags))
        // Opening the result hides the IME the toolbar opened; let that hide finish before returning, so the check
        // below sees whether Search reopens it rather than the end of this hide.
        composeRule.waitUntil(10_000) { !imeVisible() }
        composeRule.runOnUiThread { activity.onBackPressedDispatcher.onBackPressed() }
        awaitAbsent(description(R.string.detail_edit_tags))
        composeRule.waitForIdle()

        val restored = nodes(hasText(referenceTitle)).single()
        assertEquals("Back from Detail must keep the result position", referenceTop, restored.boundsInRoot.top, 2f)
        assertTrue("The search input must not be focused after Detail", nodes(focusedInput).isEmpty())
        assertFalse("The IME must stay hidden after Detail", imeVisible())
    }
}
