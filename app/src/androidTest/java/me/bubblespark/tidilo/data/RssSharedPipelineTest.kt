package me.bubblespark.tidilo.data

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.config.AppLanguage
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.RssFeedEntity
import me.bubblespark.tidilo.data.rss.*
import me.bubblespark.tidilo.parser.*
import me.bubblespark.tidilo.service.GeminiTaggingService
import org.junit.Assert.*
import org.junit.Test

class RssSharedPipelineTest {
    @Test fun resumedAndExplicitArticleRetryKeepTheirOriginalLogicalRun() = runBlocking {
        for (explicit in listOf(false, true)) {
            val db = database()
            me.bubblespark.tidilo.config.AppConfig.setAiAnalysisMode(me.bubblespark.tidilo.config.AiAnalysisMode.DISABLE)
            var failing = true
            try {
                val feed = RssFeedEntity("feed", "https://fixture-feed.example/feed", "Feed")
                db.rssDao().putFeed(feed)
                val events = db.rssNotificationDao()
                events.putRun(me.bubblespark.tidilo.data.db.RssNotificationRunEntity("original", "daily", 1, true))
                events.putRun(me.bubblespark.tidilo.data.db.RssNotificationRunEntity("resume", "initial", 1, false))
                val repo = repository(db, { requested, _, _ -> RssHttpPage(200, requested, xml()) }, network { request ->
                    ArticleResponse(request, if (request.startsWith(url)) { if (failing) 503 else 200 } else 404,
                        html.toByteArray(), "text/html")
                })
                assertFalse(repo.fetchAll(1, notificationRunId = "original"))
                val task = db.importTaskDao().getAllTasks().single()
                failing = false
                if (explicit) repo.retryAcquisition(task.id) else {
                    db.importTaskDao().insertOrUpdate(task.copy(acquisitionRetryAt = 0))
                    assertTrue(repo.fetchAll(1, notificationRunId = "resume"))
                }
                assertEquals(listOf("DIRECT"), events.items("original").map { it.outcome })
                assertTrue(events.items("resume").isEmpty())
            } finally { db.close() }
        }
    }
    private var originalAiMode = me.bubblespark.tidilo.config.AiAnalysisMode.AICORE

    @org.junit.Before fun selectFixtureAiMode() {
        originalAiMode = me.bubblespark.tidilo.config.AppConfig.aiAnalysisMode.value
        me.bubblespark.tidilo.config.AppConfig.setAiAnalysisMode(me.bubblespark.tidilo.config.AiAnalysisMode.AICORE)
    }

    @org.junit.After fun restoreAiMode() {
        me.bubblespark.tidilo.config.AppConfig.setAiAnalysisMode(originalAiMode)
    }

    @Test fun notificationAccountingSurvivesRetryWithoutRecountingDirectSaves() = runBlocking {
        val db = database()
        me.bubblespark.tidilo.config.AppConfig.setAiAnalysisMode(me.bubblespark.tidilo.config.AiAnalysisMode.DISABLE)
        var failSecond = true
        try {
            val feed = RssFeedEntity("feed", "https://fixture-feed.example/feed", "Feed")
            db.rssDao().putFeed(feed)
            val events = db.rssNotificationDao()
            events.putRun(me.bubblespark.tidilo.data.db.RssNotificationRunEntity("run", "work", 1, true))
            val repo = repository(db, { requested, _, _ -> RssHttpPage(200, requested, xml(2)) }, network { request ->
                when {
                    request == "$url/2" && failSecond -> ArticleResponse(request, 503, byteArrayOf(), "text/html")
                    request.startsWith("$url/") -> ArticleResponse(request, 200, html.toByteArray(), "text/html")
                    else -> ArticleResponse(request, 404, byteArrayOf(), "text/html")
                }
            })
            assertFalse(repo.fetchAll(1, notificationRunId = "run"))
            assertEquals(setOf("DIRECT", "IMPORT_ERROR"), events.items("run").map { it.outcome }.toSet())
            assertTrue(events.unpublishedRuns().isEmpty())
            failSecond = false
            val retry = db.importTaskDao().getAllTasks().single()
            db.importTaskDao().insertOrUpdate(retry.copy(acquisitionRetryAt = 0))
            assertTrue(repo.fetchAll(1, notificationRunId = "run"))
            assertEquals(listOf("DIRECT", "DIRECT"), events.items("run").map { it.outcome })
            assertEquals(2, db.bookmarkDao().getCount())
            events.finish("run")
            assertTrue(repo.fetchAll(1, notificationRunId = "run"))
            assertEquals(2, events.items("run").size)
        } finally { db.close() }
    }

