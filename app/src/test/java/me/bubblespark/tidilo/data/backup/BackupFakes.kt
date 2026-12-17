package me.bubblespark.tidilo.data.backup

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap

internal class FakeMarkers : BackupMarkerStore {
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

internal class FakeDestination : BackupDestination {
    val contents: MutableMap<String, ByteArray> = ConcurrentHashMap()
    val unknownSize = mutableSetOf<String>()
    @Volatile var onRead: (String) -> Unit = {}
    @Volatile var onOpen: (String) -> Unit = {}
    @Volatile var onWrite: () -> Unit = {}
    @Volatile var onClose: () -> Unit = {}

    override fun displayName(target: String) = "$target.json"
    override fun isEmpty(target: String) = target !in unknownSize && contents[target]?.isEmpty() == true
    override fun delete(target: String) { contents.remove(target) }
    override fun read(target: String): InputStream {
        onRead(target)
        return contents[target]?.inputStream() ?: throw FileNotFoundException(target)
    }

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

/** Restores nothing. [onInspect] gets the content of the temporary file. */
internal class FakeRestore : LibraryRestore {
    val preview = RestorePreview(exportedAt = 1, bookmarks = 3, collections = 1, subscriptions = 1,
        newBookmarks = 2, existingBookmarks = 1, reassignable = 1)
    val result = RestoreResult(2, 1, emptyList(), 0, false, emptyList())
    val restored = mutableListOf<RestoreOptions>()
    var refreshed = 0
    var onInspect: suspend (String) -> Unit = {}
    var beforeCommit: suspend (progress: (Int, Int) -> Unit) -> Unit = {}
    var afterCommit: suspend () -> Unit = {}

    override suspend fun inspect(file: File): InspectedBackup {
        onInspect(file.readText())
        return InspectedBackup(preview, BackupContents(1, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
            emptyList(), emptyList()), emptyMap(), emptySet())
    }

    override suspend fun write(
        file: File, inspected: InspectedBackup, options: RestoreOptions,
        onProgress: (done: Int, total: Int) -> Unit, onCommit: () -> Unit
    ): RestoreResult {
        check(file.isFile)
        beforeCommit(onProgress)
        onCommit()
        restored += options
        afterCommit()
        return result
    }

    override suspend fun refresh() { refreshed++ }
}

/** Adds nothing. [preview] and [result] are what a browser bookmark run shows. */
internal class FakeBrowserBookmarks(override val maxBytes: Long? = null) : FileTransfer<String, BrowserBookmarkOptions> {
    val preview = BrowserBookmarkPreview(bookmarks = 3, folders = 1, newBookmarks = 2, existingBookmarks = 1,
        reassignable = 0, problems = 0)
    val result = BrowserBookmarkResult(2, 1, emptyList(), emptyList(), fetchingDetails = true)
    val written = mutableListOf<BrowserBookmarkOptions>()
    var inspected = 0
    var refreshed = 0
    var failure: Exception? = null

    override suspend fun inspect(file: File): String {
        inspected++
        failure?.let { throw it }
        return file.readText()
    }

    override fun preview(inspected: String): TransferPreview = preview

    override suspend fun write(
        file: File, inspected: String, options: BrowserBookmarkOptions,
        onProgress: (done: Int, total: Int) -> Unit, onCommit: () -> Unit
    ): TransferResult {
        check(file.isFile)
        onCommit()
        written += options
        return result
    }

    override suspend fun refresh() { refreshed++ }
}
