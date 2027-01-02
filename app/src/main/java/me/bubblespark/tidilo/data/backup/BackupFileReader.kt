package me.bubblespark.tidilo.data.backup

import android.util.JsonReader
import android.util.JsonToken
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import me.bubblespark.tidilo.data.Category
import me.bubblespark.tidilo.data.CollectionPolicy
import me.bubblespark.tidilo.data.DomainIconManager
import me.bubblespark.tidilo.data.DomainPolicyStore
import me.bubblespark.tidilo.data.ModelName
import me.bubblespark.tidilo.data.PublishedDate
import me.bubblespark.tidilo.data.PublishedSource
import me.bubblespark.tidilo.data.Subcategory
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.CollectionEntity
import me.bubblespark.tidilo.data.db.DomainPolicyEntity
import me.bubblespark.tidilo.data.db.EngagementEventEntity
import me.bubblespark.tidilo.data.db.EntityAliasEntity
import me.bubblespark.tidilo.data.db.EntityMergeDismissalEntity
import me.bubblespark.tidilo.data.db.RediscoverySuppressionEntity
import me.bubblespark.tidilo.data.db.RediscoveryTopicMuteEntity
import me.bubblespark.tidilo.data.db.RssFeedEntity
import me.bubblespark.tidilo.data.db.TaggingState
import me.bubblespark.tidilo.data.discover.TopicAxis
import me.bubblespark.tidilo.data.engagement.EngagementSurface
import me.bubblespark.tidilo.data.engagement.EngagementType
import me.bubblespark.tidilo.data.entitySkeletonKey
import me.bubblespark.tidilo.ui.screens.library.Tag

enum class RestoreItemKind { BOOKMARK, COLLECTION, FEED, DOMAIN, ALIAS, DISMISSAL, MUTE }

/** [NOT_WEB]: a browser bookmark that is no web page, such as `chrome://` or `javascript:`. */
enum class RestoreProblemReason { NO_URL, INVALID_URL, NO_TITLE, NO_PRIVATE_STATE, INCOMPLETE, NOT_WEB }

/**
 * An item of the file that cannot be restored. [position] counts from 1 within its section.
 * [isPrivate] is also true when the Private state is unknown. A Private domain in [domains] makes the item Private too.
 */
data class RestoreProblem(
    val kind: RestoreItemKind,
    val position: Int,
    val name: String?,
    val reason: RestoreProblemReason,
    val isPrivate: Boolean,
    val domains: List<String> = emptyList(),
    val url: String? = null
)

/** A problem row with its name and URL cut to what the result page shows; a name that is its URL is shown once. */
internal fun restoreProblem(
    kind: RestoreItemKind, position: Int, name: String?, reason: RestoreProblemReason,
    isPrivate: Boolean, domains: List<String>, url: String?
): RestoreProblem {
    val cleanName = name?.ifBlank { null }
    val cleanUrl = url?.ifBlank { null }
    val nameIsUrl = cleanName != null && cleanName == cleanUrl
    return RestoreProblem(
        kind, position, cleanName?.take(if (nameIsUrl) MAX_PROBLEM_URL else MAX_PROBLEM_NAME), reason, isPrivate, domains,
        cleanUrl?.takeUnless { nameIsUrl }?.take(MAX_PROBLEM_URL)
    )
}

private const val MAX_PROBLEM_NAME = 200
private const val MAX_PROBLEM_URL = 2048

/** The file as a whole cannot be used. */
internal class BackupFormatException(val reason: RestoreFailure) : Exception(reason.name)

/** A checked bookmark. Its ID, feed ID, and dates are still those of the file. */
internal class BackupBookmark(
    val position: Int,
    val entity: BookmarkEntity,
    val collectionIds: List<String>,
    val pageTags: List<String>,
    val events: List<EngagementEventEntity>,
    val suppression: RediscoverySuppressionEntity?,
    val taggingState: TaggingState? = null,
    val modelCandidates: List<ModelName> = emptyList()
)

