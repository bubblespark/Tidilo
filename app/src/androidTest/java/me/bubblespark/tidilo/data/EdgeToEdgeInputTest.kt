package me.bubblespark.tidilo.data

import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollToNode
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.ui.screens.library.BookmarkDetailScreen
import me.bubblespark.tidilo.ui.screens.library.LibraryViewModel
import me.bubblespark.tidilo.ui.screens.library.TagSelectionScreen
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Requires a real software IME; emulator keyboard settings are prepared by the runner. */
class EdgeToEdgeInputTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()
    private val activity get() = composeRule.activity
    private var keyboard: SoftwareKeyboardController? = null

    @Test fun tagSelectionViewportAvoidsIme() {
        mount { TagSelectionScreen(ViewModelProvider(activity)[LibraryViewModel::class.java], {}) }
        checkViewport()
    }

    @Test fun detailMemoHidesOnlyLowerActionsWhileImeIsVisible(): Unit = runBlocking {
        val library = withContext(Dispatchers.IO) { InMemoryLibrary(activity.applicationContext).also { it.awaitReady() } }
        try {
            val id = "inset-memo"
            withContext(Dispatchers.IO) {
                library.db.bookmarkDao().insertOrUpdate(BookmarkEntity(id, "Inset memo", "https://inset.invalid/$id", "Fixture summary",
                    createdAt = 1, updatedAt = 1, note = "A memo that stays available while editing."))
            }
            val viewModel = library.viewModel()
            mount { BookmarkDetailScreen(id, viewModel, {}) }
            checkViewport(detail = true)
        } finally {
            library.close()
        }
    }

    private fun mount(content: @Composable () -> Unit) {
        // MainActivity draws edge to edge; the IME and system-bar insets depend on it.
        composeRule.runOnUiThread { activity.enableEdgeToEdge() }
        composeRule.setContent {
            TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) {
                keyboard = LocalSoftwareKeyboardController.current
                content()
            }
        }
    }

    private fun nodes(matcher: SemanticsMatcher): List<SemanticsNode> =
        composeRule.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes()

    private fun imeVisible() =
        ViewCompat.getRootWindowInsets(activity.window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true

    private fun imeBottom() =
        requireNotNull(ViewCompat.getRootWindowInsets(activity.window.decorView)).getInsets(WindowInsetsCompat.Type.ime()).bottom

    private fun waitForImeToSettle(description: String, bounds: () -> Rect?) {
        // The IME reports visible when its show animation starts; wait for imePadding() to settle.
        composeRule.waitUntil(description, 5_000) {
            var targetBottom = 0
            var visible = false
            composeRule.runOnUiThread {
                visible = imeVisible()
                targetBottom = activity.window.decorView.height - imeBottom()
            }
            val current = bounds() ?: return@waitUntil false
            visible && current.bottom <= targetBottom + 1f
        }
    }

    private val editable = SemanticsMatcher("visible editable field") {
        it.config.getOrNull(SemanticsProperties.EditableText) != null && it.boundsInWindow.height > 0
    }
    private val viewport = SemanticsMatcher("scroll viewport") {
        it.config.getOrNull(SemanticsActions.ScrollBy) != null &&
            it.config.getOrNull(SemanticsProperties.EditableText) == null && it.boundsInWindow.height > 100
    }

    private fun checkViewport(detail: Boolean = false) {
        composeRule.awaitNode(hasSetTextAction())
        if (nodes(editable).isEmpty()) composeRule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasSetTextAction())
        val target = nodes(editable).first { it.config.getOrNull(SemanticsProperties.Disabled) == null }
        // The IME ignores show requests from a window that does not have focus yet.
        composeRule.waitUntil(5_000) { activity.hasWindowFocus() }
        composeRule.runOnUiThread {
            check(target.config[SemanticsActions.RequestFocus].action?.invoke() == true)
            keyboard?.show()
        }
        // The first keyboard after the device starts has taken 7.5 s on CI.
        composeRule.waitUntil(15_000) { imeVisible() }
        waitForImeToSettle("Scroll viewport must end above IME top") {
            nodes(viewport).firstOrNull()?.boundsInWindow
        }
        composeRule.waitForIdle()
        val viewportBounds = nodes(viewport).first().boundsInWindow
        val field = nodes(editable).first { it.config.getOrNull(SemanticsProperties.Focused) == true }.boundsInWindow
        var bottom = 0
        composeRule.runOnUiThread { bottom = activity.window.decorView.height - imeBottom() }
        assertTrue("Scroll viewport $viewportBounds must end above IME top $bottom", viewportBounds.bottom <= bottom + 1f)
        assertTrue("Focused field $field must fit above IME $bottom", field.bottom <= bottom + 1f)
        if (detail) {
            assertTrue(nodes(hasContentDescription(activity.getString(R.string.detail_action_delete))).isEmpty())
            assertTrue(nodes(hasContentDescription(activity.getString(R.string.common_back))).isNotEmpty())
        }
        composeRule.runOnUiThread { keyboard?.hide() }
        composeRule.waitUntil(5_000) { !imeVisible() }
        // The IME reports hidden when its hide animation starts; the viewport settles about 400 ms later.
        composeRule.waitUntil("Viewport must expand after IME dismissal", 5_000) {
            nodes(viewport).first().boundsInWindow.bottom >= activity.window.decorView.height - 1f
        }
        if (detail) composeRule.awaitNode(hasContentDescription(activity.getString(R.string.detail_action_delete)))
    }
}