    @Test fun rssSavesAllArticlesDirectlyEvenForLegacyAiFeed() = runBlocking {
        val db = database()
        try {
            for (mode in listOf("DIRECT", "AI")) db.rssDao().putFeed(
                RssFeedEntity(mode, "https://fixture-feed.example/$mode", mode, mode = mode))
            val events = db.rssNotificationDao()
            events.putRun(me.bubblespark.tidilo.data.db.RssNotificationRunEntity("run", "work", 1, true))
            val repo = repository(db, { requested, _, _ ->
                RssHttpPage(200, requested, xml(2).replace(url, "$url/${requested.substringAfterLast('/')}"))
            }, network { request ->
                ArticleResponse(request, if (request.startsWith(url)) 200 else 404, html.toByteArray(), "text/html")
            })
            assertTrue(repo.fetchAll(1, notificationRunId = "run"))
            assertEquals(4, events.items("run").count { it.outcome == "DIRECT" })
            assertEquals(0, db.importTaskDao().getCount())
            events.finish("run")
            assertEquals(0, events.unpublishedRuns().single().pendingAi)
            assertEquals(4, db.bookmarkDao().getCount())
        } finally { db.close() }
    }
    @Test fun registrationAndFetchPersistMetadataAndNotModifiedPreservesIt() = runBlocking {
        val db = database()
        var status = 200
        var metadata = "<image><url>https://images.example/icon.png</url></image><link>https://publisher.example/</link>"
        val repo = repository(db, { requested, _, _ ->
            RssHttpPage(status = status, url = requested,
                body = "<rss><channel><title>Feed</title>$metadata</channel></rss>")
        })
        fun saved(): Pair<String?, String?> = db.openHelper.readableDatabase.query("SELECT iconUrl,siteUrl FROM rss_feeds").use {
            assertTrue(it.moveToFirst()); it.getString(0) to it.getString(1)
        }
        try {
            repo.register("https://feed.example/feed")
            assertEquals("https://images.example/icon.png" to "https://publisher.example/", saved())
            metadata = "<image><url>https://images.example/new.png</url></image><link>https://new.example/</link>"
            repo.fetchAll(1)
            assertEquals("https://images.example/new.png" to "https://new.example/", saved())
            status = 304
            repo.fetchAll(Long.MAX_VALUE)
            assertEquals("https://images.example/new.png" to "https://new.example/", saved())
            status = 200
            metadata = ""
            repo.fetchAll(Long.MAX_VALUE)
            assertEquals(null to null, saved())
        } finally { db.close() }
    }

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val url = "https://fixture-feed.example/post"
    private val html = """<html><head><title>HTML title</title><meta property="og:description" content="HTML description">
        <meta property="og:site_name" content="Publisher"></head>
        <body><article><p>The real article body supplied by the publisher, rather than the short XML excerpt.</p></article></body></html>"""
    private fun xml(count: Int = 1) = "<rss><channel><title>Subscription title</title>" + (1..count).joinToString("") {
        "<item><guid>$it</guid><link>$url/$it</link><title>XML title</title><description>Short XML excerpt</description></item>"
    } + "</channel></rss>"
    private fun database() = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()

