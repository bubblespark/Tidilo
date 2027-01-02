package me.bubblespark.tidilo.data

import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.GenerativeModel
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.withLock
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.BookmarkEntityOccurrence
import me.bubblespark.tidilo.data.db.BookmarkEntitySpelling
import me.bubblespark.tidilo.data.db.ImportTaskDao
import me.bubblespark.tidilo.data.db.ImportTaskEntity
import me.bubblespark.tidilo.data.db.bookmarkSearchKey
import me.bubblespark.tidilo.service.AiCoreExecutionException
import me.bubblespark.tidilo.ui.screens.library.BookmarkItem
import me.bubblespark.tidilo.ui.screens.library.Tag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportRepositoryTest {
    @Test fun notificationResolutionUsesUrlOnlyWhenTheHistoryHasNoBookmarkId() = runBlocking {
        val job = SupervisorJob()
        val url = "https://manual.example/current"
        try {
            val repository = ImportRepository(taskDao = FakeImportTaskDao(), bookmarkDao = FakeBookmarkDao(),
                repositoryScope = CoroutineScope(coroutineContext + job), articleAcquirer = { directFixture(it) })
            val saved = withTimeout(3000) { repository.importManually(url) } as ImportOutcome.BookmarkSaved
            assertEquals(saved.bookmarkId, repository.resolveNotificationBookmark(url, null))
            assertEquals(saved.bookmarkId, repository.resolveNotificationBookmark("https://manual.example/previous", saved.bookmarkId))
            assertNull(repository.resolveNotificationBookmark(url, "deleted-bookmark-id"))
        } finally { job.cancelAndJoin() }
    }

    @Test fun manualImportTimesOutBeforeBlockedAcquisitionReturnsAndRetriesTheSameTask() = runBlocking {
        val job = SupervisorJob()
        val started = CompletableDeferred<Job>()
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val bookmarks = FakeBookmarkDao()
        val url = "https://manual.example/page"
        val lateUrl = "https://manual.example/late"
        try {
            val repository = ImportRepository(
                taskDao = FakeImportTaskDao(),
                bookmarkDao = bookmarks,
                repositoryScope = CoroutineScope(Dispatchers.IO + job),
                acquisitionTimeoutMillis = 500,
                articleAcquirer = {
                    if (calls.getAndIncrement() == 0) {
                        started.complete(checkNotNull(currentCoroutineContext()[Job]))
                        check(release.await(10, TimeUnit.SECONDS))
                        directFixture(lateUrl)
                    } else directFixture(it)
                }
            )
            withTimeout(4000) {
                val pending = async { repository.importManually(url) }
                val blockedAcquisition = started.await()
                val failure = pending.await() as ImportOutcome.Failed
                val taskId = checkNotNull(failure.retryTaskId)
                assertTrue(bookmarks.savedItems.isEmpty())
                assertEquals(ImportOutcome.BookmarkSaved(taskId, url), repository.retryManualImport(taskId, url))
                release.countDown()
                blockedAcquisition.join()
                assertEquals(listOf(url), bookmarks.savedItems.map { it.url })
            }
        } finally {
            release.countDown()
            job.cancelAndJoin()
        }
    }

    @Test fun manualSaveResolvesRedirectedDuplicateWhileMediaIsStillLoading() = runBlocking {
        val job = SupervisorJob()
        val started = CompletableDeferred<Unit>()
        val releasePage = CompletableDeferred<Unit>()
        val mediaStarted = CompletableDeferred<Unit>()
        val releaseMedia = CompletableDeferred<Unit>()
        val submittedUrl = "https://manual.example/short"
        val savedUrl = "https://manual.example/article"
        var acquisitions = 0
        try {
            val repository = ImportRepository(
                taskDao = FakeImportTaskDao(),
                bookmarkDao = FakeBookmarkDao(),
                repositoryScope = CoroutineScope(coroutineContext + job),
                articleAcquirer = {
                    acquisitions++
                    started.complete(Unit)
                    releasePage.await()
                    directFixture(savedUrl)
                },
                mediaCacheAdapter = object : ImportMediaCacheAdapter {
                    override fun hasDomainIcon(domain: String) = false
                    override suspend fun fetchDomainIcon(url: String, appleTouchIconUrl: String?, faviconUrl: String?,
                        knownCandidates: List<DomainIconCandidate>?) {
                        mediaStarted.complete(Unit)
                        releaseMedia.await()
                    }
                    override suspend fun cacheOgImage(url: String, ogImageUrl: String, rssFeedId: String?) = Unit
                }
            )
            withTimeout(3000) {
                val attempt = async { repository.importManually(submittedUrl) }
                started.await()
                assertFalse(attempt.isCompleted)
                assertEquals(ImportOutcome.AlreadySaving(submittedUrl), repository.importManually(submittedUrl))
                releasePage.complete(Unit)
                mediaStarted.await()
                val saved = attempt.await() as ImportOutcome.BookmarkSaved
                assertEquals(savedUrl, saved.url)
                assertEquals(ImportOutcome.SavedDuplicate(saved.bookmarkId, savedUrl), repository.importManually(submittedUrl))
                assertEquals(1, acquisitions)
            }
        } finally { job.cancelAndJoin() }
    }

    @Test fun manualImportReturnsAnEditableFailureWhenErrorStorageFails() = runBlocking {
        val job = SupervisorJob()
        val tasks = object : ImportTaskDao by FakeImportTaskDao() {
            override suspend fun insertOrUpdate(task: ImportTaskEntity) {
                throw java.io.IOException("storage unavailable")
            }
        }
        try {
            val repository = ImportRepository(taskDao = tasks, repositoryScope = CoroutineScope(coroutineContext + job),
                articleAcquirer = { throw java.io.IOException("offline") })
            val url = "https://manual.example/article"
            withTimeout(3000) {
                assertEquals(ImportOutcome.Failed(url), repository.importManually(url))
                assertEquals(ImportOutcome.Failed(url), repository.importManually(url))
            }
        } finally { job.cancelAndJoin() }
    }

    @Test fun manualImportRetriesThePersistedAcquisitionFailure() = runBlocking {
        val job = SupervisorJob()
        val bookmarks = FakeBookmarkDao()
        val url = "https://manual.example/article"
        var acquisitions = 0
        try {
            val repository = ImportRepository(
                taskDao = FakeImportTaskDao(),
                bookmarkDao = bookmarks,
                repositoryScope = CoroutineScope(coroutineContext + job),
                articleAcquirer = {
                    if (acquisitions++ == 0) throw java.io.IOException("offline")
                    directFixture(it)
                }
            )
            val failure = withTimeout(3000) { repository.importManually(url) } as ImportOutcome.Failed
            val taskId = checkNotNull(failure.retryTaskId)
            val result = withTimeout(3000) { repository.retryManualImport(taskId, url) }
            assertEquals(ImportOutcome.BookmarkSaved(taskId, url), result)
            assertEquals(taskId, bookmarks.savedItems.single().id)
        } finally { job.cancelAndJoin() }
    }

    private val pageDate = PublishedDate(1, dateOnly = true, PublishedSource.PAGE)
    private val feedDate = PublishedDate(2, dateOnly = false, PublishedSource.FEED)

    private fun datedFixture(url: String, published: PublishedDate?) =
        directFixture(url).let { it.copy(article = it.article.copy(published = published)) }

    @Test fun aManualSaveStoresThePageDate() = runBlocking {
        val job = SupervisorJob()
        val bookmarks = FakeBookmarkDao()
        try {
            val repository = ImportRepository(taskDao = FakeImportTaskDao(), bookmarkDao = bookmarks,
                repositoryScope = CoroutineScope(coroutineContext + job), articleAcquirer = { datedFixture(it, pageDate) })
            withTimeout(3000) { repository.importManually("https://manual.example/dated") as ImportOutcome.BookmarkSaved }
            assertEquals(pageDate, bookmarks.savedItems.single().published)
        } finally { job.cancelAndJoin() }
    }

    @Test fun aFailedSaveKeepsThePageDateForItsRetry() = runBlocking {
        val job = SupervisorJob()
        val saved = mutableListOf<BookmarkEntity>()
        var failures = 0
        var acquisitions = 0
        val bookmarks = object : StubBookmarkDao() {
            override suspend fun getBookmarkByUrl(url: String): BookmarkEntity? = null
            override suspend fun getBookmarkById(id: String): BookmarkEntity? = null
            override suspend fun insertReplacingUrl(bookmark: BookmarkEntity) {
                if (failures++ == 0) throw java.io.IOException("disk full")
                saved += bookmark
            }
        }
        try {
            val repository = ImportRepository(taskDao = FakeImportTaskDao(), bookmarkDao = bookmarks,
                repositoryScope = CoroutineScope(coroutineContext + job),
                articleAcquirer = { acquisitions++; datedFixture(it, pageDate) })
            val url = "https://manual.example/dated"
            withTimeout(3000) {
                val failure = repository.importManually(url) as ImportOutcome.Failed
                repository.retryManualImport(checkNotNull(failure.retryTaskId), url) as ImportOutcome.BookmarkSaved
            }
            assertEquals(1, acquisitions)
            assertEquals(pageDate, saved.single().published)
        } finally { job.cancelAndJoin() }
    }

    @Test fun takingOverAFeedArticleKeepsTheFeedDateUnlessThePageHasOne() = runBlocking {
        for (status in listOf("ERROR", "QUEUED")) for ((page, expected) in listOf(null to feedDate, pageDate to pageDate)) {
            val job = SupervisorJob()
            val tasks = FakeImportTaskDao()
            val bookmarks = FakeBookmarkDao()
            val task = waitingEntity("feed-article").copy(status = status, articlePrepared = false, rssFeedId = "feed", published = feedDate)
            tasks.insertOrUpdate(task)
            try {
                val repository = ImportRepository(taskDao = tasks, bookmarkDao = bookmarks,
                    repositoryScope = CoroutineScope(coroutineContext + job), articleAcquirer = { datedFixture(it, page) })
                val outcome = withTimeout(3000) {
                    // A failed article is retried by hand; a waiting one is overtaken by saving the same URL.
                    if (status == "ERROR") repository.retryManualImport(task.id, task.url) else repository.importManually(task.url)
                }
                assertTrue("$status: $outcome", outcome is ImportOutcome.BookmarkSaved)
                val saved = bookmarks.savedItems.single()
                assertEquals("$status with $page", expected, saved.published)
                assertNull(saved.rssFeedId)
            } finally { job.cancelAndJoin() }
        }
    }

    @Test fun takingOverAFeedArticleOfflineKeepsTheFeedDateForItsRetry() = runBlocking {
        val job = SupervisorJob()
        val tasks = FakeImportTaskDao()
        val bookmarks = FakeBookmarkDao()
        val task = waitingEntity("feed-article").copy(status = "QUEUED", articlePrepared = false, rssFeedId = "feed", published = feedDate)
        tasks.insertOrUpdate(task)
        var offline = true
        try {
            val repository = ImportRepository(taskDao = tasks, bookmarkDao = bookmarks, repositoryScope = CoroutineScope(coroutineContext + job),
                articleAcquirer = { if (offline) throw java.io.IOException("offline") else datedFixture(it, null) })
            withTimeout(3000) {
                assertEquals(ImportOutcome.Failed(task.url, task.id), repository.importManually(task.url))
                val failed = checkNotNull(tasks.getTaskById(task.id))
                assertEquals("ERROR", failed.status)
                assertNull(failed.rssFeedId)
                assertEquals(feedDate, failed.published)
                offline = false
                assertEquals(ImportOutcome.BookmarkSaved(task.id, task.url), repository.retryManualImport(task.id, task.url))
            }
            assertEquals(feedDate, bookmarks.savedItems.single().published)
        } finally { job.cancelAndJoin() }
    }

    @Test fun manualRetryReturnsExactRedirectDuplicateAndHandlesMissingOrClaimedTasks() = runBlocking {
        val job = SupervisorJob()
        val tasks = FakeImportTaskDao()
        val bookmarks = FakeBookmarkDao()
        val failedTask = waitingEntity("manual-error").copy(status = "ERROR")
        val redirect = "https://manual.example/redirect-target"
        try {
            tasks.insertOrUpdate(failedTask)
            val claimed = waitingEntity("claimed-by-queue").copy(status = "PROCESSING")
            tasks.insertOrUpdate(claimed)
            val repository = ImportRepository(taskDao = tasks, bookmarkDao = bookmarks,
                repositoryScope = CoroutineScope(coroutineContext + job),
                articleAcquirer = { directFixture(redirect) })
            withTimeout(3000) {
                val saved = repository.importManually(redirect) as ImportOutcome.BookmarkSaved
                assertEquals(ImportOutcome.AlreadySaving(claimed.url), repository.retryManualImport(claimed.id, claimed.url))
                assertEquals(ImportOutcome.SavedDuplicate(saved.bookmarkId, redirect),
                    repository.retryManualImport(failedTask.id, failedTask.url))
                assertEquals(ImportOutcome.Failed(failedTask.url), repository.retryManualImport(failedTask.id, failedTask.url))
                assertEquals(1, bookmarks.savedItems.size)
            }
        } finally { job.cancelAndJoin() }
    }

    @Test fun notificationDeleteWaitsForStorageCompletion() = runBlocking {
        val dao = FakeImportTaskDao()
        dao.insertOrUpdate(waitingEntity("error").copy(status = "ERROR"))
        val began = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val delayed = object : ImportTaskDao by dao {
            override suspend fun deleteById(id: String) { began.complete(Unit); release.await(); dao.deleteById(id) }
        }
        val job = SupervisorJob()
        try {
            val repository = ImportRepository(taskDao = delayed, repositoryScope = CoroutineScope(coroutineContext + job))
            withTimeout(3000) { while (repository.errorTasks.value.isEmpty()) delay(10) }
            val pending = kotlinx.coroutines.CoroutineScope(coroutineContext).async { repository.deleteErrorTaskAndAwait("error") }
            began.await()
            assertFalse("Delete must remain in flight until Room finishes", pending.isCompleted)
            release.complete(Unit)
            pending.await()
            assertNull(dao.getTaskById("error"))
        } finally { release.complete(Unit); job.cancelAndJoin() }
    }

    @Test fun notificationRetryPropagatesStorageFailureToItsCaller() = runBlocking {
        val dao = FakeImportTaskDao()
        dao.insertOrUpdate(waitingEntity("error").copy(status = "ERROR"))
        val failing = object : ImportTaskDao by dao {
            override suspend fun updateStatus(id: String, status: String, statusText: String, errorMessage: String?) {
                throw java.io.IOException("storage unavailable")
            }
        }
        val job = SupervisorJob()
        try {
            val repository = ImportRepository(taskDao = failing, repositoryScope = CoroutineScope(coroutineContext + job +
                kotlinx.coroutines.CoroutineExceptionHandler { _, _ -> }))
            val error = runCatching { repository.retryErrorTaskAndAwait("error") }.exceptionOrNull()
            assertEquals("storage unavailable", error?.message)
            assertEquals("ERROR", dao.getTaskById("error")?.status)
        } finally { job.cancelAndJoin() }
    }

    @Test fun foregroundStartupDirectlySavesQueuedAndInterruptedTasks() = runBlocking {
        val job = SupervisorJob()
        val dao = FakeImportTaskDao()
        val bookmarkDao = FakeBookmarkDao()
        try {
            dao.insertAll(listOf(
                waitingEntity("ready").copy(status = "QUEUED", articlePrepared = true),
                waitingEntity("waiting").copy(status = "QUEUED", articlePrepared = true),
                waitingEntity("interrupted").copy(status = "PROCESSING", articlePrepared = true),
                waitingEntity("error").copy(status = "ERROR")
            ))
            val repository = ImportRepository(
                taskDao = dao,
                bookmarkDao = bookmarkDao,
                repositoryScope = CoroutineScope(coroutineContext + job)
            )
            repository.onAppBecameActive()
            withTimeout(3000) { while (dao.getCount() > 1) delay(10) }
            assertEquals(setOf("ready", "waiting", "interrupted"), bookmarkDao.savedItems.map { it.id }.toSet())
            assertEquals("ERROR", dao.getTaskById("error")?.status)
        } finally { job.cancelAndJoin() }
    }

    @Test fun newImportSavesDirectlyWithAiEnabled() = runBlocking {
        val job = SupervisorJob()
        val dao = FakeImportTaskDao()
        val bookmarkDao = FakeBookmarkDao()
        val completed = CompletableDeferred<Result<ImportOutcome>>()
        try {
            val repository = ImportRepository(
                taskDao = dao,
                bookmarkDao = bookmarkDao,
                repositoryScope = CoroutineScope(coroutineContext + job),
                articleAcquirer = { directFixture(it) }
            )
            repository.importUrl("https://direct.example/article") { completed.complete(it) }
            val outcome = withTimeout(5000) { completed.await() }.getOrThrow()
            assertTrue("Expected a saved bookmark, got $outcome", outcome is ImportOutcome.BookmarkSaved)
            assertEquals("Parsed Description", bookmarkDao.savedItems.single().description)
            assertEquals(0, dao.getCount())
        } finally { job.cancelAndJoin() }
    }

    @Test fun invalidImportReportsOneDetailedOsError() = runBlocking {
        val job = SupervisorJob()
        val reported = mutableListOf<Throwable>()
        try {
            val repository = ImportRepository(taskDao = FakeImportTaskDao(),
                repositoryScope = CoroutineScope(coroutineContext + job), reportImportError = { reported.add(it) })
            assertTrue(repository.importUrl("not a URL").isFailure)
            assertEquals(listOf("Invalid HTTP/HTTPS URL"), reported.map { it.message })
        } finally { job.cancelAndJoin() }
    }

    @Test fun waitedForDuplicatesPostNoOsError() = runBlocking {
        val job = SupervisorJob()
        val reported = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        val tasks = FakeImportTaskDao()
        val url = "https://manual.example/article"
        try {
            val repository = ImportRepository(taskDao = tasks, bookmarkDao = FakeBookmarkDao(),
                repositoryScope = CoroutineScope(coroutineContext + job), reportImportError = { reported.add(it) },
                articleAcquirer = { if ("offline" in it) throw java.io.IOException("offline") else directFixture(it) })
            withTimeout(3000) {
                assertTrue(repository.importManually(url) is ImportOutcome.BookmarkSaved)
                assertTrue(repository.importManually(url) is ImportOutcome.SavedDuplicate)
                val queued = waitingEntity("queued").also { tasks.insertOrUpdate(it) }.url
                assertEquals(ImportOutcome.AlreadySaving(queued), repository.importManually(queued))
                assertEquals(emptyList<Throwable>(), reported)

                // Nobody waits for this one, so the notification stays its only sign.
                val answered = CompletableDeferred<Unit>()
                repository.importUrl(url) { answered.complete(Unit) }
                answered.await()
                assertEquals(listOf(ImportNotificationMessages.DUPLICATE_IN_LIBRARY), reported.map { it.message })
                assertTrue(repository.importManually("https://manual.example/offline") is ImportOutcome.Failed)
                assertEquals(2, reported.size)
            }
        } finally { job.cancelAndJoin() }
    }

    @Test fun disabledRssSkipDeletesTaskWithoutErrorAndContinuesBatch() = runBlocking {
        val job = SupervisorJob()
        val dao = FakeImportTaskDao()
        val bookmarkDao = FakeBookmarkDao()
        dao.insertAll(listOf(waitingEntity("skipped").copy(status = "QUEUED", articlePrepared = true, rssFeedId = "feed"),
            waitingEntity("following").copy(status = "QUEUED", articlePrepared = true, rssFeedId = "feed")))
        val rssAdapter = object : ImportRssAdapter {
            override suspend fun resumeAcquisitions() = Unit
            override suspend fun retryAcquisition(taskId: String) = Unit
            override suspend fun validateRssWrite(url: String, bookmarkId: String, feedId: String, isPrivate: Boolean) {
                if (bookmarkId == "skipped") throw me.bubblespark.tidilo.data.rss.RssImportSkipped()
            }
            override suspend fun recordRecoveredDirectSave(taskId: String) = Unit
        }
        try {
            val repository = ImportRepository(
                taskDao = dao,
                bookmarkDao = bookmarkDao,
                repositoryScope = CoroutineScope(coroutineContext + job),
                rssAdapter = rssAdapter
            )
            repository.onAppBecameActive()
            withTimeout(5000) {
                while (dao.getTasksByStatuses(listOf("QUEUED", "PROCESSING")).isNotEmpty() || bookmarkDao.savedItems.isEmpty()) delay(5)
            }
            assertNull(dao.getTaskById("skipped"))
            assertEquals(0, dao.getCount())
            assertEquals(listOf("following"), bookmarkDao.savedItems.map { it.id })
        } finally { job.cancelAndJoin() }
    }

    @Test fun disabledNewImportSavesDescriptionWithoutInsertingTask() = runBlocking {
        val job = SupervisorJob()
        val dao = FakeImportTaskDao()
        val bookmarkDao = FakeBookmarkDao()
        val completed = CompletableDeferred<Unit>()
        val old = me.bubblespark.tidilo.config.AppConfig.aiAnalysisMode.value
        me.bubblespark.tidilo.config.AppConfig.setAiAnalysisMode(me.bubblespark.tidilo.config.AiAnalysisMode.DISABLE)
        try {
            val repository = ImportRepository(
                taskDao = dao,
                bookmarkDao = bookmarkDao,
                repositoryScope = CoroutineScope(coroutineContext + job),
                articleAcquirer = { directFixture(it) }
            )
            repository.importUrl("https://direct.example/article") { completed.complete(Unit) }
            withTimeout(5000) { completed.await() }
            assertEquals(0, dao.getCount())
            assertEquals(0, dao.insertCount)
            val bookmark = bookmarkDao.savedItems.single()
            assertEquals("Parsed Description", bookmark.description)
            assertEquals("Parsed Title", bookmark.title)
            assertEquals(Tag.createEmpty(), bookmark.tag)
            assertEquals("https://direct.example/og.png", bookmark.ogImageUrl)
        } finally {
            me.bubblespark.tidilo.config.AppConfig.setAiAnalysisMode(old)
            job.cancelAndJoin()
        }
    }

    @Test fun disabledReadyBatchNeverOpensModelAndPreservesRssMetadata() = runBlocking {
        val job = SupervisorJob()
        val dao = FakeImportTaskDao()
        val bookmarkDao = FakeBookmarkDao()
        dao.insertAll(listOf(waitingEntity("normal").copy(status = "QUEUED", articlePrepared = true, description = "Normal"),
            waitingEntity("rss").copy(status = "QUEUED", articlePrepared = true, description = "RSS", rssFeedId = "feed", createdAt = 7)))
        val old = me.bubblespark.tidilo.config.AppConfig.aiAnalysisMode.value
        me.bubblespark.tidilo.config.AppConfig.setAiAnalysisMode(me.bubblespark.tidilo.config.AiAnalysisMode.DISABLE)
        try {
            val repository = ImportRepository(
                taskDao = dao,
                bookmarkDao = bookmarkDao,
                repositoryScope = CoroutineScope(coroutineContext + job)
            )
            delay(10)
            assertEquals(2, dao.getCount())
            repository.onAppBecameActive()
            withTimeout(5000) { while (dao.getCount() > 0) delay(5) }
            assertEquals(2, bookmarkDao.savedItems.size)
            assertTrue(bookmarkDao.savedItems.all { it.tag == Tag.createEmpty() })
            assertEquals(7L, bookmarkDao.savedItems.single { it.rssFeedId != null }.createdAt)
        } finally {
            me.bubblespark.tidilo.config.AppConfig.setAiAnalysisMode(old)
            job.cancelAndJoin()
        }
    }

    private fun directFixture(
        url: String,
        ogpTags: Map<String, String> = mapOf("og:description" to "Parsed Description", "og:image" to "/og.png")
    ) = me.bubblespark.tidilo.parser.WebArticle(
        me.bubblespark.tidilo.parser.preparedArticle(url, "Parsed Title", ogpTags, emptyMap(), emptyMap(),
            "Body is not the Description", url, isPrivate = false),
        me.bubblespark.tidilo.parser.StandardClassification(), emptyList(), null, null, null)

    /** The messages look like network failures, so only the kind of exception can tell what failed. */
    @Test fun aFetchedPageThatCannotBeStoredIsReportedAsASaveFailure() = runBlocking {
        val message = "connection pool has been closed"
        val failingInsert = object : StubBookmarkDao() {
            override suspend fun getBookmarkByUrl(url: String): BookmarkEntity? = null
            override suspend fun getBookmarkById(id: String): BookmarkEntity? = null
            override suspend fun insertReplacingUrl(bookmark: BookmarkEntity) = throw IllegalStateException(message)
        }
        // Works for the check before the page is fetched and fails for the one after it.
        val failingRecheck = object : StubBookmarkDao() {
            var fetched = false
            override suspend fun getBookmarkByUrl(url: String): BookmarkEntity? =
                if (fetched) { fetched = false; throw IllegalStateException(message) } else null
            override suspend fun getBookmarkById(id: String): BookmarkEntity? = null
        }
        val failingTasks = object : ImportTaskDao by FakeImportTaskDao() {
            override suspend fun insertOrUpdate(task: ImportTaskEntity): Unit = throw IllegalStateException(message)
        }
        for ((name, tasks, bookmarks) in listOf(
            Triple("insert", FakeImportTaskDao(), failingInsert),
            Triple("recheck", FakeImportTaskDao(), failingRecheck),
            Triple("failed task", failingTasks, failingInsert)
        )) {
            val job = SupervisorJob()
            val reported = CompletableDeferred<Throwable>()
            try {
                val repository = ImportRepository(taskDao = tasks, bookmarkDao = bookmarks,
                    repositoryScope = CoroutineScope(coroutineContext + job),
                    articleAcquirer = { url -> failingRecheck.fetched = true; directFixture(url) },
                    reportImportError = { reported.complete(it) })
                repository.importUrl("https://storage.example/1")
                val error = withTimeout(5000) { reported.await() }
                assertTrue("$name: $error", error is ImportSaveException)
                assertEquals(name, "${ImportTaskErrorMessages.SAVE_FAILURE_PREFIX}: $message", error.message)
                if (tasks is FakeImportTaskDao) {
                    val task = tasks.getAllTasks().single()
                    assertEquals(name, error.message, task.errorMessage)
                    assertEquals(name, "Save failed", task.statusText)
                }
            } finally { job.cancelAndJoin() }
        }
    }

    /** A library restore can make a domain Private in the database before the in-memory policies follow. */
    @Test fun storedTasksFollowTheCommittedPrivateDomainsWhenMemoryIsBehind() = runBlocking {
        val stale = object : ImportDomainPolicyAdapter {
            override fun isPrivateDomain(domain: String?) = false
            override suspend fun isPrivateDomainCommitted(domain: String?) = domain == "private.example"
            override fun registerDomain(domain: String?, isPrivate: Boolean, displayName: String) = Unit
        }
        val failingSave = object : StubBookmarkDao() {
            override suspend fun getBookmarkByUrl(url: String): BookmarkEntity? = null
            override suspend fun getBookmarkById(id: String): BookmarkEntity? = null
            override suspend fun insertReplacingUrl(bookmark: BookmarkEntity) = throw java.io.IOException("disk full")
        }
        val offline: suspend (String) -> me.bubblespark.tidilo.parser.WebArticle = { throw java.io.IOException("Offline") }
        for ((expected, bookmarks, acquirer) in listOf<Triple<String, me.bubblespark.tidilo.data.db.BookmarkDao, suspend (String) -> me.bubblespark.tidilo.parser.WebArticle>>(
            Triple("Article acquisition failed", FakeBookmarkDao(), offline), Triple("Save failed", failingSave, { url: String -> directFixture(url) })
        )) {
            for (host in listOf("private.example", "public.example")) {
                val job = SupervisorJob()
                val tasks = FakeImportTaskDao()
                try {
                    val repository = ImportRepository(taskDao = tasks, bookmarkDao = bookmarks,
                        repositoryScope = CoroutineScope(coroutineContext + job), articleAcquirer = { acquirer(it) }, domainPolicyAdapter = stale)
                    val done = CompletableDeferred<Boolean>()
                    repository.importUrl("https://$host/1") { done.complete(it.isFailure) }
                    assertTrue(withTimeout(5000) { done.await() })
                    val task = tasks.getAllTasks().single()
                    assertEquals(expected, task.statusText)
                    assertEquals("$expected $host", host == "private.example", task.isPrivate)
                } finally { job.cancelAndJoin() }
            }
        }
    }

    @Test fun disabledAcquisitionFailuresRemainRetryableAndSaveAfterRecovery() = runBlocking {
        for (failure in listOf("offline", "404", "503", "parse")) {
            val job = SupervisorJob()
            val dao = FakeImportTaskDao()
            val bookmarkDao = FakeBookmarkDao()
            var failed = true
            val done = CompletableDeferred<Boolean>()
            try {
                val repository = ImportRepository(
                    taskDao = dao,
                    bookmarkDao = bookmarkDao,
                    repositoryScope = CoroutineScope(coroutineContext + job),
                    articleAcquirer = {
                        if (failed) when (failure) {
                            "offline" -> throw java.io.IOException("Offline")
                            "parse" -> throw IllegalArgumentException("Parse failed")
                            else -> throw me.bubblespark.tidilo.parser.ArticleHttpFailure(failure.toInt())
                        } else directFixture(it)
                    }
                )
                repository.importUrl("https://direct.example/$failure") { done.complete(it.isFailure) }
                assertTrue(withTimeout(5000) { done.await() })
                val task = dao.getAllTasks().single()
                assertEquals("ERROR", task.status)
                assertEquals("Article acquisition failed", task.statusText)
                failed = false
                repository.retryErrorTask(task.id)
                withTimeout(5000) { while (dao.getCount() != 0) delay(5) }
                assertEquals("Parsed Description", bookmarkDao.savedItems.single().description)
            } finally { job.cancelAndJoin() }
        }
    }

    @Test fun disabledSaveFailureKeepsPreparedTaskUntilDurableRetryCompletes() = runBlocking {
        val job = SupervisorJob()
        val dao = FakeImportTaskDao()
        val bookmarkDao = FakeBookmarkDao()
        var failSave = true
        var fetches = 0
        val saveStarted = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val done = CompletableDeferred<Boolean>()
        bookmarkDao.onInsertReplacingUrl = {
            if (failSave) error("Disk full")
            saveStarted.complete(Unit)
            release.await()
        }
        try {
            val repository = ImportRepository(
                taskDao = dao,
                bookmarkDao = bookmarkDao,
                repositoryScope = CoroutineScope(coroutineContext + job),
                transactionRunner = CountingRollbackTransactionRunner(bookmarkDao, dao),
                articleAcquirer = { fetches++; directFixture(it) }
            )
            repository.importUrl("https://direct.example/storage") { done.complete(it.isFailure) }
            assertTrue(withTimeout(5000) { done.await() })
            val task = dao.getAllTasks().single()
            assertEquals("Save failed", task.statusText)
            assertTrue(task.articlePrepared)
            failSave = false
            repository.retryErrorTask(task.id)
            withTimeout(5000) { saveStarted.await() }
            assertNotNull(dao.getTaskById(task.id))
            assertTrue(bookmarkDao.savedItems.isEmpty())
            release.complete(Unit)
            withTimeout(5000) { while (dao.getCount() != 0) delay(5) }
            assertEquals(1, fetches)
            assertEquals("Parsed Description", bookmarkDao.savedItems.single().description)
        } finally { job.cancelAndJoin() }
    }

    @Test fun disabledRestartResumesInterruptedProcessingWithoutOpeningModel() = runBlocking {
        val job = SupervisorJob()
        val dao = FakeImportTaskDao()
        val bookmarkDao = FakeBookmarkDao()
        dao.insertOrUpdate(waitingEntity("interrupted").copy(status = "PROCESSING", articlePrepared = true,
            description = "Persisted Description"))
        try {
            val repository = ImportRepository(
                taskDao = dao,
                bookmarkDao = bookmarkDao,
                repositoryScope = CoroutineScope(coroutineContext + job)
            )
            repository.onAppBecameActive()
            withTimeout(5000) { while (dao.getCount() != 0) delay(5) }
            assertEquals("Persisted Description", bookmarkDao.savedItems.single().description)
        } finally { job.cancelAndJoin() }
    }

    @Test
    fun unpreparedRssTaskWithXmlSnippetStillRoutesRetryToAcquisition() = runBlocking {
        val job = SupervisorJob()
        val dao = FakeImportTaskDao()
        val retried = mutableListOf<String>()
        val rssAdapter = object : ImportRssAdapter {
            override suspend fun resumeAcquisitions() = Unit
            override suspend fun retryAcquisition(taskId: String) { retried += taskId }
            override suspend fun validateRssWrite(url: String, bookmarkId: String, feedId: String, isPrivate: Boolean) = Unit
            override suspend fun recordRecoveredDirectSave(taskId: String) = Unit
        }
        dao.insertOrUpdate(
            ImportTaskEntity.fromImportTask(
                ImportTask(
                    id = "rss-snippet",
                    url = "https://example.com/post",
                    title = "XML title",
                    status = TaskStatus.ERROR,
                    statusText = "Failed",
                    bodySnippet = "XML excerpt",
                    rssFeedId = "feed",
                    articlePrepared = false
                )
            )
        )
        try {
            val repository = ImportRepository(
                taskDao = dao,
                bookmarkDao = FakeBookmarkDao(),
                rssAdapter = rssAdapter,
                repositoryScope = CoroutineScope(coroutineContext + job)
            )
            repository.retryErrorTaskAndAwait("rss-snippet")
            assertEquals(listOf("rss-snippet"), retried)
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test
    fun testMapInferenceExceptionTransformsToAiCoreExecutionException() {
        val genAiBusy = com.google.mlkit.genai.common.GenAiException(
            "System busy",
            null,
            com.google.mlkit.genai.common.GenAiException.ErrorCode.BUSY
        )
        val mappedBusy = me.bubblespark.tidilo.service.GeminiTaggingService.mapInferenceException(genAiBusy)
        assertEquals(com.google.mlkit.genai.common.GenAiException.ErrorCode.BUSY, mappedBusy.errorCode)
        assertTrue(mappedBusy.message?.contains("AICore Rate Limit Exceeded") == true)

        val genAiQuota = com.google.mlkit.genai.common.GenAiException(
            "Quota limit hit",
            null,
            com.google.mlkit.genai.common.GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED
        )
        val mappedQuota = me.bubblespark.tidilo.service.GeminiTaggingService.mapInferenceException(genAiQuota)
        assertEquals(com.google.mlkit.genai.common.GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED, mappedQuota.errorCode)
        assertTrue(mappedQuota.message?.contains("battery use quota exceeded") == true)

        val genAiBlocked = com.google.mlkit.genai.common.GenAiException(
            "Background not allowed",
            null,
            com.google.mlkit.genai.common.GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED
        )
        val mappedBlocked = me.bubblespark.tidilo.service.GeminiTaggingService.mapInferenceException(genAiBlocked)
        assertEquals(com.google.mlkit.genai.common.GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED, mappedBlocked.errorCode)
        assertTrue(mappedBlocked.message?.contains("background use blocked") == true)
    }

    @Test
    fun testImportTaskEntityMapping() {
        val task = ImportTask(
            id = "task-entity-test",
            url = "https://example.com/entity",
            title = "Entity Test",
            status = TaskStatus.QUEUED,
            statusText = "Ready for AI",
            errorMessage = null,
            assignedTags = listOf("tag1", "tag2"),
            createdAt = 123456789L,
            isPrivate = false,
            siteName = "Site",
            description = "Desc",
            bodySnippet = "Body"
        )

        val entity = ImportTaskEntity.fromImportTask(task)
        assertEquals("task-entity-test", entity.id)
        assertEquals("https://example.com/entity", entity.url)
        assertEquals(TaskStatus.QUEUED.name, entity.status)
        assertEquals(listOf("tag1", "tag2"), entity.assignedTags)

        val reconstructed = entity.toImportTask()
        assertEquals(task.id, reconstructed.id)
        assertEquals(task.url, reconstructed.url)
        assertEquals(task.title, reconstructed.title)
        assertEquals(task.status, reconstructed.status)
        assertEquals(task.statusText, reconstructed.statusText)
        assertEquals(task.assignedTags, reconstructed.assignedTags)
        assertEquals(task.createdAt, reconstructed.createdAt)
        assertEquals(task.isPrivate, reconstructed.isPrivate)
        assertEquals(task.siteName, reconstructed.siteName)
        assertEquals(task.description, reconstructed.description)
        assertEquals(task.bodySnippet, reconstructed.bodySnippet)
    }

    private fun waitingEntity(id: String) = ImportTaskEntity.fromImportTask(
        ImportTask(id = id, url = "https://example.com/$id", title = id, status = TaskStatus.QUEUED, statusText = "")
    )

    private class FakeImportTaskDao : ImportTaskDao {
        var insertCount = 0
        val tasksFlow = MutableStateFlow<List<ImportTaskEntity>>(emptyList())
        var unavailableIds = emptySet<String>()
        var beforeClaim: () -> Unit = {}

        override fun getAllTasksFlow(): Flow<List<ImportTaskEntity>> = tasksFlow

        override suspend fun getAllTasks(): List<ImportTaskEntity> = tasksFlow.value

        override suspend fun getTasksByStatuses(statuses: List<String>): List<ImportTaskEntity> =
            tasksFlow.value.filter { it.status in statuses }

        override suspend fun getTaskById(id: String): ImportTaskEntity? =
            tasksFlow.value.find { it.id == id }

        override suspend fun getTaskByUrl(url: String): ImportTaskEntity? =
            tasksFlow.value.find { it.url == url }

        override suspend fun clearRssFeedId(id: String) {
            val task = getTaskById(id) ?: return
            insertOrUpdate(task.copy(rssFeedId = null))
        }

        override suspend fun insertOrUpdate(task: ImportTaskEntity) {
            insertCount++
            val current = tasksFlow.value.toMutableList()
            current.removeAll { it.id == task.id }
            current.add(task)
            tasksFlow.value = current
        }

        override suspend fun insertAll(tasks: List<ImportTaskEntity>) {
            val current = tasksFlow.value.toMutableList()
            val newIds = tasks.map { it.id }.toSet()
            current.removeAll { it.id in newIds }
            current.addAll(tasks)
            tasksFlow.value = current
        }

        override suspend fun update(task: ImportTaskEntity) = insertOrUpdate(task)

        override suspend fun updateStatus(id: String, status: String, statusText: String, errorMessage: String?) {
            val existing = getTaskById(id) ?: return
            insertOrUpdate(existing.copy(status = status, statusText = statusText, errorMessage = errorMessage))
        }

        override suspend fun rejectUnavailablePreparedRss(id: String): Int = 0

        override suspend fun claimForDirectSave(id: String, statusText: String): Int {
            beforeClaim()
            delay(1)
            if (id in unavailableIds) return 0
            val task = getTaskById(id) ?: return 0
            if (task.status !in listOf("QUEUED", "PROCESSING")) return 0
            updateStatus(id, "PROCESSING", statusText, null)
            return 1
        }


        override suspend fun deleteById(id: String) {
            tasksFlow.value = tasksFlow.value.filter { it.id != id }
        }

        override suspend fun deleteByIds(ids: List<String>) {
            tasksFlow.value = tasksFlow.value.filter { it.id !in ids }
        }

        override suspend fun getCount(): Int = tasksFlow.value.size
    }

    @Test
    fun testImportingTasksTrackingLifecycle() = runBlocking {
        val fakeDao = FakeImportTaskDao()
        val repository = ImportRepository(context = null, taskDao = fakeDao)

        // 1. Initially importingTasks is empty
        assertEquals(0, repository.importingTasks.value.size)

        // 2. Start importing a URL
        val result = repository.importUrl("https://example.com/test", title = "Test Article")
        assertTrue(result.isSuccess)

        // 3. Immediately after calling importUrl, importingTasks tracks the task
        // (Wait for background coroutine to complete)
        delay(1200)

        // After import finishes, importingTasks should be cleaned up
        assertEquals(0, repository.importingTasks.value.size)
        // And taskDao should contain the task
        val tasks = fakeDao.getAllTasks()
        assertTrue(tasks.any { it.url.contains("example.com") })
    }

    @Test
    fun processDirectTaskInsertsBookmarkWithOccurrencesAndDeletesTaskInSingleFlatTransaction() = runBlocking {
        val job = SupervisorJob()
        val taskDao = FakeImportTaskDao()
        val bookmarkDao = FakeBookmarkDao()
        bookmarkDao.insertOrUpdate(
            BookmarkEntity(
                id = "seed",
                title = "Seed",
                url = "https://example.com/seed",
                description = "",
                entities = listOf("Kotlin"),
                createdAt = 1L,
                updatedAt = 1L
            )
        )
        taskDao.insertOrUpdate(
            ImportTaskEntity.fromImportTask(
                ImportTask(
                    id = "direct-atomic",
                    url = "https://example.com/kotlin-coroutines",
                    title = "Kotlin Coroutines Guide",
                    status = TaskStatus.QUEUED,
                    statusText = "Waiting",
                    description = "Structured concurrency with Kotlin",
                    articlePrepared = true
                )
            )
        )
        val runner = CountingRollbackTransactionRunner(bookmarkDao, taskDao)
        try {
            val repository = ImportRepository(
                taskDao = taskDao,
                bookmarkDao = bookmarkDao,
                repositoryScope = CoroutineScope(coroutineContext + job),
                transactionRunner = runner,
                candidateExtractor = EntityCandidateExtractor(StandardTextSegmenter())
            )
            repository.onAppBecameActive()
            withTimeout(5000) { while (taskDao.getCount() != 0) delay(10) }

            assertEquals(1, runner.runCount)
            assertNull(taskDao.getTaskById("direct-atomic"))
            assertEquals(2, bookmarkDao.getCount())
            val saved = bookmarkDao.getBookmarkById("direct-atomic")
            assertNotNull(saved)
            assertEquals(listOf("Kotlin"), saved!!.entities)
            assertEquals(
                listOf(BookmarkEntityOccurrence("direct-atomic", 0, "Kotlin", bookmarkSearchKey("Kotlin"))),
                bookmarkDao.occurrences["direct-atomic"]
            )
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test
    fun processDirectTaskRollsBackBookmarkAndOccurrencesWhenDeleteFails() = runBlocking {
        val job = SupervisorJob()
        val baseTaskDao = FakeImportTaskDao()
        val bookmarkDao = FakeBookmarkDao()
        bookmarkDao.insertOrUpdate(
            BookmarkEntity(
                id = "seed",
                title = "Seed",
                url = "https://example.com/seed",
                description = "",
                entities = listOf("Kotlin"),
                createdAt = 1L,
                updatedAt = 1L
            )
        )
        baseTaskDao.insertOrUpdate(
            ImportTaskEntity.fromImportTask(
                ImportTask(
                    id = "failing-task",
                    url = "https://example.com/kotlin-rollback",
                    title = "Kotlin Rollback",
                    status = TaskStatus.QUEUED,
                    statusText = "Waiting",
                    articlePrepared = true
                )
            )
        )
        val failingTaskDao = object : ImportTaskDao by baseTaskDao {
            override suspend fun deleteById(id: String) {
                if (id == "failing-task") {
                    throw IllegalStateException("Simulated delete failure after bookmark insert")
                }
                baseTaskDao.deleteById(id)
            }
        }
        val runner = CountingRollbackTransactionRunner(bookmarkDao, baseTaskDao)
        try {
            val repository = ImportRepository(
                taskDao = failingTaskDao,
                bookmarkDao = bookmarkDao,
                repositoryScope = CoroutineScope(coroutineContext + job),
                transactionRunner = runner,
                candidateExtractor = EntityCandidateExtractor(StandardTextSegmenter())
            )
            repository.onAppBecameActive()
            withTimeout(5000) {
                while (baseTaskDao.getTaskById("failing-task")?.status != "ERROR") delay(10)
            }

            assertEquals(2, runner.runCount)
            assertNull(bookmarkDao.getBookmarkById("failing-task"))
            assertEquals(1, bookmarkDao.getCount())
            assertNull(bookmarkDao.occurrences["failing-task"])
            val retained = baseTaskDao.getTaskById("failing-task")!!
            assertEquals("ERROR", retained.status)
            assertEquals("Save failed", retained.statusText)
            assertTrue(retained.articlePrepared)
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test
    fun injectedAdaptersReceiveDomainPolicyMediaRssAndNotificationCalls() = runBlocking {
        val job = SupervisorJob()
        val taskDao = FakeImportTaskDao()
        val bookmarkDao = FakeBookmarkDao()
        val events = mutableListOf<String>()
        var registerDuringInsert = false
        var fetchIconDuringInsert = false
        var ogDuringInsert = false

        val domainPolicyAdapter = object : ImportDomainPolicyAdapter {
            override suspend fun awaitReady() {
                events.add("awaitReady")
            }

            override fun isPrivateDomain(domain: String?): Boolean {
                events.add("isPrivateDomain:$domain")
                return domain == "private.example"
            }

            override fun registerDomain(domain: String?, isPrivate: Boolean, displayName: String) {
                events.add("registerDomain:$domain:$displayName")
            }
        }
        val mediaCacheAdapter = object : ImportMediaCacheAdapter {
            override fun hasDomainIcon(domain: String): Boolean {
                events.add("hasDomainIcon:$domain")
                return false
            }

            override suspend fun fetchDomainIcon(
                url: String,
                appleTouchIconUrl: String?,
                faviconUrl: String?,
                knownCandidates: List<DomainIconCandidate>?
            ) {
                events.add("fetchDomainIcon:$url")
            }

            override suspend fun cacheOgImage(url: String, ogImageUrl: String, rssFeedId: String?) {
                events.add("cacheOgImage:$url:$ogImageUrl:$rssFeedId")
            }
        }
        val rssAdapter = object : ImportRssAdapter {
            override suspend fun resumeAcquisitions() {
                events.add("resumeAcquisitions")
            }

            override suspend fun retryAcquisition(taskId: String) {
                events.add("retryAcquisition:$taskId")
            }

            override suspend fun validateRssWrite(url: String, bookmarkId: String, feedId: String, isPrivate: Boolean) {
                events.add("validateRssWrite:$bookmarkId:$feedId:$isPrivate")
            }

            override suspend fun recordRecoveredDirectSave(taskId: String) {
                events.add("recordRecoveredDirectSave:$taskId")
            }
        }
        val notificationAdapter = object : ImportNotificationAdapter {
            override fun importError(error: Throwable) {
                events.add("importError:${error.message}")
            }

            override suspend fun publishCompletedRssRuns() {
                events.add("publishCompletedRssRuns")
            }
        }

        bookmarkDao.onInsertReplacingUrl = {
            registerDuringInsert = events.any { it.startsWith("registerDomain:") }
            fetchIconDuringInsert = events.any { it.startsWith("fetchDomainIcon:") }
            ogDuringInsert = events.any { it.startsWith("cacheOgImage:") }
        }

        try {
            val repository = ImportRepository(
                taskDao = taskDao,
                bookmarkDao = bookmarkDao,
                repositoryScope = CoroutineScope(coroutineContext + job),
                articleAcquirer = { directFixture(it, ogpTags = mapOf("og:site_name" to "Private Site", "og:image" to "/hero.png")) },
                domainPolicyAdapter = domainPolicyAdapter,
                mediaCacheAdapter = mediaCacheAdapter,
                rssAdapter = rssAdapter,
                notificationAdapter = notificationAdapter
            )

            // 1. Direct import exercises domain policy + post-commit media caching
            val done = CompletableDeferred<Result<ImportOutcome>>()
            repository.importUrl("https://private.example/post") { done.complete(it) }
            val outcome = withTimeout(5000) { done.await() }.getOrThrow()
            assertTrue(outcome is ImportOutcome.BookmarkSaved)
            assertTrue(bookmarkDao.getBookmarkByUrl("https://private.example/post")!!.isPrivate)
            assertTrue(events.indexOf("awaitReady") in 0 until events.indexOf("isPrivateDomain:private.example"))
            assertFalse(registerDuringInsert)
            assertFalse(fetchIconDuringInsert)
            assertFalse(ogDuringInsert)
            assertTrue(events.contains("registerDomain:private.example:Private Site"))
            assertTrue(events.contains("hasDomainIcon:private.example"))
            assertTrue(events.contains("fetchDomainIcon:https://private.example/post"))
            withTimeout(3000) {
                while (events.none { it.startsWith("cacheOgImage:https://private.example/post:") }) delay(10)
            }

            // 2. Invalid URL delegates error to ImportNotificationAdapter
            assertTrue(repository.importUrl("https://").isFailure)
            assertTrue(events.contains("importError:Invalid HTTP/HTTPS URL"))

            // 3. Unprepared RSS error retry delegates to ImportRssAdapter.retryAcquisition
            val unpreparedRss = ImportTask(
                id = "rss-err",
                url = "https://feed.example/1",
                title = "Feed Item",
                status = TaskStatus.ERROR,
                statusText = "Failed",
                rssFeedId = "feed-1",
                articlePrepared = false
            )
            taskDao.insertOrUpdate(ImportTaskEntity.fromImportTask(unpreparedRss))
            repository.retryErrorTaskAndAwait("rss-err")
            assertTrue(events.contains("retryAcquisition:rss-err"))

            // 4. Prepared RSS task in processDirectTask calls validateRssWrite, recordRecoveredDirectSave, and publishCompletedRssRuns
            taskDao.deleteById("rss-err")
            taskDao.insertOrUpdate(
                ImportTaskEntity.fromImportTask(
                    ImportTask(
                        id = "rss-ready",
                        url = "https://feed.example/ready",
                        title = "Ready RSS",
                        status = TaskStatus.QUEUED,
                        statusText = "Ready",
                        rssFeedId = "feed-1",
                        articlePrepared = true
                    )
                )
            )
            repository.onAppBecameActive()
            withTimeout(5000) {
                while (taskDao.getCount() != 0 || !events.contains("publishCompletedRssRuns")) delay(10)
            }
            assertTrue(events.contains("validateRssWrite:rss-ready:feed-1:false"))
            assertTrue(events.contains("recordRecoveredDirectSave:rss-ready"))
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test
    fun directTaskRetainsErrorWhenPolicyReadinessFailsAfterClaim() = runBlocking {
        val taskDao = FakeImportTaskDao()
        val bookmarkDao = FakeBookmarkDao()
        val job = SupervisorJob()
        taskDao.insertOrUpdate(
            ImportTaskEntity.fromImportTask(
                ImportTask(
                    id = "ready-fail",
                    url = "https://example.com/item",
                    title = "Pending Item",
                    status = TaskStatus.QUEUED,
                    statusText = "Waiting"
                )
            )
        )
        val failingPolicyAdapter = object : ImportDomainPolicyAdapter {
            override suspend fun awaitReady() {
                throw IllegalStateException("policy init failed")
            }

            override fun isPrivateDomain(domain: String?): Boolean = false
            override fun registerDomain(domain: String?, isPrivate: Boolean, displayName: String) = Unit
        }
        try {
            val repository = ImportRepository(
                taskDao = taskDao,
                bookmarkDao = bookmarkDao,
                repositoryScope = CoroutineScope(coroutineContext + job),
                domainPolicyAdapter = failingPolicyAdapter
            )
            repository.onAppBecameActive()
            withTimeout(5000) {
                while (taskDao.getTaskById("ready-fail")?.status != "ERROR") delay(10)
            }
            val failed = taskDao.getTaskById("ready-fail")!!
            assertEquals("ERROR", failed.status)
            assertEquals("Save failed", failed.statusText)
            assertTrue(failed.errorMessage.orEmpty().contains("policy init failed"))
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun directImportStopsAsErrorOnChallengeOrEmptyHttp200WithoutSavingBookmark() = runBlocking {
        val cases = listOf(
            "challenge" to ({ _: String ->
                throw me.bubblespark.tidilo.parser.ArticleAccessBlocked()
            } to me.bubblespark.tidilo.parser.ArticleAccessBlocked.MESSAGE),
            "empty" to ({ _: String ->
                throw me.bubblespark.tidilo.parser.ArticleContentUnavailable()
            } to me.bubblespark.tidilo.parser.ArticleContentUnavailable.MESSAGE)
        )
        for ((name, factory) in cases) {
            val job = SupervisorJob()
            val dao = FakeImportTaskDao()
            val bookmarks = FakeBookmarkDao()
            val reportedErrors = mutableListOf<Throwable>()
            val outcome = CompletableDeferred<Result<ImportOutcome>>()
            try {
                val repository = ImportRepository(
                    taskDao = dao,
                    bookmarkDao = bookmarks,
                    repositoryScope = CoroutineScope(coroutineContext + job),
                    articleAcquirer = { factory.first(it) },
                    reportImportError = { reportedErrors += it }
                )
                repository.importUrl("https://blocked.example/$name") { outcome.complete(it) }
                val result = withTimeout(5000) { outcome.await() }
                assertTrue(result.isFailure)
                assertTrue(bookmarks.savedItems.isEmpty())
                val task = dao.getAllTasks().single()
                assertEquals("ERROR", task.status)
                assertFalse(task.articlePrepared)
                assertEquals(factory.second, task.errorMessage)
                assertEquals(task.errorMessage, reportedErrors.single().message)
            } finally {
                job.cancelAndJoin()
            }
        }
    }

    @Test fun retryingErrorTaskAgainstChallengeOrEmptyPageStaysInErrorUntilContentRecovers() = runBlocking {
        val job = SupervisorJob()
        val dao = FakeImportTaskDao()
        val bookmarks = FakeBookmarkDao()
        var attempt = 0
        val firstDone = CompletableDeferred<Result<ImportOutcome>>()
        val url = "https://www.reddit.com/r/test/comments/123/"
        try {
            val repository = ImportRepository(
                taskDao = dao,
                bookmarkDao = bookmarks,
                repositoryScope = CoroutineScope(coroutineContext + job),
                articleAcquirer = {
                    when (attempt++) {
                        0 -> throw java.io.IOException("Unable to resolve host")
                        1 -> throw me.bubblespark.tidilo.parser.ArticleAccessBlocked()
                        2 -> throw me.bubblespark.tidilo.parser.ArticleContentUnavailable()
                        else -> directFixture(it)
                    }
                }
            )
            repository.importUrl(url) { firstDone.complete(it) }
            assertTrue(withTimeout(5000) { firstDone.await() }.isFailure)
            val taskId = dao.getAllTasks().single().id
            assertEquals("ERROR", dao.getTaskById(taskId)?.status)
            assertTrue(bookmarks.savedItems.isEmpty())

            repository.retryErrorTaskAndAwait(taskId)
            val afterChallenge = withTimeout(5000) {
                dao.tasksFlow.first { tasks ->
                    tasks.firstOrNull { it.id == taskId }?.status == "ERROR"
                }.single { it.id == taskId }
            }
            assertFalse(afterChallenge.articlePrepared)
            assertEquals(me.bubblespark.tidilo.parser.ArticleAccessBlocked.MESSAGE, afterChallenge.errorMessage)
            assertTrue(bookmarks.savedItems.isEmpty())

            repository.retryErrorTaskAndAwait(taskId)
            val afterEmpty = withTimeout(5000) {
                dao.tasksFlow.first { tasks ->
                    tasks.firstOrNull { it.id == taskId }?.status == "ERROR"
                }.single { it.id == taskId }
            }
            assertFalse(afterEmpty.articlePrepared)
            assertEquals(me.bubblespark.tidilo.parser.ArticleContentUnavailable.MESSAGE, afterEmpty.errorMessage)
            assertTrue(bookmarks.savedItems.isEmpty())

            repository.retryErrorTaskAndAwait(taskId)
            withTimeout(5000) { dao.tasksFlow.first { it.isEmpty() } }
            val saved = bookmarks.savedItems.single()
            assertEquals("Parsed Title", saved.title)
            assertEquals("Parsed Description", saved.description)
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun retryingPreparedDirectSaveErrorWithBlankContentReacquiresInsteadOfSavingHollowBookmark() = runBlocking {
        val job = SupervisorJob()
        val dao = FakeImportTaskDao()
        val bookmarks = FakeBookmarkDao()
        val url = "https://www.reddit.com/r/test/comments/hollow/"
        val taskId = "blank-save-error"
        dao.insertOrUpdate(
            ImportTaskEntity(
                id = taskId,
                url = url,
                title = "www.reddit.com",
                status = "ERROR",
                statusText = "Save failed",
                errorMessage = "Bookmark persistence failed: disk full",
                createdAt = 100L,
                description = "",
                bodySnippet = "",
                articlePrepared = true
            )
        )
        var attempt = 0
        try {
            val repository = ImportRepository(
                taskDao = dao,
                bookmarkDao = bookmarks,
                repositoryScope = CoroutineScope(coroutineContext + job),
                articleAcquirer = {
                    if (attempt++ == 0) {
                        throw me.bubblespark.tidilo.parser.ArticleContentUnavailable()
                    } else {
                        directFixture(it)
                    }
                }
            )
            repository.retryErrorTaskAndAwait(taskId)
            val afterFirstRetry = withTimeout(5000) {
                dao.tasksFlow.first { tasks ->
                    tasks.firstOrNull { it.id == taskId }?.status == "ERROR"
                }.single { it.id == taskId }
            }
            assertFalse(afterFirstRetry.articlePrepared)
            assertEquals(me.bubblespark.tidilo.parser.ArticleContentUnavailable.MESSAGE, afterFirstRetry.errorMessage)
            assertTrue(bookmarks.savedItems.isEmpty())

            repository.retryErrorTaskAndAwait(taskId)
            withTimeout(5000) { dao.tasksFlow.first { it.isEmpty() } }
            val saved = bookmarks.savedItems.single()
            assertEquals("Parsed Title", saved.title)
            assertEquals("Parsed Description", saved.description)
        } finally {
            job.cancelAndJoin()
        }
    }

    private class FakeBookmarkDao : StubBookmarkDao(onGetCount = { 0 }) {
        val bookmarks = linkedMapOf<String, BookmarkEntity>()
        val occurrences = linkedMapOf<String, MutableList<BookmarkEntityOccurrence>>()
        var onInsertReplacingUrl: (suspend (BookmarkEntity) -> Unit)? = null

        val savedItems: List<BookmarkItem>
            get() = bookmarks.values.map { it.toBookmarkItem() }

        override suspend fun getBookmarkById(id: String): BookmarkEntity? = bookmarks[id]

        override suspend fun getBookmarkByUrl(url: String): BookmarkEntity? =
            bookmarks.values.firstOrNull { it.url == url }

        override suspend fun clearRssFeedId(id: String) {
            val existing = bookmarks[id] ?: return
            bookmarks[id] = existing.copy(rssFeedId = null)
        }

        override suspend fun canonicalEntityValue(skeletonKey: String): String? =
            bookmarks.values.flatMap { it.entities }.firstOrNull { entitySkeletonKey(it) == skeletonKey }

        override suspend fun findSpellingsForKeys(keys: List<String>): List<BookmarkEntitySpelling> {
            val keySet = keys.toSet()
            return bookmarks.values.flatMap { bookmark ->
                bookmark.entities.mapNotNull { entity ->
                    val key = entitySkeletonKey(entity)
                    if (key in keySet) BookmarkEntitySpelling(key, entity) else null
                }
            }
        }

        override suspend fun insertReplacingUrl(bookmark: BookmarkEntity) {
            onInsertReplacingUrl?.invoke(bookmark)
            super.insertReplacingUrl(bookmark)
        }

        public override suspend fun insertRow(bookmark: BookmarkEntity) {
            bookmarks[bookmark.id] = bookmark
        }

        override suspend fun insertRows(bookmarks: List<BookmarkEntity>) {
            bookmarks.forEach { this.bookmarks[it.id] = it }
        }

        override suspend fun insertOccurrences(rows: List<BookmarkEntityOccurrence>) {
            rows.forEach { row ->
                occurrences.getOrPut(row.bookmarkId) { mutableListOf() }.add(row)
            }
        }

        override suspend fun deleteOccurrences(id: String) {
            occurrences.remove(id)
        }

        override suspend fun deleteOccurrencesForBookmarks(bookmarkIds: List<String>) {
            bookmarkIds.forEach { occurrences.remove(it) }
        }

        override suspend fun deleteById(id: String) {
            bookmarks.remove(id)
            occurrences.remove(id)
        }

        override suspend fun deleteByIdOrUrl(id: String, url: String) {
            val removedIds = bookmarks.values.filter { it.id == id || it.url == url }.map { it.id }
            removedIds.forEach {
                bookmarks.remove(it)
                occurrences.remove(it)
            }
        }

        override suspend fun getCount(): Int = bookmarks.size

        override suspend fun deleteAll() {
            bookmarks.clear()
            occurrences.clear()
        }
    }

    private class CountingRollbackTransactionRunner(
        private val bookmarkDao: FakeBookmarkDao,
        private val taskDao: FakeImportTaskDao
    ) : TransactionRunner {
        var runCount = 0
            private set
        private val mutex = kotlinx.coroutines.sync.Mutex()

        override suspend fun <R> run(block: suspend () -> R): R = mutex.withLock {
            runCount++
            val bookmarkSnapshot = LinkedHashMap(bookmarkDao.bookmarks)
            val occurrenceSnapshot = bookmarkDao.occurrences.mapValues { it.value.toMutableList() }
            val taskSnapshot = taskDao.tasksFlow.value.toList()
            try {
                block()
            } catch (t: Throwable) {
                bookmarkDao.bookmarks.clear()
                bookmarkDao.bookmarks.putAll(bookmarkSnapshot)
                bookmarkDao.occurrences.clear()
                occurrenceSnapshot.forEach { (k, v) -> bookmarkDao.occurrences[k] = v.toMutableList() }
                taskDao.tasksFlow.value = taskSnapshot
                throw t
            }
        }
    }
}

