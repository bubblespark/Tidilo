package me.bubblespark.tidilo.data

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.ui.screens.library.LibraryViewMode
import me.bubblespark.tidilo.ui.screens.library.SearchScreen
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** The Search screen's body input in isolation. Route-level focus and Detail return are in [SearchRouteTest]. */
class SearchInputNavigationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext

    private suspend fun withInMemorySearch(block: suspend (InMemoryLibrary) -> Unit) {
        var library: InMemoryLibrary? = null
        try {
            val created = withContext(Dispatchers.IO) {
                InMemoryLibrary(context).also { library = it; it.awaitReady() }
            }
            block(created)
        } finally {
            library?.close()
        }
    }

    private fun focusedEditableMatcher() = SemanticsMatcher("focused editable text") {
        it.config.getOrNull(SemanticsProperties.EditableText) != null &&
            it.config.getOrNull(SemanticsProperties.Focused) == true
    }

    private fun ComposeUiTest.awaitWindowFocus(hostView: () -> View?) {
        waitUntil(timeoutMillis = 5000) { hostView()?.hasWindowFocus() == true }
    }

    /** The first IME show after the emulator has idled can take several seconds. */
    private fun ComposeUiTest.awaitIme(hostView: () -> View?, visible: Boolean) {
        waitUntil(timeoutMillis = 10_000) {
            val view = hostView() ?: return@waitUntil false
            ViewCompat.getRootWindowInsets(view)?.isVisible(WindowInsetsCompat.Type.ime()) == visible
        }
    }

    @Test
    fun typingAcrossEmptyQueryBoundaryKeepsInputFocused() = runComposeUiTest {
        withInMemorySearch { library ->
            val vm = withContext(Dispatchers.Main.immediate) { library.viewModel() }
            setContent {
                TidiloTheme(blurEnabled = false, dynamicColor = false) {
                    SearchScreen(vm)
                }
            }
            waitUntil(timeoutMillis = 5000) {
                onAllNodes(hasSetTextAction(), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            runOnUiThread { vm.triggerSearchFocus() }
            for (value in listOf("header typing", "", "another query")) {
                waitUntil(timeoutMillis = 5000) {
                    onAllNodes(focusedEditableMatcher(), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
                onNode(focusedEditableMatcher(), useUnmergedTree = true).performTextReplacement(value)
                waitUntil(timeoutMillis = 5000) {
                    onAllNodes(SemanticsMatcher("text=$value focused") {
                        it.config.getOrNull(SemanticsProperties.EditableText)?.text == value &&
                            it.config.getOrNull(SemanticsProperties.Focused) == true
                    }, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
            }
        }
    }

    @Test
    fun historyKeepsBodyInputAndAcceptsReservedLookingQueries() = runComposeUiTest {
        withInMemorySearch { library ->
            withContext(Dispatchers.IO) {
                library.store.saveSearchHistory(listOf("search_input") + (8 downTo 0).map { "History $it" })
            }
            val vm = withContext(Dispatchers.Main.immediate) { library.viewModel() }
            setContent {
                TidiloTheme(blurEnabled = false, dynamicColor = false) {
                    Box(Modifier.size(360.dp, 350.dp)) {
                        SearchScreen(vm)
                    }
                }
            }
            waitUntil(timeoutMillis = 5000) {
                onAllNodes(hasSetTextAction(), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() &&
                    onAllNodes(hasText("search_input"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            val initial = onNode(hasSetTextAction(), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
            val scrollable = SemanticsMatcher("scrollable search body") {
                it.config.getOrNull(SemanticsActions.ScrollBy) != null
            }
            onAllNodes(scrollable, useUnmergedTree = true)[0]
                .performSemanticsAction(SemanticsActions.ScrollBy) { check(it(0f, 1200f)) }
            waitForIdle()
            val stillAtTop = onAllNodes(hasSetTextAction(), useUnmergedTree = true)
                .fetchSemanticsNodes().any { it.boundsInRoot.top == initial }
            assertFalse("The history scroll must move the body input", stillAtTop)

            runOnUiThread { vm.triggerSearchFocus() }
            waitUntil(timeoutMillis = 5000) {
                onAllNodes(focusedEditableMatcher(), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            val input = onNode(focusedEditableMatcher(), useUnmergedTree = true).fetchSemanticsNode()
            assertEquals(initial, input.boundsInRoot.top, 2f)
        }
    }

    @Test
    fun focusRequestBringsScrolledBodyInputBackInListAndGrid() = runComposeUiTest {
        withInMemorySearch { library ->
            val token = "headersearch${UUID.randomUUID()}"
            val rows = (0 until 24).map {
                BookmarkEntity("$token-$it", "$token $it", "https://header.invalid/$it", "Summary", createdAt = 1, updatedAt = 1)
            }
            var hostView: View? = null
            withContext(Dispatchers.IO) { library.db.bookmarkDao().insertAll(rows) }
            val vm = withContext(Dispatchers.Main.immediate) {
                library.viewModel().apply { onSearchQueryChanged(token) }
            }
            setContent {
                hostView = LocalView.current
                TidiloTheme(blurEnabled = false, dynamicColor = false) {
                    SearchScreen(vm)
                }
            }
            waitForIdle()
            val scrollable = SemanticsMatcher("scrollable search results") {
                it.config.getOrNull(SemanticsActions.ScrollBy) != null &&
                    (it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.maxValue?.invoke() ?: 0f) > 0f
            }
            val resultLoaded = SemanticsMatcher("loaded search result") { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text.startsWith("$token ") } == true
            }
            for (mode in LibraryViewMode.entries) {
                runOnUiThread { vm.setViewMode(mode) }
                waitForIdle()
                waitUntil(timeoutMillis = 5000) {
                    onAllNodes(hasSetTextAction(), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() &&
                        onAllNodes(resultLoaded, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() &&
                        onAllNodes(scrollable, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
                val initialTop = onNode(hasSetTextAction(), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
                onAllNodes(scrollable, useUnmergedTree = true)[0]
                    .performSemanticsAction(SemanticsActions.ScrollBy) { check(it(0f, 1600f)) }
                waitUntil(timeoutMillis = 5000) {
                    onAllNodes(scrollable, useUnmergedTree = true).fetchSemanticsNodes()
                        .any { (it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.value() ?: 0f) > 0f }
                }
                waitForIdle()
                val stillAtTop = onAllNodes(hasSetTextAction(), useUnmergedTree = true)
                    .fetchSemanticsNodes().any { it.boundsInRoot.top == initialTop }
                assertFalse("Search input belongs to the scrolling body ($mode)", stillAtTop)

                awaitWindowFocus { hostView }
                runOnUiThread { vm.triggerSearchFocus() }
                waitUntil(timeoutMillis = 5000) {
                    onAllNodes(focusedEditableMatcher(), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
                waitForIdle()
                val focused = onNode(focusedEditableMatcher(), useUnmergedTree = true).fetchSemanticsNode()
                assertEquals(
                    "Search input should return to initial position ($mode)",
                    initialTop,
                    focused.boundsInRoot.top,
                    2f
                )

                // Reset for the next mode without system Back: a Back sent while the IME is still showing can
                // reach the activity and finish it.
                awaitIme({ hostView }, visible = true)
                runOnUiThread { hostView?.clearFocus() }
                awaitIme({ hostView }, visible = false)
                waitForIdle()
            }
        }
    }

    @Test
    fun focusRequestReshowsKeyboardAfterBackHidesIt() = runComposeUiTest {
        withInMemorySearch { library ->
            var hostView: View? = null
            val vm = withContext(Dispatchers.Main.immediate) { library.viewModel() }
            setContent {
                hostView = LocalView.current
                TidiloTheme(blurEnabled = false, dynamicColor = false) {
                    SearchScreen(vm)
                }
            }
            waitUntil(timeoutMillis = 5000) {
                onAllNodes(hasSetTextAction(), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            awaitWindowFocus { hostView }
            runOnUiThread { vm.triggerSearchFocus() }
            awaitIme({ hostView }, visible = true)

            // Back hides the IME and leaves the input focused; a new focus request must show the IME again.
            instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            awaitIme({ hostView }, visible = false)
            awaitWindowFocus { hostView }
            runOnUiThread { vm.triggerSearchFocus() }
            awaitIme({ hostView }, visible = true)

            runOnUiThread { hostView?.clearFocus() }
            awaitIme({ hostView }, visible = false)
        }
    }
}