    @Test fun explicitRetryKeepsConnectivityWaitLocalWithoutConsumingAttempt() = runBlocking {
        val db = database()
        try {
            for (mode in listOf("AI", "DIRECT")) {
                val feed = RssFeedEntity(mode, "https://fixture-feed.example/$mode", mode, mode = mode)
                db.rssDao().putFeed(feed)
                RssIngestionStore(db).stage(feed, listOf(RssEntry("key", "$url/$mode", "Title", "", "", null, null)), 1)
                val task = db.importTaskDao().getAllTasks().single { it.rssFeedId == feed.id }
                val repo = repository(db, { _, _, _ -> error("Retry must not fetch XML") }, network { throw RssWifiUnavailable() })
                repo.retryAcquisition(task.id)
                val waiting = db.importTaskDao().getTaskById(task.id)!!
                assertEquals("ERROR", waiting.status)
                assertEquals("Waiting for an allowed network", waiting.statusText)
                assertEquals(0, waiting.acquisitionAttempts)
                assertEquals("DIRECT", waiting.intendedMode)
                assertTrue(db.rssDao().feed(feed.id)!!.enabled)
                assertFalse(db.rssDao().hasSeen(feed.id, "key", task.url))
            }
        } finally { db.close() }
    }

    @Test fun explicitRetryStopsRelatedRequestsAfterFeedRevocation() = runBlocking {
        val db = database()
        try {
            val taskUrl = "https://retry-${java.util.UUID.randomUUID()}.example/post"
            val feed = RssFeedEntity("feed", "https://fixture-feed.example/feed", "Feed")
            db.rssDao().putFeed(feed)
            RssIngestionStore(db).stage(feed, listOf(RssEntry("key", taskUrl, "Title", "", "", null, null)), 1)
            val task = db.importTaskDao().getAllTasks().single()
            var relatedRequests = 0
            val repo = repository(db, { _, _, _ -> error("Retry must not fetch XML") }, network { request ->
                if (request == taskUrl) ArticleResponse(request, 200, html.toByteArray(), "text/html")
                else {
                    relatedRequests++
                    val current = db.rssDao().feed(feed.id)!!
                    db.rssDao().putFeed(current.copy(enabled = false, revision = current.revision + 1))
                    ArticleResponse(request, 404, byteArrayOf(), "text/html")
                }
            })
            repo.retryAcquisition(task.id)
            assertEquals(1, relatedRequests)
            assertNotNull(db.bookmarkDao().getBookmarkByUrl(taskUrl))
            assertFalse(db.rssDao().feed(feed.id)!!.enabled)
        } finally { db.close() }
    }

    @Test fun disablingFeedRevokesInitialPermissionBeforeFurtherRelatedRequests() = runBlocking {
        val db = database()
        try {
            val feed = RssFeedEntity("feed", "https://fixture-feed.example/feed", "Feed",
                acquisitionId = "operation", acquisitionMobileOverride = true)
            db.rssDao().putFeed(feed)
            var requests = 0
            val repo = repository(db, { _, _, _ -> error("No XML expected") }, network {
                requests++
                ArticleResponse(it, 200, html.toByteArray(), "text/html")
            })
            val authorized = repo.articleNetwork("operation", feed = feed)
            repo.setEnabled(feed.id, false)
            try { authorized.fetch(url); fail("Disabled feed must revoke operation permission") }
            catch (_: IllegalStateException) { }
            assertEquals(0, requests)
        } finally { db.close() }
    }

    @Test fun emptyFeedXmlRequestsShareTheWorkerSliceBudget() = runBlocking {
        val db = database()
        try {
            var elapsed = 0L
            var calls = 0
            repeat(3) { db.rssDao().putFeed(RssFeedEntity("feed$it", "https://fixture-feed.example/$it", "Feed")) }
            val repo = RssRepository(context, db, requestOverride = { request, _, _ ->
                calls++
                elapsed += 360_000L
                RssHttpPage(304, request, "")
            }, scheduleChanged = {}, elapsedMillis = { elapsed })
            try { repo.fetchAll(1); fail("Next XML request must yield") }
            catch (_: RssAcquisitionYield) { }
            assertEquals(1, calls)
            assertTrue(db.rssDao().enabledFeeds().size == 3)
        } finally { db.close() }
    }

