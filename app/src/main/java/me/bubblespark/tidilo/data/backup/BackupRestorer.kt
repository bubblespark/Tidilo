package me.bubblespark.tidilo.data.backup

import android.util.Log
import androidx.room.withTransaction
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import me.bubblespark.tidilo.data.CollectionPolicy
import me.bubblespark.tidilo.data.ModelName
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.BookmarkCollectionCrossRef
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.CandidateSource
import me.bubblespark.tidilo.data.db.DomainPolicyEntity
import me.bubblespark.tidilo.data.db.EngagementEventEntity
import me.bubblespark.tidilo.data.db.EntityCandidateEntity
import me.bubblespark.tidilo.data.db.KeywordTaggingEntity
import me.bubblespark.tidilo.data.db.TaggingState
import me.bubblespark.tidilo.data.entitySkeletonKey

/** [reassign] also puts bookmarks already in the library back into their collections. */
data class RestoreOptions(val readingHistory: Boolean = true, val reassign: Boolean = false) : TransferOptions

/** [reassignable] counts the bookmarks already in the library that [RestoreOptions.reassign] would change. */
data class RestorePreview(
    val exportedAt: Long?,
    override val bookmarks: Int,
    val collections: Int,
    val subscriptions: Int,
    val newBookmarks: Int,
    val existingBookmarks: Int,
    val reassignable: Int,
    val includesPrivate: Boolean = true,
    val problems: Int = 0
) : TransferPreview

data class RestoredCollection(val id: String, val title: String, val added: Int, val created: Boolean)

/** [collections] were created or gained bookmarks. [dailyFetchOff] is set only when a subscription was added. */
data class RestoreResult(
    val added: Int,
    val existing: Int,
    val collections: List<RestoredCollection>,
    val subscriptions: Int,
    val dailyFetchOff: Boolean,
    val problems: List<RestoreProblem>,
    val aliases: Int = 0,
    val dismissals: Int = 0,
    val mutes: Int = 0,
    val privateDomains: Int = 0
) : TransferResult {
    override val hasChanges: Boolean
        get() = added > 0 || collections.isNotEmpty() || subscriptions > 0 ||
            aliases > 0 || dismissals > 0 || mutes > 0 || privateDomains > 0
}

/**
 * A checked file. [rssRanks] orders its RSS bookmarks by position, newest first. [sampleDates] are the creation
 * times of its copies of the sample bookmark.
 */
internal class InspectedBackup(
    val preview: RestorePreview,
    val contents: BackupContents,
    val rssRanks: Map<Int, Int>,
    val sampleDates: Set<Long>
)

internal interface LibraryRestore : FileTransfer<InspectedBackup, RestoreOptions> {
    override fun preview(inspected: InspectedBackup): TransferPreview = inspected.preview

    override suspend fun write(
        file: File, inspected: InspectedBackup, options: RestoreOptions,
        onProgress: (done: Int, total: Int) -> Unit, onCommit: () -> Unit
    ): RestoreResult
}

