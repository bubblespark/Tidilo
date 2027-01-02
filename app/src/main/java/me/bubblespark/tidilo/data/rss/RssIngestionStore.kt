package me.bubblespark.tidilo.data.rss

import androidx.room.withTransaction
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.RssFeedEntity
import me.bubblespark.tidilo.data.preferredPublished
import me.bubblespark.tidilo.parser.RssEntry
import java.util.UUID
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.data.DomainIconManager
import me.bubblespark.tidilo.data.DomainPolicyStore
import me.bubblespark.tidilo.data.EntityTagPolicy
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.ImportTaskEntity
import me.bubblespark.tidilo.data.db.KeywordTaggingEntity
import me.bubblespark.tidilo.data.db.RssSeenItemEntity
import me.bubblespark.tidilo.data.db.TaggingState
import me.bubblespark.tidilo.data.keywordmodel.KeywordTagging

internal class RssIngestionStore(
    private val database: AppDatabase,
    private val domainPolicyStore: DomainPolicyStore? = null,
    private val keywordTagging: KeywordTagging = KeywordTagging.Off
) {
    private val rss = database.rssDao()

    suspend fun registrationSnapshot(url: String): RssRegistrationSnapshot? = database.withTransaction {
        val old = rss.feedByUrl(url) ?: return@withTransaction null
        if (!old.deleted) throw RssAlreadySubscribed()
        val count = rss.savedCount(old.id)
        if (count == 0) null else RssRegistrationSnapshot(old.id, old.revision, count)
    }

    /** Recheck consent after network validation before enabling any retention or acquisition. */
    suspend fun registerFeed(feed: RssFeedEntity, confirmed: RssRegistrationSnapshot?,
        anySavedCount: Boolean = false) = database.withTransaction {
        val actual = registrationSnapshot(feed.url)
        if (actual != null && actual != confirmed && !anySavedCount) throw RssRegistrationConfirmationRequired(actual)
        val old = rss.feedByUrl(feed.url)
        if (feed.id != (old?.id ?: feed.id) || feed.revision != (old?.revision ?: -1) + 1) throw RssSubscriptionChanged()
        rss.putFeed(feed)
    }

    /** Stage source identities before committing XML validators; failures remain independent of future XML. */
    suspend fun stage(feed: RssFeedEntity, entries: List<RssEntry>, now: Long, runId: String? = null): Boolean = database.withTransaction {
        val current = rss.feed(feed.id) ?: return@withTransaction false
        if (current.deleted || !current.enabled || current.revision != feed.revision) return@withTransaction false
        val fresh = entries.distinctBy { it.url }.filter { entry ->
            if (rss.hasSeen(feed.id, entry.key, entry.url)) false
            else if (rss.urlExists(entry.url)) {
                val queued = database.importTaskDao().getTaskByUrl(entry.url)
                if (queued == null || queued.rssFeedId != feed.id || queued.articlePrepared) {
                    rss.recordSeen(RssSeenItemEntity(feed.id, entry.key, entry.url))
                }
                false
            } else true
        }.map { entry ->
            ImportTaskEntity(UUID.randomUUID().toString(), entry.url, entry.title, "QUEUED", "",
                assignedTags = entry.categories, createdAt = now, rssFeedId = feed.id, published = entry.published,
                intendedMode = "DIRECT", rssItemKey = entry.key)
        }
        database.importTaskDao().insertAll(fresh)
        for (task in fresh) claimNotificationTask(runId, task.id)
        true
    }

    /** The bookmark and consumed identity become durable in the same transaction. */
    suspend fun complete(feed: RssFeedEntity, task: ImportTaskEntity,
        article: me.bubblespark.tidilo.parser.PreparedArticle,
        runId: String? = null,
        classification: me.bubblespark.tidilo.parser.StandardClassification? = null): Boolean {
        domainPolicyStore?.awaitReady()
        keywordTagging.prepare()
        return database.withTransaction {
        val current = rss.feed(feed.id) ?: return@withTransaction false
        if (current.deleted || !current.enabled || current.revision != feed.revision) return@withTransaction false
        val actual = database.importTaskDao().getTaskById(task.id) ?: return@withTransaction false
        if (actual.rssFeedId != feed.id || actual.articlePrepared || actual.intendedMode != task.intendedMode) {
            return@withTransaction false
        }
        val category = if (classification == null) {
            actual.standardCategory.takeIf { actual.standardClassificationEvaluated }
        } else classification.category?.id
        val subcategory = if (classification == null) {
            actual.standardSubcategory.takeIf { actual.standardClassificationEvaluated }
        } else classification.subcategory?.id
        val domain = DomainIconManager.extractDomain(article.url)
        val domainPrivate = if (domainPolicyStore != null) {
            domainPolicyStore.isPrivateDomainCommitted(domain)
        } else {
            DomainPolicyStore.normalizeDomain(domain)?.let {
                database.domainPolicyDao().getByDomain(it)?.isPrivate == true
            } ?: false
        }
        val isPrivate = article.isPrivate || domainPrivate
        if ((!isPrivate || AppConfig.isPrivateContentBookmarkable.value) && !rss.rssWriteConflict(article.url, task.id)) {
            val bookmarks = database.bookmarkDao()
            if (bookmarks.getBookmarkById(task.id) == null) {
                bookmarks.insertOrUpdate(BookmarkEntity(task.id, article.title, article.url, article.description,
                    category = category, subcategory = subcategory,
                    entities = EntityTagPolicy.dropWeakerForms(actual.assignedTags.filterNot(EntityTagPolicy::isAutomaticNoise)),
                    createdAt = task.createdAt,
                    updatedAt = System.currentTimeMillis(), isPrivate = isPrivate,
                    ogImageUrl = article.ogImageUrl, rssFeedId = feed.id, published = preferredPublished(article.published, actual.published)))
                if (keywordTagging.isOn) database.keywordTaggingDao().insertNew(listOf(KeywordTaggingEntity(task.id, TaggingState.WAITING)))
            }
            database.importTaskDao().deleteById(task.id)
            recordOutcome(runId, task.id, "DIRECT")
        } else {
            database.importTaskDao().deleteById(task.id)
            recordOutcome(runId, task.id, "SKIPPED")
        }
        rss.recordSeen(RssSeenItemEntity(feed.id, task.rssItemKey ?: task.url, task.url))
        if (article.url != task.url) rss.recordSeen(RssSeenItemEntity(feed.id, "url:${article.url}", article.url))
        true
        }
    }

    suspend fun failArticle(feed: RssFeedEntity, task: ImportTaskEntity, error: Exception, retryable: Boolean,
        runId: String? = null) = database.withTransaction {
        val current = rss.feed(feed.id) ?: return@withTransaction
        if (current.deleted || current.revision != feed.revision) return@withTransaction
        val actual = database.importTaskDao().getTaskById(task.id) ?: return@withTransaction
        if (actual.rssFeedId != feed.id || actual.articlePrepared) return@withTransaction
        val attempts = actual.acquisitionAttempts + 1
        database.importTaskDao().insertOrUpdate(actual.copy(status = "ERROR", statusText = "Article acquisition failed",
            intendedMode = "DIRECT",
            errorMessage = error.message ?: "Could not fetch article", acquisitionAttempts = attempts,
            acquisitionRetryAt = if (retryable && attempts < 5) System.currentTimeMillis() + 60_000L * attempts else Long.MAX_VALUE))
        recordOutcome(runId, task.id, "IMPORT_ERROR", me.bubblespark.tidilo.data.notifications.notificationErrorDetail(error))
    }

    /** XML failure disables only the still-current subscription; article failures do not use this path. */
    suspend fun disableAfterXmlFailure(
        feed: RssFeedEntity,
        runId: String? = null,
        errorDetail: String = "XML_FETCH_FAILED"
    ): Boolean = database.withTransaction {
        val current = rss.feed(feed.id) ?: return@withTransaction false
        if (current.deleted || !current.enabled || current.revision != feed.revision) return@withTransaction false
        rss.putFeed(current.copy(enabled = false, revision = current.revision + 1,
            lastAttemptAt = System.currentTimeMillis(), error = errorDetail,
            acquisitionId = null, acquisitionMobileOverride = false, acquisitionXmlDone = false, acquisitionXmlFailures = 0))
        recordOutcome(runId, "feed:${feed.id}", "RSS_ERROR", errorDetail)
        true
    }

    private suspend fun recordOutcome(runId: String?, itemId: String, outcome: String, detail: String = "") {
        val owner = if (outcome == "RSS_ERROR") runId else database.rssNotificationDao().pendingOwner(itemId) ?: runId
        if (owner == null) return
        database.rssNotificationDao().putItem(
            me.bubblespark.tidilo.data.db.RssNotificationItemEntity(owner, itemId, outcome, detail))
    }

    suspend fun claimNotificationTask(runId: String?, taskId: String) = database.withTransaction {
        if (runId != null && database.rssNotificationDao().pendingOwner(taskId) == null) {
            recordOutcome(runId, taskId, "PENDING")
        }
    }
}

