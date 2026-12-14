package me.bubblespark.tidilo.data.backup

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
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

class BackupRepositoryTest {
    private val tempDir: File = Files.createTempDirectory("backup-test").toFile()
    private val direct = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    private val threads = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val markers = FakeMarkers()
    private val files = FakeDestination()
    private val counts = BackupCounts(2, 1, 3)

    private class NoSpace : IOException()

    private class FakeMarkers : BackupMarkerStore {
        @Volatile var marker: BackupMarker? = null
        @Volatile var onRead: () -> Unit = {}
        @Volatile var onWrite: () -> Unit = {}
        override fun read(): BackupMarker? {
            onRead()
            return marker
        }
        override fun write(marker: BackupMarker) {
            onWrite()
            this.marker = marker
        }
        override fun clear() { marker = null }
    }

    private class FakeDestination : BackupDestination {
        val contents: MutableMap<String, ByteArray> = ConcurrentHashMap()
        val unknownSize = mutableSetOf<String>()
        @Volatile var onOpen: (String) -> Unit = {}
        @Volatile var onWrite: () -> Unit = {}
        @Volatile var onClose: () -> Unit = {}

        override fun displayName(target: String) = "$target.json"
        override fun isEmpty(target: String) = target !in unknownSize && contents[target]?.isEmpty() == true
        override fun delete(target: String) { contents.remove(target) }
        override fun open(target: String): OutputStream {
            onOpen(target)
            if (target !in contents) throw FileNotFoundException(target)
            contents[target] = ByteArray(0)
            return object : ByteArrayOutputStream() {
                override fun write(b: ByteArray, off: Int, len: Int) {
                    onWrite()
                    super.write(b, off, len)
                    contents[target] = toByteArray()
                }
                override fun close() = onClose()
            }
        }
    }

    private fun repository(
        scope: CoroutineScope = direct,
        snapshot: BackupSnapshot = BackupSnapshot { out, _, _ ->
            out.write("library".toByteArray())
            counts
        }
    ) = BackupRepository(snapshot, files, markers, tempDir, { it is NoSpace }, scope)

    /** What the picker returns for a new file. */
    private fun create(target: String = "new") = target.also { files.contents[it] = ByteArray(0) }

    private fun assertNoTemporaryFile() = assertEquals(emptyList<String>(), tempDir.list()!!.toList())