    @Test fun retentionEditDuringArticleFetchDoesNotApplyStaleCycleDeletion() = runBlocking {
        val db = database()
        try {
            val feed = RssFeedEntity("feed", "https://fixture-feed.example/feed", "Feed", retentionLimit = 30)
            db.rssDao().putFeed(feed)
            db.bookmarkDao().insertAll(List(20) { BookmarkEntity("saved$it", "Keep", "https://fixture-feed.example/saved/$it",
                "", createdAt = it.toLong(), updatedAt = 1, rssFeedId = feed.id) })
            val repo = repository(db, { request, _, _ -> RssHttpPage(200, request, xml()) }, network { request ->
                db.rssDao().putFeed(db.rssDao().feed(feed.id)!!.copy(revision = 1, retentionLimit = 10))
                ArticleResponse(request, 200, html.toByteArray(), "text/html")
            })
            repo.fetchAll(1)
            assertEquals(20, db.bookmarkDao().getCount())
        } finally { db.close() }
    }
    private fun network(action: suspend (String) -> ArticleResponse = {
        if (it.startsWith(url)) ArticleResponse(it, 200, html.toByteArray(), "text/html")
        else throw RssHttpFailure(404)
    }) = object : ArticleNetwork {
        override val scopeKey = "fixture"
        override suspend fun fetch(url: String) = action(url)
    }
    private fun repository(db: AppDatabase, page: suspend (String, Map<String, String>, Boolean) -> RssHttpPage,
        article: ArticleNetwork = network(), enqueue: suspend (String, String, Boolean) -> Unit = { _, _, _ -> }) =
        RssRepository(context, db, page, article, scheduleChanged = {}, enqueueInitial = enqueue)

    @Test fun registrationOnlyValidatesXmlAndLaterDoesNotSkipFirstAcquisition() = runBlocking {
        val db = database()
        try {
            var xmlCalls = 0
            var articleCalls = 0
            val repo = repository(db, { request, _, wifiOnly ->
                xmlCalls++
                if (xmlCalls == 1) assertFalse(wifiOnly)
                RssHttpPage(200, request, xml(), etag = "validator")
            }, network { request ->
                if (request.startsWith(url)) { articleCalls++; ArticleResponse(request, 200, html.toByteArray(), "text/html") }
                else throw RssHttpFailure(404)
            })
            val id = repo.register("https://fixture-feed.example/feed")
            assertEquals(1, xmlCalls)
            assertEquals(0, articleCalls)
            assertEquals(0, db.bookmarkDao().getCount())
            assertEquals(0, db.importTaskDao().getCount())
            val registered = db.rssDao().feed(id)!!
            assertNull(registered.etag)
            assertNull(registered.lastSuccessAt)
            assertNull(registered.acquisitionId)
            assertTrue(repo.fetchAll(1))
            assertEquals(1, articleCalls)
            val saved = db.bookmarkDao().getBookmarkByUrl("$url/1")!!
            assertEquals("HTML description", saved.description)
            assertEquals("HTML title", saved.title)
            assertNull(saved.category)
            assertEquals(0, db.importTaskDao().getCount())
        } finally { db.close() }
    }

    @Test fun privateDomainArticleSkipsOptionalMediaWhenPrivateIsHidden() = runBlocking {
        val db = database()
        val wasBookmarkable = me.bubblespark.tidilo.config.AppConfig.isPrivateContentBookmarkable.value
        try {
            val policies = DomainPolicyStore(db)
            policies.setDomainPrivateAndAwait("fixture-feed.example", true)
            me.bubblespark.tidilo.config.AppConfig.setPrivateContentBookmarkable(false)
            val requested = mutableListOf<String>()
            val page = """<html><head><title>HTML title</title><meta property="og:description" content="HTML description">
                <meta property="og:image" content="https://fixture-feed.example/og.png">
                <link rel="icon" href="https://fixture-feed.example/icon.png"></head>
                <body><article><p>Article body.</p></article></body></html>"""
            val repo = RssRepository(context, db, { request, _, _ -> RssHttpPage(200, request, xml()) },
                network { request -> requested += request; ArticleResponse(request, 200, page.toByteArray(), "text/html") },
                scheduleChanged = {}, enqueueInitial = { _, _, _ -> }, domainPolicyStore = policies)
            repo.register("https://fixture-feed.example/feed")
            repo.fetchAll(1)
            assertEquals(listOf("$url/1"), requested)
            assertEquals(0, db.bookmarkDao().getCount())
        } finally {
            me.bubblespark.tidilo.config.AppConfig.setPrivateContentBookmarkable(wasBookmarkable)
            db.close()
        }
    }

