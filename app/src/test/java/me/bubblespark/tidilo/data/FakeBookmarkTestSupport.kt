package me.bubblespark.tidilo.data

import androidx.paging.PagingSource
import androidx.room.DatabaseConfiguration
import androidx.room.InvalidationTracker
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.SupportSQLiteQuery
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.BookmarkCollectionCrossRef
import me.bubblespark.tidilo.data.db.DiscoverDao
import me.bubblespark.tidilo.data.db.TaggingSessionDao
import me.bubblespark.tidilo.data.db.BookmarkDao
import me.bubblespark.tidilo.data.db.BookmarkEnrichmentDao
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.BookmarkEntityOccurrence
import me.bubblespark.tidilo.data.db.BookmarkEntitySpelling
import me.bubblespark.tidilo.data.db.BookmarkEntityTagUpdate
import me.bubblespark.tidilo.data.db.BookmarkEntityTags
import me.bubblespark.tidilo.data.db.CollectionDao
import me.bubblespark.tidilo.data.db.DomainCount
import me.bubblespark.tidilo.data.db.DomainPolicyDao
import me.bubblespark.tidilo.data.db.EngagementDao
import me.bubblespark.tidilo.data.db.CandidateHolder
import me.bubblespark.tidilo.data.db.EntityCandidateDao
import me.bubblespark.tidilo.data.db.EntityCandidateEntity
import me.bubblespark.tidilo.data.db.EngagementEventEntity
import me.bubblespark.tidilo.data.db.DomainPolicyEntity
import me.bubblespark.tidilo.data.db.ImportNotificationDao
import me.bubblespark.tidilo.data.db.ImportTaskDao
import me.bubblespark.tidilo.data.db.RelatedBookmarkDao
import me.bubblespark.tidilo.data.db.RssDao
import me.bubblespark.tidilo.data.db.RssNotificationDao
import me.bubblespark.tidilo.data.db.TagCount
import me.bubblespark.tidilo.data.db.TrashBookmarkRow
import me.bubblespark.tidilo.data.db.KeywordRunAddition
import me.bubblespark.tidilo.data.db.KeywordTaggingDao
import me.bubblespark.tidilo.data.db.KeywordTaggingEntity
import me.bubblespark.tidilo.data.db.TaggingState
import me.bubblespark.tidilo.data.db.CandidateSource
import me.bubblespark.tidilo.data.db.TrashDao
import me.bubblespark.tidilo.data.db.TrashedBookmarkEntity

