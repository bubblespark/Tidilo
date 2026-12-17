package me.bubblespark.tidilo.data.backup

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Restore runs of [BackupRepository]. What a restore writes is tested on Room. */
class RestoreRunTest {
    private val tempDir: File = Files.createTempDirectory("restore-test").toFile()
    private val direct = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    private val threads = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val markers = FakeMarkers()
    private val files = FakeDestination().apply { contents["old"] = "backup".toByteArray() }
    private val library = FakeRestore()
    private val marker = BackupMarker(BackupMarker.RESTORE, "old.json")

    private class NoSpace : IOException()

    private fun repository(scope: CoroutineScope = direct) =
        BackupRepository({ _, _, _ -> BackupCounts(0, 0, 0) }, library, files, markers, tempDir, { it is NoSpace }, scope, FakeBrowserBookmarks())

    private fun BackupRepository.await(predicate: (BackupState) -> Boolean): BackupState =
        runBlocking { withTimeout(5_000) { state.first(predicate) } }

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition()) {
            check(System.nanoTime() < deadline) { "Timed out" }
            Thread.yield()
        }
    }

    /** True after every end of a restore. */
    private fun assertCleanedUp() {
        assertEquals(emptyList<String>(), tempDir.list()!!.toList())
        assertEquals("backup", files.contents.getValue("old").decodeToString())
    }

    private fun confirming() = repository().also {
        assertTrue(it.startRestore("old"))
        assertEquals(BackupState.Confirming("old.json", library.preview), it.state.value)
    }

    @After fun tearDown() {
        direct.cancel()
        threads.cancel()
        tempDir.deleteRecursively()
    }

    @Test fun confirmedRestoreShowsItsResultAndThenRefreshes() {
        var duringCopy: BackupMarker? = null
        var duringWrite: BackupMarker? = null
        files.onRead = { duringCopy = markers.marker }
        library.beforeCommit = { progress ->
            duringWrite = markers.marker
            progress(1, 3)
        }
        val repository = repository()
        library.afterCommit = {
            assertEquals(BackupState.Running(BackupPhase.RESTORING, 1, 3), repository.state.value)
            assertEquals(0, library.refreshed)
        }
        repository.startRestore("old")
        assertEquals(BackupState.Confirming("old.json", library.preview), repository.state.value)
        assertEquals(marker, duringCopy)
        assertNull("Nothing is at risk while the user decides", markers.marker)

        val options = RestoreOptions(readingHistory = false, reassign = true)
        repository.confirmRestore(options)
        assertEquals(BackupState.Restored(library.result), repository.state.value)
        assertEquals(marker, duringWrite)
        assertEquals(marker, markers.marker)
        assertEquals(listOf(options), library.restored)
        assertEquals(1, library.refreshed)
        assertCleanedUp()

        repository.confirmRestore(options)
        assertEquals(1, library.restored.size)
        repository.onResultShown()
        assertNull(markers.marker)
        repository.close()
        assertEquals(BackupState.Idle, repository.state.value)
    }

    @Test fun fileDeletedDuringTheConfirmationDoesNotMatter() {
        val repository = confirming()
        files.contents.remove("old")
        repository.confirmRestore(RestoreOptions())
        assertEquals(BackupState.Restored(library.result), repository.state.value)
    }

    @Test fun eachFailureHasItsOwnReason() {
        val cases = listOf<Pair<RestoreFailure, () -> Unit>>(
            RestoreFailure.UNREADABLE to { files.onRead = { throw SecurityException("revoked") } },
            RestoreFailure.NO_SPACE to { files.onRead = { throw NoSpace() } },
            RestoreFailure.DAMAGED to { library.onInspect = { throw BackupFormatException(RestoreFailure.DAMAGED) } },
            RestoreFailure.NEWER to { library.onInspect = { throw BackupFormatException(RestoreFailure.NEWER) } },
            RestoreFailure.WRITE to { library.beforeCommit = { throw IllegalStateException("database") } },
            // The commit itself fails after Cancel was closed off.
            RestoreFailure.WRITE to { library.afterCommit = { throw IllegalStateException("commit") } }
        )
        for ((reason, arrange) in cases) {
            files.onRead = {}
            library.onInspect = {}
            library.beforeCommit = {}
            library.afterCommit = {}
            markers.clear()
            arrange()
            val repository = repository()
            repository.startRestore("old")
            repository.confirmRestore(RestoreOptions())
            assertEquals(BackupState.RestoreFailed(reason), repository.state.value)
            assertCleanedUp()
        }
        assertEquals(0, library.refreshed)
    }

    @Test fun cancelOfTheConfirmationOrTheWriteChangesNothing() {
        confirming().run {
            assertEquals(RunKind.RESTORE, cancel())
            assertNull(cancel())
            assertEquals(BackupState.Idle, state.value)
        }
        assertCleanedUp()

        library.beforeCommit = { CompletableDeferred<Unit>().await() }
        confirming().run {
            confirmRestore(RestoreOptions())
            assertEquals(RunKind.RESTORE, cancel())
            assertEquals(BackupState.Idle, state.value)
        }
        assertNull(markers.marker)
        assertEquals(emptyList<RestoreOptions>(), library.restored)
        assertCleanedUp()
    }

    @Test fun cancelDuringTheCommitLetsTheResultFollow() {
        val committed = CompletableDeferred<Unit>()
        library.afterCommit = { committed.await() }
        val repository = confirming()
        repository.confirmRestore(RestoreOptions())
        assertNull(repository.cancel())
        assertTrue(repository.state.value is BackupState.Running)
        committed.complete(Unit)
        assertEquals(BackupState.Restored(library.result), repository.state.value)
        assertNull(repository.cancel())
    }

    @Test fun blockedStorageAppDoesNotHoldUpCancelAndLosesNoFile() {
        val release = CountDownLatch(1)
        val blocked = CountDownLatch(1)
        files.onRead = { blocked.countDown(); release.await() }
        val repository = repository(threads)
        try {
            repository.startRestore("old")
            assertTrue(blocked.await(5, TimeUnit.SECONDS))
            repository.cancel()
            assertEquals(BackupState.Idle, repository.state.value)
            waitUntil { tempDir.list()!!.isEmpty() && markers.marker == null }
        } finally {
            release.countDown()
        }
        assertCleanedUp()
    }

    @Test fun restoreWaitsForACancelledBackupOfTheSameFileWithoutTakingOverItsCleanup() {
        val release = CountDownLatch(1)
        val blocked = CountDownLatch(1)
        files.contents["new"] = ByteArray(0)
        files.onOpen = { blocked.countDown(); release.await() }
        val repository = repository(threads)
        try {
            repository.start("new", includePrivate = true)
            assertTrue(blocked.await(5, TimeUnit.SECONDS))
            repository.cancel()
            assertTrue(repository.startRestore("new"))
            assertEquals(BackupState.Running(BackupPhase.READING), repository.state.value)
        } finally {
            release.countDown()
        }
        assertEquals(BackupState.RestoreFailed(RestoreFailure.UNREADABLE), repository.await { it !is BackupState.Running })
        assertFalse(files.contents.containsKey("new"))
    }

    @Test fun killedRestoreIsReportedOnce() {
        markers.marker = marker
        File(tempDir, "backup1.json").writeText("private")
        val repository = repository()
        assertEquals(BackupState.Interrupted("old.json", RunKind.RESTORE), repository.state.value)
        assertFalse(repository.startRestore("old"))
        repository.onResultShown()
        repository.close()
        assertEquals(BackupState.Idle, repository().state.value)
        assertCleanedUp()
    }
}