internal class RssImportSkipped : Exception("RSS item already exists or its subscription was removed")

/** Registration ended because of the subscriptions or the entered URL, not because something failed. */
internal sealed class RssRegistrationRefused(message: String) : IllegalArgumentException(message)
internal class RssAlreadySubscribed : RssRegistrationRefused("This feed is already registered")
internal class RssInvalidFeedUrl : RssRegistrationRefused("Enter an HTTP or HTTPS feed URL")
internal class RssSubscriptionChanged : RssRegistrationRefused("Subscription changed. Please try again.")
internal data class RssRegistrationSnapshot(val feedId: String, val revision: Long, val savedCount: Int)
internal class RssRegistrationConfirmationRequired(val snapshot: RssRegistrationSnapshot) :
    RssRegistrationRefused("Existing feed articles require confirmation")

/** Start of the message of [RssRegistrationNotSaved]. */
internal const val RSS_REGISTRATION_NOT_SAVED = "Feed registration could not be saved"
internal class RssRegistrationNotSaved(cause: Throwable) :
    Exception("$RSS_REGISTRATION_NOT_SAVED: ${cause.message.orEmpty()}", cause)

/** Runs the local part of a registration, so that its failures cannot be mistaken for those of the feed's site. */
internal inline fun <T> savingRegistration(block: () -> T): T = try {
    block()
} catch (e: kotlinx.coroutines.CancellationException) {
    throw e
} catch (e: RssRegistrationRefused) {
    throw e
} catch (e: Exception) {
    throw RssRegistrationNotSaved(e)
}
