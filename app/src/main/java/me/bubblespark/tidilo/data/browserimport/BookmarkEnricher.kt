package me.bubblespark.tidilo.data.browserimport

import androidx.room.withTransaction
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import me.bubblespark.tidilo.data.EntityCandidateStore
import me.bubblespark.tidilo.data.ImportNotificationMessages
import me.bubblespark.tidilo.data.bodyLead
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.BookmarkEnrichmentEntity
import me.bubblespark.tidilo.data.db.CandidateSource
import me.bubblespark.tidilo.data.db.ImportNotificationEntity
import me.bubblespark.tidilo.data.db.NotificationType
import me.bubblespark.tidilo.data.keywordmodel.KeywordTagging
import me.bubblespark.tidilo.data.rss.selectRssNetwork
import me.bubblespark.tidilo.data.selectPageTags
import me.bubblespark.tidilo.parser.ArticleHttpFailure
import me.bubblespark.tidilo.parser.ArticleNetwork
import me.bubblespark.tidilo.parser.ArticleResponse
import me.bubblespark.tidilo.parser.WebArticle

/**
 * Drains `bookmark_enrichment_queue` (`docs/backup_restore.md` §9): fetches each due bookmark's page, fills only the
 * fields that are still empty, and retries or fails the rest. [finishIfDone] then reports the failures once.
 */
internal class BookmarkEnricher(
    private val database: AppDatabase,
    private val fetch: suspend (url: String) -> WebArticle,
    private val markDiscoverStale: suspend () -> Unit = { database.discoverDao().markAllStale() },
    private val keywordTagging: KeywordTagging = KeywordTagging.Off,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val queue = database.bookmarkEnrichmentDao()
    private val bookmarks = database.bookmarkDao()

    /** Fills every due bookmark. Returns false when it stopped to wait for an allowed network. */
    suspend fun run(): Boolean {
        val slots = Semaphore(MAX_AT_ONCE)
        val filled = AtomicBoolean(false)
        val waiting = AtomicBoolean(false)
        try {
            keywordTagging.prepare()
            while (!waiting.get()) {
                val due = queue.due(clock(), BATCH)
                if (due.isEmpty()) break
                coroutineScope {
                    for (row in due) launch {
                        slots.withPermit {
                            if (waiting.get()) return@withPermit
                            when (process(row)) {
                                Outcome.FILLED -> filled.set(true)
                                Outcome.WAITING -> waiting.set(true)
                                Outcome.DONE -> Unit
                            }
                        }
                    }
                }
            }
        } finally {
            if (filled.get()) withContext(NonCancellable) { markDiscoverStale() }
        }
        return !waiting.get()
    }

    /** See [finishBrowserBookmarkDetails]. */
    suspend fun finishIfDone(): Boolean = finishBrowserBookmarkDetails(database, clock())

    private enum class Outcome { FILLED, WAITING, DONE }

    private suspend fun process(row: BookmarkEnrichmentEntity): Outcome {
        val url = bookmarks.getBookmarkById(row.bookmarkId)?.url ?: return Outcome.DONE
        val page = try {
            withTimeoutOrNull(TIMEOUT_MILLIS) { fetch(url) } ?: throw SocketTimeoutException("Page fetch timed out")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return fail(row, e)
        }
        fill(row.bookmarkId, page)
        return Outcome.FILLED
    }

    private suspend fun fail(row: BookmarkEnrichmentEntity, error: Exception): Outcome {
        val failure = enrichmentFailure(error)
        if (failure == EnrichmentFailure.NO_ATTEMPT) return Outcome.WAITING
        val retryAt = if (failure == EnrichmentFailure.TRANSIENT) nextRetryAt(row.attempts, clock()) else null
        queue.update(
            if (retryAt != null) row.copy(attempts = row.attempts + 1, retryAt = retryAt)
            else row.copy(attempts = row.attempts + 1, state = BookmarkEnrichmentEntity.FAILED)
        )
        return Outcome.DONE
    }

    /** Re-reads the bookmark, since the user may have edited or deleted it while the page was fetched. */
    private suspend fun fill(id: String, page: WebArticle) = database.withTransaction {
        val current = bookmarks.getBookmarkById(id) ?: return@withTransaction
        val article = page.article
        val unclassified = current.category == null && current.subcategory == null
        val filled = current.copy(
            description = current.description.ifBlank { article.description.ifBlank { bodyLead(article.bodySnippet) } },
            ogImageUrl = current.ogImageUrl ?: article.ogImageUrl?.takeIf { it.isNotBlank() },
            published = current.published ?: article.published,
            category = if (unclassified) page.classification.category?.id else current.category,
            subcategory = if (unclassified) page.classification.subcategory?.id else current.subcategory
        )
        if (filled != current) bookmarks.insertOrUpdate(filled)
        val pageTags = selectPageTags(page.pageTagSources)
        if (pageTags.isNotEmpty()) {
            // collect() replaces a bookmark's candidates, so the file's TAGS go first.
            val fromFile = database.entityCandidateDao().forBookmark(id).filter { it.source == CandidateSource.PAGE }.map { it.value }
            EntityCandidateStore(database, modelOn = keywordTagging.isOn).collect(id, fromFile + pageTags)
        }
        queue.delete(id)
    }

    private companion object {
        const val MAX_AT_ONCE = 4
        const val BATCH = 32
        const val TIMEOUT_MILLIS = 30_000L
    }
}

