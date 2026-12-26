package me.bubblespark.tidilo.ui.screens.settings

import android.content.Context
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.core.app.ActivityOptionsCompat
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.data.awaitNode
import me.bubblespark.tidilo.data.backup.BackupRepository
import me.bubblespark.tidilo.data.backup.BackupRestorer
import me.bubblespark.tidilo.data.backup.BackupSnapshotWriter
import me.bubblespark.tidilo.data.backup.ContentResolverBackupDestination
import me.bubblespark.tidilo.data.backup.PreferencesBackupMarkerStore
import me.bubblespark.tidilo.data.backup.isNoSpaceError
import me.bubblespark.tidilo.data.browserimport.BrowserBookmarkAdder
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.BookmarkCollectionCrossRef
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.CollectionEntity
import me.bubblespark.tidilo.data.db.EngagementEventEntity
import me.bubblespark.tidilo.data.db.RestoreFixture.Companion.backup
import me.bubblespark.tidilo.data.db.RestoreFixture.Companion.json
import me.bubblespark.tidilo.data.touchNode
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Backup & restore with real files and Libraries in memory. Only the system file picker is a fake. */
class BackupRestoreScreenTest {
    @get:Rule val composeRule = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = Files.createTempDirectory(context.cacheDir.toPath(), "backup-test-").toFile()
    private val file = File(dir, "backup.json")
    private val library = TestLibrary(context, dir)
    private val otherLibrary = TestLibrary(context, dir)
    private var shown by mutableStateOf(library)

    @After fun tearDown() {
        library.close()
        otherLibrary.close()
        dir.deleteRecursively()
    }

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
        runBlocking { otherLibrary.db.bookmarkDao().insertAll(listOf(mine)) }
        show(fontScale = 2f)

        pressOnPage(R.string.backup_action)
        choose(file)
        pressInDialog(R.string.backup_saved_title, R.string.common_close)

        shown = otherLibrary
        pressOnPage(R.string.restore_action)
        assertTrue("*/*" in acceptedTypes())
        choose(file)
        awaitDialog(R.string.restore_confirm_title)
        composeRule.touchNode(hasText(string(R.string.restore_history_title)) and isToggleable())
        pressInDialog(R.string.restore_confirm_title, R.string.restore_action)
        pressInDialog(R.string.restore_done_title, R.string.common_close)
        awaitPage()

