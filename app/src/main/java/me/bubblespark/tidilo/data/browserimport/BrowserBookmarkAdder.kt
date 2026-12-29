package me.bubblespark.tidilo.data.browserimport

import android.util.Log
import androidx.room.withTransaction
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import me.bubblespark.tidilo.data.DomainIconManager
import me.bubblespark.tidilo.data.backup.BackupFormatException
import me.bubblespark.tidilo.data.backup.BrowserBookmarkOptions
import me.bubblespark.tidilo.data.backup.BrowserBookmarkPreview
import me.bubblespark.tidilo.data.backup.BrowserBookmarkResult
import me.bubblespark.tidilo.data.backup.FileTransfer
import me.bubblespark.tidilo.data.backup.PageTags
import me.bubblespark.tidilo.data.backup.RestoreFailure
import me.bubblespark.tidilo.data.backup.RestoreItemKind
import me.bubblespark.tidilo.data.backup.RestoreProblemReason
import me.bubblespark.tidilo.data.backup.RestoredCollection
import me.bubblespark.tidilo.data.backup.TransferPreview
import me.bubblespark.tidilo.data.backup.insertPageTags
import me.bubblespark.tidilo.data.backup.restoreProblem
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.BookmarkCollectionCrossRef
import me.bubblespark.tidilo.data.db.BookmarkEnrichmentEntity
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.CollectionEntity
import me.bubblespark.tidilo.data.db.DomainPolicyEntity
import me.bubblespark.tidilo.data.db.KeywordTaggingEntity
import me.bubblespark.tidilo.data.db.TaggingState
import me.bubblespark.tidilo.data.keywordmodel.KeywordTagging

/** A read browser bookmark file. [names] gives the collection title of each folder path. */
internal class InspectedBrowserFile(
    val file: BrowserBookmarkFile,
    val names: Map<List<String>, String>,
    val preview: BrowserBookmarkPreview
)

/**
 * Adds the bookmarks of a browser export file to the library: bookmarks, collections, memberships, and the page
 * details queue, in one transaction. Bookmarks already in the library are never changed.
 */
