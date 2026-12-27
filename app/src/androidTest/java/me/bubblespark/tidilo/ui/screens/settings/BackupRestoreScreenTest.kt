package me.bubblespark.tidilo.ui.screens.settings

import android.content.res.Configuration
import android.view.ContextThemeWrapper
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.io.File
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.db.BookmarkCollectionCrossRef
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.CollectionEntity
import me.bubblespark.tidilo.data.db.EngagementEventEntity
import me.bubblespark.tidilo.data.touchNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runs that end with a file or with new bookmarks. */
class BackupRestoreScreenTest : BackupRestoreTestBase() {
    private val public = BookmarkEntity("public", "Public page", "https://public.invalid/a", "Summary", note = "Saved note",
        domain = "public.invalid", createdAt = 1, updatedAt = 1)
    private val secret = BookmarkEntity("secret", "Secret page", "https://secret.invalid/b", "Summary", isPrivate = true,
        domain = "secret.invalid", createdAt = 2, updatedAt = 2, lastInteractedAt = 3)

    private fun saveBookmarks() = runBlocking {
        library.db.bookmarkDao().insertAll(listOf(public, secret))
        library.db.collectionDao().insertAll(listOf(CollectionEntity("shelf", "Shelf", "", null, null, 0, 1, 1)))
        library.db.collectionDao().insertMemberships(listOf(BookmarkCollectionCrossRef("public", "shelf"), BookmarkCollectionCrossRef("secret", "shelf")))
        library.db.engagementDao().insertAll(listOf(EngagementEventEntity(bookmarkId = "secret", type = 1, surface = 1, at = 3)))
    }

    @Test fun backupRestoresIntoAnotherLibrary() {
        val file = File(dir, "backup-${"a".repeat(200)}.json")
        saveBookmarks()
        val mine = public.copy(id = "mine", note = "My note")
        val otherLibrary = newLibrary()
        runBlocking { otherLibrary.db.bookmarkDao().insertAll(listOf(mine)) }
        composeRule.setContent {
            // A dialog takes its font scale from the context of its view, not from LocalDensity.
            val base = LocalContext.current
            val largeFont = ContextThemeWrapper(base, base.theme).apply { applyOverrideConfiguration(Configuration().apply { fontScale = 2f }) }
            AndroidView({ ComposeView(largeFont).apply { setContent { Screen() } } }, Modifier.fillMaxSize())
        }

        pressOnPage(R.string.backup_action)
        choose(file)
        pressInDialog(R.string.backup_saved_title, R.string.common_close)

        shown = otherLibrary
        pressOnPage(R.string.restore_action)
        assertTrue("*/*" in acceptedTypes())
        choose(file)
        awaitDialog(R.string.restore_confirm_title)
        composeRule.touchNode(hasText(string(R.string.restore_history_title)) and isToggleable())
        assertRestoreIsReachableAtLargeFont()
        pressInDialog(R.string.restore_confirm_title, R.string.restore_action)
        pressInDialog(R.string.restore_done_title, R.string.common_close)
        awaitPage()

        assertEquals(listOf(mine, secret.copy(lastInteractedAt = null)), otherLibrary.bookmarks())
        assertEquals(listOf(BookmarkCollectionCrossRef("secret", "shelf")), otherLibrary.memberships())
        assertEquals("Shelf", runBlocking { otherLibrary.db.collectionDao().getById("shelf") }?.title)
        assertEquals(emptyList<Any>(), runBlocking { otherLibrary.db.engagementDao().eventsFor("secret") })
    }

    /** A test touch also reaches a button that is cut off or behind the navigation bar; a finger does not. */
    private fun assertRestoreIsReachableAtLargeFont() {
        val restore = composeRule.onNode(button(R.string.restore_action) and hasAnyAncestor(isDialog())).fetchSemanticsNode()
        val view = (restore.root as ViewRootForTest).view
        val insets = requireNotNull(ViewCompat.getRootWindowInsets(view)).getInsets(WindowInsetsCompat.Type.systemBars())
        val bounds = restore.boundsInWindow
        assertTrue("$bounds is a full button", bounds.height >= 48 * view.resources.displayMetrics.density - 1f)
        assertEquals("$bounds is not cut off", restore.size.height.toFloat(), bounds.height, 1f)
        assertTrue("$bounds is above the navigation bar", bounds.bottom <= view.rootView.height - insets.bottom)

        val layouts = mutableListOf<TextLayoutResult>()
        assertTrue(restore.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) == true)
        assertEquals("font scale of the dialog", 2f, layouts.single().layoutInput.density.fontScale)
    }

    @Test fun privateContentStaysOutWhenSwitchedOff() {
        saveBookmarks()
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { Screen() }
        composeRule.touchNode(hasText(string(R.string.backup_include_private_title)) and isToggleable())
        pressOnPage(R.string.backup_action)
        // Android can recreate the screen while the picker covers it.
        restoration.emulateSavedInstanceStateRestore()
        choose(file)
        pressInDialog(R.string.backup_saved_title, R.string.common_close)

        val saved = file.readText()
        assertTrue(saved, "Public page" in saved)
        assertFalse(saved, "secret" in saved.lowercase())
    }

    @Test fun browserBookmarksAreAdded() {
        file.writeText(
            """<!DOCTYPE NETSCAPE-Bookmark-file-1>
            <TITLE>Bookmarks</TITLE><H1>Bookmarks</H1><DL><p>
            <DT><H3>News</H3><DL><p><DT><A HREF="https://news.invalid/a" ADD_DATE="1700000000">Morning</A></DL><p>
            </DL><p>"""
        )
        composeRule.setContent { Screen() }
        pressOnPage(R.string.browser_bookmarks_action)
        assertTrue("*/*" in acceptedTypes())
        choose(file)
        pressInDialog(R.string.browser_bookmarks_confirm_title, R.string.browser_bookmarks_confirm_action)
        pressInDialog(R.string.browser_bookmarks_done_title, R.string.common_close)
        awaitPage()

        val added = library.bookmarks().single()
        assertEquals("Morning" to "https://news.invalid/a", added.title to added.url)
        val collection = runBlocking { library.db.backupDao().collections() }.single()
        assertEquals("News", collection.title)
        assertEquals(listOf(BookmarkCollectionCrossRef(added.id, collection.id)), library.memberships())
    }
}
