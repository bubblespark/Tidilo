package me.bubblespark.tidilo.ui.screens.settings

import android.content.Context
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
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
import me.bubblespark.tidilo.data.awaitNode
import me.bubblespark.tidilo.data.backup.BackupRepository
import me.bubblespark.tidilo.data.backup.BackupRestorer
import me.bubblespark.tidilo.data.backup.BackupSnapshotWriter
import me.bubblespark.tidilo.data.backup.ContentResolverBackupDestination
import me.bubblespark.tidilo.data.backup.PreferencesBackupMarkerStore
import me.bubblespark.tidilo.data.backup.isNoSpaceError
import me.bubblespark.tidilo.data.browserimport.BrowserBookmarkAdder
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.touchNode
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.After
import org.junit.Rule

/** Backup & restore with real files and Libraries in memory. Only the system file picker is a fake. */
abstract class BackupRestoreTestBase {
    @get:Rule val composeRule = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    protected val dir: File = Files.createTempDirectory(context.cacheDir.toPath(), "backup-test-").toFile()
    protected val file = File(dir, "backup.json")
    private val libraries = mutableListOf<TestLibrary>()
    internal val library = newLibrary()
    internal var shown by mutableStateOf(library)

    internal fun newLibrary() = TestLibrary(context, dir).also { libraries += it }

    @After fun tearDown() {
        libraries.forEach { it.close() }
        dir.deleteRecursively()
    }

    private val pickers = mutableListOf<Pair<Int, Any?>>()
    private val registryOwner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                pickers += requestCode to input
            }
        }
    }

    @Composable protected fun Screen() = CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
        TidiloTheme(blurEnabled = false, dynamicColor = false) {
            key(shown) { BackupRestoreScreen({}, {}, shown.repository) }
        }
    }

    protected fun acceptedTypes() = composeRule.runOnIdle { (pickers.last().second as Array<*>).toList() }

    protected fun choose(file: File) {
        composeRule.runOnIdle { registryOwner.activityResultRegistry.dispatchResult(pickers.last().first, Uri.fromFile(file)) }
    }

    protected fun string(id: Int) = context.getString(id)
    protected fun count(text: Int) = composeRule.onAllNodes(hasText(string(text))).fetchSemanticsNodes().size
    protected fun button(label: Int) = hasText(string(label)) and hasClickAction()

    /** A test touch reaches the page even under a dialog; a finger does not. */
    protected fun awaitPage() = composeRule.waitUntil("no dialog", 8_000) { composeRule.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }

    protected fun pressOnPage(label: Int) {
        awaitPage()
        composeRule.touchNode(button(label))
    }

    protected fun awaitDialog(title: Int) = composeRule.awaitNode(hasText(string(title)) and hasAnyAncestor(isDialog()))

    protected fun pressInDialog(title: Int, label: Int) {
        awaitDialog(title)
        composeRule.touchNode(button(label) and hasAnyAncestor(isDialog()))
    }

    /** The production backup code on a database of its own. */
    internal class TestLibrary(private val context: Context, dir: File) : AutoCloseable {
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
