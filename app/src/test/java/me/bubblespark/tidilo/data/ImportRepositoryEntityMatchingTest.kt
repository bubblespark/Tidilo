package me.bubblespark.tidilo.data

import androidx.paging.PagingSource
import androidx.sqlite.db.SupportSQLiteQuery
import com.google.mlkit.genai.prompt.GenerativeModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.bubblespark.tidilo.config.AiAnalysisMode
import me.bubblespark.tidilo.data.db.BookmarkDao
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.BookmarkEntityOccurrence
import me.bubblespark.tidilo.data.db.BookmarkEntitySpelling
import me.bubblespark.tidilo.data.db.DomainCount
import me.bubblespark.tidilo.data.db.ImportNotificationDao
import me.bubblespark.tidilo.data.db.ImportNotificationEntity
import me.bubblespark.tidilo.data.db.ImportTaskDao
import me.bubblespark.tidilo.data.db.ImportTaskEntity
import me.bubblespark.tidilo.data.db.TagCount
import me.bubblespark.tidilo.parser.PageTagSource
import me.bubblespark.tidilo.parser.StandardClassification
import me.bubblespark.tidilo.parser.WebArticle
import me.bubblespark.tidilo.parser.WebArticleExtractor
import me.bubblespark.tidilo.parser.preparedArticle
import me.bubblespark.tidilo.service.AiCoreExecutionException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class ImportRepositoryEntityMatchingTest {

    private class TestBookmarkDao : BookmarkDao() {
        val bookmarks = mutableMapOf<String, BookmarkEntity>()
        var findCanonicalEntitySpellingsInvocations = 0
        var spellingsOverride: (suspend (Collection<String>) -> Map<String, String>)? = null

        override suspend fun findCanonicalEntitySpellings(keys: Collection<String>): Map<String, String> {
            findCanonicalEntitySpellingsInvocations++
            spellingsOverride?.let { return it(keys) }
            return super.findCanonicalEntitySpellings(keys)
        }

        override suspend fun findSpellingsForKeys(keys: List<String>): List<BookmarkEntitySpelling> {
            val keySet = keys.toSet()
            return bookmarks.values.flatMap { bookmark ->
                bookmark.entities.mapNotNull { entity ->
                    val key = entitySkeletonKey(entity)
                    if (key in keySet) BookmarkEntitySpelling(key, entity) else null
                }
            }
        }

        override suspend fun getBookmarkByUrl(url: String): BookmarkEntity? =
            bookmarks.values.firstOrNull { it.url == url }

        override suspend fun getBookmarkById(id: String): BookmarkEntity? = bookmarks[id]

        override suspend fun clearRssFeedId(id: String) {
            val existing = bookmarks[id] ?: return
            bookmarks[id] = existing.copy(rssFeedId = null)
        }

        public override suspend fun insertRow(bookmark: BookmarkEntity) {
            bookmarks[bookmark.id] = bookmark
        }

        override suspend fun insertRows(bookmarks: List<BookmarkEntity>) {
            bookmarks.forEach { this.bookmarks[it.id] = it }
        }

        override suspend fun deleteByIdOrUrl(id: String, url: String) {
            bookmarks.remove(id)
            bookmarks.values.removeIf { it.url == url }
        }

        override suspend fun aliasTargetsMatching(key: String, showPrivate: Boolean): List<String> = emptyList()
        override suspend fun aliasFor(key: String): me.bubblespark.tidilo.data.db.EntityAliasEntity? = null
        override suspend fun aliasesFor(keys: List<String>): List<me.bubblespark.tidilo.data.db.EntityAliasEntity> = emptyList()
        override suspend fun updateAliasTargetValue(key: String, value: String) = Unit
        override suspend fun canonicalEntityValue(skeletonKey: String): String? =
            bookmarks.values.flatMap { it.entities }.firstOrNull { entitySkeletonKey(it) == skeletonKey }

        override suspend fun collectionsForReplacement(id: String, url: String): List<String> = emptyList()
        override suspend fun insertCollectionMembership(row: me.bubblespark.tidilo.data.db.BookmarkCollectionCrossRef) = Unit
        override suspend fun toggleLike(id: String, now: Long) = Unit
        override suspend fun touch(id: String, now: Long) = 0
        override suspend fun isLiked(id: String): Boolean? = null
        override suspend fun entityRowsForReplacement(skeletonKey: String, afterId: String?): List<me.bubblespark.tidilo.data.db.BookmarkEntityTags> = emptyList()
        override suspend fun updateEntityRows(rows: List<me.bubblespark.tidilo.data.db.BookmarkEntityTagUpdate>) {}
        override suspend fun updateTagPrivateRow(row: me.bubblespark.tidilo.data.db.BookmarkTagPrivateUpdate) {}
        override suspend fun updateDescriptionTagRow(row: me.bubblespark.tidilo.data.db.BookmarkDescriptionTagUpdate) {}
        override suspend fun insertOccurrences(rows: List<BookmarkEntityOccurrence>) {}
        override suspend fun deleteOccurrences(id: String) {}
        override suspend fun deleteOccurrencesForBookmarks(bookmarkIds: List<String>) {}
        override fun observeCollectionCounts(): Flow<CollectionCounts> = emptyFlow()
        override fun observeCount(query: SupportSQLiteQuery): Flow<Int> = emptyFlow()
        override suspend fun updateNote(id: String, note: String, updatedAt: Long) {}
        override suspend fun deleteById(id: String) { bookmarks.remove(id) }
        override suspend fun getCount(): Int = bookmarks.size
        override suspend fun deleteAll() { bookmarks.clear() }
        override fun timeline(showPrivate: Boolean): PagingSource<Int, BookmarkEntity> = error("unused")
        override fun byDomain(domain: String, showPrivate: Boolean): PagingSource<Int, BookmarkEntity> = error("unused")
        override fun search(query: SupportSQLiteQuery): PagingSource<Int, BookmarkEntity> = error("unused")
        override fun tagCounts(query: SupportSQLiteQuery): Flow<List<TagCount>> = emptyFlow()
        override fun observeById(id: String): Flow<BookmarkEntity?> = emptyFlow()
        override fun domainCounts(showPrivate: Boolean, source: Int): Flow<List<DomainCount>> = emptyFlow()
        override suspend fun distinctDomains(): List<String> = emptyList()
        override fun observeDistinctDomains(): Flow<List<String>> = emptyFlow()
        override suspend fun updateDomainPrivate(domain: String, isPrivate: Boolean) {}
    }

    private class TestImportTaskDao : ImportTaskDao {
        val tasks = mutableMapOf<String, ImportTaskEntity>()
        private val tasksFlow = MutableStateFlow<List<ImportTaskEntity>>(emptyList())

        private fun emit() {
            tasksFlow.value = tasks.values.toList()
        }

        override suspend fun getTaskByUrl(url: String): ImportTaskEntity? =
            tasks.values.firstOrNull { it.url == url }

        override suspend fun getTaskById(id: String): ImportTaskEntity? = tasks[id]

        override suspend fun clearRssFeedId(id: String) {
            val existing = tasks[id] ?: return
            tasks[id] = existing.copy(rssFeedId = null)
            emit()
        }

        override suspend fun insertOrUpdate(task: ImportTaskEntity) {
            tasks[task.id] = task
            emit()
        }

        override suspend fun insertAll(tasks: List<ImportTaskEntity>) {
            tasks.forEach { this.tasks[it.id] = it }
            emit()
        }

        override suspend fun update(task: ImportTaskEntity) {
            tasks[task.id] = task
            emit()
        }

        override suspend fun updateStatus(id: String, status: String, statusText: String, errorMessage: String?) {
            val existing = tasks[id] ?: return
            tasks[id] = existing.copy(status = status, statusText = statusText, errorMessage = errorMessage)
            emit()
        }

        override fun getAllTasksFlow(): Flow<List<ImportTaskEntity>> = tasksFlow
        override suspend fun getAllTasks(): List<ImportTaskEntity> = tasks.values.toList()
        override fun getTasksByStatusesFlow(statuses: List<String>): Flow<List<ImportTaskEntity>> =
            tasksFlow.map { it.filter { task -> task.status in statuses } }
        override suspend fun getTasksByStatuses(statuses: List<String>): List<ImportTaskEntity> =
            tasks.values.filter { it.status in statuses }
        override suspend fun rejectUnavailablePreparedRss(id: String): Int = 0

        override suspend fun claimForDirectSave(id: String, statusText: String): Int {
            val task = tasks[id] ?: return 0
            if (task.status !in listOf("QUEUED", "PROCESSING")) return 0
            updateStatus(id, "PROCESSING", statusText, null)
            return 1
        }

        override suspend fun deleteById(id: String) {
            tasks.remove(id)
            emit()
        }

        override suspend fun deleteByIds(ids: List<String>) {
            tasks.keys.removeAll(ids.toSet())
            emit()
        }

        override suspend fun deleteByStatus(status: String) {
            tasks.values.removeIf { it.status == status }
            emit()
        }

        override suspend fun getCount(): Int = tasks.size
    }

    private class TestImportNotificationDao : ImportNotificationDao {
        val notifications = CopyOnWriteArrayList<ImportNotificationEntity>()
        private val idGen = java.util.concurrent.atomic.AtomicLong(1)
        private val state = MutableStateFlow<List<ImportNotificationEntity>>(emptyList())

        private fun emit() {
            state.value = notifications.sortedWith(compareByDescending<ImportNotificationEntity> { it.createdAt }.thenByDescending { it.id })
        }

        override fun observeNotifications(): Flow<List<ImportNotificationEntity>> = state
        override fun observeUnreadCount(): Flow<Int> = state.map { it.count { item -> !item.isRead } }

        override suspend fun insert(notification: ImportNotificationEntity): Long {
            val withId = if (notification.id == 0L) notification.copy(id = idGen.getAndIncrement()) else notification
            notifications.add(withId)
            emit()
            return withId.id
        }

        override suspend fun markAllAsRead() {
            val updated = notifications.map { it.copy(isRead = true) }
            notifications.clear()
            notifications.addAll(updated)
            emit()
        }

        override suspend fun deleteAll() {
            notifications.clear()
            emit()
        }

        override suspend fun deleteById(id: Long) {
            notifications.removeIf { it.id == id }
            emit()
        }

        override suspend fun updateResolvedUrl(submittedUrl: String, resolvedUrl: String, domain: String) {
            val updated = notifications.map {
                if (it.url == submittedUrl) it.copy(url = resolvedUrl, domain = domain) else it
            }
            notifications.clear()
            notifications.addAll(updated)
            emit()
        }
    }

    private fun fakeModel(onClose: () -> Unit = {}): GenerativeModel = java.lang.reflect.Proxy.newProxyInstance(
        GenerativeModel::class.java.classLoader,
        arrayOf(GenerativeModel::class.java)
    ) { _, method, _ ->
        if (method.name == "close") onClose()
        null
    } as GenerativeModel

    private fun createBookmarkEntity(
        id: String = "b1",
        title: String = "Test",
        url: String = "https://example.com/test",
        description: String = "Desc",
        entities: List<String> = emptyList(),
        createdAt: Long = 1000L,
        updatedAt: Long = 1000L,
        rssFeedId: String? = null
    ): BookmarkEntity = BookmarkEntity(
        id = id,
        title = title,
        url = url,
        description = description,
        entities = entities,
        createdAt = createdAt,
        updatedAt = updatedAt,
        rssFeedId = rssFeedId
    )

    private fun createFakeParsedPage(
        url: String,
        title: String = "Test Page",
        description: String? = null,
        classification: StandardClassification = StandardClassification(),
        pageTagSources: List<PageTagSource> = emptyList()
    ) = WebArticle(
        preparedArticle(url, title, emptyMap(), emptyMap(),
            description?.let { mapOf("description" to it) }.orEmpty(), "Body text. Second sentence. Third.", url, isPrivate = false),
        classification, pageTagSources, null, null, null)

    private class RecordingCollector {
        val calls = CopyOnWriteArrayList<Pair<String, List<String>>>()
        val collect: suspend (String, List<String>) -> Unit = { id, tags -> calls += id to tags }
    }

    private suspend fun ImportRepository.drainQueue(tasks: ImportTaskDao) {
        onAppBecameActive()
        withTimeout(5000) { while (tasks.getCount() != 0) kotlinx.coroutines.delay(10) }
    }

    @Test
    fun directSaveCollectsSelectedPageTagsAndFillsTheBodyLead() = runBlocking {
        val bookmarks = TestBookmarkDao()
        val collector = RecordingCollector()
        val repository = ImportRepository(
            taskDao = TestImportTaskDao(),
            bookmarkDao = bookmarks,
            repositoryScope = CoroutineScope(Dispatchers.Unconfined),
            articleAcquirer = { createFakeParsedPage(it, pageTagSources = listOf(PageTagSource("Kotlin, News, Rust", delimited = true))) },
            collectPageTags = collector.collect
        )
        val outcome = CompletableDeferred<Result<ImportOutcome>>()
        repository.importUrl("https://example.com/tags") { outcome.complete(it) }
        val saved = withTimeout(5000) { outcome.await() }.getOrThrow() as ImportOutcome.BookmarkSaved

        assertEquals(listOf(saved.bookmarkId to listOf("Kotlin", "Rust")), collector.calls.toList())
        assertEquals("Body text. Second sentence.", bookmarks.getBookmarkById(saved.bookmarkId)!!.description)
    }

    @Test
    fun directSaveStoresWikipediaArticleLeadWithoutSiteLines() = runBlocking {
        val fixtures = mapOf(
            "https://en.wikipedia.org/wiki/Hexagonal_architecture_(software)" to """<!doctype html><html lang="en">
                <head><title>Hexagonal architecture (software) - Wikipedia</title></head>
                <body><main id="content" class="mw-body"><div id="bodyContent" class="vector-body">
                <div id="siteSub" class="noprint">From Wikipedia, the free encyclopedia</div>
                <div id="mw-content-text" class="mw-body-content"><div class="mw-content-ltr mw-parser-output">
                <div class="shortdescription nomobile noexcerpt noprint searchaux" style="display:none">Software design pattern</div>
                <div role="note" class="hatnote navigation-not-searchable">For other uses, see Hexagonal (disambiguation).</div>
                <table class="box-Unreferenced plainlinks metadata ambox ambox-content"><tr><td class="mbox-text">This article does not cite any sources.</td></tr></table>
                <p>The <b>hexagonal architecture</b>, or <b>ports and adapters architecture</b>, is an architectural style used in software design. It aims at creating loosely coupled application components.</p>
                </div></div></div></main></body></html>""",
            "https://ja.wikipedia.org/wiki/Kotlin" to """<!doctype html><html lang="ja">
                <head><title>Kotlin - Wikipedia</title></head>
                <body><main id="content" class="mw-body"><div id="bodyContent" class="vector-body">
                <div id="siteSub" class="noprint">出典: フリー百科事典『ウィキペディア（Wikipedia）』</div>
                <div id="mw-content-text" class="mw-body-content"><div class="mw-content-ltr mw-parser-output">
                <div role="note" class="hatnote navigation-not-searchable">島については「コトリン島」をご覧ください。</div>
                <table class="plainlinks metadata ambox ambox-content"><tr><td>この記事は検証可能な参考文献や出典が全く示されていないか、不十分です。</td></tr></table>
                <p><b>Kotlin</b>（コトリン）は、ジェットブレインズが開発した静的型付けのオブジェクト指向プログラミング言語である。Java仮想マシン上で動作する。</p>
                </div></div></div></main></body></html>""",
            "https://shop.example/mug" to """<!doctype html><html lang="en">
                <head><title>Stoneware Mug</title></head>
                <body><article><div class="shortdescription"><p>Hand-thrown 350 ml stoneware mug with matte glaze.</p></div>
                <p>Wheel-thrown in small batches and fired to high temperature for daily use.</p></article></body></html>"""
        )
        val bookmarks = TestBookmarkDao()
        val repository = ImportRepository(
            taskDao = TestImportTaskDao(),
            bookmarkDao = bookmarks,
            repositoryScope = CoroutineScope(Dispatchers.Unconfined),
            articleAcquirer = { url -> WebArticleExtractor.extractHtml(url, fixtures.getValue(url)) }
        )

        val enOutcome = CompletableDeferred<Result<ImportOutcome>>()
        repository.importUrl("https://en.wikipedia.org/wiki/Hexagonal_architecture_(software)") { enOutcome.complete(it) }
        val enSaved = withTimeout(5000) { enOutcome.await() }.getOrThrow() as ImportOutcome.BookmarkSaved
        val enDescription = bookmarks.getBookmarkById(enSaved.bookmarkId)!!.description
        assertTrue(enDescription.startsWith("The hexagonal architecture, or ports and adapters architecture"))
        assertFalse(enDescription.contains("From Wikipedia"))
        assertFalse(enDescription.contains("Software design pattern"))
        assertFalse(enDescription.contains("For other uses"))
        assertFalse(enDescription.contains("does not cite any sources"))

        val jaOutcome = CompletableDeferred<Result<ImportOutcome>>()
        repository.importUrl("https://ja.wikipedia.org/wiki/Kotlin") { jaOutcome.complete(it) }
        val jaSaved = withTimeout(5000) { jaOutcome.await() }.getOrThrow() as ImportOutcome.BookmarkSaved
        val jaDescription = bookmarks.getBookmarkById(jaSaved.bookmarkId)!!.description
        assertTrue(jaDescription.startsWith("Kotlin（コトリン）は、ジェットブレインズが開発した"))
        assertFalse(jaDescription.contains("出典: フリー百科事典"))
        assertFalse(jaDescription.contains("コトリン島"))
        assertFalse(jaDescription.contains("検証可能な参考文献"))

        val shopOutcome = CompletableDeferred<Result<ImportOutcome>>()
        repository.importUrl("https://shop.example/mug") { shopOutcome.complete(it) }
        val shopSaved = withTimeout(5000) { shopOutcome.await() }.getOrThrow() as ImportOutcome.BookmarkSaved
        assertTrue(bookmarks.getBookmarkById(shopSaved.bookmarkId)!!.description.startsWith("Hand-thrown 350 ml stoneware mug"))
    }

    @Test
    fun pageDescriptionIsKeptAsIs() = runBlocking {
        val bookmarks = TestBookmarkDao()
        val repository = ImportRepository(
            taskDao = TestImportTaskDao(),
            bookmarkDao = bookmarks,
            repositoryScope = CoroutineScope(Dispatchers.Unconfined),
            articleAcquirer = { createFakeParsedPage(it, description = "Publisher summary") }
        )
        val outcome = CompletableDeferred<Result<ImportOutcome>>()
        repository.importUrl("https://example.com/described") { outcome.complete(it) }
        val saved = withTimeout(5000) { outcome.await() }.getOrThrow() as ImportOutcome.BookmarkSaved
        assertEquals("Publisher summary", bookmarks.getBookmarkById(saved.bookmarkId)!!.description)
    }

    @Test
    fun recoveredPreparedTaskCollectsStoredPageTagsButNeverLegacyAssignedTags() = runBlocking {
        val bookmarks = TestBookmarkDao()
        val tasks = TestImportTaskDao()
        val collector = RecordingCollector()
        tasks.insertOrUpdate(ImportTaskEntity.fromImportTask(ImportTask(
            id = "direct-tags", url = "https://example.com/recovered", title = "Recovered", status = TaskStatus.QUEUED,
            statusText = "Waiting", articlePrepared = true, assignedTags = listOf("Legacy"), pageTags = listOf("Kotlin")
        )))
        ImportRepository(taskDao = tasks, bookmarkDao = bookmarks, repositoryScope = CoroutineScope(Dispatchers.Unconfined),
            collectPageTags = collector.collect).drainQueue(tasks)

        assertEquals(listOf("direct-tags" to listOf("Kotlin")), collector.calls.toList())
        assertEquals(emptyList<String>(), bookmarks.getBookmarkById("direct-tags")!!.entities)
    }

    @Test
    fun preparedRssTaskCollectsNothingAndKeepsCategoriesAsEntities() = runBlocking {
        val bookmarks = TestBookmarkDao()
        val tasks = TestImportTaskDao()
        val collector = RecordingCollector()
        tasks.insertOrUpdate(ImportTaskEntity(id = "rss-tags", url = "https://example.com/rss-tags", title = "Feed item",
            status = "QUEUED", statusText = "Ready", createdAt = 1000L, rssFeedId = "feed-1", articlePrepared = true,
            assignedTags = listOf("Kotlin"), pageTags = listOf("Ignored")))
        ImportRepository(taskDao = tasks, bookmarkDao = bookmarks, repositoryScope = CoroutineScope(Dispatchers.Unconfined),
            collectPageTags = collector.collect).drainQueue(tasks)

        assertTrue(collector.calls.isEmpty())
        val saved = bookmarks.getBookmarkById("rss-tags")!!
        assertEquals(listOf("Kotlin"), saved.entities)
        assertEquals("", saved.description)
    }

    @Test
    fun directSaveAttachesMatchingLibraryEntities() = runBlocking {
        val bookmarks = TestBookmarkDao()
        val tasks = TestImportTaskDao()
        val notifications = TestImportNotificationDao()

        // Existing bookmark in library with Kotlin and Android entities
        bookmarks.insertRow(
            createBookmarkEntity(
                id = "existing1",
                title = "Android Dev",
                url = "https://example.com/existing",
                entities = listOf("Kotlin", "Android")
            )
        )

        val repository = ImportRepository(
            taskDao = tasks,
            bookmarkDao = bookmarks,
            notificationDao = notifications,
            repositoryScope = CoroutineScope(Dispatchers.Unconfined),
            articleAcquirer = {
                createFakeParsedPage(it, title = "Learn Kotlin and Android",
                    classification = StandardClassification(Category.ARTICLE, Subcategory.TECH))
            },
            candidateExtractor = EntityCandidateExtractor(StandardTextSegmenter())
        )

        val outcomeDeferred = CompletableDeferred<Result<ImportOutcome>>()
        repository.importUrl("https://example.com/learn") { outcomeDeferred.complete(it) }

        val outcome = withTimeout(5000) { outcomeDeferred.await() }.getOrThrow()
        assertTrue(outcome is ImportOutcome.BookmarkSaved)

        val persisted = bookmarks.getBookmarkByUrl("https://example.com/learn")
        assertNotNull(persisted)
        assertEquals(listOf("Kotlin", "Android"), persisted!!.entities)
        assertEquals("Article", persisted.category)
        assertEquals("Tech", persisted.subcategory)
    }

    @Test
    fun noMatchKeepsEmptyTag() = runBlocking {
        val bookmarks = TestBookmarkDao()
        val tasks = TestImportTaskDao()
        bookmarks.insertRow(
            createBookmarkEntity(
                id = "existing1",
                title = "Rust Dev",
                url = "https://example.com/rust",
                entities = listOf("Rust", "Python")
            )
        )

        val repository = ImportRepository(
            taskDao = tasks,
            bookmarkDao = bookmarks,
            repositoryScope = CoroutineScope(Dispatchers.Unconfined),
            articleAcquirer = { createFakeParsedPage(it, title = "Learn Kotlin and Android") },
            candidateExtractor = EntityCandidateExtractor(StandardTextSegmenter())
        )

        val outcomeDeferred = CompletableDeferred<Result<ImportOutcome>>()
        repository.importUrl("https://example.com/learn") { outcomeDeferred.complete(it) }

        val _ = withTimeout(5000) { outcomeDeferred.await() }.getOrThrow()

        val persisted = bookmarks.getBookmarkByUrl("https://example.com/learn")!!
        assertTrue(persisted.entities.isEmpty())
    }

    @Test
    fun truncatesToTenInEncounterOrder() = runBlocking {
        val bookmarks = TestBookmarkDao()
        val tasks = TestImportTaskDao()

        val tagNames = (1..15).map { "Tag%02d".format(it) }
        bookmarks.insertRow(
            createBookmarkEntity(
                id = "existing1",
                title = "Existing tags",
                url = "https://example.com/tags",
                entities = tagNames
            )
        )

        val title = tagNames.joinToString(" ")
        val repository = ImportRepository(
            taskDao = tasks,
            bookmarkDao = bookmarks,
            repositoryScope = CoroutineScope(Dispatchers.Unconfined),
            articleAcquirer = { createFakeParsedPage(it, title = title) },
            candidateExtractor = EntityCandidateExtractor(StandardTextSegmenter())
        )

        val outcomeDeferred = CompletableDeferred<Result<ImportOutcome>>()
        repository.importUrl("https://example.com/tags-test") { outcomeDeferred.complete(it) }

        val _ = withTimeout(5000) { outcomeDeferred.await() }.getOrThrow()

        val expected = (1..10).map { "Tag%02d".format(it) }
        val persisted = bookmarks.getBookmarkByUrl("https://example.com/tags-test")!!
        assertEquals(expected, persisted.entities)
    }

    @Test
    fun descriptionIsUsedWhenTitleHasNoMatch() = runBlocking {
        val bookmarks = TestBookmarkDao()
        val tasks = TestImportTaskDao()
        bookmarks.insertRow(
            createBookmarkEntity(
                id = "existing1",
                title = "Kotlin Library",
                url = "https://example.com/kt",
                entities = listOf("Kotlin")
            )
        )

        val repository = ImportRepository(
            taskDao = tasks,
            bookmarkDao = bookmarks,
            repositoryScope = CoroutineScope(Dispatchers.Unconfined),
            articleAcquirer = { createFakeParsedPage(it, title = "Unrelated Title", description = "Article covering Kotlin development") },
            candidateExtractor = EntityCandidateExtractor(StandardTextSegmenter())
        )

        val outcomeDeferred = CompletableDeferred<Result<ImportOutcome>>()
        repository.importUrl("https://example.com/desc-test") { outcomeDeferred.complete(it) }

        val _ = withTimeout(5000) { outcomeDeferred.await() }.getOrThrow()

        val persisted = bookmarks.getBookmarkByUrl("https://example.com/desc-test")!!
        assertEquals(listOf("Kotlin"), persisted.entities)
    }

    @Test
    fun daoFailureFallsBackToEmptyTag() = runBlocking {
        val bookmarks = TestBookmarkDao()
        val tasks = TestImportTaskDao()
        bookmarks.spellingsOverride = { throw IllegalStateException("Database disk image is malformed") }

        val repository = ImportRepository(
            taskDao = tasks,
            bookmarkDao = bookmarks,
            repositoryScope = CoroutineScope(Dispatchers.Unconfined),
            articleAcquirer = { createFakeParsedPage(it, title = "Learn Kotlin") },
            candidateExtractor = EntityCandidateExtractor(StandardTextSegmenter())
        )

        val outcomeDeferred = CompletableDeferred<Result<ImportOutcome>>()
        repository.importUrl("https://example.com/dao-failure") { outcomeDeferred.complete(it) }

        val outcome = withTimeout(5000) { outcomeDeferred.await() }.getOrThrow()
        assertTrue(outcome is ImportOutcome.BookmarkSaved)
        val persisted = bookmarks.getBookmarkByUrl("https://example.com/dao-failure")!!
        assertTrue(persisted.entities.isEmpty())
    }

    @Test
    fun candidateExtractorFailureFallsBackToEmptyTag() = runBlocking {
        val bookmarks = TestBookmarkDao()
        val tasks = TestImportTaskDao()
        bookmarks.insertRow(createBookmarkEntity(id = "existing", entities = listOf("Kotlin")))

        val throwingSegmenter = object : TextSegmenter {
            override fun segment(text: String): List<String> = throw RuntimeException("Segmentation crashed")
        }

        val repository = ImportRepository(
            taskDao = tasks,
            bookmarkDao = bookmarks,
            repositoryScope = CoroutineScope(Dispatchers.Unconfined),
            articleAcquirer = { createFakeParsedPage(it, title = "Learn Kotlin") },
            candidateExtractor = EntityCandidateExtractor(throwingSegmenter)
        )

        val outcomeDeferred = CompletableDeferred<Result<ImportOutcome>>()
        repository.importUrl("https://example.com/extractor-failure") { outcomeDeferred.complete(it) }

        val outcome = withTimeout(5000) { outcomeDeferred.await() }.getOrThrow()
        assertTrue(outcome is ImportOutcome.BookmarkSaved)
        val persisted = bookmarks.getBookmarkByUrl("https://example.com/extractor-failure")!!
        assertTrue(persisted.entities.isEmpty())
    }

    @Test
    fun cancellationIsRethrown() = runBlocking {
        val bookmarks = TestBookmarkDao()
        val tasks = TestImportTaskDao()
        bookmarks.spellingsOverride = { throw CancellationException("Operation cancelled by user") }

        val repository = ImportRepository(
            taskDao = tasks,
            bookmarkDao = bookmarks,
            repositoryScope = CoroutineScope(Dispatchers.Unconfined),
            articleAcquirer = { createFakeParsedPage(it, title = "Learn Kotlin") },
            candidateExtractor = EntityCandidateExtractor(StandardTextSegmenter())
        )

        var callbackInvoked = false
        repository.importUrl("https://example.com/cancel-test") { callbackInvoked = true }

        // Cancellation should stop persistence cleanly; no bookmark is saved, no error task created
        assertEquals(0, bookmarks.getCount())
        assertEquals(0, tasks.getCount())
        assertTrue(!callbackInvoked)
    }

    @Test
    fun nullDaoReturnsEmptyTag() = runBlocking {
        val tasks = TestImportTaskDao()

        val repository = ImportRepository(
            taskDao = tasks,
            bookmarkDao = null,
            repositoryScope = CoroutineScope(Dispatchers.Unconfined),
            articleAcquirer = { createFakeParsedPage(it, title = "Learn Kotlin") },
            candidateExtractor = EntityCandidateExtractor(StandardTextSegmenter())
        )

        val outcomeDeferred = CompletableDeferred<Result<ImportOutcome>>()
        repository.importUrl("https://example.com/null-dao") { outcomeDeferred.complete(it) }

        val outcome = withTimeout(5000) { outcomeDeferred.await() }.getOrThrow()
        assertTrue(outcome is ImportOutcome.BookmarkSaved)
        assertEquals(0, tasks.getCount())
    }

    @Test
    fun pathCoverage_importBookmarkWithDisable() = runBlocking {
        val bookmarks = TestBookmarkDao()
        val tasks = TestImportTaskDao()
        bookmarks.insertRow(createBookmarkEntity(id = "b1", title = "Compose", url = "https://example.com/c", entities = listOf("Compose")))

        val repository = ImportRepository(
            taskDao = tasks,
            bookmarkDao = bookmarks,
            repositoryScope = CoroutineScope(Dispatchers.Unconfined),
            articleAcquirer = { createFakeParsedPage(it, title = "Jetpack Compose Tutorial") },
            candidateExtractor = EntityCandidateExtractor(StandardTextSegmenter())
        )

        val outcomeDeferred = CompletableDeferred<Result<ImportOutcome>>()
        repository.importUrl("https://example.com/compose-tutorial") { outcomeDeferred.complete(it) }

        val outcome = withTimeout(5000) { outcomeDeferred.await() }.getOrThrow()
        assertTrue(outcome is ImportOutcome.BookmarkSaved)
        val persisted = bookmarks.getBookmarkByUrl("https://example.com/compose-tutorial")!!
        assertEquals(listOf("Compose"), persisted.entities)
    }

    @Test
    fun pathCoverage_movedFromRssToReadyPromotion() = runBlocking {
        val bookmarks = TestBookmarkDao()
        val tasks = TestImportTaskDao()
        bookmarks.insertRow(createBookmarkEntity(id = "b1", title = "Android", url = "https://example.com/a", entities = listOf("Android")))

        val rssUrl = "https://example.com/rss-item"
        tasks.insertOrUpdate(
            ImportTaskEntity(
                id = "rss-task-1",
                url = rssUrl,
                title = "Android 15 Features",
                status = "QUEUED",
                statusText = "Ready",
                createdAt = 1000L,
                rssFeedId = "feed-99",
                articlePrepared = true
            )
        )

        val repository = ImportRepository(
            taskDao = tasks,
            bookmarkDao = bookmarks,
            repositoryScope = CoroutineScope(Dispatchers.Unconfined),
            articleAcquirer = { createFakeParsedPage(it, title = "Android 15 Features") },
            candidateExtractor = EntityCandidateExtractor(StandardTextSegmenter())
        )

        val outcomeDeferred = CompletableDeferred<Result<ImportOutcome>>()
        repository.importUrl(rssUrl) { outcomeDeferred.complete(it) }

        val outcome = withTimeout(5000) { outcomeDeferred.await() }.getOrThrow()
        assertTrue(outcome is ImportOutcome.BookmarkSaved)
        assertEquals("rss-task-1", (outcome as ImportOutcome.BookmarkSaved).bookmarkId)
        val persisted = bookmarks.getBookmarkById("rss-task-1")!!
        assertEquals(listOf("Android"), persisted.entities)
        assertEquals(0, tasks.getCount())
    }

    @Test
    fun pathCoverage_processDirectTask() = runBlocking {
        val bookmarks = TestBookmarkDao()
        val tasks = TestImportTaskDao()
        bookmarks.insertRow(createBookmarkEntity(id = "b1", title = "Room", url = "https://example.com/r", entities = listOf("Room")))

        val directUrl = "https://example.com/room-guide"
        val task = ImportTask(
            id = "direct-1",
            url = directUrl,
            title = "Room Persistence Guide",
            status = TaskStatus.QUEUED,
            statusText = "Waiting",
            articlePrepared = true
        )
        tasks.insertOrUpdate(ImportTaskEntity.fromImportTask(task))

        val repository = ImportRepository(
            taskDao = tasks,
            bookmarkDao = bookmarks,
            repositoryScope = CoroutineScope(Dispatchers.Unconfined),
            candidateExtractor = EntityCandidateExtractor(StandardTextSegmenter())
        )

        repository.onAppBecameActive()

        withTimeout(5000) {
            while (tasks.getCount() != 0) {
                kotlinx.coroutines.delay(10)
            }
        }

        val persisted = bookmarks.getBookmarkById("direct-1")!!
        assertEquals(listOf("Room"), persisted.entities)
    }

    @Test
    fun matchingRunsOncePerSave() = runBlocking {
        val bookmarks = TestBookmarkDao()
        val tasks = TestImportTaskDao()
        bookmarks.insertRow(createBookmarkEntity(id = "b1", title = "Kotlin", url = "https://example.com/k", entities = listOf("Kotlin")))

        val repository = ImportRepository(
            taskDao = tasks,
            bookmarkDao = bookmarks,
            repositoryScope = CoroutineScope(Dispatchers.Unconfined),
            articleAcquirer = { createFakeParsedPage(it, title = "Kotlin Guide") },
            candidateExtractor = EntityCandidateExtractor(StandardTextSegmenter())
        )

        // 1. Direct save via DISABLE branch
        val directDeferred = CompletableDeferred<Result<ImportOutcome>>()
        repository.importUrl("https://example.com/direct-save") { directDeferred.complete(it) }

        val directOutcome = withTimeout(5000) { directDeferred.await() }.getOrThrow()
        assertTrue(directOutcome is ImportOutcome.BookmarkSaved)
        val directSaved = directOutcome as ImportOutcome.BookmarkSaved
        assertNotNull(bookmarks.getBookmarkById(directSaved.bookmarkId))
        assertEquals(1, bookmarks.findCanonicalEntitySpellingsInvocations)

        // 2. RSS promotion via MovedFromRssToReady branch
        bookmarks.findCanonicalEntitySpellingsInvocations = 0
        val rssUrl = "https://example.com/rss-promo"
        tasks.insertOrUpdate(
            ImportTaskEntity(
                id = "rss-task-2",
                url = rssUrl,
                title = "Kotlin in Action",
                status = "QUEUED",
                statusText = "Ready",
                createdAt = 1000L,
                rssFeedId = "feed-100",
                articlePrepared = true
            )
        )

        val promoDeferred = CompletableDeferred<Result<ImportOutcome>>()
        repository.importUrl(rssUrl) { promoDeferred.complete(it) }

        val promoOutcome = withTimeout(5000) { promoDeferred.await() }.getOrThrow()
        assertTrue(promoOutcome is ImportOutcome.BookmarkSaved)
        val promoSaved = promoOutcome as ImportOutcome.BookmarkSaved
        assertEquals("rss-task-2", promoSaved.bookmarkId)
        assertNotNull(bookmarks.getBookmarkById(promoSaved.bookmarkId))
        assertEquals(1, bookmarks.findCanonicalEntitySpellingsInvocations)
    }

    @Test
    fun stagedDirectAndRssTasksFilterAutomaticNoiseOnSave() = runBlocking {
        val bookmarks = TestBookmarkDao()
        val tasks = TestImportTaskDao()
        val collected = mutableMapOf<String, List<String>>()

        tasks.insertOrUpdate(
            ImportTaskEntity.fromImportTask(
                ImportTask(
                    id = "direct-staged",
                    url = "https://example.com/direct-staged",
                    title = "Direct Staged",
                    status = TaskStatus.QUEUED,
                    statusText = "Waiting",
                    pageTags = listOf("engineering", "Kotlin"),
                    articlePrepared = true
                )
            )
        )
        tasks.insertOrUpdate(
            ImportTaskEntity.fromImportTask(
                ImportTask(
                    id = "rss-staged",
                    url = "https://example.com/rss-staged",
                    title = "RSS Staged",
                    status = TaskStatus.QUEUED,
                    statusText = "Waiting",
                    assignedTags = listOf("engineering", "Design Patterns"),
                    rssFeedId = "feed-1",
                    articlePrepared = true
                )
            )
        )

        val repository = ImportRepository(
            taskDao = tasks,
            bookmarkDao = bookmarks,
            repositoryScope = CoroutineScope(Dispatchers.Unconfined),
            collectPageTags = { id, tags -> collected[id] = tags },
            candidateExtractor = EntityCandidateExtractor(StandardTextSegmenter())
        )

        repository.onAppBecameActive()

        withTimeout(5000) {
            while (tasks.getCount() != 0) {
                kotlinx.coroutines.delay(10)
            }
        }

        assertEquals(listOf("Kotlin"), collected["direct-staged"])
        assertEquals(listOf("Design Patterns"), bookmarks.getBookmarkById("rss-staged")!!.entities)
    }
}
