package me.bubblespark.tidilo.data.rss

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.data.DomainIconManager
import me.bubblespark.tidilo.data.DomainPolicyStore
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.data.OgImageManager
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.RssFeedEntity
import me.bubblespark.tidilo.parser.RssFeedParser

/** Owns RSS acquisition and writes; inference remains owned by the foreground import repository. */
internal class RssRepository internal constructor(private val context: Context,
    private val db: AppDatabase = AppDatabase.getInstance(context),
    private val requestOverride: (suspend (String, Map<String, String>, Boolean) -> RssHttpPage)? = null,
    private val networkOverride: me.bubblespark.tidilo.parser.ArticleNetwork? = null,
    private val scheduleChanged: suspend () -> Unit = { RssScheduler.reschedule(context) },
    private val enqueueInitial: suspend (String, String, Boolean) -> Unit = { feedId, operationId, mobile ->
        RssScheduler.fetchInitial(context, feedId, operationId, mobile)
    },
    private val elapsedMillis: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    private val domainPolicyStore: DomainPolicyStore = DomainPolicyStore.getInstance(context.applicationContext),
    private val articleRequestOverride: (suspend (String, Boolean) -> me.bubblespark.tidilo.parser.ArticleResponse)? = null
) {
    private val dao = db.rssDao()
    private val preferences = RssPreferences.getInstance(context)
    private fun fetcher(registration: Boolean = false, override: Boolean = false) = RssFeedFetcher { url, headers ->
        val wifiOnly = !registration && !override && preferences.state.value.wifiOnly
        requestOverride?.invoke(url, headers, wifiOnly)
            ?: RssHttpClient(context) { !registration && !override && preferences.state.value.wifiOnly }.request(url, headers)
    }

    fun articleNetwork(overrideOperation: String? = null, deadline: Long = Long.MAX_VALUE,
        feed: RssFeedEntity? = null, manualMobileRunId: String? = null): me.bubblespark.tidilo.parser.ArticleNetwork {
        val delegate = networkOverride ?: object : me.bubblespark.tidilo.parser.ArticleNetwork {
            override val scopeKey = manualMobileRunId?.let { "rss:manual:$it" }
                ?: overrideOperation?.let { "rss:initial:$it" } ?: "rss:wifi:${preferences.state.value.wifiOnly}"
            override suspend fun fetch(url: String): me.bubblespark.tidilo.parser.ArticleResponse {
                val wifiOnly = {
                    manualMobileRunId == null && overrideOperation == null && preferences.state.value.wifiOnly
                }
                articleRequestOverride?.let { return it(url, wifiOnly()) }
                val response = RssHttpClient(context, wifiOnly).request(url, emptyMap(), 10 * 1024 * 1024)
                return me.bubblespark.tidilo.parser.ArticleResponse(response.url, response.status, response.bytes, response.contentType)
            }
        }
        return object : me.bubblespark.tidilo.parser.ArticleNetwork {
            override val scopeKey = delegate.scopeKey
            override suspend fun fetch(url: String): me.bubblespark.tidilo.parser.ArticleResponse {
                // Includes every optional icon/image/root-page request, not only the article window.
                if (elapsedMillis() + 35_000L >= deadline) throw RssAcquisitionYield()
                if (feed != null) {
                    val current = dao.feed(feed.id)
                    check(current != null && current.enabled && !current.deleted && current.revision == feed.revision &&
                        (overrideOperation == null || (current.acquisitionId == overrideOperation && current.acquisitionMobileOverride))) {
                        "Subscription changed; acquisition permission ended"
                    }
                }
                return delegate.fetch(url)
            }
        }
    }
    private val operation = Mutex()
    private val store = RssIngestionStore(db, domainPolicyStore, me.bubblespark.tidilo.data.keywordmodel.keywordTagging(context))
    val feeds = dao.observeFeeds()
    val settings = preferences.state

    /**
     * [anySavedCount] skips the saved-article consent, for runs that add many feeds at once.
     * [onLocked] runs once the operation lock is held; a [CancellationException] it throws ends the call before any request.
     */
    suspend fun register(url: String, confirmed: RssRegistrationSnapshot? = null, enabled: Boolean = true,
        anySavedCount: Boolean = false, onLocked: () -> Unit = {}): String = withContext(Dispatchers.IO) {
        savingRegistration { preferences.initialize() }
        val normalized = RssFeedParser.httpUrl(url, url) ?: throw RssInvalidFeedUrl()
        operation.withLock {
            onLocked()
            val old = savingRegistration {
                val old = dao.feedByUrl(normalized)
                if (old != null && !old.deleted) throw RssAlreadySubscribed()
                val snapshot = store.registrationSnapshot(normalized)
                if (snapshot != null && snapshot != confirmed && !anySavedCount) throw RssRegistrationConfirmationRequired(snapshot)
                old
            }
            val fetched = fetcher(registration = true).fetch(normalized, null, null)
            val document = requireNotNull(fetched.document) { "Feed returned no document" }
            val feed = RssFeedEntity(old?.id ?: UUID.randomUUID().toString(), normalized, document.title, "DIRECT",
                revision = (old?.revision ?: -1) + 1, enabled = enabled, iconUrl = document.iconUrl, siteUrl = document.siteUrl)
            // XML validation discovers feed metadata only; ingestion has its own operation and validators.
            savingRegistration {
                store.registerFeed(feed, confirmed, anySavedCount)
                scheduleChanged()
            }
            feed.id
        }
    }

    suspend fun subscribedUrls(): Set<String> = withContext(Dispatchers.IO) { dao.activeFeeds().mapTo(HashSet()) { it.url } }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        run {
            db.withTransaction {
                val feed = requireNotNull(dao.feed(id))
                dao.putFeed(feed.copy(deleted = true, revision = feed.revision + 1, acquisitionId = null, acquisitionMobileOverride = false, acquisitionXmlDone = false, acquisitionXmlFailures = 0))
                db.importTaskDao().deleteByIds((dao.pending(id) + dao.unstartedAcquisitions(id)).map { it.id })
            }
            scheduleChanged()
        }
    }

    suspend fun setEnabled(id: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        db.withTransaction {
            val feed = requireNotNull(dao.feed(id))
            require(!feed.deleted)
            dao.putFeed(feed.copy(enabled = enabled, revision = feed.revision + 1, acquisitionId = null, acquisitionMobileOverride = false, acquisitionXmlDone = false, acquisitionXmlFailures = 0,
                acquisitionRequestedAt = 0))
        }
        scheduleChanged()
        if (enabled) resumeAcquisitions()
    }

    suspend fun dismissXmlError(feedId: String, expectedRevision: Long, expectedAttemptAt: Long) = withContext(Dispatchers.IO) {
        db.withTransaction {
            val feed = dao.feed(feedId) ?: return@withTransaction
            if (!feed.deleted && feed.revision == expectedRevision && feed.lastAttemptAt == expectedAttemptAt) {
                dao.putFeed(feed.copy(error = null))
            }
        }
    }

    suspend fun retryXmlError(feedId: String) = withContext(Dispatchers.IO) {
        preferences.initialize()
        operation.withLock {
            val operationId = db.withTransaction {
                val feed = dao.feed(feedId) ?: return@withTransaction null
                if (feed.deleted || feed.error == null) return@withTransaction null
                val id = UUID.randomUUID().toString()
                dao.putFeed(feed.copy(enabled = true, error = null, revision = feed.revision + 1,
                    acquisitionId = id, acquisitionMobileOverride = false, acquisitionXmlDone = false,
                    acquisitionRequestedAt = System.currentTimeMillis(), acquisitionXmlFailures = 0))
                id
            } ?: return@withLock
            scheduleChanged()
            enqueueInitial(feedId, operationId, false)
        }
    }

    suspend fun requestInitialFetch(feedId: String, mobileAllowed: Boolean) = withContext(Dispatchers.IO) {
        preferences.initialize()
        val operationId = operation.withLock {
            db.withTransaction {
                val feed = requireNotNull(dao.feed(feedId))
                require(feed.enabled && !feed.deleted)
                val id = feed.acquisitionId ?: UUID.randomUUID().toString()
                dao.putFeed(feed.copy(acquisitionId = id, acquisitionMobileOverride = mobileAllowed,
                    acquisitionRequestedAt = System.currentTimeMillis(), acquisitionXmlFailures = 0))
                id
            }
        }
        enqueueInitial(feedId, operationId, mobileAllowed)
    }

    /** A stopped initial operation keeps only its own permission; ordinary requests cannot borrow it. */
    suspend fun resumeAcquisitions() = withContext(Dispatchers.IO) {
        preferences.initialize()
        val feeds = dao.enabledFeeds()
        for (feed in feeds) {
            if (feed.acquisitionId != null) enqueueInitial(feed.id, feed.acquisitionId, feed.acquisitionMobileOverride)
        }
        val enabledIds = feeds.map { it.id }.toSet()
        if (db.importTaskDao().getTasksByStatuses(listOf("QUEUED")).any {
            it.rssFeedId in enabledIds && !it.articlePrepared
        }) RssScheduler.fetchNow(context)
    }

    /** XML success and article completion are separate durable checkpoints. */
    suspend fun fetchAll(since: Long, onlyFeedId: String? = null, authorizedOperation: String? = null,
        notificationRunId: String? = null, manualMobileRunId: String? = null): Boolean = withContext(Dispatchers.IO) {
        preferences.initialize()
        operation.withLock {
            val deadline = elapsedMillis() + 6 * 60_000L
            var incomplete = false
            for (snapshot in dao.enabledFeeds().filter { onlyFeedId == null || it.id == onlyFeedId }) {
                if (onlyFeedId != null && snapshot.acquisitionId != authorizedOperation) continue
                val retryTasks = db.importTaskDao().getAllTasks().any {
                    it.rssFeedId == snapshot.id && !it.articlePrepared &&
                        it.acquisitionAttempts < 5 && it.acquisitionRetryAt != Long.MAX_VALUE
                }
                if (shouldSkipRssFeed(snapshot, since, retryTasks)) continue
                var feed = db.withTransaction {
                    val current = dao.feed(snapshot.id)?.takeIf { !it.deleted && it.enabled && it.revision == snapshot.revision }
                        ?: return@withTransaction null
                    if (current.acquisitionId != null) current else current.copy(acquisitionId = UUID.randomUUID().toString(),
                        acquisitionRequestedAt = since, acquisitionXmlDone = false, acquisitionXmlFailures = 0).also { dao.putFeed(it) }
                } ?: continue
                val mobileOperation = feed.acquisitionId?.takeIf { it == authorizedOperation && feed.acquisitionMobileOverride }
                val network = articleNetwork(mobileOperation, deadline, feed, manualMobileRunId)
                if (!feed.acquisitionXmlDone) {
                    if (elapsedMillis() + 35_000L >= deadline) throw RssAcquisitionYield()
                    val fetched = try {
                        fetcher(override = mobileOperation != null || manualMobileRunId != null)
                            .fetch(feed.url, feed.etag, feed.lastModified)
                    }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (waiting: RssWifiUnavailable) { throw waiting }
                    catch (e: Exception) {
                        val readableError = rssErrorDetail(e)
                        if (isTransientRssError(e)) {
                            Log.w("RssRepository", "Transient RSS fetch error for ${feed.url}: $readableError", e)
                            val now = System.currentTimeMillis()
                            val updated = db.withTransaction {
                                dao.feed(feed.id)?.takeIf { !it.deleted && it.enabled && it.revision == feed.revision }?.let { current ->
                                    applyRssFetchFailure(current, e, now).also { dao.putFeed(it) }
                                }
                            }
                            // A feed that reached its attempt limit no longer holds the run open; a changed one is rechecked.
                            incomplete = incomplete || updated == null || updated.acquisitionId != null
                            continue
                        } else {
                            Log.e("RssRepository", "Fatal RSS fetch error for ${feed.url}: $readableError", e)
                            store.disableAfterXmlFailure(feed, notificationRunId, readableError)
                            // The worker realigns scheduling after it publishes the aggregated result.
                            continue
                        }
                    }
                    val now = System.currentTimeMillis()
                    val committed = db.withTransaction {
                        if (!store.stage(feed, fetched.document?.entries.orEmpty(), now, notificationRunId)) return@withTransaction false
                        val current = requireNotNull(dao.feed(feed.id))
                        dao.putFeed(current.copy(title = fetched.document?.title ?: current.title,
                            iconUrl = if (fetched.document == null) current.iconUrl else fetched.document.iconUrl,
                            siteUrl = if (fetched.document == null) current.siteUrl else fetched.document.siteUrl,
                            etag = if (fetched.page.status == 304) current.etag else fetched.page.etag,
                            lastModified = if (fetched.page.status == 304) current.lastModified else fetched.page.lastModified,
                            lastAttemptAt = now, error = null, acquisitionXmlDone = true, acquisitionXmlFailures = 0))
                        true
                    }
                    if (!committed) continue
                    feed = dao.feed(feed.id) ?: continue
                }
                val tasks = db.importTaskDao().getAllTasks().filter {
                    it.rssFeedId == feed.id && !it.articlePrepared &&
                        it.acquisitionAttempts < 5 &&
                        it.acquisitionRetryAt <= System.currentTimeMillis()
                }
                for (window in tasks.chunked(4)) {
                    if (elapsedMillis() + 35_000L >= deadline) throw RssAcquisitionYield()
                    val current = dao.feed(feed.id)
                    if (current == null || current.deleted || !current.enabled || current.revision != feed.revision) break
                    coroutineScope { window.map { task -> async { acquireTask(feed, task, network, runId = notificationRunId) } }.awaitAll() }
                }
                val pending = db.importTaskDao().getAllTasks().any {
                    it.rssFeedId == feed.id && !it.articlePrepared &&
                        it.acquisitionAttempts < 5 && it.acquisitionRetryAt != Long.MAX_VALUE
                }
                incomplete = incomplete || pending
                db.withTransaction {
                    dao.feed(feed.id)?.takeIf { !it.deleted && it.enabled && it.revision == feed.revision }?.let {
                        if (!pending) dao.putFeed(it.copy(lastSuccessAt = System.currentTimeMillis(), acquisitionId = null,
                            acquisitionMobileOverride = false, acquisitionXmlDone = false, acquisitionXmlFailures = 0))
                    }
                }
            }
            !incomplete
        }
    }

    /** Explicitly retry an article acquisition. */
    suspend fun retryAcquisition(taskId: String) = withContext(Dispatchers.IO) {
        preferences.initialize()
        operation.withLock {
            val (feed, task) = db.withTransaction {
                val tasks = db.importTaskDao()
                val current = tasks.getTaskById(taskId) ?: return@withTransaction null
                val feed = current.rssFeedId?.let { dao.feed(it) } ?: return@withTransaction null
                if (current.articlePrepared) return@withTransaction null
                if (feed.deleted || !feed.enabled) {
                    tasks.updateStatus(current.id, "ERROR", "Subscription unavailable for acquisition")
                    return@withTransaction null
                }
                val retried = current.copy(acquisitionAttempts = 0, acquisitionRetryAt = 0)
                tasks.update(retried)
                feed to retried
            } ?: return@withLock
            try {
                acquireTask(feed, task, articleNetwork(feed = feed))
                me.bubblespark.tidilo.data.keywordmodel.KeywordTaggingJob.startIfWaiting(context)
            } catch (_: RssWifiUnavailable) {
                // Connectivity waits belong to this task, not the uncaught handler.
                db.withTransaction {
                    val current = dao.feed(feed.id)
                    val actual = db.importTaskDao().getTaskById(task.id)
                    if (actual?.rssFeedId == feed.id && current != null && current.enabled && !current.deleted && current.revision == feed.revision) {
                        db.importTaskDao().updateStatus(task.id, "ERROR", "Waiting for an allowed network",
                            "Connect to a network allowed by RSS settings, then retry.")
                    }
                }
                return@withLock
            }
        }
    }

    private suspend fun acquireTask(feed: RssFeedEntity, task: me.bubblespark.tidilo.data.db.ImportTaskEntity,
        network: me.bubblespark.tidilo.parser.ArticleNetwork, runId: String? = null) {
        try {
            store.claimNotificationTask(runId, task.id)
            val parsed = me.bubblespark.tidilo.parser.WebArticleExtractor.extract(task.url, network)
            val article = parsed.article
            val classification = parsed.classification
            if (!store.complete(feed, task, article, runId, classification)) return
            val domain = DomainIconManager.extractDomain(article.url)
            domainPolicyStore.registerDomain(domain, false, article.siteName)
            val isPrivate = article.isPrivate || domainPolicyStore.isPrivateDomainCommitted(domain)
            if (isPrivate && !AppConfig.isPrivateContentBookmarkable.value) return
            // Optional enrichment cannot turn a committed article into an acquisition error.
            try {
                DomainIconManager.fetchAndSaveDomainIcon(context, article.url, parsed.appleTouchIconUrl, parsed.faviconUrl,
                    parsed.iconCandidates, network)
                OgImageManager.processAndSaveOgImage(context, article.url, article.ogImageUrl, network)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Existing cache recovery can retry optional images later. */ }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (waiting: RssWifiUnavailable) { throw waiting }
        catch (error: Exception) {
            val retryable = error is IOException && error !is RssLocalNetworkPermissionRequired &&
                (error !is RssHttpFailure || error.retryable) &&
                (error !is me.bubblespark.tidilo.parser.ArticleHttpFailure || error.retryable)
            store.failArticle(feed, task, error, retryable, runId)
        }
    }

    companion object {
        // Holds applicationContext only; getInstance unwraps the caller context.
        @SuppressLint("StaticFieldLeak")
        @Volatile private var instance: RssRepository? = null
        fun getInstance(context: Context): RssRepository = instance ?: synchronized(this) {
            instance ?: RssRepository(context.applicationContext).also { instance = it }
        }
    }
}

/** A time-slice yield preserves progress without spending the publisher-error retry budget. */
internal class RssAcquisitionYield : CancellationException("Acquisition time slice complete")