/** Minimal [BookmarkDao] test double returning harmless defaults for unexercised queries. */
internal open class StubBookmarkDao(
    private val onGetCount: suspend () -> Int = { 1 }
) : BookmarkDao() {
    override suspend fun toggleLike(id: String, now: Long) = Unit
    override suspend fun touch(id: String, now: Long) = 0
    override suspend fun isLiked(id: String): Boolean? = null
    override fun observeCollectionCounts(): Flow<CollectionCounts> = emptyFlow()
    override fun observeCount(query: SupportSQLiteQuery): Flow<Int> = emptyFlow()
    override suspend fun getBookmarkById(id: String): BookmarkEntity? = null
    override suspend fun getBookmarkByUrl(url: String): BookmarkEntity? = null
    override suspend fun clearRssFeedId(id: String) = Unit
    override suspend fun insertRow(bookmark: BookmarkEntity) = Unit
    override suspend fun insertRows(bookmarks: List<BookmarkEntity>) = Unit
    override suspend fun insertOccurrences(rows: List<BookmarkEntityOccurrence>) = Unit
    override suspend fun deleteOccurrences(id: String) = Unit
    override suspend fun deleteOccurrencesForBookmarks(bookmarkIds: List<String>) = Unit
    override suspend fun aliasTargetsMatching(key: String, showPrivate: Boolean): List<String> = emptyList()
    override suspend fun aliasFor(key: String): me.bubblespark.tidilo.data.db.EntityAliasEntity? = null
    override suspend fun aliasesFor(keys: List<String>): List<me.bubblespark.tidilo.data.db.EntityAliasEntity> = emptyList()
    override suspend fun updateAliasTargetValue(key: String, value: String) = Unit
    override suspend fun canonicalEntityValue(skeletonKey: String): String? = null
    override suspend fun findSpellingsForKeys(keys: List<String>): List<BookmarkEntitySpelling> = emptyList()
    override suspend fun collectionsForReplacement(id: String, url: String): List<String> = emptyList()
    override suspend fun insertCollectionMembership(row: BookmarkCollectionCrossRef) = Unit
    override suspend fun entityRowsForReplacement(skeletonKey: String, afterId: String?): List<BookmarkEntityTags> = emptyList()
    override suspend fun updateEntityRows(rows: List<BookmarkEntityTagUpdate>) = Unit
    override suspend fun updateTagPrivateRow(row: me.bubblespark.tidilo.data.db.BookmarkTagPrivateUpdate) = Unit
    override suspend fun updateDescriptionTagRow(row: me.bubblespark.tidilo.data.db.BookmarkDescriptionTagUpdate) = Unit
    override suspend fun updateNote(id: String, note: String, updatedAt: Long) = Unit
    override suspend fun deleteById(id: String) = Unit
    override suspend fun deleteByIdOrUrl(id: String, url: String) = Unit
    override suspend fun getCount(): Int = onGetCount()
    override suspend fun deleteAll() = Unit
    override fun timeline(showPrivate: Boolean): PagingSource<Int, BookmarkEntity> = error("unused")
    override fun byDomain(domain: String, showPrivate: Boolean): PagingSource<Int, BookmarkEntity> = error("unused")
    override fun search(query: SupportSQLiteQuery): PagingSource<Int, BookmarkEntity> = error("unused")
    override fun tagCounts(query: SupportSQLiteQuery): Flow<List<TagCount>> = emptyFlow()
    override fun observeById(id: String): Flow<BookmarkEntity?> = emptyFlow()
    override fun domainCounts(showPrivate: Boolean, source: Int): Flow<List<DomainCount>> = emptyFlow()
    override suspend fun distinctDomains(): List<String> = emptyList()
    override fun observeDistinctDomains(): Flow<List<String>> = emptyFlow()
    override suspend fun updateDomainPrivate(domain: String, isPrivate: Boolean) = Unit
}

/** Minimal [TrashDao] test double returning empty results for unexercised queries. */
internal open class StubTrashDao : TrashDao {
    override fun observeTrash(showPrivate: Boolean): Flow<List<TrashBookmarkRow>> = emptyFlow()
    override suspend fun getById(id: String): TrashedBookmarkEntity? = null
    override suspend fun deleteByIdCounted(id: String): Int = 0
    override suspend fun hasConflictingImport(url: String): Boolean = false
    override suspend fun getAllTrash(): List<TrashedBookmarkEntity> = emptyList()
    override suspend fun insert(item: TrashedBookmarkEntity) = Unit
    override suspend fun insertAll(items: List<TrashedBookmarkEntity>) = Unit
    override suspend fun deleteById(id: String) = Unit
    override suspend fun purgeExpired(cutoff: Long): Int = 0
    override suspend fun enforceCapacity(maxCapacity: Int) = Unit
    override suspend fun getCount(): Int = 0
    override suspend fun deleteAll() = Unit
}

/** Minimal [DomainPolicyDao] test double returning empty results for unexercised queries. */
internal open class StubDomainPolicyDao : DomainPolicyDao {
    override suspend fun getAll(): List<DomainPolicyEntity> = emptyList()
    override suspend fun getByDomain(domain: String): DomainPolicyEntity? = null
    override suspend fun upsert(policy: DomainPolicyEntity) = Unit
    override suspend fun upsertAll(policies: List<DomainPolicyEntity>) = Unit
    override suspend fun insertAllIgnore(policies: List<DomainPolicyEntity>) = Unit
    override suspend fun deleteAll() = Unit
}

/** In-memory [DomainPolicyDao] for JVM unit tests. */
internal open class InMemoryDomainPolicyDao : StubDomainPolicyDao() {
    val rows = linkedMapOf<String, DomainPolicyEntity>()