internal class BackupRestorer(
    private val database: AppDatabase,
    private val awaitLibrary: suspend () -> Unit,
    private val snapshotLock: suspend (suspend () -> Unit) -> Unit,
    private val isDailyFetchOn: suspend () -> Boolean,
    /** Gets the committed domain settings. Must not fail or read the database. */
    private val onDomainsCommitted: (List<DomainPolicyEntity>) -> Unit,
    private val refreshers: List<suspend () -> Unit>,
    private val clock: () -> Long = System::currentTimeMillis
) : LibraryRestore {
    private val reader = BackupFileReader(clock)
    private val dao = database.backupDao()
    private val bookmarkDao = database.bookmarkDao()

    override suspend fun inspect(file: File): InspectedBackup {
        awaitLibrary()
        val seenUrls = HashSet<String>()
        var existing = 0
        var total = 0
        val rss = mutableListOf<Pair<Int, Long>>()
        val sampleDates = mutableSetOf<Long>()
        val wanted = mutableMapOf<String, MutableSet<String>>()
        val contents = readPages(file) { page ->
            val ids = idsByUrl(page)
            for (bookmark in page) {
                val entity = bookmark.entity
                total++
                if (entity.url == SAMPLE_URL) sampleDates += entity.createdAt
                if (entity.rssFeedId != null) rss += bookmark.position to entity.createdAt
                val id = ids[entity.url]
                if (!seenUrls.add(entity.url) || id != null) existing++
                if (id != null) wanted.getOrPut(id) { mutableSetOf() } += bookmark.collectionIds
            }
        }
        // The restore treats an untouched sample as missing, so its copy in the file is a new bookmark.
        val untouched = untouchedSample(sampleDates)
        if (untouched != null && untouched.url in seenUrls) {
            existing--
            wanted -= untouched.id
        }
        val available = contents.collections.mapTo(HashSet()) { it.id } + dao.collections().map { it.id }
        val reassignable = wanted.entries.chunked(PAGE_SIZE).sumOf { chunk ->
            val current = dao.memberships(chunk.map { it.key }).groupBy({ it.bookmarkId }, { it.collectionId })
            chunk.count { (id, collections) -> collections.any { it in available && it !in current[id].orEmpty() } }
        }
        return InspectedBackup(
            preview = RestorePreview(contents.exportedAt, total, contents.collections.size, contents.feeds.count { !it.deleted },
                newBookmarks = total - existing, existingBookmarks = existing, reassignable = reassignable,
                includesPrivate = contents.includesPrivate, problems = contents.problems.size),
            contents = contents,
            rssRanks = rss.sortedWith(compareByDescending<Pair<Int, Long>> { it.second }.thenBy { it.first })
                .mapIndexed { rank, (position, _) -> position to rank }.toMap(),
            sampleDates = sampleDates
        )
    }

    override suspend fun write(
        file: File, inspected: InspectedBackup, options: RestoreOptions,
        onProgress: (done: Int, total: Int) -> Unit, onCommit: () -> Unit
    ): RestoreResult {
        val dailyFetchOn = isDailyFetchOn()
        lateinit var result: RestoreResult
        snapshotLock {
            val writer = Writer(file, inspected, options, dailyFetchOn, onProgress)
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

    override suspend fun refresh() = refreshers.forEach { attempt(it) }

    /** The library is already committed, so a failure here must not be reported as a failed restore. */
    private suspend fun attempt(step: suspend () -> Unit) {
        try {
            step()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("BackupRestorer", "Refresh after a restore failed; the next start repairs it", e)
        }
    }

    private suspend fun readPages(file: File, onPage: suspend (List<BackupBookmark>) -> Unit): BackupContents {
        val page = mutableListOf<BackupBookmark>()
        val contents = reader.read(file) {
            page += it
            if (page.size == PAGE_SIZE) {
                onPage(page)
                page.clear()
            }
        }
        if (page.isNotEmpty()) onPage(page)
        return contents
    }

    private suspend fun idsByUrl(page: List<BackupBookmark>): Map<String, String> =
        dao.identitiesByUrl(page.map { it.entity.url }.distinct()).associate { it.url to it.id }

    /**
     * The sample bookmark that versions up to 0.6.5 added to an empty library, if the user never edited it. One with
     * the creation time of the file's copy came from this file: it stays, so that a second restore adds nothing.
     */
    private suspend fun untouchedSample(sampleDates: Set<Long>): BookmarkEntity? =
        bookmarkDao.getBookmarkById(SAMPLE_ID)?.takeIf {
            it.url == SAMPLE_URL && it.updatedAt == it.createdAt && !it.isLiked && it.createdAt !in sampleDates &&
                dao.memberships(listOf(it.id)).isEmpty()
        }

    /** One restore, inside its transaction. The steps of [write] depend on their order. */
    private inner class Writer(
        private val file: File,
        private val backup: InspectedBackup,
        private val options: RestoreOptions,
        private val dailyFetchOn: Boolean,
        private val onProgress: (Int, Int) -> Unit
    ) {
        /** Domain settings written so far. */
        val domains = mutableListOf<DomainPolicyEntity>()
        private val contents = backup.contents
        private val now = clock()
        private val feedIds = mutableMapOf<String, String>()
        private val addedUrls = HashSet<String>()
        private val addedTo = mutableMapOf<String, Int>()
        private lateinit var privateOnlyHere: Set<String>
        private lateinit var collectionIds: Set<String>
        private var existing = 0
        private var done = 0
        private var privateDomainChanges = 0

        suspend fun write(): RestoreResult {
            onProgress(0, backup.preview.bookmarks)
            untouchedSample(backup.sampleDates)?.let {
                bookmarkDao.deleteById(it.id)
                dao.deleteEvents(listOf(it.id))
                dao.deleteTaggingStates(listOf(it.id))
                dao.deleteRunAdditions(listOf(it.id))
                database.discoverDao().deleteSuppression(it.id)
            }
            val privateDomains = writeDomains()
            val created = writeCollections()
            val subscriptions = writeFeeds()
            // Before the bookmarks: only keywords of this device may block an alias, and no added bookmark may hold a source.
            val addedAliases = writeAliases()
            readPages(file, ::writePage)
            val addedDismissals = if (contents.dismissals.isNotEmpty()) {
                database.entityMergeDao().insertDismissals(contents.dismissals).count { it != -1L }
            } else {
                0
            }
            val addedMutes = if (contents.mutes.isNotEmpty()) {
                database.discoverDao().insertMutes(contents.mutes).count { it != -1L }
            } else {
                0
            }
            database.discoverDao().markAllStale()
            return RestoreResult(
                added = addedUrls.size,
                existing = existing,
                collections = dao.collections().filter { it.id in created || it.id in addedTo }
                    .map { RestoredCollection(it.id, it.title, addedTo[it.id] ?: 0, created = it.id in created) }.sortedBy { it.title },
                subscriptions = subscriptions,
                dailyFetchOff = subscriptions > 0 && !dailyFetchOn,
                problems = contents.problems.map { problem ->
                    if (problem.domains.any { it in privateDomains }) problem.copy(isPrivate = true) else problem
                },
                aliases = addedAliases,
                dismissals = addedDismissals,
                mutes = addedMutes,
                privateDomains = privateDomainChanges
            )
        }

        private suspend fun writeDomains(): Set<String> {
            val privateHere = dao.privateDomains().toSet()
            val privateInFile = contents.domains.filter { it.isPrivate }.mapTo(HashSet()) { it.domain }
            val policies = database.domainPolicyDao()
            for (row in contents.domains) {
                val current = policies.getByDomain(row.domain)
                val merged = current?.copy(isPrivate = current.isPrivate || row.isPrivate,
                    displayName = current.displayName.ifBlank { row.displayName }) ?: row
                if (merged != current) {
                    policies.upsert(merged)
                    if (merged.isPrivate && current?.isPrivate != true) privateDomainChanges++
                }
                domains += merged
                // Not for a domain that already was Private: the user may have made some of its bookmarks public.
                if (row.isPrivate && current?.isPrivate != true) bookmarkDao.updateDomainPrivate(row.domain, true)
            }
            privateOnlyHere = privateHere - privateInFile
            return privateHere + privateInFile
        }

        private suspend fun writeCollections(): Set<String> {
            val current = dao.collections()
            val here = current.mapTo(HashSet()) { it.id }
            val added = contents.collections.filter { it.id !in here }.distinctBy { it.id }
            // Pins here stay; the file's earliest pins take the free places.
            val freePlaces = (CollectionPolicy.MAX_PINNED - current.count { it.pinnedAt != null }).coerceAtLeast(0)
            val pinned = added.filter { it.pinnedAt != null }.sortedBy { it.pinnedAt }.take(freePlaces).mapTo(HashSet()) { it.id }
            val missing = added.map { if (it.id in pinned) it else it.copy(pinnedAt = null) }
            if (missing.isNotEmpty()) database.collectionDao().insertAll(missing)
            val created = missing.mapTo(HashSet()) { it.id }
            collectionIds = here + created
            return created
        }

        private suspend fun writeFeeds(): Int {
            val rss = database.rssDao()
            var subscribed = 0
            for (feed in contents.feeds) {
                val current = rss.feedByUrl(feed.url)
                val id = current?.id ?: feed.id.takeIf { rss.feed(it) == null } ?: UUID.randomUUID().toString()
                feedIds[feed.id] = id
                if (current == null || (current.deleted && !feed.deleted)) {
                    // The file's row has no validators; keeping the old ones would hide articles behind a 304 reply.
                    rss.putFeed(feed.copy(id = id, revision = (current?.revision ?: -1) + 1))
                    if (!feed.deleted) subscribed++
                }
            }
            return subscribed
        }

        /** Each row is checked against the ones added before it too, so the file cannot bring in a chain. */
        private suspend fun writeAliases(): Int {
            var added = 0
            for (alias in contents.aliases) {
                val blocked = dao.hasKeyword(alias.fromKey) || bookmarkDao.aliasFor(alias.fromKey) != null ||
                    dao.isAliasTarget(alias.fromKey) || bookmarkDao.aliasFor(alias.toKey) != null
                if (!blocked) {
                    database.entityMergeDao().upsertAlias(alias)
                    added++
                }
            }
            return added
        }

        private suspend fun writePage(page: List<BackupBookmark>) {
            currentCoroutineContext().ensureActive()
            val here = idsByUrl(page)
            val missing = mutableListOf<BackupBookmark>()
            val memberships = mutableListOf<BookmarkCollectionCrossRef>()
            for (bookmark in page) {
                val url = bookmark.entity.url
                val id = here[url]
                when {
                    url in addedUrls -> existing++
                    id != null -> {
                        existing++
                        if (options.reassign) memberships += memberships(id, bookmark)
                    }
                    else -> {
                        addedUrls += url
                        missing += bookmark
                    }
                }
            }
            val added = withFreeIds(missing)
            if (added.isNotEmpty()) writeBookmarks(added)
            for ((id, bookmark) in added) memberships += memberships(id, bookmark)
            writeMemberships(memberships)
            done += page.size
            onProgress(done, backup.preview.bookmarks)
        }

        /** An ID that another URL uses here, also in Trash, does not identify this bookmark. */
        private suspend fun withFreeIds(bookmarks: List<BackupBookmark>): List<Pair<String, BackupBookmark>> {
            if (bookmarks.isEmpty()) return emptyList()
            val urls = dao.identitiesById(bookmarks.map { it.entity.id }.distinct()).groupBy({ it.id }, { it.url })
            val used = HashSet<String>()
            return bookmarks.map { bookmark ->
                val id = bookmark.entity.id
                val free = urls[id].orEmpty().all { it == bookmark.entity.url } && used.add(id)
                (if (free) id else UUID.randomUUID().toString()) to bookmark
            }
        }

        private suspend fun writeBookmarks(added: List<Pair<String, BackupBookmark>>) {
            val rows = added.map { (id, bookmark) -> row(id, bookmark) }
            bookmarkDao.insertAll(rows)
            val unlisted = rows.mapNotNull { it.domain }.distinct().map { DomainPolicyEntity(it) }
            database.domainPolicyDao().insertAllIgnore(unlisted)
            domains += unlisted
            writePageTags(added)
            writeModelCandidates(added)
            writeTaggingStates(added)
            writeEvents(added)
            val suppressions = added.mapNotNull { (id, bookmark) -> bookmark.suppression?.copy(bookmarkId = id) }
            if (suppressions.isNotEmpty()) dao.insertMissingSuppressions(suppressions)
        }

        private fun row(id: String, bookmark: BackupBookmark): BookmarkEntity {
            val entity = bookmark.entity
            val feedId = entity.rssFeedId?.let { feedIds[it] }
            val interacted = entity.lastInteractedAt.takeIf { options.readingHistory }
            return entity.copy(
                id = id,
                rssFeedId = feedId,
                isPrivate = entity.isPrivate || entity.domain in privateOnlyHere,
                // With their old dates, most articles would expire in the next maintenance run.
                createdAt = if (feedId != null && interacted == null) now - backup.rssRanks.getValue(bookmark.position) else entity.createdAt,
                lastInteractedAt = if (feedId != null && interacted != null) now else interacted
            )
        }

        private suspend fun writePageTags(added: List<Pair<String, BackupBookmark>>) = insertPageTags(database,
            added.map { (id, bookmark) -> PageTags(id, bookmark.pageTags, bookmark.entity.entities) })

        private suspend fun writeModelCandidates(added: List<Pair<String, BackupBookmark>>) {
            val values = added.flatMapTo(LinkedHashSet()) { (_, bookmark) ->
                if (bookmark.modelCandidates.isEmpty()) emptyList() else bookmark.modelCandidates.map { it.value } + bookmark.entity.entities
            }.toList()
            if (values.isEmpty()) return
            val resolved = values.zip(bookmarkDao.resolveAliasSpellings(values)).toMap()
            val rows = added.flatMap { (id, bookmark) ->
                if (bookmark.modelCandidates.isEmpty()) return@flatMap emptyList()
                val owned = bookmark.entity.entities.mapTo(HashSet()) { entitySkeletonKey(resolved.getValue(it)) }
                val kept = LinkedHashMap<String, ModelName>()
                for (candidate in bookmark.modelCandidates) {
                    val value = resolved.getValue(candidate.value)
                    val key = entitySkeletonKey(value)
                    if (key.isEmpty() || key in owned) continue
                    val current = kept[key]
                    if (current == null || candidate.percentage > current.percentage) {
                        kept[key] = ModelName(value, candidate.percentage)
                    }
                }
                kept.values.mapIndexed { position, candidate ->
                    EntityCandidateEntity(id, position, candidate.value, source = CandidateSource.MODEL, percentage = candidate.percentage)
                }
            }
            if (rows.isNotEmpty()) database.entityCandidateDao().insertAll(rows)
        }

        private suspend fun writeTaggingStates(added: List<Pair<String, BackupBookmark>>) {
            val ids = added.map { it.first }
            // Tagging state and run additions outlive deletion and Trash, so an old row for this ID can still sit on the phone.
            dao.deleteTaggingStates(ids)
            dao.deleteRunAdditions(ids)
            val rows = added.mapNotNull { (id, bookmark) ->
                bookmark.taggingState?.let { state ->
                    val restored = if (state == TaggingState.WAITING) TaggingState.LEFT_OVER else state
                    KeywordTaggingEntity(id, restored, inRun = false)
                }
            }
            if (rows.isNotEmpty()) database.keywordTaggingDao().insertNew(rows)
        }

        /** Maintenance takes the highest row ID for the latest event, so the events of a bookmark go in by time. */
        private suspend fun writeEvents(added: List<Pair<String, BackupBookmark>>) {
            val ids = added.map { it.first }
            // Events outlive a move to Trash.
            val here = dao.events(ids).groupBy { it.bookmarkId }
            if (here.isNotEmpty()) dao.deleteEvents(ids)
            if (!options.readingHistory) return
            val rows = added.flatMap { (id, bookmark) ->
                merge(here[id].orEmpty().map { it.copy(id = 0) }, bookmark.events.map { it.copy(bookmarkId = id) })
            }
            if (rows.isNotEmpty()) database.engagementDao().insertAll(rows)
        }

        /** Keeps the larger number of equal events: former counters were migrated to several identical ones. */
        private fun merge(here: List<EngagementEventEntity>, saved: List<EngagementEventEntity>): List<EngagementEventEntity> {
            val unmatched = here.groupingBy { it }.eachCount().toMutableMap()
            val missing = saved.filter { event ->
                val count = unmatched[event] ?: 0
                if (count > 0) unmatched[event] = count - 1
                count == 0
            }
            return (here + missing).sortedBy { it.at }
        }

        private fun memberships(id: String, bookmark: BackupBookmark) =
            bookmark.collectionIds.filter { it in collectionIds }.map { BookmarkCollectionCrossRef(id, it) }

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
        const val SAMPLE_ID = "b1"
        const val SAMPLE_URL = "https://github.com/bubblespark/Tidilo"
    }
}

/** The page tags of a newly written bookmark [id] that already holds the keywords [entities]. */
internal class PageTags(val id: String, val tags: List<String>, val entities: List<String> = emptyList())

/**
 * Writes page tags as entity candidates, spelled as aliases say, skipping repeats and the bookmark's own keywords.
 * Not through EntityCandidateStore, which would promote tags and change keywords of other bookmarks.
 */
internal suspend fun insertPageTags(database: AppDatabase, bookmarks: List<PageTags>) {
    val values = bookmarks.flatMapTo(LinkedHashSet()) { it.tags + it.entities }.toList()
    if (values.isEmpty()) return
    val resolved = values.zip(database.bookmarkDao().resolveAliasSpellings(values)).toMap()
    val rows = bookmarks.flatMap { bookmark ->
        val owned = bookmark.entities.mapTo(HashSet()) { entitySkeletonKey(resolved.getValue(it)) }
        bookmark.tags.map { resolved.getValue(it) }
            .filter { tag -> entitySkeletonKey(tag).let { it.isNotEmpty() && owned.add(it) } }
            .mapIndexed { position, value -> EntityCandidateEntity(bookmark.id, position, value) }
    }
    if (rows.isNotEmpty()) database.entityCandidateDao().insertAll(rows)
}
