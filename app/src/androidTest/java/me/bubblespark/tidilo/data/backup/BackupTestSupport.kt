package me.bubblespark.tidilo.data.backup

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/** A repository that touches neither the library nor a storage app. A run works until [counts] completes. */
internal class HeldBackup(
    initialMarker: BackupMarker? = null,
    private val onReadMarker: () -> Unit = {}
) : AutoCloseable {
    val counts = CompletableDeferred<BackupCounts>()
    /** Completes a confirmed restore. */
    val restored = CompletableDeferred<RestoreResult>()
    @Volatile var includedPrivate: Boolean? = null
    @Volatile var marker: BackupMarker? = initialMarker
    val deleted = CopyOnWriteArrayList<String>()
    private val tempDir = Files.createTempDirectory("held-backup").toFile()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    val repository = BackupRepository(
        snapshot = { _, includePrivate, _ ->
            includedPrivate = includePrivate
            counts.await()
        },
        library = object : LibraryRestore {
            override suspend fun inspect(file: File) = InspectedBackup(
                RestorePreview(0, bookmarks = 1, collections = 0, subscriptions = 0, newBookmarks = 1, existingBookmarks = 0, reassignable = 0),
                BackupContents(0, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList()),
                emptyMap(), emptySet())
            override suspend fun write(file: File, inspected: InspectedBackup, options: RestoreOptions,
                onProgress: (Int, Int) -> Unit, onCommit: () -> Unit): RestoreResult = restored.await().also { onCommit() }
            override suspend fun refresh() = Unit
        },
        destination = object : BackupDestination {
            override fun displayName(target: String) = target
            override fun isEmpty(target: String) = true
            override fun open(target: String): OutputStream = ByteArrayOutputStream()
            override fun read(target: String): InputStream = ByteArray(0).inputStream()
            override fun delete(target: String) { deleted += target }
        },
        markers = object : BackupMarkerStore {
            override fun read(): BackupMarker? {
                onReadMarker()
                return marker
            }
            override fun write(marker: BackupMarker) { this@HeldBackup.marker = marker }
            override fun clear() { marker = null }
        },
        tempDir = tempDir,
        isNoSpace = { false },
        scope = scope,
        browserBookmarks = object : FileTransfer<Unit, BrowserBookmarkOptions> {
            override suspend fun inspect(file: File) = throw BackupFormatException(RestoreFailure.NOT_BOOKMARKS)
            override fun preview(inspected: Unit): TransferPreview = error("Never inspected")
            override suspend fun write(file: File, inspected: Unit, options: BrowserBookmarkOptions,
                onProgress: (Int, Int) -> Unit, onCommit: () -> Unit): TransferResult = error("Never inspected")
            override suspend fun refresh() = Unit
        }
    )

    override fun close() {
        scope.cancel()
        tempDir.deleteRecursively()
    }
}