    override suspend fun getAll(): List<DomainPolicyEntity> = rows.values.sortedBy { it.domain }
    override suspend fun getByDomain(domain: String): DomainPolicyEntity? = rows[domain]
    override suspend fun upsert(policy: DomainPolicyEntity) {
        rows[policy.domain] = policy
    }
    override suspend fun upsertAll(policies: List<DomainPolicyEntity>) {
        policies.forEach { rows[it.domain] = it }
    }
    override suspend fun insertAllIgnore(policies: List<DomainPolicyEntity>) {
        policies.forEach { rows.putIfAbsent(it.domain, it) }
    }
    override suspend fun deleteAll() {
        rows.clear()
    }
}

internal inline fun <reified T> unusedDaoProxy(): T = Proxy.newProxyInstance(
    T::class.java.classLoader,
    arrayOf(T::class.java)
) { _, method, _ ->
    when (method.name) {
        "toString" -> "UnusedProxy(${T::class.java.simpleName})"
        else -> error("Unexpected call: ${T::class.java.simpleName}.${method.name}")
    }
} as T

internal fun fakeAppDatabase(
    bookmarkDao: BookmarkDao = StubBookmarkDao(),
    trashDao: TrashDao = StubTrashDao(),
    domainPolicyDao: DomainPolicyDao = StubDomainPolicyDao(),
    engagementDao: EngagementDao = InMemoryEngagementDao(),
    entityCandidateDao: EntityCandidateDao = InMemoryEntityCandidateDao(),
    keywordTaggingDao: KeywordTaggingDao = InMemoryKeywordTaggingDao(),
    relatedBookmarkDao: RelatedBookmarkDao = unusedDaoProxy(),
    rssDao: RssDao = unusedDaoProxy(),
    bookmarkEnrichmentDao: BookmarkEnrichmentDao = unusedDaoProxy()
): AppDatabase = object : AppDatabase() {
    override fun entityCandidateDao(): EntityCandidateDao = entityCandidateDao
    override fun keywordTaggingDao(): KeywordTaggingDao = keywordTaggingDao
    override fun engagementDao(): EngagementDao = engagementDao
    override fun collectionDao(): CollectionDao = unusedDaoProxy()
    override fun rssDao(): RssDao = rssDao
    override fun discoverDao(): DiscoverDao = unusedDaoProxy()
    override fun taggingSessionDao(): TaggingSessionDao = unusedDaoProxy()
    override fun entityMergeDao(): me.bubblespark.tidilo.data.db.EntityMergeDao = unusedDaoProxy()
    override fun backupDao(): me.bubblespark.tidilo.data.db.BackupDao = unusedDaoProxy()
    override fun bookmarkEnrichmentDao(): BookmarkEnrichmentDao = bookmarkEnrichmentDao
    override fun relatedBookmarkDao(): RelatedBookmarkDao = relatedBookmarkDao
    override fun bookmarkSelectionDao(): me.bubblespark.tidilo.data.db.BookmarkSelectionDao = unusedDaoProxy()
    override fun bookmarkDao(): BookmarkDao = bookmarkDao
    override fun trashDao(): TrashDao = trashDao
    override fun importTaskDao(): ImportTaskDao = unusedDaoProxy()
    override fun importNotificationDao(): ImportNotificationDao = unusedDaoProxy()
    override fun rssNotificationDao(): RssNotificationDao = unusedDaoProxy()
    override fun domainPolicyDao(): DomainPolicyDao = domainPolicyDao
    override fun createInvalidationTracker(): InvalidationTracker =
        InvalidationTracker(this, emptyMap(), emptyMap(), "bookmarks", "trashed_bookmarks", "domain_policies")
    @Deprecated("Deprecated in Java")
    override fun createOpenHelper(config: DatabaseConfiguration): SupportSQLiteOpenHelper = error("unused")
    @Deprecated("Deprecated in Java")
    override fun clearAllTables() = Unit
}