    private fun BackupRepository.await(predicate: (BackupState) -> Boolean): BackupState =
        runBlocking { withTimeout(5_000) { state.first(predicate) } }

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition()) {
            check(System.nanoTime() < deadline) { "Timed out" }
            Thread.yield()
        }
    }

    @After fun tearDown() {
        direct.cancel()
        threads.cancel()
        tempDir.deleteRecursively()
    }

    @Test fun destinationIsOpenedOnlyAfterTheSnapshotIsComplete() {
        var snapshotEnded = false
        var endedAtOpen = false
        files.onOpen = { endedAtOpen = snapshotEnded }
        val repository = repository(snapshot = { out, _, _ ->
            out.write("library".toByteArray())
            counts.also { snapshotEnded = true }
        })
        assertTrue(repository.start(create(), includePrivate = true))
        assertEquals(BackupState.Finished(counts), repository.state.value)
        assertTrue(endedAtOpen)
        assertEquals("library", files.contents.getValue("new").decodeToString())
        assertNoTemporaryFile()
    }

    @Test fun markerStaysFromBeforeTheWorkUntilTheResultIsShown() {
        var duringWork: BackupMarker? = null
        val repository = repository(snapshot = { _, _, _ -> counts.also { duringWork = markers.marker } })
        repository.start(create(), includePrivate = true)
        val expected = BackupMarker(BackupMarker.BACKUP, "new.json")
        assertEquals(expected, duringWork)
        assertEquals(expected, markers.marker)
        repository.onResultShown()
        assertNull(markers.marker)
        assertEquals(BackupState.Finished(counts), repository.state.value)
        repository.close()
        assertEquals(BackupState.Idle, repository.state.value)
    }

    private fun assertWriteFailure() {
        val repository = repository()
        repository.start(create(), includePrivate = true)
        assertEquals(BackupState.Failed(BackupFailure.WRITE), repository.state.value)
        assertFalse("new" in files.contents)
        assertNoTemporaryFile()
    }

    @Test fun errorWhileWritingFails() {
        files.onWrite = { throw IOException("disk full") }
        assertWriteFailure()
    }

    @Test fun errorOnCloseFails() {
        files.onClose = { throw IOException("upload failed") }
        assertWriteFailure()
    }

    @Test fun refusedOpenFails() {
        files.onOpen = { throw SecurityException("revoked") }
        assertWriteFailure()
    }

    @Test fun noSpaceForTheTemporaryFileIsReported() {
        val repository = repository(snapshot = { _, _, _ -> throw NoSpace() })
        repository.start(create(), includePrivate = true)
        assertEquals(BackupState.Failed(BackupFailure.NO_SPACE), repository.state.value)
        assertFalse("new" in files.contents)
        assertNoTemporaryFile()
    }

    @Test fun failureBeforeWritingKeepsAFileThatMayHoldAnOlderBackup() {
        files.contents["old"] = "older backup".toByteArray()
        files.contents["unknown"] = ByteArray(0)
        files.unknownSize += "unknown"
        for (target in listOf("old", "unknown")) {
            val repository = repository(snapshot = { _, _, _ -> throw IOException() })
            markers.clear()
            repository.start(target, includePrivate = true)
            assertEquals(BackupState.Failed(BackupFailure.WRITE), repository.state.value)
            assertTrue(target, target in files.contents)
            repository.onResultShown()
        }
        assertEquals("older backup", files.contents.getValue("old").decodeToString())
    }

    @Test fun cancelWhileCollectingLeavesNothing() {
        val repository = repository(snapshot = { _, _, progress ->
            progress(1, 2)
            CompletableDeferred<BackupCounts>().await()
        })
        repository.start(create(), includePrivate = true)
        assertEquals(BackupState.Running(BackupPhase.COLLECTING, 1, 2), repository.state.value)
        repository.cancel()
        assertEquals(BackupState.Idle, repository.state.value)
        assertNull(markers.marker)
        assertFalse("new" in files.contents)
        assertNoTemporaryFile()
    }

    @Test fun cancelAfterTheEndKeepsTheResult() {
        val repository = repository()
        repository.start(create(), includePrivate = true)
        repository.cancel()
        assertEquals(BackupState.Finished(counts), repository.state.value)
        assertEquals("library", files.contents.getValue("new").decodeToString())
    }

    @Test fun blockedStorageAppHoldsUpNeitherCancelNorAnotherDestination() {
        val release = CountDownLatch(1)
        val blocked = CountDownLatch(1)
        files.onOpen = { if (it == "blocked") { blocked.countDown(); release.await() } }
        val repository = repository(threads)
        try {
            repository.start(create("blocked"), includePrivate = true)
            assertTrue(blocked.await(5, TimeUnit.SECONDS))
            repository.cancel()
            assertEquals(BackupState.Idle, repository.state.value)
            assertNull(markers.marker)
            waitUntil { tempDir.list()!!.isEmpty() }

            assertTrue(repository.start(create("other"), includePrivate = true))
            repository.await { it is BackupState.Finished }
        } finally {
            release.countDown()
        }
        waitUntil { "blocked" !in files.contents }
        assertEquals(BackupState.Finished(counts), repository.state.value)
        assertEquals(BackupMarker(BackupMarker.BACKUP, "other.json"), markers.marker)
        assertEquals("library", files.contents.getValue("other").decodeToString())
    }

    @Test fun sameDestinationWaitsForEveryCancelledRunAndTheWaitCanBeCancelled() {
        val release = CountDownLatch(1)
        val blocked = CountDownLatch(1)
        files.onOpen = { if (blocked.count > 0) { blocked.countDown(); release.await() } }
        val repository = repository(threads)
        try {
            repository.start(create(), includePrivate = true)
            assertTrue(blocked.await(5, TimeUnit.SECONDS))
            repository.cancel()

            assertTrue(repository.start("new", includePrivate = true))
            repository.cancel()
            assertEquals(BackupState.Idle, repository.state.value)
            waitUntil { "new" !in files.contents } // A cancelled wait removes its empty file too.

            files.contents["new"] = ByteArray(0)
            assertTrue(repository.start("new", includePrivate = true))
            assertEquals(BackupState.Running(BackupPhase.COLLECTING), repository.state.value)
        } finally {
            release.countDown()
        }
        repository.await { it is BackupState.Finished }
        assertEquals("library", files.contents.getValue("new").decodeToString())
    }

    /** Blocks the first run in its copy and cancels it, then starts a second one on the same file. */
    private fun withSecondRunOnTheSameFile(snapshot: BackupSnapshot? = null, block: (BackupRepository, release: () -> Unit) -> Unit) {
        val release = CountDownLatch(1)
        val blocked = CountDownLatch(1)
        files.onWrite = { if (blocked.count > 0) { blocked.countDown(); release.await() } }
        val repository = if (snapshot == null) repository(threads) else repository(threads, snapshot)
        try {
            repository.start(create(), includePrivate = true)
            assertTrue(blocked.await(5, TimeUnit.SECONDS))
            repository.cancel()
            assertTrue(repository.start("new", includePrivate = true))
            block(repository, release::countDown)
        } finally {
            release.countDown()
        }
    }

    @Test fun secondRunSavesToTheFileOfACancelledRun() = withSecondRunOnTheSameFile { repository, release ->
        release()
        assertEquals(BackupState.Finished(counts), repository.await { it !is BackupState.Running })
        assertEquals("library", files.contents.getValue("new").decodeToString())
    }

    @Test fun secondRunThatFailsDeletesTheFileOfACancelledRun() {
        var runs = 0
        files.unknownSize += "new"
        withSecondRunOnTheSameFile(snapshot = { out, _, _ ->
            if (++runs == 2) throw NoSpace()
            out.write("library".toByteArray())
            counts
        }) { repository, release ->
            release()
            assertEquals(BackupState.Failed(BackupFailure.NO_SPACE), repository.await { it !is BackupState.Running })
            waitUntil { !files.contents.containsKey("new") }
        }
    }

    @Test fun secondRunCancelledWhileWaitingLeavesTheCleanupToTheFirst() {
        files.unknownSize += "new"
        withSecondRunOnTheSameFile { repository, release ->
            repository.cancel()
            release()
            waitUntil { !files.contents.containsKey("new") }
            assertEquals(BackupState.Idle, repository.state.value)
        }
    }

    @Test fun unsavedMarkerFailsTheRunBeforeTheDestinationIsOpened() {
        var opened = false
        files.onOpen = { opened = true }
        markers.onWrite = { throw IOException("marker") }
        val repository = repository()
        repository.start(create(), includePrivate = true)
        assertEquals(BackupState.Failed(BackupFailure.WRITE), repository.state.value)
        assertFalse(opened)
        assertFalse(files.contents.containsKey("new"))
    }

    private fun withSlowStartup(block: (BackupRepository, finishStartup: () -> Unit) -> Unit) {
        val release = CountDownLatch(1)
        markers.marker = BackupMarker(BackupMarker.BACKUP, "lost.json")
        markers.onRead = { release.await() }
        try {
            block(repository(threads), release::countDown)
        } finally {
            release.countDown()
        }
    }

    @Test fun runStartedBeforeStartupEndsGivesWayToTheInterruptedMessage() = withSlowStartup { repository, finishStartup ->
        assertTrue(repository.start(create(), includePrivate = true))
        finishStartup()
        assertEquals(BackupState.Interrupted("lost.json"), repository.await { it !is BackupState.Running })
        waitUntil { !files.contents.containsKey("new") }
        assertEquals("lost.json", markers.marker?.fileName)
    }

    @Test fun cancelBeforeStartupEndsKeepsTheInterruptedMessage() = withSlowStartup { repository, finishStartup ->
        assertTrue(repository.start(create(), includePrivate = true))
        repository.cancel()
        finishStartup()
        repository.await { it == BackupState.Interrupted("lost.json") }
        assertEquals("lost.json", markers.marker?.fileName)
    }

    @Test fun cancelWaitsForNoDiskWork() {
        val writing = CountDownLatch(1)
        val release = CountDownLatch(1)
        markers.onWrite = { writing.countDown(); release.await() }
        val repository = repository(threads)
        try {
            repository.start(create(), includePrivate = true)
            assertTrue(writing.await(5, TimeUnit.SECONDS))
            val cancel = Thread(repository::cancel).apply { start(); join(2_000) }
            assertFalse("Cancel waited for the marker write", cancel.isAlive)
            assertEquals(BackupState.Idle, repository.state.value)
        } finally {
            release.countDown()
        }
        waitUntil { !files.contents.containsKey("new") && markers.marker == null && tempDir.list()!!.isEmpty() }
    }

    @Test fun discardDeletesOnlyAnEmptyFileNoRunUses() {
        val repository = repository(snapshot = { _, _, _ -> CompletableDeferred<BackupCounts>().await() })
        files.contents["old"] = "older backup".toByteArray()
        repository.start(create(), includePrivate = true)
        for (target in listOf(create("second"), "old", "new")) repository.discard(target)
        assertEquals(setOf("old", "new"), files.contents.keys.toSet())
    }

    @Test fun onlyOneRunAtATime() {
        val repository = repository(snapshot = { _, _, _ -> CompletableDeferred<BackupCounts>().await() })
        assertTrue(repository.start(create(), includePrivate = true))
        assertFalse(repository.start(create("second"), includePrivate = true))
        repository.onResultShown()
        repository.close()
        assertTrue(repository.state.value is BackupState.Running)
        assertEquals("new.json", markers.marker?.fileName)
    }

    @Test fun startupAfterAKillDeletesLeftoversAndReportsTheFileOnce() {
        File(tempDir, "backup1.json").writeText("private")
        markers.marker = BackupMarker(BackupMarker.BACKUP, "lost.json")
        val repository = repository()
        assertNoTemporaryFile()
        assertEquals(BackupState.Interrupted("lost.json"), repository.state.value)
        repository.onResultShown()
        repository.close()
        assertEquals(BackupState.Idle, repository.state.value)
        assertEquals(BackupState.Idle, repository().state.value)
    }
}