internal class BrowserBookmarkAdder(
    private val database: AppDatabase,
    private val awaitLibrary: suspend () -> Unit,
    private val snapshotLock: suspend (suspend () -> Unit) -> Unit,
    /** The localized name of a folder without one. */
    private val untitledFolder: () -> String,
    /** Gets the committed domain settings. Must not fail or read the database. */
    private val onDomainsCommitted: (List<DomainPolicyEntity>) -> Unit,
    private val refreshers: List<suspend () -> Unit>,
    private val keywordTagging: KeywordTagging = KeywordTagging.Off,
    private val clock: () -> Long = System::currentTimeMillis
) : FileTransfer<InspectedBrowserFile, BrowserBookmarkOptions> {
    override val maxBytes: Long = MAX_BROWSER_BOOKMARK_FILE_BYTES
    private val dao = database.backupDao()

    override suspend fun inspect(file: File): InspectedBrowserFile {
        awaitLibrary()
        val parsed = try {
            BrowserBookmarkParser.parse(file)
        } catch (e: BrowserBookmarkFileException) {
            throw BackupFormatException(
                when (e.reason) {
                    BrowserBookmarkFileException.Reason.NOT_BOOKMARK_FILE -> RestoreFailure.NOT_BOOKMARKS
                    BrowserBookmarkFileException.Reason.TOO_LARGE -> RestoreFailure.TOO_LARGE
                }
            )
        }
        val names = BrowserBookmarkRules.collectionNames(parsed.bookmarks.flatMap { it.folders }, untitledFolder())
        val existing = idsByUrl(parsed.bookmarks)
        val collections = collectionsByTitle()
        val reassignable = parsed.bookmarks.filter { it.url in existing && it.folders.isNotEmpty() }.chunked(PAGE_SIZE).sumOf { page ->
            val current = dao.memberships(page.map { existing.getValue(it.url) }).groupBy({ it.bookmarkId }, { it.collectionId })
            page.count { bookmark ->
                val memberOf = current[existing.getValue(bookmark.url)].orEmpty()
                bookmark.folders.any { path -> collections[names.getValue(path)]?.let { it !in memberOf } ?: true }
            }
        }
        val preview = BrowserBookmarkPreview(
            bookmarks = parsed.bookmarks.size,
            folders = names.values.distinct().size,
            newBookmarks = parsed.bookmarks.count { it.url !in existing },
            existingBookmarks = parsed.bookmarks.count { it.url in existing },
            reassignable = reassignable,
            problems = parsed.unreadable.size
        )
        return InspectedBrowserFile(parsed, names, preview)
    }

    override fun preview(inspected: InspectedBrowserFile): TransferPreview = inspected.preview

    override suspend fun write(
        file: File, inspected: InspectedBrowserFile, options: BrowserBookmarkOptions,
        onProgress: (done: Int, total: Int) -> Unit, onCommit: () -> Unit
    ): BrowserBookmarkResult {
        lateinit var result: BrowserBookmarkResult
        keywordTagging.prepare()
        snapshotLock {
            val writer = Writer(inspected, options, onProgress)
            result = database.withTransaction {
                writer.write().also {
                    currentCoroutineContext().ensureActive()
                    onCommit()
                }
            }
            onDomainsCommitted(writer.domains)
        }
        return result
    }

    override suspend fun refresh() = refreshers.forEach { step ->
        try {
            step()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The bookmarks are committed; the next start repairs what is derived from them.
            Log.w("BrowserBookmarkAdder", "Refresh after adding browser bookmarks failed", e)
        }
    }

    private suspend fun idsByUrl(bookmarks: List<BrowserBookmark>): Map<String, String> =
        bookmarks.map { it.url }.chunked(PAGE_SIZE).flatMap { dao.identitiesByUrl(it) }.associate { it.url to it.id }

    /** The oldest collection of each title, so adding the same file twice reuses the same ones. */
    private suspend fun collectionsByTitle(): Map<String, String> =
        dao.collections().groupBy { it.title }.mapValues { (_, same) -> same.minWith(compareBy({ it.createdAt }, { it.id })).id }

    /** One add, inside its transaction. Everything is read again here, since the library may have changed. */
    private inner class Writer(
        private val inspected: InspectedBrowserFile,
        private val options: BrowserBookmarkOptions,
        private val onProgress: (Int, Int) -> Unit
    ) {
        /** Domain settings written so far. */
        val domains = mutableListOf<DomainPolicyEntity>()
        private val bookmarks = inspected.file.bookmarks
        private val now = clock()
        private val addedTo = mutableMapOf<String, Int>()

        suspend fun write(): BrowserBookmarkResult {
            onProgress(0, bookmarks.size)
            val privateDomains = dao.privateDomains().toSet()
            val existing = idsByUrl(bookmarks)
            existing.keys.chunked(PAGE_SIZE).forEach { dao.keepRssArticles(it) }
            val (collectionIds, created) = writeCollections(existing)
            val createdAt = BrowserBookmarkRules.createdAt(bookmarks.map { it.addDateMillis }, now)
            var added = 0
            bookmarks.withIndex().chunked(PAGE_SIZE).forEach { page ->
                currentCoroutineContext().ensureActive()
                val rows = mutableListOf<BookmarkEntity>()
                val memberships = mutableListOf<BookmarkCollectionCrossRef>()
                val tags = mutableListOf<PageTags>()
                for ((index, bookmark) in page) {
                    val existingId = existing[bookmark.url]
                    val id = existingId ?: UUID.randomUUID().toString()
                    if (existingId == null) {
                        val domain = DomainIconManager.extractDomain(bookmark.url)
                        rows += BookmarkEntity(id, bookmark.title, bookmark.url, description = "",
                            createdAt = createdAt[index], updatedAt = createdAt[index], note = bookmark.note,
                            isPrivate = domain != null && domain in privateDomains)
                        tags += PageTags(id, bookmark.tags)
                    }
                    if (options.collections && (existingId == null || options.reassign)) {
                        memberships += bookmark.folders.map { BookmarkCollectionCrossRef(id, collectionIds.getValue(inspected.names.getValue(it))) }
                    }
                }
                if (rows.isNotEmpty()) writeBookmarks(rows, tags)
                writeMemberships(memberships)
                added += rows.size
                onProgress(page.last().index + 1, bookmarks.size)
            }
            database.discoverDao().markAllStale()
            return BrowserBookmarkResult(
                added = added,
                existing = bookmarks.size - added,
                collections = dao.collections().filter { it.id in created || it.id in addedTo }
                    .map { RestoredCollection(it.id, it.title, addedTo[it.id] ?: 0, created = it.id in created) }.sortedBy { it.title },
                problems = inspected.file.unreadable.mapIndexed { index, link ->
                    val domain = problemDomain(link.href)
                    restoreProblem(RestoreItemKind.BOOKMARK, index + 1, link.title,
                        if (link.reason == UnreadableLink.Reason.NOT_WEB) RestoreProblemReason.NOT_WEB else RestoreProblemReason.INVALID_URL,
                        isPrivate = domain != null && domain in privateDomains, domains = listOfNotNull(domain), url = link.href)
                },
                fetchingDetails = options.fetchDetails && added > 0
            )
        }

        /**
         * Creates a collection for each folder name that gains a bookmark and has no collection of that title yet, so
         * no empty collection is made. Returns the ID of every title and the IDs created.
         */
        private suspend fun writeCollections(existing: Map<String, String>): Pair<Map<String, String>, Set<String>> {
            if (!options.collections) return emptyMap<String, String>() to emptySet()
            val wanted = LinkedHashSet<String>()
            for (bookmark in bookmarks) {
                if (bookmark.url !in existing || options.reassign) bookmark.folders.mapTo(wanted) { inspected.names.getValue(it) }
            }
            val here = collectionsByTitle()
            // Collections list newest first, so earlier folders get later times to keep the file's order.
            val rows = wanted.filter { it !in here }.mapIndexed { index, title ->
                CollectionEntity(UUID.randomUUID().toString(), title, description = "", presetIconId = "folder",
                    customSymbol = null, colorIndex = index % COLORS, createdAt = now - index, updatedAt = now - index)
            }
            if (rows.isNotEmpty()) database.collectionDao().insertAll(rows)
            return here + rows.associate { it.title to it.id } to rows.mapTo(HashSet()) { it.id }
        }

        private suspend fun writeBookmarks(rows: List<BookmarkEntity>, tags: List<PageTags>) {
            database.bookmarkDao().insertAll(rows)
            val unlisted = rows.mapNotNull { it.domain }.distinct().map { DomainPolicyEntity(it) }
            database.domainPolicyDao().insertAllIgnore(unlisted)
            domains += unlisted
            insertPageTags(database, tags)
            if (options.fetchDetails) database.bookmarkEnrichmentDao().insertAll(rows.map { BookmarkEnrichmentEntity(it.id) })
            if (keywordTagging.isOn) database.keywordTaggingDao().insertNew(rows.map { KeywordTaggingEntity(it.id, TaggingState.WAITING) })
        }

        private suspend fun writeMemberships(rows: List<BookmarkCollectionCrossRef>) {
            if (rows.isEmpty()) return
            val here = dao.memberships(rows.map { it.bookmarkId }.distinct()).toSet()
            val missing = rows.distinct().filter { it !in here }
            if (missing.isNotEmpty()) database.collectionDao().insertMemberships(missing)
            for (row in missing) addedTo[row.collectionId] = (addedTo[row.collectionId] ?: 0) + 1
        }
    }

    private companion object {
        /** Also the most values one query takes. */
        const val PAGE_SIZE = 500
        const val COLORS = 8
        private val RAW_HOST = Regex("""^https?://(?:[^/?#@]*@)?([^/:?#]+)""", RegexOption.IGNORE_CASE)

        /** Also for a broken URL, so an unreadable item on a Private domain is masked. */
        fun problemDomain(href: String): String? = DomainIconManager.extractDomain(href)
            ?: RAW_HOST.find(href.trim())?.groupValues?.get(1)?.lowercase()?.removePrefix("www.")
    }
}
