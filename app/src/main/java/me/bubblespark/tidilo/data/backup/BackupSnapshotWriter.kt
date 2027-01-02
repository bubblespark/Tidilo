package me.bubblespark.tidilo.data.backup

import android.util.JsonWriter
import androidx.room.withTransaction
import java.io.OutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import me.bubblespark.tidilo.data.DomainIconManager
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.BookmarkCollectionCrossRef
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.EngagementEventEntity
import me.bubblespark.tidilo.data.db.EntityCandidateEntity
import me.bubblespark.tidilo.data.db.RediscoverySuppressionEntity
import me.bubblespark.tidilo.data.db.RssFeedEntity
import me.bubblespark.tidilo.data.db.TaggingState

/** Whether [url] is on one of [privateDomains]. Feeds keep the case of their XML, and extractDomain expects a lower-case scheme and "www.". */
internal fun isOnPrivateDomain(url: String?, privateDomains: Set<String>): Boolean =
    url != null && DomainIconManager.extractDomain(url.lowercase()) in privateDomains

/** What a backup holds. [subscriptions] includes feeds with fetching off, but no unsubscribed ones. */
data class BackupCounts(val bookmarks: Int, val collections: Int, val subscriptions: Int)

internal fun interface BackupSnapshot {
    /** Writes the whole file to [out]. Every database read has ended when it returns. */
    suspend fun write(out: OutputStream, includePrivate: Boolean, onProgress: (done: Int, total: Int) -> Unit): BackupCounts
}

