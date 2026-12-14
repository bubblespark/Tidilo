package me.bubblespark.tidilo.data.backup

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/** A repository that touches neither the library nor a storage app. A run works until [counts] completes. */
internal class HeldBackup : AutoCloseable {
    val counts = CompletableDeferred<BackupCounts>()
    @Volatile var includedPrivate: Boolean? = null
    val deleted = CopyOnWriteArrayList<String>()
    private val tempDir = Files.createTempDirectory("held-backup").toFile()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    val repository = BackupRepository(
        snapshot = { _, includePrivate, _ ->
            includedPrivate = includePrivate
            counts.await()
        },
        destination = object : BackupDestination {
            override fun displayName(target: String) = target
            override fun isEmpty(target: String) = true
            override fun open(target: String): OutputStream = ByteArrayOutputStream()
            override fun delete(target: String) { deleted += target }
        },
        markers = object : BackupMarkerStore {
            override fun read(): BackupMarker? = null
            override fun write(marker: BackupMarker) = Unit
            override fun clear() = Unit
        },
        tempDir = tempDir,
        isNoSpace = { false },
        scope = scope
    )

    override fun close() {
        scope.cancel()
        tempDir.deleteRecursively()
    }
}