    @Test fun rssDirectSaveUsesPreparedArticleMetadata() = runBlocking {
        val db = database()
        try {
            val repo = repository(db, { request, _, _ -> RssHttpPage(200, request, xml()) })
            repo.register("https://fixture-feed.example/feed")
            assertTrue(repo.fetchAll(1))
            val bookmark = db.bookmarkDao().getBookmarkByUrl("$url/1")!!
            assertEquals("HTML title", bookmark.title)
            assertEquals("HTML description", bookmark.description)
            assertEquals(0, db.importTaskDao().getCount())
        } finally { db.close() }
    }

    @Test fun failedXmlDisablesOnlyAffectedFeedAndKeepsData() = runBlocking {
        val db = database()
        try {
            val bad = RssFeedEntity("bad", "https://fixture-feed.example/bad", "Bad")
            val good = RssFeedEntity("good", "https://fixture-feed.example/good", "Good")
            db.rssDao().putFeed(bad); db.rssDao().putFeed(good)
            db.bookmarkDao().insertOrUpdate(BookmarkEntity("saved", "Keep", url, "Keep note", createdAt = 1,
                updatedAt = 1, rssFeedId = bad.id))
            val repo = repository(db, { request, _, _ ->
                if (request == bad.url) throw IOException("Timeout")
                RssHttpPage(200, request, "<rss><channel><title>Good</title></channel></rss>")
            })
            assertTrue(repo.fetchAll(1))
            assertFalse(db.rssDao().feed(bad.id)!!.enabled)
            assertEquals("Timeout", db.rssDao().feed(bad.id)!!.error)
            assertTrue(db.rssDao().feed(good.id)!!.enabled)
            assertEquals(1, db.bookmarkDao().getCount())
            repo.setEnabled(bad.id, true)
            assertEquals("Timeout", db.rssDao().feed(bad.id)!!.error)
        } finally { db.close() }
    }

    @Test fun wifiWaitAndCancellationDoNotDisableFeed() = runBlocking {
        val db = database()
        try {
            val feed = RssFeedEntity("feed", "https://fixture-feed.example/feed", "Feed")
            db.rssDao().putFeed(feed)
            for (error in listOf(RssWifiUnavailable(), CancellationException("Stopped"))) {
                val repo = repository(db, { _, _, _ -> throw error })
                try { repo.fetchAll(1); fail("Expected wait/cancellation") } catch (_: RssWifiUnavailable) {
                } catch (_: CancellationException) { }
                assertTrue(db.rssDao().feed(feed.id)!!.enabled)
                assertNull(db.rssDao().feed(feed.id)!!.error)
            }
        } finally { db.close() }
    }

    @Test fun failedArticleRemainsDirectAndRetriesEvenWhenXmlIs304() = runBlocking {
        val db = database()
        try {
            var failArticle = true
            val feed = RssFeedEntity("feed", "https://fixture-feed.example/feed", "Feed")
            db.rssDao().putFeed(feed)
            val page: suspend (String, Map<String, String>, Boolean) -> RssHttpPage = { request, _, _ ->
                RssHttpPage(200, request, xml(), etag = "etag")
            }
            val first = repository(db, page, network { request ->
                if (request.startsWith(url)) {
                    if (failArticle) throw IOException("Timed out")
                    ArticleResponse(request, 200, html.toByteArray(), "text/html")
                } else throw RssHttpFailure(404)
            })
            assertFalse(first.fetchAll(1))
            val failed = db.importTaskDao().getAllTasks().single()
            assertEquals("DIRECT", failed.intendedMode)
            assertEquals("ERROR", failed.status)
            assertFalse(db.rssDao().hasSeen(feed.id, failed.rssItemKey!!, failed.url))
            assertTrue(db.rssDao().feed(feed.id)!!.enabled)
            // Emulate a new operation after restart with a feed that no longer includes this article.
            val current = db.rssDao().feed(feed.id)!!
            db.rssDao().putFeed(current.copy(acquisitionId = null, acquisitionXmlDone = false))
            db.importTaskDao().insertOrUpdate(failed.copy(acquisitionRetryAt = 0))
            failArticle = false
            val restarted = repository(db, { request, _, _ -> RssHttpPage(304, request, "") }, network { request ->
                if (request.startsWith(url)) ArticleResponse(request, 200, html.toByteArray(), "text/html") else throw RssHttpFailure(404)
            })
            assertTrue(restarted.fetchAll(2))
            assertEquals(0, db.importTaskDao().getCount())
        } finally { db.close() }
    }

