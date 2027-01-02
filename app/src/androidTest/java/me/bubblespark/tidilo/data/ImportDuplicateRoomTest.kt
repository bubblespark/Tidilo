package me.bubblespark.tidilo.data

import androidx.paging.PagingSource
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow
import me.bubblespark.tidilo.data.db.BookmarkEntityOccurrence
import me.bubblespark.tidilo.data.db.BookmarkEntityTags
import me.bubblespark.tidilo.data.db.TagCount
import me.bubblespark.tidilo.data.db.DomainCount
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.BookmarkDao
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.ImportNotificationDao
import me.bubblespark.tidilo.data.db.ImportNotificationEntity
import me.bubblespark.tidilo.data.db.ImportTaskDao
import me.bubblespark.tidilo.data.db.ImportTaskEntity
import me.bubblespark.tidilo.parser.StandardClassification
import me.bubblespark.tidilo.parser.WebArticle
import me.bubblespark.tidilo.parser.WebArticleExtractor
import me.bubblespark.tidilo.parser.preparedArticle
import me.bubblespark.tidilo.parser.DirectArticleNetwork
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ImportDuplicateRoomTest {
    @Test fun timedOutDirectRequestsFreeAllSlotsForAHealthyImport() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repositoryJob = SupervisorJob()
        val listener = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val baseUrl = "http://127.0.0.1:${listener.localPort}"
        val requests = List(4) { CompletableDeferred<Unit>() }
        val disconnected = List(4) { CompletableDeferred<Unit>() }
        val server = launch(Dispatchers.IO) {
            try {
                repeat(6) {
                    val socket = listener.accept()
                    launch {
                        socket.use { connection ->
                            connection.soTimeout = 10_000
                            val input = connection.getInputStream().bufferedReader()
                            val path = checkNotNull(input.readLine()).split(' ')[1]
                            while (!input.readLine().isNullOrEmpty()) { /* Read through the request headers. */ }
                            if (path == "/healthy") {
                                connection.getOutputStream().write(
                                    "HTTP/1.1 302 Found\r\nLocation: /article\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                            } else if (path == "/article") {
                                val body = "<html><head><title>Healthy article</title></head><body>Page</body></html>"
                                val headers = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n" +
                                    "Content-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n"
                                connection.getOutputStream().write((headers + body).toByteArray())
                            } else {
                                val index = path.substringAfterLast('/').toInt()
                                if (index % 2 == 0) {
                                    connection.getOutputStream().write(
                                        "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: 4096\r\n\r\n<html>".toByteArray())
                                }
                                requests[index].complete(Unit)
                                val peerClosed = try { input.read() == -1 } catch (_: SocketException) { true }
                                assertTrue("Timed-out request must close its connection", peerClosed)
                                disconnected[index].complete(Unit)
                            }
                        }
                    }
                }
            } catch (closed: SocketException) {
                if (!listener.isClosed) throw closed
            }
        }
        try {
            val network = DirectArticleNetwork(context)
            val repository = ImportRepository(taskDao = database.importTaskDao(), bookmarkDao = database.bookmarkDao(),
                database = database, repositoryScope = CoroutineScope(Dispatchers.IO + repositoryJob),
                acquisitionTimeoutMillis = 4000, articleAcquirer = { WebArticleExtractor.extract(it, network) })
            withTimeout(12_000) {
                val stalled = requests.indices.map { index -> async { repository.importManually("$baseUrl/stalled/$index") } }
                requests.forEach { it.await() }
                assertTrue(stalled.all { !it.isCompleted })
                stalled.forEach { attempt -> assertNotNull((attempt.await() as ImportOutcome.Failed).retryTaskId) }
                val saved = repository.importManually("$baseUrl/healthy") as ImportOutcome.BookmarkSaved
                assertEquals("$baseUrl/article", saved.url)
                assertEquals("Healthy article", database.bookmarkDao().getBookmarkById(saved.bookmarkId)?.title)
                assertEquals(1, database.bookmarkDao().getCount())
                disconnected.forEach { it.await() }
            }
        } finally {
            listener.close()
            repositoryJob.cancelAndJoin()
            server.cancelAndJoin()
        }
    }

    @Test fun recoveryKeepsGoingAfterClaimFailureAndRejectsDeletedFeed() = runBlocking {
        val job = kotlinx.coroutines.SupervisorJob()
        val tasks = database.importTaskDao()
        val failedClaim = ImportTaskEntity("claim-failure", "https://example.com/claim-failure",
            "Claim failure", "QUEUED", "", createdAt = 3, articlePrepared = true)
        val unavailable = failedClaim.copy(id = "deleted-feed-task", url = "https://example.com/deleted-feed",
            createdAt = 2, rssFeedId = "deleted-feed")
        val healthy = failedClaim.copy(id = "healthy", url = "https://example.com/healthy", createdAt = 1)
        database.rssDao().putFeed(me.bubblespark.tidilo.data.db.RssFeedEntity(
            "deleted-feed", "https://example.com/feed", "Deleted", deleted = true
        ))
        tasks.insertAll(listOf(failedClaim, unavailable, healthy))
        val throwingDao = object : ImportTaskDao by tasks {
            override suspend fun claimForDirectSave(id: String, statusText: String): Int {
                if (id == failedClaim.id) throw IllegalStateException("Test claim failure")
                return tasks.claimForDirectSave(id, statusText)
            }
        }
        try {
            val repository = ImportRepository(taskDao = throwingDao, bookmarkDao = database.bookmarkDao(),
                database = database, repositoryScope = CoroutineScope(coroutineContext + job))
            repository.onAppBecameActive()
            withTimeout(5000) { tasks.getAllTasksFlow().first { list -> list.none { it.id == healthy.id } } }
            assertEquals("ERROR", tasks.getTaskById(unavailable.id)?.status)
            assertEquals("RSS feed is unavailable", tasks.getTaskById(unavailable.id)?.errorMessage)
            assertEquals("QUEUED", tasks.getTaskById(failedClaim.id)?.status)
            assertNotNull(database.bookmarkDao().getBookmarkById(healthy.id))
        } finally { job.cancel(); job.join() }
    }

    @Test fun recoveredPreparedRssSaveKeepsArticlesAndUpdatesUnpublishedSummary() = runBlocking {
        val job = kotlinx.coroutines.SupervisorJob()
        val feedId = "recovered-feed"
        database.rssDao().putFeed(me.bubblespark.tidilo.data.db.RssFeedEntity(
            feedId, "https://example.com/feed", "Feed", retentionLimit = 10
        ))
        database.bookmarkDao().insertAll((0 until 10).map { index ->
            BookmarkEntity(
                "old-$index", "Old", "https://example.com/old-$index", "",
                createdAt = index.toLong(), updatedAt = 1, rssFeedId = feedId
            )
        })
        val task = ImportTaskEntity("recovered", "https://example.com/new", "New", "WAITING_AI", "",
            createdAt = 100, rssFeedId = feedId, articlePrepared = true)
        val oldest = task.copy(id = "recovered-oldest", url = "https://example.com/oldest",
            published = PublishedDate(-1, dateOnly = false, PublishedSource.FEED), ogImageUrl = "https://example.com/oldest.png")
        database.importTaskDao().insertAll(listOf(task, oldest))
        val notifications = database.rssNotificationDao()
        notifications.putRun(me.bubblespark.tidilo.data.db.RssNotificationRunEntity("run", "work", 1, true, completed = true))
        notifications.putItem(me.bubblespark.tidilo.data.db.RssNotificationItemEntity("run", task.id, "AI"))
        database.withTransaction {
            AppDatabase.MIGRATION_17_18.migrate(database.openHelper.writableDatabase)
        }
        assertTrue(notifications.unpublishedRuns().isEmpty())
        try {
            val repository = ImportRepository(taskDao = database.importTaskDao(), bookmarkDao = database.bookmarkDao(),
                database = database, repositoryScope = CoroutineScope(coroutineContext + job))
            repository.onAppBecameActive()
            withTimeout(5000) {
                database.importTaskDao().getAllTasksFlow().first { it.isEmpty() }
            }
            assertEquals(12, database.bookmarkDao().getCount())
            assertNotNull(database.bookmarkDao().getBookmarkById("old-0"))
            assertNotNull(database.bookmarkDao().getBookmarkById(task.id))
            assertNotNull(database.bookmarkDao().getBookmarkById(oldest.id))
            assertTrue(database.rssDao().cleanupItems().isEmpty())
            assertEquals("DIRECT", notifications.items("run").single().outcome)
            assertEquals("run", notifications.unpublishedRuns().single().id)
        } finally { job.cancel(); job.join() }
    }

    @Test fun queuedRssPromotionUsesExistingBookmarkWithoutFetching() = runBlocking {
        val job = kotlinx.coroutines.SupervisorJob()
        val original = BookmarkEntity("saved", "Saved RSS", "https://example.com/saved", "Description",
            note = "User note", createdAt = 7, updatedAt = 9, rssFeedId = "feed")
        database.bookmarkDao().insertOrUpdate(original)
        val task = ImportTaskEntity("pending", original.url, original.title, "QUEUED", "", createdAt = 7)
        database.importTaskDao().insertOrUpdate(task)
        try {
            val repository = ImportRepository(taskDao = database.importTaskDao(), bookmarkDao = database.bookmarkDao(),
                database = database, repositoryScope = CoroutineScope(coroutineContext + job),
                articleAcquirer = { throw java.io.IOException("Offline") })
            repository.onAppBecameActive()
            withTimeout(5000) {
                database.importTaskDao().getAllTasksFlow().first { list ->
                    list.find { it.id == task.id }?.status !in listOf("QUEUED", "PROCESSING")
                }
            }
            assertEquals(original.copy(rssFeedId = null), database.bookmarkDao().getBookmarkById(original.id))
            assertNull(database.importTaskDao().getTaskById(task.id))
        } finally { job.cancel(); job.join() }
    }

    @Test fun disabledRssSkipRemovesTaskOnlyAfterFlatTransactionRollsBack() = runBlocking {
        val job = kotlinx.coroutines.SupervisorJob()
        val feed = me.bubblespark.tidilo.data.db.RssFeedEntity("skip-feed", "https://example.com/feed", "Feed", enabled = false)
        database.rssDao().putFeed(feed)
        val task = ImportTask(id = "skip-task", url = "https://example.com/skipped-rss", title = "RSS",
            rssFeedId = feed.id, articlePrepared = true, status = TaskStatus.QUEUED, statusText = "Ready")
        database.importTaskDao().insertOrUpdate(ImportTaskEntity.fromImportTask(task))
        val attempted = CompletableDeferred<Unit>()
        val hookableDao = HookableBookmarkDao(database.bookmarkDao()).apply {
            insertReplacingUrlOverride = { bookmark ->
                attempted.complete(Unit)
                database.bookmarkDao().insertReplacingUrl(bookmark)
                throw me.bubblespark.tidilo.data.rss.RssImportSkipped()
            }
        }
        try {
            val repository = ImportRepository(taskDao = database.importTaskDao(), bookmarkDao = hookableDao,
                database = database, repositoryScope = CoroutineScope(coroutineContext + job))
            repository.onAppBecameActive()
            withTimeout(5000) {
                attempted.await()
                database.importTaskDao().getAllTasksFlow().first { list ->
                    list.find { it.id == task.id }?.status !in listOf("QUEUED", "PROCESSING")
                }
            }
            assertNull(database.importTaskDao().getTaskById(task.id))
            assertNull(database.bookmarkDao().getBookmarkByUrl(task.url))
        } finally { job.cancel(); job.join() }
    }

    @Test fun completedRssPromotionReportsBookmarkSavedAfterCommitWithoutReanalysis() = runBlocking {
        val job = kotlinx.coroutines.SupervisorJob()
        val outcome = CompletableDeferred<Result<ImportOutcome>>()
        val finished = CompletableDeferred<Unit>()
        var callbackInTransaction = true
        val original = BookmarkEntity("completed", "Analyzed RSS", "https://example.com/completed", "AI Description",
            category = "Article", subcategory = "Tech", entities = listOf("Kotlin"), note = "User note",
            rssFeedId = "feed", createdAt = 7, updatedAt = 9)
        database.bookmarkDao().insertOrUpdate(original)
        try {
            val repository = ImportRepository(taskDao = database.importTaskDao(), bookmarkDao = database.bookmarkDao(),
                database = database, repositoryScope = CoroutineScope(coroutineContext + job),
                articleAcquirer = { error("Completed promotion must not acquire HTML") },
                onEnteringFinalization = { finished.complete(Unit) })
            repository.importUrl(original.url) {
                callbackInTransaction = database.inTransaction()
                outcome.complete(it)
            }
            withTimeout(5000) { finished.await() }
            assertEquals(ImportOutcome.BookmarkSaved(original.id, original.url), outcome.await().getOrThrow())
            assertFalse(callbackInTransaction)
            assertEquals(0, database.importTaskDao().getCount())
            assertEquals(original.copy(rssFeedId = null), database.bookmarkDao().getBookmarkByUrl(original.url))
        } finally { job.cancel(); job.join() }
    }

    @Test fun disabledRssPromotionReportsSuccessOnlyAfterCommit() = kotlinx.coroutines.runBlocking {
        val job = kotlinx.coroutines.SupervisorJob()
        val outcome = CompletableDeferred<Boolean>()
        val finished = CompletableDeferred<Unit>()
        val url = "https://example.com/promoted-direct"
        database.importTaskDao().insertOrUpdate(ImportTaskEntity.fromImportTask(ImportTask(id = "promoted",
            url = url, title = "Prepared", description = "Description", articlePrepared = true,
            rssFeedId = "feed", status = TaskStatus.QUEUED, statusText = "Ready",
            standardCategory = "Reference", standardClassificationEvaluated = true)))
        try {
            val repository = ImportRepository(taskDao = database.importTaskDao(), bookmarkDao = database.bookmarkDao(),
                database = database, repositoryScope = CoroutineScope(coroutineContext + job),
                onEnteringFinalization = { finished.complete(Unit) })
            repository.importUrl(url) { outcome.complete(it.isSuccess && !database.inTransaction()) }
            withTimeout(5000) { finished.await() }
            assertTrue("Success must be reported after the promotion transaction commits", outcome.await())
            assertEquals(0, database.importTaskDao().getCount())
            val bookmark = requireNotNull(database.bookmarkDao().getBookmarkByUrl(url)).toBookmarkItem()
            assertEquals("Reference", bookmark.tag.category)
            assertNull(bookmark.tag.subcategory)
        } finally { job.cancel(); job.join() }
    }

    @Test fun disabledReadySaveFailureRemainsAnErrorInsteadOfRepeating() = kotlinx.coroutines.runBlocking {
        val job = kotlinx.coroutines.SupervisorJob()
        val attempted = CompletableDeferred<Unit>()
        database.importTaskDao().insertOrUpdate(ImportTaskEntity.fromImportTask(ImportTask(id = "ready-failure",
            url = "https://example.com/ready-failure", title = "Prepared", articlePrepared = true,
            status = TaskStatus.QUEUED, statusText = "Ready")))
        val hookableDao = HookableBookmarkDao(database.bookmarkDao()).apply {
            insertReplacingUrlOverride = {
                attempted.complete(Unit)
                throw android.database.sqlite.SQLiteFullException("Simulated disk full")
            }
        }
        try {
            val repository = ImportRepository(taskDao = database.importTaskDao(), bookmarkDao = hookableDao,
                database = database, repositoryScope = CoroutineScope(coroutineContext + job))
            repository.onAppBecameActive()
            withTimeout(5000) { attempted.await() }
            withTimeout(2000) {
                database.importTaskDao().getAllTasksFlow().first { list ->
                    list.find { it.id == "ready-failure" }?.status == "ERROR"
                }
            }
            assertEquals("Save failed", database.importTaskDao().getTaskById("ready-failure")!!.statusText)
        } finally { job.cancel(); job.join() }
    }

    @Test fun disabledSaveFailureLeavesDurableErrorTask() = kotlinx.coroutines.runBlocking {
        val job = kotlinx.coroutines.SupervisorJob()
        val finished = CompletableDeferred<Unit>()
        val callback = CompletableDeferred<Result<ImportOutcome>>()
        val hookableDao = HookableBookmarkDao(database.bookmarkDao()).apply {
            insertReplacingUrlOverride = {
                throw android.database.sqlite.SQLiteFullException("Simulated disk full")
            }
        }
        try {
            val repository = ImportRepository(taskDao = database.importTaskDao(), bookmarkDao = hookableDao,
                database = database, repositoryScope = CoroutineScope(coroutineContext + job),
                articleAcquirer = { createFakeParsedPage(it) },
                onEnteringFinalization = { finished.complete(Unit) })
            repository.importUrl("https://example.com/nested-failure") { callback.complete(it) }
            withTimeout(5000) { finished.await() }
            assertTrue(callback.await().isFailure)
            val error = database.importTaskDao().getAllTasks().single()
            assertEquals("ERROR", error.status)
            assertEquals("Save failed", error.statusText)
            assertTrue(error.articlePrepared)
        } finally { job.cancel(); job.join() }
    }

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var database: AppDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun createFakeParsedPage(url: String, finalUrl: String = url) = WebArticle(
        preparedArticle(finalUrl, "Test Page", emptyMap(), emptyMap(), emptyMap(), "Body text", finalUrl, isPrivate = false),
        StandardClassification(), emptyList(), null, null, null)

    private class HookableImportTaskDao(private val delegate: ImportTaskDao) : ImportTaskDao by delegate {
        var onBeforeInsert: (suspend (ImportTaskEntity) -> Unit)? = null
        var onAfterInsert: (suspend (ImportTaskEntity) -> Unit)? = null

        override suspend fun insertOrUpdate(task: ImportTaskEntity) {
            onBeforeInsert?.invoke(task)
            delegate.insertOrUpdate(task)
            onAfterInsert?.invoke(task)
        }
    }

    private class HookableBookmarkDao(private val delegate: BookmarkDao) : BookmarkDao() {
        override suspend fun collectionsForReplacement(id: String, url: String): List<String> = error("Unused primitive")
        override suspend fun insertCollectionMembership(row: me.bubblespark.tidilo.data.db.BookmarkCollectionCrossRef): Unit = error("Unused primitive")
        override suspend fun toggleLike(id: String, now: Long) = delegate.toggleLike(id, now)
        override suspend fun touch(id: String, now: Long) = delegate.touch(id, now)
        override suspend fun isLiked(id: String) = delegate.isLiked(id)
        var onGetBookmarkByUrl: ((String) -> Unit)? = null
        override suspend fun getBookmarkByUrl(url: String): BookmarkEntity? {
            onGetBookmarkByUrl?.invoke(url)
            return delegate.getBookmarkByUrl(url)
        }
        override fun observeCollectionCounts(): Flow<me.bubblespark.tidilo.data.CollectionCounts> = delegate.observeCollectionCounts()
        override fun observeCount(query: SupportSQLiteQuery): Flow<Int> = delegate.observeCount(query)
        override suspend fun getBookmarkById(id: String): BookmarkEntity? = delegate.getBookmarkById(id)
        var beforePromotion: (suspend () -> Unit)? = null
        var afterPromotion: (() -> Unit)? = null
        override suspend fun clearRssFeedId(id: String) {
            beforePromotion?.invoke()
            delegate.clearRssFeedId(id)
            afterPromotion?.invoke()
        }
        var insertReplacingUrlOverride: (suspend (BookmarkEntity) -> Unit)? = null
        override suspend fun insertReplacingUrl(bookmark: BookmarkEntity) {
            val override = insertReplacingUrlOverride
            if (override != null) {
                override(bookmark)
            } else {
                delegate.insertReplacingUrl(bookmark)
            }
        }
        override suspend fun insertRow(bookmark: BookmarkEntity) = error("Unused primitive")
        override suspend fun insertRows(bookmarks: List<BookmarkEntity>) = error("Unused primitive")
        override suspend fun insertOccurrences(rows: List<BookmarkEntityOccurrence>) = error("Unused primitive")
        override suspend fun deleteOccurrences(id: String) = error("Unused primitive")
        override suspend fun deleteOccurrencesForBookmarks(bookmarkIds: List<String>) = error("Unused primitive")
        override suspend fun aliasTargetsMatching(key: String, showPrivate: Boolean) = delegate.aliasTargetsMatching(key, showPrivate)
        override suspend fun aliasFor(key: String) = delegate.aliasFor(key)
        override suspend fun aliasesFor(keys: List<String>) = delegate.aliasesFor(keys)
        override suspend fun updateAliasTargetValue(key: String, value: String) = error("Unused primitive")
        override suspend fun canonicalEntityValue(skeletonKey: String): String? = delegate.canonicalEntityValue(skeletonKey)
        override suspend fun findSpellingsForKeys(keys: List<String>): List<me.bubblespark.tidilo.data.db.BookmarkEntitySpelling> = delegate.findSpellingsForKeys(keys)
        override suspend fun entityRowsForReplacement(skeletonKey: String, afterId: String?): List<BookmarkEntityTags> = error("Unused primitive")
        override suspend fun updateEntityRows(rows: List<me.bubblespark.tidilo.data.db.BookmarkEntityTagUpdate>) = error("Unused primitive")
        override suspend fun updateTagPrivateRow(row: me.bubblespark.tidilo.data.db.BookmarkTagPrivateUpdate) = error("Unused primitive")
        override suspend fun updateDescriptionTagRow(row: me.bubblespark.tidilo.data.db.BookmarkDescriptionTagUpdate) = error("Unused primitive")
        override suspend fun updateNote(id: String, note: String, updatedAt: Long) = delegate.updateNote(id, note, updatedAt)
        override suspend fun deleteById(id: String) = delegate.deleteById(id)
        override suspend fun deleteByIdOrUrl(id: String, url: String) = delegate.deleteByIdOrUrl(id, url)
        override suspend fun getCount(): Int = delegate.getCount()
        override suspend fun deleteAll() = delegate.deleteAll()
        override fun timeline(showPrivate: Boolean): PagingSource<Int, BookmarkEntity> = delegate.timeline(showPrivate)
        override fun byDomain(domain: String, showPrivate: Boolean): PagingSource<Int, BookmarkEntity> = delegate.byDomain(domain, showPrivate)
        override fun search(query: SupportSQLiteQuery): PagingSource<Int, BookmarkEntity> = delegate.search(query)
        override fun tagCounts(query: SupportSQLiteQuery): Flow<List<TagCount>> = delegate.tagCounts(query)
        override fun observeById(id: String): Flow<BookmarkEntity?> = delegate.observeById(id)
        override fun domainCounts(showPrivate: Boolean, source: Int): Flow<List<DomainCount>> = delegate.domainCounts(showPrivate, source)
        override suspend fun savedPages(showPrivate: Boolean): List<me.bubblespark.tidilo.data.db.SavedPageRow> = delegate.savedPages(showPrivate)
        override suspend fun distinctDomains(): List<String> = delegate.distinctDomains()
        override fun observeDistinctDomains(): Flow<List<String>> = delegate.observeDistinctDomains()
        override suspend fun updateDomainPrivate(domain: String, isPrivate: Boolean) = delegate.updateDomainPrivate(domain, isPrivate)
    }

    @Test
    fun convergingUrlsPromoteRssBookmarkExactlyOnce() = runBlocking {
        val rssCanonicalUrl = "https://example.com/rss-article"
        val redirectUrl = "https://short.link/rss-redirect"

        // Given: Unanalyzed RSS bookmark in library with canonical URL
        val existing = BookmarkEntity(
            id = "b_rss_room_conv",
            title = "Unanalyzed RSS Room",
            url = rssCanonicalUrl,
            description = "Desc",
            rssFeedId = "feed_room_999",
            createdAt = 1000L,
            updatedAt = 1000L
        )
        database.bookmarkDao().insertOrUpdate(existing)

        val redirectInFlightGate = CompletableDeferred<Unit>()
        val allowRedirectGate = CompletableDeferred<Unit>()
        val redirectReachedTransactionBoundary = CompletableDeferred<Unit>()
        val redirectReachedDaoLookup = CompletableDeferred<Unit>()
        var promotionApplied = false
        val directImportFinished = CompletableDeferred<Result<ImportOutcome>>()
        val redirectImportFinished = CompletableDeferred<Result<ImportOutcome>>()

        val hookableBookmarkDao = HookableBookmarkDao(database.bookmarkDao())

        // Hook bookmarkDao lookup: called when redirect enters checkDuplicate inside runInDbOrLock
        hookableBookmarkDao.onGetBookmarkByUrl = { url ->
            if (url == rssCanonicalUrl && redirectReachedTransactionBoundary.isCompleted) {
                assertTrue("Redirect reached DAO lookup before direct promotion was committed!", promotionApplied)
                redirectReachedDaoLookup.complete(Unit)
            }
        }

        hookableBookmarkDao.beforePromotion = {
            allowRedirectGate.complete(Unit)
            withTimeout(5000) { redirectReachedTransactionBoundary.await() }
            yield()
            assertFalse("Competing check bypassed active Room transaction!", redirectReachedDaoLookup.isCompleted)
        }
        hookableBookmarkDao.afterPromotion = { promotionApplied = true }

        val repositoryJob = SupervisorJob()
        try {
            val repository = ImportRepository(
                context = context,
                database = database,
                taskDao = database.importTaskDao(),
                bookmarkDao = hookableBookmarkDao,
                notificationDao = database.importNotificationDao(),
                repositoryScope = CoroutineScope(Dispatchers.IO + repositoryJob),
                articleAcquirer = { url ->
                    if (url == redirectUrl) {
                        redirectInFlightGate.complete(Unit)
                        allowRedirectGate.await()
                        createFakeParsedPage(url = redirectUrl, finalUrl = rssCanonicalUrl)
                    } else {
                        createFakeParsedPage(url = url)
                    }
                },
                // Deterministic test seam: fires immediately before redirect enters runInDbOrLock database transaction
                onEnteringTransaction = { url ->
                    if (url == rssCanonicalUrl && allowRedirectGate.isCompleted) {
                        redirectReachedTransactionBoundary.complete(Unit)
                    }
                }
            )

            // 1. Start import of converging redirect URL: suspends in articleAcquirer
            val redirectCallResult = repository.importUrl(redirectUrl) {
                redirectImportFinished.complete(it)
            }
            assertTrue(redirectCallResult.isSuccess)

            // Wait until redirect import is in-flight inside articleAcquirer
            withTimeout(5000) {
                redirectInFlightGate.await()
            }

            // 2. Start direct canonical URL import:
            //    Evaluates unanalyzed RSS bookmark and enters atomic Room withTransaction promotion block.
            val directCallResult = repository.importUrl(rssCanonicalUrl) {
                directImportFinished.complete(it)
            }
            assertTrue(directCallResult.isSuccess)

            // 3. Await completion of both competing imports
            val directResult = withTimeout(5000) {
                directImportFinished.await()
            }
            assertTrue(directResult.isSuccess)

            withTimeout(5000) {
                redirectReachedDaoLookup.await()
            }

            val redirectResult = withTimeout(5000) {
                redirectImportFinished.await()
            }
            assertTrue(redirectResult.isFailure)

            assertEquals(0, database.importTaskDao().getCount())
            assertEquals(existing.copy(rssFeedId = null), database.bookmarkDao().getBookmarkByUrl(rssCanonicalUrl))

            val notifications = withTimeout(5000) {
                database.importNotificationDao().observeNotifications().first()
            }
            assertTrue(notifications.any { it.message == "Duplicate URL (Already in Library)" })
        } finally {
            repositoryJob.cancelAndJoin()
        }
    }
}