/**
 * When nothing waits any more, replaces the failed rows by one history row. Returns whether it wrote one. Needs no
 * network, so the scheduler runs it on every call, also after a kill left only failed rows.
 */
internal suspend fun finishBrowserBookmarkDetails(database: AppDatabase, now: Long): Boolean = database.withTransaction {
    val queue = database.bookmarkEnrichmentDao()
    val failed = queue.failedCount()
    if (failed == 0 || queue.waitingCount() > 0) return@withTransaction false
    database.importNotificationDao().insert(ImportNotificationEntity(type = NotificationType.INFO.name, domain = "",
        url = "", message = ImportNotificationMessages.browserDetailsFailed(failed), createdAt = now))
    queue.deleteFailed()
    true
}

/** No network may be used now (Wi-Fi only without Wi-Fi). Waiting is never a failure. */
internal class EnrichmentNetworkUnavailable : IOException("Waiting for an allowed network")

internal enum class EnrichmentFailure { NO_ATTEMPT, PERMANENT, TRANSIENT }

internal fun enrichmentFailure(error: Throwable): EnrichmentFailure = when {
    error is EnrichmentNetworkUnavailable -> EnrichmentFailure.NO_ATTEMPT
    error is ArticleHttpFailure -> if (error.retryable) EnrichmentFailure.TRANSIENT else EnrichmentFailure.PERMANENT
    // Not HTML, too large, a challenge page, or no readable content: the same page gives the same answer later.
    error is IllegalArgumentException -> EnrichmentFailure.PERMANENT
    error is IOException && error.message == "Unable to resolve host" -> EnrichmentFailure.PERMANENT
    else -> EnrichmentFailure.TRANSIENT
}

/**
 * Fetches over the network RSS would pick (validated Wi-Fi first; none when Wi-Fi only is on without Wi-Fi) through a
 * transport bound to it, so a lost Wi-Fi cannot fall back to mobile data. The setting and the transport are checked
 * again right before each request, and after a failed one.
 */
internal class GatedArticleNetwork<T>(
    private val candidates: () -> List<Pair<T, Boolean>>,
    /** Whether [T] is Wi-Fi now; null when it is gone or no longer validated. */
    private val isWifi: (T) -> Boolean?,
    private val wifiOnly: () -> Boolean,
    private val open: (T) -> ArticleNetwork
) : ArticleNetwork {
    override val scopeKey = "browser-bookmark-details"

    override suspend fun fetch(url: String): ArticleResponse {
        val network = selectRssNetwork(candidates(), wifiOnly()) ?: throw EnrichmentNetworkUnavailable()
        val wifi = isWifi(network)
        if (wifi == null || (wifiOnly() && !wifi)) throw EnrichmentNetworkUnavailable()
        return try {
            open(network).fetch(url)
        } catch (e: IOException) {
            // A bound request fails when its network goes away; that is waiting, not a failure of the page.
            val wifiNow = isWifi(network)
            if (wifiNow == null || (wifiOnly() && !wifiNow)) throw EnrichmentNetworkUnavailable()
            throw e
        }
    }
}

/** When a bookmark that failed [attemptsBefore] times before this failure is tried again; null when it has failed. */
internal fun nextRetryAt(attemptsBefore: Int, now: Long): Long? = when (attemptsBefore) {
    0 -> now + 15 * 60_000L
    1 -> now + 60 * 60_000L
    else -> null
}