    @Test fun partialDirectAcquisitionHasNoCountCapAndDoesNotDisableFeed() = runBlocking {
        val db = database()
        try {
            val feed = RssFeedEntity("feed", "https://fixture-feed.example/feed", "Feed", retentionLimit = null)
            db.rssDao().putFeed(feed)
            val repo = repository(db, { request, _, _ -> RssHttpPage(200, request, xml(24)) }, network { request ->
                if (request == "$url/7") throw RssHttpFailure(404)
                if (request.startsWith(url)) ArticleResponse(request, 200, html.toByteArray(), "text/html") else throw RssHttpFailure(404)
            })
            assertTrue(repo.fetchAll(1))
            assertEquals(23, db.bookmarkDao().getCount())
            assertEquals("DIRECT", db.importTaskDao().getAllTasks().single().intendedMode)
            assertTrue(db.rssDao().feed(feed.id)!!.enabled)
        } finally { db.close() }
    }

    @Test fun staleXmlFailureCannotDisableRevisedFeedAndArticleFailureDoesNotConsume() = runBlocking {
        val db = database()
        try {
            val feed = RssFeedEntity("feed", "https://fixture-feed.example/feed", "Feed")
            val store = RssIngestionStore(db)
            db.rssDao().putFeed(feed)
            db.rssDao().putFeed(feed.copy(revision = 1))
            assertFalse(store.disableAfterXmlFailure(feed))
            assertTrue(db.rssDao().feed(feed.id)!!.enabled)
            val current = db.rssDao().feed(feed.id)!!
            assertTrue(store.stage(current, RssFeedParser.parse(xml(), feed.url).entries, 1))
            val staged = db.importTaskDao().getAllTasks().single()
            assertEquals(0, db.bookmarkDao().getCount())
            assertFalse(db.rssDao().hasSeen(feed.id, staged.rssItemKey!!, staged.url))
            assertEquals(0, db.importTaskDao().claimForDirectSave(staged.id, "Must not analyze"))
        } finally { db.close() }
    }