/** Everything in the file except the bookmarks. An unsubscribed feed has `deleted = true`. */
internal class BackupContents(
    val exportedAt: Long?,
    val collections: List<CollectionEntity>,
    val feeds: List<RssFeedEntity>,
    val domains: List<DomainPolicyEntity>,
    val aliases: List<EntityAliasEntity>,
    val dismissals: List<EntityMergeDismissalEntity>,
    val mutes: List<RediscoveryTopicMuteEntity>,
    val problems: List<RestoreProblem>,
    val includesPrivate: Boolean = true
)

/** Streams a backup file and checks every item against the rules of `docs/backup_restore.md`. */
internal class BackupFileReader(private val clock: () -> Long = System::currentTimeMillis) {
    /** Throws [BackupFormatException] when the file cannot be used. Exceptions of [onBookmark] pass through. */
    suspend fun read(file: File, onBookmark: suspend (BackupBookmark) -> Unit): BackupContents {
        val header = readHeader(file)
        val items = ItemReader(header.exportedAt, header.includesPrivate, header.exportedAt ?: clock())
        JsonReader(file.bufferedReader()).use { json ->
            var hasBookmarks = false
            parsing { json.beginObject() }
            while (parsing { json.hasNext() }) {
                val section = parsing { json.nextName() }
                if (section == "bookmarks") {
                    hasBookmarks = true
                    parsing { json.beginArray() }
                    while (parsing { json.hasNext() }) {
                        currentCoroutineContext().ensureActive()
                        val bookmark = parsing { items.bookmark(json.item()) }
                        if (bookmark != null) onBookmark(bookmark)
                    }
                    parsing { json.endArray() }
                } else {
                    parsing {
                        val add = items.section(section)
                        if (add == null) json.skipValue() else json.forEachItem(add)
                    }
                }
            }
            parsing {
                json.endObject()
                if (json.peek() != JsonToken.END_DOCUMENT || !hasBookmarks) throw damaged()
            }
        }
        return items.contents()
    }

    private class Header(val exportedAt: Long?, val includesPrivate: Boolean)

    /** Checks format and version before any item is interpreted, wherever they are. */
    private fun readHeader(file: File): Header = parsing {
        JsonReader(file.bufferedReader()).use { json ->
            var format: String? = null
            var version: Long? = null
            var exportedAt: Long? = null
            var includesPrivate: Boolean? = null
            json.beginObject()
            while (json.hasNext() && (format == null || version == null || exportedAt == null || includesPrivate == null)) {
                when (json.nextName()) {
                    "format" -> format = json.value() as? String
                    "version" -> version = json.value() as? Long
                    "exportedAt" -> exportedAt = json.value() as? Long
                    "includesPrivate" -> includesPrivate = json.value() as? Boolean
                    else -> json.skipValue()
                }
            }
            if (format != FORMAT || version == null || version < 1) throw damaged()
            if (version > VERSION) throw BackupFormatException(RestoreFailure.NEWER)
            Header(exportedAt, includesPrivate != false)
        }
    }

    private inline fun <T> parsing(block: () -> T): T = try {
        block()
    } catch (_: IOException) {
        throw damaged()
    } catch (_: IllegalStateException) {
        throw damaged()
    } catch (_: NumberFormatException) {
        throw damaged()
    }

    private fun damaged() = BackupFormatException(RestoreFailure.DAMAGED)

    private fun JsonReader.forEachItem(add: (Map<*, *>?) -> Unit) {
        beginArray()
        while (hasNext()) add(item())
        endArray()
    }

    private fun JsonReader.item(): Map<*, *>? = value() as? Map<*, *>

    /** One value as a Map, List, String, Long, Double, or Boolean. Anything else, or nested too deep for the format, is null. */
    private fun JsonReader.value(depth: Int = 0): Any? = when (peek()) {
        JsonToken.STRING -> nextString()
        JsonToken.NUMBER -> nextString().let { raw -> raw.toLongOrNull() ?: raw.toDoubleOrNull()?.takeIf { it.isFinite() } }
        JsonToken.BOOLEAN -> nextBoolean()
        JsonToken.BEGIN_OBJECT -> if (depth == MAX_DEPTH) skip() else buildMap<String, Any?> {
            beginObject()
            while (hasNext()) put(nextName(), value(depth + 1))
            endObject()
        }
        JsonToken.BEGIN_ARRAY -> if (depth == MAX_DEPTH) skip() else buildList<Any?> {
            beginArray()
            while (hasNext()) add(value(depth + 1))
            endArray()
        }
        else -> skip()
    }