/** Streams the library as format version 1 of `docs/backup_restore.md`, read in one transaction. */
internal class BackupSnapshotWriter(
    private val database: AppDatabase,
    private val appVersion: String,
    private val clock: () -> Long = System::currentTimeMillis
) : BackupSnapshot {
    private val dao = database.backupDao()

    override suspend fun write(
        out: OutputStream, includePrivate: Boolean, onProgress: (done: Int, total: Int) -> Unit
    ): BackupCounts {
        val json = JsonWriter(out.bufferedWriter(Charsets.UTF_8))
        val counts = database.withTransaction { json.writeLibrary(includePrivate, onProgress) }
        json.flush()
        return counts
    }

    private suspend fun JsonWriter.writeLibrary(includePrivate: Boolean, onProgress: (Int, Int) -> Unit): BackupCounts {
        beginObject()
        name("format").value("tidilo-backup")
        name("version").value(1)
        name("exportedAt").value(clock())
        name("appVersion").value(appVersion)
        name("includesPrivate").value(includePrivate)
        val bookmarks = writeBookmarks(includePrivate, onProgress)
        val collections = dao.collections()
        array("collections", collections) {
            name("id").value(it.id)
            name("title").value(it.title)
            name("description").value(it.description)
            name("presetIconId").value(it.presetIconId)
            name("customSymbol").value(it.customSymbol)
            name("colorIndex").value(it.colorIndex)
            name("createdAt").value(it.createdAt)
            name("updatedAt").value(it.updatedAt)
            name("pinnedAt").value(it.pinnedAt)
        }
        val feeds = feeds(includePrivate)
        array("feeds", feeds) {
            name("id").value(it.id)
            name("url").value(it.url)
            name("title").value(it.title)
            name("enabled").value(it.enabled)
            name("subscribed").value(!it.deleted)
            name("iconUrl").value(it.iconUrl)
            name("siteUrl").value(it.siteUrl)
        }
        array("domains", dao.domains(includePrivate)) {
            name("domain").value(it.domain)
            name("isPrivate").value(it.isPrivate)
            name("displayName").value(it.displayName)
        }
        array("aliases", dao.aliases(includePrivate)) {
            name("fromKey").value(it.fromKey)
            name("fromValue").value(it.fromValue)
            name("fromPrivateOnly").value(it.fromPrivateOnly)
            name("toKey").value(it.toKey)
            name("toValue").value(it.toValue)
            name("createdAt").value(it.createdAt)
        }
        array("dismissals", dao.dismissals(includePrivate)) {
            name("firstKey").value(it.firstKey)
            name("secondKey").value(it.secondKey)
            name("reason").value(it.reason)
            name("createdAt").value(it.createdAt)
        }
        array("topicMutes", dao.topicMutes(includePrivate)) {
            name("axis").value(it.axis)
            name("key").value(it.key)
        }
        endObject()
        return BackupCounts(bookmarks, collections.size, feeds.count { !it.deleted })
    }

    private suspend fun JsonWriter.writeBookmarks(includePrivate: Boolean, onProgress: (Int, Int) -> Unit): Int {
        val total = dao.bookmarkCount(includePrivate)
        var done = 0
        var after = ""
        onProgress(done, total)
        name("bookmarks").beginArray()
        while (true) {
            currentCoroutineContext().ensureActive()
            val page = dao.bookmarks(after, includePrivate, PAGE_SIZE)
            if (page.isEmpty()) break
            val ids = page.map { it.id }
            val memberships = dao.memberships(ids).groupBy { it.bookmarkId }
            val pageTags = dao.pageTags(ids).groupBy { it.bookmarkId }
            val modelCandidates = dao.modelCandidates(ids).groupBy { it.bookmarkId }
            val taggingStates = dao.taggingStates(ids).associateBy({ it.bookmarkId }, { it.state })
            val events = dao.events(ids).groupBy { it.bookmarkId }
            val suppressions = dao.suppressions(ids).associateBy { it.bookmarkId }
            for (bookmark in page) {
                val id = bookmark.id
                writeBookmark(
                    bookmark, memberships[id].orEmpty(), pageTags[id].orEmpty(),
                    modelCandidates[id].orEmpty(), taggingStates[id], events[id].orEmpty(), suppressions[id]
                )
            }
            after = ids.last()
            done += page.size
            onProgress(done, total)
        }
        endArray()
        return done
    }

    private fun JsonWriter.writeBookmark(
        bookmark: BookmarkEntity,
        memberships: List<BookmarkCollectionCrossRef>,
        pageTags: List<EntityCandidateEntity>,
        modelCandidates: List<EntityCandidateEntity>,
        taggingState: TaggingState?,
        events: List<EngagementEventEntity>,
        suppression: RediscoverySuppressionEntity?
    ) {
        beginObject()
        name("id").value(bookmark.id)
        name("url").value(bookmark.url)
        name("title").value(bookmark.title)
        name("description").value(bookmark.description)
        name("note").value(bookmark.note)
        name("category").value(bookmark.category)
        name("subcategory").value(bookmark.subcategory)
        strings("entities", bookmark.entities)
        name("isPrivate").value(bookmark.isPrivate)
        name("isLiked").value(bookmark.isLiked)
        name("createdAt").value(bookmark.createdAt)
        name("updatedAt").value(bookmark.updatedAt)
        name("lastInteractedAt").value(bookmark.lastInteractedAt)
        name("ogImageUrl").value(bookmark.ogImageUrl)
        name("rssFeedId").value(bookmark.rssFeedId)
        name("published")
        val published = bookmark.published
        if (published == null) {
            nullValue()
        } else {
            beginObject()
            name("at").value(published.at)
            name("dateOnly").value(published.dateOnly)
            name("source").value(published.source.name)
            endObject()
        }
        strings("collectionIds", memberships.map { it.collectionId })
        strings("pageTags", pageTags.map { it.value })
        name("taggingState").value(
            when (taggingState) {
                null -> null
                TaggingState.WAITING, TaggingState.LEFT_OVER -> TaggingState.LEFT_OVER.name
                TaggingState.CHECKED -> TaggingState.CHECKED.name
            }
        )
        array("modelCandidates", modelCandidates.filter { it.percentage != null && it.percentage in 0.0..1.0 }) {
            name("value").value(it.value)
            name("percentage").value(it.percentage!!)
        }
        array("events", events) {
            name("type").value(it.type)
            name("surface").value(it.surface)
            name("at").value(it.at)
        }
        name("suppression")
        if (suppression == null) {
            nullValue()
        } else {
            beginObject()
            name("until").value(suppression.until)
            name("permanent").value(suppression.permanent)
            endObject()
        }
        endObject()
    }

    /** A feed's title and address name its site, so a feed on a Private domain is left out whole. */
    private suspend fun feeds(includePrivate: Boolean): List<RssFeedEntity> {
        val feeds = dao.feeds(includePrivate)
        if (includePrivate) return feeds
        val privateDomains = dao.privateDomains().toSet()
        fun isPrivate(url: String?) = isOnPrivateDomain(url, privateDomains)
        return feeds.filterNot { isPrivate(it.url) || isPrivate(it.siteUrl) }
            .map { if (isPrivate(it.iconUrl)) it.copy(iconUrl = null) else it }
    }

    private inline fun <T> JsonWriter.array(name: String, items: List<T>, fields: JsonWriter.(T) -> Unit) {
        name(name).beginArray()
        for (item in items) {
            beginObject()
            fields(item)
            endObject()
        }
        endArray()
    }

    private fun JsonWriter.strings(name: String, values: List<String>) {
        name(name).beginArray()
        values.forEach { value(it) }
        endArray()
    }

    private companion object {
        const val PAGE_SIZE = 100
    }
}