    @Test fun mobileConsentAppliesToOneManualFetch() = runBlocking {
        val db = database()
        val preferences = me.bubblespark.tidilo.data.rss.RssPreferences.getInstance(context)
        preferences.initialize()
        val original = preferences.state.value
        val fixtureDomain = "manual-${java.util.UUID.randomUUID()}.example"
        val fixturePath = "https://$fixtureDomain/post"
        val completedArticle = "$fixturePath/1"
        val retriedArticle = "$fixturePath/2"
        val cover = "$fixturePath/cover.png"
        val image = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888).let { bitmap ->
            try {
                java.io.ByteArrayOutputStream().use { output ->
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output)
                    output.toByteArray()
                }
            } finally { bitmap.recycle() }
        }
        try {
            preferences.save(original.copy(wifiOnly = true))
            db.rssDao().putFeed(RssFeedEntity("manual", "https://fixture-feed.example/feed", "Feed"))
            val feedPolicies = mutableListOf<Boolean>()
            val requests = java.util.concurrent.CopyOnWriteArrayList<Pair<String, Boolean>>()
            var failFirstAttempt = true
            val repo = RssRepository(
                context, db, domainPolicyStore = DomainPolicyStore(db),
                requestOverride = { requested, _, wifiOnly ->
                    feedPolicies.add(wifiOnly)
                    RssHttpPage(200, requested, xml(2).replace(url, fixturePath))
                },
                articleRequestOverride = { requested, wifiOnly ->
                    requests.add(requested to wifiOnly)
                    when {
                        requested == retriedArticle && failFirstAttempt -> throw IOException("Fixture article timeout")
                        requested == completedArticle || requested == retriedArticle -> {
                            val metadata = "<meta property=\"og:image\" content=\"$cover\">"
                            ArticleResponse(requested, 200, html.replace("</head>", "$metadata</head>").toByteArray(), "text/html")
                        }
                        requested == cover && failFirstAttempt -> ArticleResponse(requested, 503, byteArrayOf(), null)
                        requested == cover -> ArticleResponse(requested, 200, image, "image/png")
                        else -> ArticleResponse(requested, 404, byteArrayOf(), null)
                    }
                }
            )
            fun policiesFor(address: String) = requests.filter { it.first == address }.map { it.second }.toSet()

            assertFalse(repo.fetchAll(1, manualMobileRunId = "consented"))
            for (address in listOf(completedArticle, retriedArticle, cover)) {
                assertEquals(address, setOf(false), policiesFor(address))
            }
            val pending = db.importTaskDao().getAllTasks().single()
            assertEquals(retriedArticle, pending.url)
            assertEquals("ERROR", pending.status)
            db.importTaskDao().insertOrUpdate(pending.copy(acquisitionRetryAt = 0))
            failFirstAttempt = false
            requests.clear()

            assertTrue(repo.fetchAll(2))
            for (address in listOf(retriedArticle, cover)) {
                assertEquals(address, setOf(true), policiesFor(address))
            }
            assertTrue(policiesFor(completedArticle).isEmpty())
            assertEquals(0, db.importTaskDao().getCount())

            assertTrue(repo.fetchAll(Long.MAX_VALUE))
            assertEquals(listOf(false, true), feedPolicies)
            assertTrue(preferences.state.value.wifiOnly)
        } finally {
            OgImageManager.deleteUnreferencedImage(
                context, fixtureDomain, OgImageManager.computeImageKey(cover), removeLatest = true
            )
            preferences.save(original)
            db.close()
        }
    }

    @Test fun initialPermissionPersistsOnlyOnItsOperationAndReenableClearsIt() = runBlocking {
        val db = database()
        try {
            val feed = RssFeedEntity("feed", "https://fixture-feed.example/feed", "Feed")
            db.rssDao().putFeed(feed)
            val queued = mutableListOf<Triple<String, String, Boolean>>()
            val repo = repository(db, { _, _, _ -> error("No XML validation during scheduling") },
                enqueue = { id, operation, mobile -> queued.add(Triple(id, operation, mobile)) })
            repo.requestInitialFetch(feed.id, true)
            val operation = db.rssDao().feed(feed.id)!!
            assertTrue(operation.acquisitionMobileOverride)
            assertEquals(operation.acquisitionId, queued.single().second)
            repo.setEnabled(feed.id, false)
            assertNull(db.rssDao().feed(feed.id)!!.acquisitionId)
            assertFalse(db.rssDao().feed(feed.id)!!.acquisitionMobileOverride)
        } finally { db.close() }
    }

    @Test fun transientXmlFailureEndsAfterFiveAttemptsWithoutBlockingOtherFeeds() = runBlocking {
        val db = database()
        try {
            val bad = RssFeedEntity("bad", "https://fixture-feed.example/bad", "Bad")
            val good = RssFeedEntity("good", "https://fixture-feed.example/good", "Good")
            db.rssDao().putFeed(bad); db.rssDao().putFeed(good)
            var badRequests = 0
            var badFails = true
            val repo = repository(db, { request, _, _ ->
                if (request == bad.url) {
                    badRequests++
                    if (badFails) throw RssHttpFailure(503)
                }
                RssHttpPage(200, request, xml())
            })
            repeat(RSS_XML_ATTEMPTS_PER_ACQUISITION - 1) {
                assertFalse("Attempt ${it + 1} keeps the run open", repo.fetchAll(1))
                assertEquals(1, db.bookmarkDao().getCount())
            }
            assertTrue(repo.fetchAll(1))
            assertEquals(RSS_XML_ATTEMPTS_PER_ACQUISITION, badRequests)
            db.rssDao().feed(bad.id)!!.let {
                assertTrue(it.enabled)
                assertEquals("HTTP 503", it.error)
                assertNull(it.acquisitionId)
                assertEquals(0, it.acquisitionXmlFailures)
            }
            assertTrue("A retry of the same run leaves the feed alone", repo.fetchAll(1))
            assertEquals(RSS_XML_ATTEMPTS_PER_ACQUISITION, badRequests)

            badFails = false
            assertTrue(repo.fetchAll(System.currentTimeMillis() + 1))
            assertEquals(RSS_XML_ATTEMPTS_PER_ACQUISITION + 1, badRequests)
            db.rssDao().feed(bad.id)!!.let {
                assertNull(it.error)
                assertEquals(0, it.acquisitionXmlFailures)
            }
        } finally { db.close() }
    }

    @Test fun abandonedFeedIsNotRestartedWithinTheSameRun() = runBlocking {
        val db = database()
        try {
            val bad = RssFeedEntity("bad", "https://fixture-feed.example/bad", "Bad")
            val good = RssFeedEntity("good", "https://fixture-feed.example/good", "Good")
            db.rssDao().putFeed(bad); db.rssDao().putFeed(good)
            var badRequests = 0
            val repo = repository(db, { request, _, _ ->
                if (request == bad.url) { badRequests++; throw RssHttpFailure(503) }
                RssHttpPage(200, request, xml())
            }, network { throw IOException("Timed out") })
            // The good feed's article waits for its retry time, so every call leaves the run incomplete.
            repeat(RSS_XML_ATTEMPTS_PER_ACQUISITION + 2) { assertFalse(repo.fetchAll(1)) }
            assertEquals(RSS_XML_ATTEMPTS_PER_ACQUISITION, badRequests)
            assertEquals("ERROR", db.importTaskDao().getAllTasks().single().status)
            // Deleting the error notice must not restart the feed in the same run.
            val abandoned = db.rssDao().feed(bad.id)!!
            repo.dismissXmlError(bad.id, abandoned.revision, abandoned.lastAttemptAt!!)
            assertNull(db.rssDao().feed(bad.id)!!.error)
            assertFalse(repo.fetchAll(1))
            assertEquals(RSS_XML_ATTEMPTS_PER_ACQUISITION, badRequests)
        } finally { db.close() }
    }

    @Test fun initialFetchCompletesWhenItsFeedKeepsFailing() = runBlocking {
        val db = database()
        try {
            val feed = RssFeedEntity("feed", "https://fixture-feed.example/feed", "Feed", acquisitionId = "op")
            db.rssDao().putFeed(feed)
            val repo = repository(db, { _, _, _ -> throw java.net.SocketTimeoutException() })
            repeat(RSS_XML_ATTEMPTS_PER_ACQUISITION - 1) {
                assertFalse(repo.fetchAll(1, onlyFeedId = feed.id, authorizedOperation = "op"))
            }
            assertTrue(repo.fetchAll(1, onlyFeedId = feed.id, authorizedOperation = "op"))
            assertNull(db.rssDao().feed(feed.id)!!.acquisitionId)
            assertTrue(db.rssDao().feed(feed.id)!!.enabled)
        } finally { db.close() }
    }

    @Test fun wifiWaitAndYieldDoNotConsumeXmlAttempts() = runBlocking {
        val db = database()
        try {
            val feed = RssFeedEntity("feed", "https://fixture-feed.example/feed", "Feed")
            db.rssDao().putFeed(feed)
            val waiting = repository(db, { _, _, _ -> throw RssWifiUnavailable() })
            try { waiting.fetchAll(1); fail("Expected a Wi-Fi wait") } catch (_: RssWifiUnavailable) { }
            assertEquals(0, db.rssDao().feed(feed.id)!!.acquisitionXmlFailures)

            var requests = 0
            var clock = 0L
            val yielding = RssRepository(context, db, requestOverride = { request, _, _ ->
                requests++
                RssHttpPage(200, request, xml())
            }, scheduleChanged = {}, elapsedMillis = { clock.also { clock = Long.MAX_VALUE / 2 } })
            try { yielding.fetchAll(1); fail("Expected a time-slice yield") } catch (_: RssAcquisitionYield) { }
            assertEquals(0, requests)
            assertEquals(0, db.rssDao().feed(feed.id)!!.acquisitionXmlFailures)
        } finally { db.close() }
    }
}