    private fun JsonReader.skip(): Any? {
        skipValue()
        return null
    }

    private companion object {
        const val FORMAT = "tidilo-backup"
        const val VERSION = 1L

        /** The item, a list in it, and an entry of that list. */
        const val MAX_DEPTH = 3
    }
}

/** Turns the raw items of one file into entities, and notes those that lack a required value. */
private class ItemReader(private val exportedAt: Long?, private val includesPrivate: Boolean, private val defaultTime: Long) {
    private val collections = mutableListOf<CollectionEntity>()
    private val feeds = mutableListOf<RssFeedEntity>()
    private val domains = mutableListOf<DomainPolicyEntity>()
    private val aliases = mutableListOf<EntityAliasEntity>()
    private val dismissals = mutableListOf<EntityMergeDismissalEntity>()
    private val mutes = mutableListOf<RediscoveryTopicMuteEntity>()
    private val problems = mutableListOf<RestoreProblem>()
    private val positions = mutableMapOf<RestoreItemKind, Int>()

    fun contents() = BackupContents(exportedAt, collections, feeds, domains, aliases, dismissals, mutes, problems, includesPrivate)

    fun section(name: String): ((Map<*, *>?) -> Unit)? = when (name) {
        "collections" -> ::collection
        "feeds" -> ::feed
        "domains" -> ::domain
        "aliases" -> ::alias
        "dismissals" -> ::dismissal
        "topicMutes" -> ::mute
        else -> null
    }

    fun bookmark(item: Map<*, *>?): BackupBookmark? {
        val position = next(RestoreItemKind.BOOKMARK)
        val url = item.string("url")
        val title = item.string("title")
        val isPrivate = item.boolean("isPrivate")
        val urlProblem = urlProblem(url)
        if (urlProblem != null || url == null || title == null || isPrivate == null) {
            val reason = urlProblem ?: if (title == null) RestoreProblemReason.NO_TITLE else RestoreProblemReason.NO_PRIVATE_STATE
            report(RestoreItemKind.BOOKMARK, position, title?.ifBlank { null } ?: url, reason, isPrivate != false, listOf(url), url)
            return null
        }
        val id = item.string("id")?.ifBlank { null } ?: UUID.randomUUID().toString()
        val createdAt = item.long("createdAt") ?: defaultTime
        return BackupBookmark(
            position = position,
            entity = BookmarkEntity(
                id = id, title = title, url = url,
                description = item.string("description").orEmpty(),
                category = item.string("category")?.let { stored ->
                    Category.fromId(stored)?.id ?: stored.takeIf { it == Tag.DEFAULT_TAG }
                },
                subcategory = item.string("subcategory")?.let { stored ->
                    Subcategory.fromId(stored)?.id ?: stored.takeIf { it == Tag.DEFAULT_TAG }
                },
                entities = item.strings("entities"),
                createdAt = createdAt,
                updatedAt = item.long("updatedAt") ?: createdAt,
                note = item.string("note").orEmpty(),
                isPrivate = isPrivate,
                isLiked = item.boolean("isLiked") ?: false,
                lastInteractedAt = item.long("lastInteractedAt"),
                ogImageUrl = item.string("ogImageUrl"),
                rssFeedId = item.string("rssFeedId"),
                published = published(item)
            ),
            collectionIds = item.strings("collectionIds").distinct(),
            pageTags = item.strings("pageTags"),
            events = item.list("events").mapNotNull { entry ->
                val event = entry as? Map<*, *>
                val type = event.int("type")?.let(EngagementType::fromCode) ?: return@mapNotNull null
                val at = event.long("at") ?: return@mapNotNull null
                val surface = event.int("surface")?.let(EngagementSurface::fromCode) ?: EngagementSurface.UNKNOWN
                EngagementEventEntity(bookmarkId = id, type = type.code, surface = surface.code, at = at)
            },
            suppression = (item?.get("suppression") as? Map<*, *>)?.let {
                RediscoverySuppressionEntity(id, it.long("until"), it.boolean("permanent") ?: false)
            }?.takeIf { it.permanent || it.until != null },
            taggingState = when (item.string("taggingState")) {
                "WAITING", "LEFT_OVER" -> TaggingState.LEFT_OVER
                "CHECKED" -> TaggingState.CHECKED
                else -> null
            },
            modelCandidates = item.list("modelCandidates").mapNotNull { entry ->
                val candidate = entry as? Map<*, *>
                val value = candidate.string("value")?.ifBlank { null } ?: return@mapNotNull null
                val percentage = candidate.double("percentage")?.takeIf { it in 0.0..1.0 } ?: return@mapNotNull null
                ModelName(value, percentage)
            }
        )
    }

