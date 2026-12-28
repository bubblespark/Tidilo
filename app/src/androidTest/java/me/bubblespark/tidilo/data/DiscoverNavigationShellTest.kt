package me.bubblespark.tidilo.data

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.TidiloApp
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.ui.components.HeaderDefaults
import me.bubblespark.tidilo.ui.screens.library.BookmarkDetailScreen
import me.bubblespark.tidilo.ui.screens.library.LibraryFilterMode
import me.bubblespark.tidilo.ui.screens.library.LibraryViewModel
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The app shell (`TidiloApp`): the floating toolbar, its three layers, and Back; and the toolbar of Detail. */
class DiscoverNavigationShellTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val db = AppDatabase.getInstance(context)

    private fun nodes(matcher: SemanticsMatcher): List<SemanticsNode> =
        composeRule.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes()

    private fun await(matcher: SemanticsMatcher): SemanticsNode {
        composeRule.waitUntil(8_000) { nodes(matcher).isNotEmpty() }
        return nodes(matcher).first()
    }

    private fun awaitAbsent(matcher: SemanticsMatcher) = composeRule.waitUntil(8_000) { nodes(matcher).isEmpty() }

    private fun tag(value: String) = hasTestTag(value)
    private fun text(id: Int) = hasText(context.getString(id))
    private fun description(id: Int) = hasContentDescription(context.getString(id))
    private val selected = SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)

    private fun clickable(node: SemanticsNode): SemanticsNode =
        generateSequence(node) { it.parent }.first { SemanticsActions.OnClick in it.config }

    /** Unlike `boundsInRoot`, not clipped to the screen, so it shows when a node leaves it. */
    private fun bounds(node: SemanticsNode) = Rect(node.positionInRoot, node.size.toSize())

    private fun click(node: SemanticsNode) {
        composeRule.runOnUiThread { check(clickable(node).config[SemanticsActions.OnClick].action?.invoke() == true) }
        composeRule.waitForIdle()
    }

    private fun pressSystemBack() {
        check(instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
        composeRule.waitForIdle()
    }

    private fun scroll(pixels: Float) {
        composeRule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy))
            .onFirst()
            .performSemanticsAction(SemanticsActions.ScrollBy) { check(it(0f, pixels)) }
        composeRule.waitForIdle()
    }

    private fun launchShell(setupModel: (LibraryViewModel) -> Unit = {}) {
        lateinit var model: LibraryViewModel
        composeRule.runOnUiThread {
            // MainActivity draws edge to edge; the shell's toolbar insets depend on it.
            composeRule.activity.enableEdgeToEdge()
            model = ViewModelProvider(composeRule.activity)[LibraryViewModel::class.java]
            setupModel(model)
        }
        composeRule.setContent {
            TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) {
                TidiloApp(libraryViewModel = model)
            }
        }
    }

    /** Runs [block] with offline visual caches, then removes rows under its id prefix and restores Library prefs. */
    private fun shellTest(block: suspend (prefix: String) -> Unit): Unit = runBlocking {
        val prefix = "shell-${UUID.randomUUID()}-"
        val prefs = context.getSharedPreferences("tidilo_library_prefs", Context.MODE_PRIVATE)
        val savedPrefs = PREF_KEYS.associateWith { prefs.getString(it, null) }
        try {
            check(prefs.edit().apply { PREF_KEYS.forEach(::remove) }.commit()) { "Failed to reset Library preferences" }
            block(prefix)
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                try {
                    val sql = db.openHelper.writableDatabase
                    sql.execSQL("DELETE FROM bookmarks WHERE id LIKE ?", arrayOf("$prefix%"))
                    sql.execSQL("DELETE FROM engagement_events WHERE bookmarkId LIKE ?", arrayOf("$prefix%"))
                } finally {
                    val editor = prefs.edit()
                    savedPrefs.forEach { (key, value) -> if (value == null) editor.remove(key) else editor.putString(key, value) }
                    editor.commit()
                }
            }
        }
    }

    private suspend fun seed(vararg bookmarks: BookmarkEntity) =
        withContext(Dispatchers.IO) { db.bookmarkDao().insertAll(bookmarks.toList()) }

    @Test
    fun discoverCardOpensItsBookmarkAndBackReturns() = shellTest { prefix ->
        val now = System.currentTimeMillis()
        seed(
            BookmarkEntity(id = "${prefix}older", title = "Older Fixture", url = "https://older.invalid/$prefix", description = "",
                createdAt = now - 1_000, updatedAt = 1L),
            BookmarkEntity(id = "${prefix}newer", title = "Newer Fixture", url = "https://newer.invalid/$prefix", description = "",
                createdAt = now, updatedAt = 1L)
        )
        launchShell()
        click(await(tag("discover_card_${prefix}older")))
        awaitAbsent(tag("discover_list"))
        await(hasText("Older Fixture"))
        assertTrue("Detail must show only the card that was opened", nodes(hasText("Newer Fixture")).isEmpty())
        // It would lie over the toolbar of Detail.
        awaitAbsent(tag("floating_nav"))

        pressSystemBack()
        await(tag("discover_card_${prefix}older"))
        awaitAbsent(description(R.string.common_back))
    }

    @Test
    fun layersSwitchFromTheToolbarAndBackReturnsToDiscover() = shellTest {
        fun awaitDiscover() {
            await(tag("discover_header"))
            await(tag("floating_nav_discover") and selected)
        }
        fun tap(item: String) = composeRule.onNodeWithTag(item).performClick()

        // The bar of the three system buttons. The one for gestures is so low that nothing could lie under it.
        val systemBar = with(composeRule.density) { 48.dp.roundToPx() }
        val keyboardHeight = with(composeRule.density) { 300.dp.roundToPx() }
        var keyboardShown = false
        val content = composeRule.activity.findViewById<View>(android.R.id.content)
        composeRule.runOnUiThread {
            // When the real keyboard opens and closes is up to the system, so the app gets its state from the test.
            ViewCompat.setOnApplyWindowInsetsListener(content) { _, insets ->
                WindowInsetsCompat.Builder(insets)
                    .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, systemBar))
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, if (keyboardShown) keyboardHeight else 0))
                    .setVisible(WindowInsetsCompat.Type.ime(), keyboardShown).build()
            }
        }
        fun reportKeyboard(shown: Boolean) = composeRule.runOnUiThread {
            keyboardShown = shown
            content.requestApplyInsets()
        }
        launchShell()
        awaitDiscover()
        for (item in listOf("floating_nav_discover", "floating_nav_library", "floating_nav_search", "floating_nav_save")) {
            assertTrue("$item must end above the system bar", bounds(await(tag(item))).bottom <= content.height - systemBar)
        }

        tap("floating_nav_library")
        await(text(R.string.library_header_title))
        await(tag("floating_nav_library") and selected)
        pressSystemBack()
        awaitDiscover()

        tap("floating_nav_search")
        await(text(R.string.search_header_title))
        await(tag("floating_nav_search") and selected)
        reportKeyboard(shown = true)
        awaitAbsent(tag("floating_nav"))
        click(await(description(R.string.common_back)))
        await(tag("discover_header"))
        awaitAbsent(text(R.string.search_header_title))
        reportKeyboard(shown = false)
        awaitDiscover()
    }

    @Test
    fun toolbarReturnsWhenScrollingBack() = shellTest { prefix ->
        val now = System.currentTimeMillis()
        seed(*Array(16) { index ->
            BookmarkEntity(id = "$prefix$index", title = "Scroll Fixture $index", url = "https://scroll.invalid/$prefix$index",
                description = "Summary $index", createdAt = now + index, updatedAt = 1L)
        })
        launchShell { it.setFilterMode(LibraryFilterMode.NEWEST_FIRST) }
        click(await(tag("floating_nav_library")))
        // Discover's "Just saved" also lists the fixtures, so wait until Discover has left first.
        awaitAbsent(tag("discover_list"))
        await(SemanticsMatcher("scroll fixture title") { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.any { it.text.startsWith("Scroll Fixture") } == true
        })
        await(tag("floating_nav"))

        scroll(600f)
        awaitAbsent(tag("floating_nav"))

        scroll(-400f)
        await(tag("floating_nav"))
    }

    @Test
    fun detailToolbarFitsANarrowScreen(): Unit = runBlocking {
        val library = withContext(Dispatchers.IO) { InMemoryLibrary(context).also { it.awaitReady() } }
        try {
            val id = "narrow-detail-toolbar"
            withContext(Dispatchers.IO) {
                library.db.bookmarkDao().insertOrUpdate(
                    BookmarkEntity(
                        id = id,
                        title = "Narrow Toolbar Fixture",
                        url = "https://detail.invalid/$id",
                        description = "Summary",
                        createdAt = 1L,
                        updatedAt = 1L
                    )
                )
            }
            val model = library.viewModel()
            composeRule.runOnUiThread { composeRule.activity.enableEdgeToEdge() }
            composeRule.setContent {
                TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) {
                    Box(modifier = Modifier.width(320.dp).fillMaxHeight().testTag("narrow_root")) {
                        BookmarkDetailScreen(bookmarkId = id, viewModel = model, onNavigateBack = {})
                    }
                }
            }
            await(tag("detail_toolbar"))
            composeRule.waitForIdle()
            val screen = bounds(await(tag("narrow_root")))
            val density = composeRule.activity.resources.displayMetrics.density
            for ((label, size) in listOf(
                R.string.detail_action_delete to HeaderDefaults.DetailActionSize,
                R.string.bookmark_open_in_browser to HeaderDefaults.DetailPrimaryActionSize
            )) {
                val name = context.getString(label)
                val button = bounds(clickable(await(description(label))))
                assertTrue("$name at $button must lie inside $screen", button.left >= screen.left && button.right <= screen.right)
                assertEquals("$name must keep its width", size.value * density, button.width, 1f)
            }
        } finally {
            library.close()
        }
    }

    private companion object {
        val PREF_KEYS = listOf("library_filter_mode", "library_view_mode")
    }
}