/** In-memory [EntityCandidateDao] for row bookkeeping; promotion queries need real tables (instrumentation). */
internal class InMemoryEntityCandidateDao : EntityCandidateDao {
    val rows = MutableStateFlow<List<EntityCandidateEntity>>(emptyList())
    override fun observeForBookmark(bookmarkId: String): Flow<List<EntityCandidateEntity>> =
        rows.map { all -> all.filter { it.bookmarkId == bookmarkId }.sortedBy { it.position } }
    override suspend fun forBookmark(bookmarkId: String) = rows.value.filter { it.bookmarkId == bookmarkId }.sortedBy { it.position }
    override suspend fun insertAll(rows: List<EntityCandidateEntity>) { this.rows.value += rows }
    override suspend fun deleteForBookmark(bookmarkId: String) { rows.value = rows.value.filterNot { it.bookmarkId == bookmarkId } }
    override suspend fun deleteSource(bookmarkId: String, source: CandidateSource) {
        rows.value = rows.value.filterNot { it.bookmarkId == bookmarkId && it.source == source }
    }
    override suspend fun deleteKeys(bookmarkId: String, keys: List<String>) {
        rows.value = rows.value.filterNot { it.bookmarkId == bookmarkId && it.skeletonKey in keys }
    }
    override suspend fun holders(key: String): List<CandidateHolder> = emptyList()
    override suspend fun entityPrivacy(key: String): List<Boolean> = emptyList()
    override suspend fun keysMatchingEntities(): List<String> = emptyList()
    override suspend fun bookmarksWithKey(key: String): List<String> =
        rows.value.filter { it.skeletonKey == key }.map { it.bookmarkId }.distinct()
}

/** In-memory [KeywordTaggingDao] for the states of single bookmarks; runs and pruning are SQL and covered by instrumentation tests. */
internal class InMemoryKeywordTaggingDao : KeywordTaggingDao by unusedDaoProxy() {
    val rows = mutableMapOf<String, KeywordTaggingEntity>()
    val additions = mutableListOf<KeywordRunAddition>()
    override suspend fun find(bookmarkId: String) = rows[bookmarkId]
    override suspend fun insertNew(rows: List<KeywordTaggingEntity>) { rows.forEach { this.rows.putIfAbsent(it.bookmarkId, it) } }
    override suspend fun check(bookmarkId: String) {
        rows[bookmarkId] = KeywordTaggingEntity(bookmarkId, TaggingState.CHECKED, rows[bookmarkId]?.inRun == true)
    }
    override suspend fun insertAdditions(rows: List<KeywordRunAddition>) { additions += rows }
    /** In the order they were added; which bookmarks are ready is SQL. */
    override suspend fun nextWaiting() = rows.values.filter { it.state == TaggingState.WAITING }.minByOrNull { it.attempts }
    override suspend fun countAttempt(bookmarkId: String) { rows.computeIfPresent(bookmarkId) { _, row -> row.copy(attempts = row.attempts + 1) } }
    override suspend fun takeBackAttempt(bookmarkId: String) { rows.computeIfPresent(bookmarkId) { _, row -> row.copy(attempts = maxOf(row.attempts - 1, 0)) } }
    /** Null stands for a bookmark that is gone. */
    var onSiteName: (String) -> String? = { "" }
    override suspend fun siteName(bookmarkId: String) = onSiteName(bookmarkId)
    override suspend fun otherTitles(bookmarkId: String) = emptyList<String>()
}

/** In-memory [EngagementDao]; orphan pruning needs real tables and is covered by instrumentation tests. */
internal class InMemoryEngagementDao : EngagementDao {
    val events = mutableListOf<EngagementEventEntity>()
    override suspend fun insert(event: EngagementEventEntity) {
        events += event.copy(id = events.size + 1L)
    }
    override suspend fun insertAll(events: List<EngagementEventEntity>) {
        events.forEach { this.events += it.copy(id = this.events.size + 1L) }
    }
    override suspend fun eventsFor(bookmarkId: String): List<EngagementEventEntity> =
        events.filter { it.bookmarkId == bookmarkId }.sortedWith(compareBy({ it.at }, { it.id }))
    override suspend fun deleteOlderThan(cutoff: Long): Int {
        // Mirrors the Room query: each bookmark's latest DETAIL/BROWSER_OPEN survives.
        val keep = events.filter { it.type == 2 || it.type == 3 }.groupBy { it.bookmarkId }.values.map { group -> group.maxOf { it.id } }.toSet()
        val doomed = events.filter { it.at < cutoff && it.id !in keep }.toSet()
        events.removeAll(doomed)
        return doomed.size
    }
    override suspend fun deleteOrphans(): Int = error("Covered by instrumentation tests")
}

internal fun directTransactionRunner(): TransactionRunner = object : TransactionRunner {
    override suspend fun <R> run(block: suspend () -> R): R = block()
}