    /** Files from before `published` hold only the feed's date. An unreadable date never costs the bookmark. */
    private fun published(item: Map<*, *>?): PublishedDate? {
        val stored = item?.get("published") as? Map<*, *>
        val at = stored.long("at")
        val source = PublishedSource.entries.firstOrNull { it.name == stored.string("source") }
        if (at != null && source != null) return PublishedDate(at, stored.boolean("dateOnly") ?: false, source)
        return item.long("rssPublishedAt")?.let { PublishedDate(it, dateOnly = false, PublishedSource.FEED) }
    }

    private fun collection(item: Map<*, *>?) {
        val position = next(RestoreItemKind.COLLECTION)
        val id = item.string("id")?.ifBlank { null }
        val title = item.string("title")?.ifBlank { null }
        if (id == null || title == null) {
            val reason = if (title == null) RestoreProblemReason.NO_TITLE else RestoreProblemReason.INCOMPLETE
            // The Library shows collection names even while Private content is hidden.
            report(RestoreItemKind.COLLECTION, position, title, reason, isPrivate = false)
            return
        }
        val createdAt = item.long("createdAt") ?: defaultTime
        collections += CollectionEntity(
            id = id, title = title,
            description = item.string("description").orEmpty(),
            presetIconId = item.string("presetIconId")?.let { icon -> icon.takeIf { it in CollectionPolicy.presetIds } ?: "folder" },
            customSymbol = item.string("customSymbol")?.ifBlank { null },
            colorIndex = item.int("colorIndex")?.takeIf { it in 0..7 } ?: 0,
            createdAt = createdAt,
            updatedAt = item.long("updatedAt") ?: createdAt,
            pinnedAt = item.long("pinnedAt")
        )
    }

    private fun feed(item: Map<*, *>?) {
        val position = next(RestoreItemKind.FEED)
        val id = item.string("id")?.ifBlank { null }
        val url = item.string("url")
        val title = item.string("title")?.ifBlank { null }
        val siteUrl = item.string("siteUrl")
        val urlProblem = urlProblem(url)
        if (urlProblem != null || id == null || url == null) {
            report(RestoreItemKind.FEED, position, title ?: url, urlProblem ?: RestoreProblemReason.INCOMPLETE,
                isPrivate = urlProblem != null, urls = listOf(url, siteUrl), url = url)
            return
        }
        feeds += RssFeedEntity(
            id = id, url = url, title = title ?: url,
            deleted = item.boolean("subscribed") == false,
            enabled = item.boolean("enabled") ?: true,
            iconUrl = item.string("iconUrl"), siteUrl = siteUrl
        )
    }

    private fun domain(item: Map<*, *>?) {
        val position = next(RestoreItemKind.DOMAIN)
        val domain = DomainPolicyStore.normalizeDomain(item.string("domain"))
        val isPrivate = item.boolean("isPrivate")
        if (domain == null || isPrivate == null) {
            report(RestoreItemKind.DOMAIN, position, domain, privateStateProblem(isPrivate), isPrivate != false, listOf(domain))
            return
        }
        domains += DomainPolicyEntity(domain, isPrivate, item.string("displayName").orEmpty().trim())
    }

