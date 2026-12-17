package me.bubblespark.tidilo.data.backup

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserBookmarkRunTest {
    private val tempDir: File = Files.createTempDirectory("browser-run-test").toFile()
    private val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    private val markers = FakeMarkers()
    private val files = FakeDestination().apply {
        contents["bookmarks"] = "<!DOCTYPE NETSCAPE-Bookmark-file-1>".toByteArray()
        contents["old"] = "backup".toByteArray()
    }
    private val restore = FakeRestore()
    private var browser = FakeBrowserBookmarks()

    private fun repository() =
        BackupRepository({ _, _, _ -> BackupCounts(0, 0, 0) }, restore, files, markers, tempDir, { false }, scope, browser)

    private fun assertNoTemporaryFile() = assertEquals(emptyList<String>(), tempDir.list()!!.toList())

    @After fun tearDown() {
        scope.cancel()
        tempDir.deleteRecursively()
    }

    @Test fun browserRun_confirmsThenAdds() {
        files.onRead = { assertEquals(BackupMarker(BackupMarker.BROWSER_BOOKMARKS, "bookmarks.json"), markers.marker) }
        val repository = repository()

        assertTrue(repository.startBrowserBookmarks("bookmarks"))
        assertEquals(BackupState.Confirming("bookmarks.json", browser.preview), repository.state.value)
        assertNull("Nothing is at risk while the user decides", markers.marker)

        val options = BrowserBookmarkOptions(fetchDetails = false)
        repository.confirmBrowserBookmarks(options)

        assertEquals(BackupState.Restored(browser.result), repository.state.value)
        assertEquals(listOf(options), browser.written)
        assertEquals(1, browser.refreshed)
        assertEquals(BackupMarker(BackupMarker.BROWSER_BOOKMARKS, "bookmarks.json"), markers.marker)
        assertNoTemporaryFile()
    }

    @Test fun restoreOptions_doNotConfirmBrowserRun() {
        val repository = repository()
        repository.startBrowserBookmarks("bookmarks")

        repository.confirmRestore(RestoreOptions())

        assertEquals(BackupState.Confirming("bookmarks.json", browser.preview), repository.state.value)
        assertTrue(browser.written.isEmpty())
        assertTrue(restore.restored.isEmpty())
    }

    @Test fun browserOptions_doNotConfirmRestore() {
        val repository = repository()
        repository.startRestore("old")

        repository.confirmBrowserBookmarks(BrowserBookmarkOptions())

        assertEquals(BackupState.Confirming("old.json", restore.preview), repository.state.value)
    }

    @Test fun cancelBrowserRun_returnsKind() {
        val repository = repository()
        repository.startBrowserBookmarks("bookmarks")

        assertEquals(RunKind.BROWSER_BOOKMARKS, repository.cancel())
        assertEquals(BackupState.Idle, repository.state.value)
        assertTrue(browser.written.isEmpty())
        assertNoTemporaryFile()
    }

    @Test fun browserFileOverLimit_failsTooLargeWhileCopying() {
        browser = FakeBrowserBookmarks(maxBytes = 10)
        files.contents["bookmarks"] = ByteArray(11)
        val repository = repository()

        repository.startBrowserBookmarks("bookmarks")

        assertEquals(BackupState.RestoreFailed(RestoreFailure.TOO_LARGE, RunKind.BROWSER_BOOKMARKS), repository.state.value)
        assertEquals(0, browser.inspected)
        assertNoTemporaryFile()
    }

    @Test fun fileAtTheLimit_isRead() {
        browser = FakeBrowserBookmarks(maxBytes = 10)
        files.contents["bookmarks"] = ByteArray(10)
        val repository = repository()

        repository.startBrowserBookmarks("bookmarks")

        assertTrue(repository.state.value is BackupState.Confirming)
    }

    @Test fun notBookmarks_failsWithKind() {
        browser.failure = BackupFormatException(RestoreFailure.NOT_BOOKMARKS)
        val repository = repository()

        repository.startBrowserBookmarks("bookmarks")

        assertEquals(BackupState.RestoreFailed(RestoreFailure.NOT_BOOKMARKS, RunKind.BROWSER_BOOKMARKS), repository.state.value)
        assertNoTemporaryFile()
    }

    @Test fun browserRun_refusedWhileRestoreRuns() {
        val repository = repository()
        repository.startRestore("old")

        assertFalse(repository.startBrowserBookmarks("bookmarks"))
        assertEquals(0, browser.inspected)
    }

    @Test fun interruptedBrowserRun_reportsKind() {
        markers.marker = BackupMarker(BackupMarker.BROWSER_BOOKMARKS, "lost.html")

        assertEquals(BackupState.Interrupted("lost.html", RunKind.BROWSER_BOOKMARKS), repository().state.value)
    }

    @Test fun oldMarkerStrings_stillReadAsTheirKinds() {
        markers.marker = BackupMarker("BACKUP", "a.json")
        assertEquals(BackupState.Interrupted("a.json", RunKind.BACKUP), repository().state.value)
        markers.marker = BackupMarker("RESTORE", "b.json")
        assertEquals(BackupState.Interrupted("b.json", RunKind.RESTORE), repository().state.value)
        markers.marker = BackupMarker("SOMETHING_NEWER", "c.json")
        assertEquals(BackupState.Interrupted("c.json", RunKind.BACKUP), repository().state.value)
    }
}