        assertEquals(listOf(mine, secret.copy(lastInteractedAt = null)), otherLibrary.bookmarks())
        assertEquals(listOf(BookmarkCollectionCrossRef("secret", "shelf")), otherLibrary.memberships())
        assertEquals("Shelf", runBlocking { otherLibrary.db.collectionDao().getById("shelf") }?.title)
        assertEquals(emptyList<Any>(), runBlocking { otherLibrary.db.engagementDao().eventsFor("secret") })
    }

    @Test fun privateContentStaysOutWhenSwitchedOff() {
        saveBookmarks()
        val restoration = show()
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
        show()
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

    @Test fun cancelChangesNothing() {
        file.writeText(backup(json("id" to "a", "url" to "https://site.invalid/a", "title" to "Saved", "isPrivate" to false, "createdAt" to 1L)).toString())
        show()
        // The run waits as it would for a storage app that does not answer.
        library.ready = CompletableDeferred()
        pressOnPage(R.string.restore_action)
        choose(file)
        pressInDialog(R.string.restore_phase_reading, R.string.common_cancel)
        awaitPage()

        library.ready = CompletableDeferred(Unit)
        // The message covers the end of the page for a moment.
        composeRule.waitUntil("no message", 8_000) { count(R.string.restore_cancelled) == 0 }
        pressOnPage(R.string.restore_action)
        choose(file)
        pressInDialog(R.string.restore_confirm_title, R.string.common_cancel)
        awaitPage()
        assertEquals(emptyList<BookmarkEntity>(), library.bookmarks())
    }

    @Test fun failuresSaySo() {
        show()
        pressOnPage(R.string.backup_action)
        choose(File(dir, "missing/backup.json"))
        pressInDialog(R.string.backup_failed_title, R.string.common_close)

        file.writeText("{}")
        pressOnPage(R.string.restore_action)
        choose(file)
        pressInDialog(R.string.restore_failed_title, R.string.common_close)
        awaitPage()
    }

    @Test fun resultMasksPrivateNames() {
        val wasVisible = AppConfig.isPrivateContentVisible.value
        composeRule.runOnUiThread { AppConfig.setPrivateContentVisible(false) }
        try {
            // Without a URL, neither can be restored.
            file.writeText(backup(json("title" to "Secret page", "isPrivate" to true), json("title" to "Public page", "isPrivate" to false)).toString())
            show()
            pressOnPage(R.string.restore_action)
            choose(file)
            pressInDialog(R.string.restore_confirm_title, R.string.restore_action)
            awaitDialog(R.string.restore_done_nothing_new_title)
            for (name in listOf(string(R.string.restore_problem_masked), "Public page")) {
                composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(name))
                composeRule.onAllNodes(hasText("Secret page"), useUnmergedTree = true).assertCountEquals(0)
            }
        } finally {
            composeRule.runOnUiThread { AppConfig.setPrivateContentVisible(wasVisible) }
        }
    }

    private val pickers = mutableListOf<Pair<Int, Any?>>()
    private val registryOwner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                pickers += requestCode to input
            }
        }
    }

    private fun show(fontScale: Float = 1f) = StateRestorationTester(composeRule).apply {
        setContent {
            CompositionLocalProvider(
                LocalActivityResultRegistryOwner provides registryOwner,
                LocalDensity provides Density(LocalDensity.current.density, fontScale)
            ) {
                TidiloTheme(blurEnabled = false, dynamicColor = false) {
                    key(shown) { BackupRestoreScreen({}, {}, shown.repository) }
                }
            }
        }
    }

    private fun acceptedTypes() = composeRule.runOnIdle { (pickers.last().second as Array<*>).toList() }

    private fun choose(file: File) {
        composeRule.runOnIdle { registryOwner.activityResultRegistry.dispatchResult(pickers.last().first, Uri.fromFile(file)) }
    }

    private fun string(id: Int) = context.getString(id)
    private fun count(text: Int) = composeRule.onAllNodes(hasText(string(text))).fetchSemanticsNodes().size
    private fun button(label: Int) = hasText(string(label)) and hasClickAction()

    /** A test touch reaches the page even under a dialog; a finger does not. */
    private fun awaitPage() = composeRule.waitUntil("no dialog", 8_000) { composeRule.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }

    private fun pressOnPage(label: Int) {
        awaitPage()
        composeRule.touchNode(button(label))
    }

    private fun awaitDialog(title: Int) = composeRule.awaitNode(hasText(string(title)) and hasAnyAncestor(isDialog()))

    private fun pressInDialog(title: Int, label: Int) {
        awaitDialog(title)
        composeRule.touchNode(button(label) and hasAnyAncestor(isDialog()))
    }

    /** The production backup code on a database of its own. */
    private class TestLibrary(private val context: Context, dir: File) : AutoCloseable {
        val db: AppDatabase = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        @Volatile var ready = CompletableDeferred(Unit)
        private val name = "backup-test-${UUID.randomUUID()}"
        private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val repository = BackupRepository(
            snapshot = BackupSnapshotWriter(db, "test"),
            library = BackupRestorer(db, { ready.await() }, { it() }, { true }, {}, emptyList()),
            destination = ContentResolverBackupDestination(context.contentResolver),
            markers = PreferencesBackupMarkerStore(context.getSharedPreferences(name, Context.MODE_PRIVATE)),
            tempDir = File(dir, name),
            isNoSpace = ::isNoSpaceError,
            scope = scope,
            browserBookmarks = BrowserBookmarkAdder(db, { ready.await() }, { it() }, { "Untitled" }, {}, emptyList())
        )

        fun bookmarks(): List<BookmarkEntity> = runBlocking { db.backupDao().bookmarks("", includePrivate = true, limit = 10) }
        fun memberships() = bookmarks().let { rows -> runBlocking { db.backupDao().memberships(rows.map { it.id }) } }

        override fun close() {
            scope.cancel()
            db.close()
            context.deleteSharedPreferences(name)
        }
    }
}