    private fun alias(item: Map<*, *>?) {
        val position = next(RestoreItemKind.ALIAS)
        val fromKey = item.string("fromKey")?.ifBlank { null }
        val fromValue = item.string("fromValue")?.ifBlank { null }
        val privateOnly = item.boolean("fromPrivateOnly")
        val toKey = item.string("toKey")?.ifBlank { null }
        val toValue = item.string("toValue")?.ifBlank { null }
        if (fromKey == null || fromValue == null || privateOnly == null || toKey == null || toValue == null ||
            fromKey == toKey || entitySkeletonKey(toValue) != toKey) {
            report(RestoreItemKind.ALIAS, position, fromValue ?: fromKey, privateStateProblem(privateOnly), privateOnly != false)
            return
        }
        aliases += EntityAliasEntity(fromKey, fromValue, privateOnly, toKey, toValue, item.long("createdAt") ?: defaultTime)
    }

    /** A pair holds keywords but no Private state, so its state is unknown. The same goes for a mute. */
    private fun dismissal(item: Map<*, *>?) {
        val position = next(RestoreItemKind.DISMISSAL)
        val first = item.string("firstKey")?.ifBlank { null }
        val second = item.string("secondKey")?.ifBlank { null }
        if (first == null || second == null || first == second) {
            report(RestoreItemKind.DISMISSAL, position, first ?: second, RestoreProblemReason.INCOMPLETE, isPrivate = true)
            return
        }
        dismissals += EntityMergeDismissalEntity.of(first, second,
            item.string("reason") ?: EntityMergeDismissalEntity.USER, item.long("createdAt") ?: defaultTime)
    }

    private fun mute(item: Map<*, *>?) {
        val position = next(RestoreItemKind.MUTE)
        val axis = item.int("axis")
        val key = item.string("key")?.ifBlank { null }
        if (axis == null || key == null) {
            report(RestoreItemKind.MUTE, position, key, RestoreProblemReason.INCOMPLETE, isPrivate = true)
            return
        }
        if (TopicAxis.fromCode(axis) != null) mutes += RediscoveryTopicMuteEntity(axis, key)
    }

    private fun next(kind: RestoreItemKind): Int = ((positions[kind] ?: 0) + 1).also { positions[kind] = it }

    private fun privateStateProblem(flag: Boolean?) =
        if (flag == null) RestoreProblemReason.NO_PRIVATE_STATE else RestoreProblemReason.INCOMPLETE

    /** Only the scheme and a host are checked: a URL the app could save has to be restorable. A user name or port is no host. */
    private fun urlProblem(url: String?): RestoreProblemReason? = when {
        url.isNullOrBlank() -> RestoreProblemReason.NO_URL
        !HTTP_URL.containsMatchIn(url) -> RestoreProblemReason.INVALID_URL
        else -> null
    }

    private fun report(
        kind: RestoreItemKind, position: Int, name: String?, reason: RestoreProblemReason,
        isPrivate: Boolean, urls: List<String?> = emptyList(), url: String? = null
    ) {
        problems += restoreProblem(
            kind, position, name, reason, isPrivate,
            urls.mapNotNull { candidate -> candidate?.let { DomainIconManager.extractDomain(it.lowercase()) } }.distinct(), url
        )
    }

    private fun Map<*, *>?.string(key: String) = this?.get(key) as? String
    private fun Map<*, *>?.long(key: String) = this?.get(key) as? Long
    private fun Map<*, *>?.double(key: String): Double? = (this?.get(key) as? Number)?.toDouble()
    private fun Map<*, *>?.int(key: String) = long(key)?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()
    private fun Map<*, *>?.boolean(key: String) = this?.get(key) as? Boolean
    private fun Map<*, *>?.list(key: String): List<*> = this?.get(key) as? List<*> ?: emptyList<Any?>()
    private fun Map<*, *>?.strings(key: String) = list(key).filterIsInstance<String>()

    private companion object {
        val HTTP_URL = Regex("^https?://(?:[^/?#\\s]*@)?[^/?#\\s@:][^/?#\\s@]*(?=[/?#\\s]|$)", RegexOption.IGNORE_CASE)
    }
}
