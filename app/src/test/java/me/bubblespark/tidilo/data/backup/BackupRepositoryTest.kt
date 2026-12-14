package me.bubblespark.tidilo.data.backup

import java.io.ByteArrayOutputStream
import java.io.File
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
        override fun read() = marker
        override fun write(marker: BackupMarker) { this.marker = marker }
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
            assertNoTemporaryFile()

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

            assertTrue(repository.start(create(), includePrivate = true))
            assertEquals(BackupState.Running(BackupPhase.COLLECTING), repository.state.value)
        } finally {
            release.countDown()
        }
        repository.await { it is BackupState.Finished }
        assertEquals("library", files.contents.getValue("new").decodeToString())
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
