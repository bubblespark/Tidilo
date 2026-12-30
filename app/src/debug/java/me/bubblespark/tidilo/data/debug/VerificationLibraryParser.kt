package me.bubblespark.tidilo.data.debug

import java.time.LocalDate
import java.time.ZoneId
import me.bubblespark.tidilo.data.Category
import me.bubblespark.tidilo.data.DomainIconManager
import me.bubblespark.tidilo.data.EntityTagPolicy
import me.bubblespark.tidilo.data.Subcategory
import me.bubblespark.tidilo.data.db.BookmarkCollectionCrossRef
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.CollectionEntity
import me.bubblespark.tidilo.data.db.EngagementEventEntity
import me.bubblespark.tidilo.data.discover.discoverDay
import me.bubblespark.tidilo.data.discover.engine.CandidateRow
import me.bubblespark.tidilo.data.discover.engine.DiscoverInput
import me.bubblespark.tidilo.data.discover.engine.EntityRef
import me.bubblespark.tidilo.data.discover.engine.EventRow
import me.bubblespark.tidilo.data.engagement.EngagementSurface
import me.bubblespark.tidilo.data.engagement.EngagementType
import me.bubblespark.tidilo.data.engagement.engagementCutoff
import me.bubblespark.tidilo.data.entitySkeletonKey
import org.json.JSONArray
import org.json.JSONObject

/** Site metadata declared in the verification library fixture for a domain. */
data class VerificationDomain(
    val domain: String,
    val siteName: String,
    val isPrivate: Boolean = false
)

/** Result of parsing the debug verification library JSON at a specific load clock. */
data class ParsedVerificationLibrary(
    val bookmarks: List<BookmarkEntity>,
    val collections: List<CollectionEntity>,
    val collectionRefs: List<BookmarkCollectionCrossRef>,
    val events: List<EngagementEventEntity>,
    val pageTagsByBookmarkId: Map<String, List<String>>,
    val domains: List<VerificationDomain> = emptyList()
) {
    /** Projects this parsed library into a pure [DiscoverInput] matching `DiscoverDao`. */
    fun toDiscoverInput(nowMillis: Long, zone: ZoneId): DiscoverInput {
        val collectedIds = collectionRefs.mapTo(HashSet()) { it.bookmarkId }
        val candidates = bookmarks.map { bookmark ->
            CandidateRow(
                id = bookmark.id,
                createdAt = bookmark.createdAt,
                lastInteractedAt = bookmark.lastInteractedAt,
                isPrivate = bookmark.isPrivate,
                hasOgImage = bookmark.ogImageUrl != null,
                domain = bookmark.domain,
                subcategory = bookmark.subcategory,
                rssFeedId = bookmark.rssFeedId,
                isProtected = bookmark.isLiked || bookmark.id in collectedIds,
                hasNote = bookmark.note.isNotBlank(),
                entities = bookmark.entities.map { EntityRef(entitySkeletonKey(it), it) }
            )
        }
        val cutoff = engagementCutoff(nowMillis)
        val eventRows = events.mapNotNull { event ->
            val type = EngagementType.fromCode(event.type) ?: return@mapNotNull null
            if (event.at >= cutoff || type == EngagementType.DETAIL || type == EngagementType.BROWSER_OPEN) {
                EventRow(event.bookmarkId, type, event.at)
            } else {
                null
            }
        }
        return DiscoverInput(
            now = nowMillis,
            zone = zone,
            candidates = candidates,
            events = eventRows
        )
    }
}

/**
 * Parses the debug verification library JSON asset and resolves relative date/time offsets
 * anchored to `discoverDay(nowMillis, zone)`.
 */
object VerificationLibraryParser {
    private const val DEFAULT_MINUTE_OF_DAY = 720
    private val INTERACTION_TYPES = setOf(
        EngagementType.PEEK,
        EngagementType.DETAIL,
        EngagementType.BROWSER_OPEN,
        EngagementType.LIKE
    )

    fun parse(
        json: String,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault()
    ): ParsedVerificationLibrary {
        val root = JSONObject(json)
        val anchorDate = LocalDate.ofEpochDay(discoverDay(nowMillis, zone))

        val domains = parseDomains(root.optJSONArray("domains"))
        val collections = parseCollections(root.optJSONArray("collections"), anchorDate, zone, nowMillis)
        val collectionIds = collections.mapTo(HashSet()) { it.id }

        val bookmarksArray = root.getJSONArray("bookmarks")
        val bookmarks = ArrayList<BookmarkEntity>(bookmarksArray.length())
        val collectionRefs = mutableListOf<BookmarkCollectionCrossRef>()
        val events = mutableListOf<EngagementEventEntity>()
        val pageTagsByBookmarkId = LinkedHashMap<String, List<String>>()

        for (i in 0 until bookmarksArray.length()) {
            val obj = bookmarksArray.getJSONObject(i)
            val id = obj.getString("id")
            val title = obj.getString("title")
            val url = obj.getString("url")
            val description = obj.optString("description", "")
            val category = obj.optNullableString("category")?.let { raw ->
                Category.fromId(raw)?.id ?: throw IllegalArgumentException("Unknown category: $raw")
            }
            val subcategory = obj.optNullableString("subcategory")?.let { raw ->
                Subcategory.fromId(raw)?.id ?: throw IllegalArgumentException("Unknown subcategory: $raw")
            }
            val entities = EntityTagPolicy.normalizeEntities(obj.optJSONArray("entities").toStringList())
            val pageTags = obj.optJSONArray("pageTags").toStringList().mapNotNull { it.trim().takeIf(String::isNotEmpty) }
            if (pageTags.isNotEmpty()) {
                pageTagsByBookmarkId[id] = pageTags
            }

            val createdAt = resolveTimestamp(
                anchorDate = anchorDate,
                zone = zone,
                yearsAgo = obj.optInt("yearsAgo", 0),
                monthsAgo = obj.optInt("monthsAgo", 0),
                daysAgo = obj.optInt("daysAgo", 0),
                minuteOfDay = obj.optInt("minuteOfDay", DEFAULT_MINUTE_OF_DAY),
                maxMillis = nowMillis
            )
            val isPrivate = obj.optBoolean("isPrivate", false)
            val isLiked = obj.optBoolean("isLiked", false)
            val note = obj.optString("note", "")

            val memberIds = obj.optJSONArray("collectionIds").toStringList()
            for (collectionId in memberIds) {
                require(collectionId in collectionIds) { "Unknown collectionId '$collectionId' on bookmark '$id'" }
                collectionRefs += BookmarkCollectionCrossRef(bookmarkId = id, collectionId = collectionId)
            }

            val parsedEvents = parseBookmarkEvents(
                array = obj.optJSONArray("events"),
                bookmarkId = id,
                anchorDate = anchorDate,
                zone = zone,
                createdAt = createdAt,
                nowMillis = nowMillis
            )
            var lastInteractedAt: Long? = null
            for ((type, entity) in parsedEvents) {
                events += entity
                if (type in INTERACTION_TYPES && (lastInteractedAt == null || entity.at > lastInteractedAt)) {
                    lastInteractedAt = entity.at
                }
            }
            if (isLiked && lastInteractedAt == null) {
                lastInteractedAt = createdAt
            }

            bookmarks += BookmarkEntity(
                id = id,
                title = title,
                url = url,
                description = description,
                category = category,
                subcategory = subcategory,
                entities = entities,
                createdAt = createdAt,
                updatedAt = lastInteractedAt ?: createdAt,
                note = note,
                isPrivate = isPrivate,
                isLiked = isLiked,
                lastInteractedAt = lastInteractedAt,
                ogImageUrl = null
            ).withSearchFields()
        }

        return ParsedVerificationLibrary(
            bookmarks = bookmarks,
            collections = collections,
            collectionRefs = collectionRefs,
            events = events,
            pageTagsByBookmarkId = pageTagsByBookmarkId,
            domains = domains
        )
    }

    private fun parseDomains(array: JSONArray?): List<VerificationDomain> {
        if (array == null) return emptyList()
        val result = ArrayList<VerificationDomain>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            val rawDomain = obj.getString("domain")
            val normalized = DomainIconManager.extractDomain("https://$rawDomain/")
                ?: rawDomain.trim().lowercase()
            val siteName = obj.getString("siteName").trim()
            require(normalized.isNotEmpty() && siteName.isNotEmpty()) {
                "Domain entry at index $i must have non-blank domain and siteName"
            }
            result += VerificationDomain(
                domain = normalized,
                siteName = siteName,
                isPrivate = obj.optBoolean("isPrivate", false)
            )
        }
        return result
    }

    private fun parseCollections(
        array: JSONArray?,
        anchorDate: LocalDate,
        zone: ZoneId,
        nowMillis: Long
    ): List<CollectionEntity> {
        if (array == null) return emptyList()
        val result = ArrayList<CollectionEntity>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            val createdAt = resolveTimestamp(
                anchorDate = anchorDate,
                zone = zone,
                yearsAgo = obj.optInt("yearsAgo", 0),
                monthsAgo = obj.optInt("monthsAgo", 0),
                daysAgo = obj.optInt("daysAgo", 0),
                minuteOfDay = obj.optInt("minuteOfDay", DEFAULT_MINUTE_OF_DAY),
                maxMillis = nowMillis
            )
            result += CollectionEntity(
                id = obj.getString("id"),
                title = obj.getString("title"),
                description = obj.optString("description", ""),
                presetIconId = obj.optNullableString("presetIconId"),
                customSymbol = obj.optNullableString("customSymbol"),
                colorIndex = obj.optInt("colorIndex", 0),
                createdAt = createdAt,
                updatedAt = createdAt
            )
        }
        return result
    }

    private fun parseBookmarkEvents(
        array: JSONArray?,
        bookmarkId: String,
        anchorDate: LocalDate,
        zone: ZoneId,
        createdAt: Long,
        nowMillis: Long
    ): List<Pair<EngagementType, EngagementEventEntity>> {
        if (array == null) return emptyList()
        val result = ArrayList<Pair<EngagementType, EngagementEventEntity>>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            val type = EngagementType.valueOf(obj.getString("type"))
            val rawAt = resolveTimestamp(
                anchorDate = anchorDate,
                zone = zone,
                yearsAgo = obj.optInt("yearsAgo", 0),
                monthsAgo = obj.optInt("monthsAgo", 0),
                daysAgo = obj.optInt("daysAgo", 0),
                minuteOfDay = obj.optInt("minuteOfDay", DEFAULT_MINUTE_OF_DAY),
                maxMillis = nowMillis
            )
            val at = rawAt.coerceIn(createdAt, nowMillis)
            result += type to EngagementEventEntity(
                bookmarkId = bookmarkId,
                type = type.code,
                surface = EngagementSurface.LIBRARY.code,
                at = at
            )
        }
        return result
    }

    private fun resolveTimestamp(
        anchorDate: LocalDate,
        zone: ZoneId,
        yearsAgo: Int,
        monthsAgo: Int,
        daysAgo: Int,
        minuteOfDay: Int,
        maxMillis: Long
    ): Long {
        require(minuteOfDay in 0..1439) { "minuteOfDay out of range: $minuteOfDay" }
        val date = anchorDate
            .minusYears(yearsAgo.toLong())
            .minusMonths(monthsAgo.toLong())
            .minusDays(daysAgo.toLong())
        val epochMillis = date.atTime(minuteOfDay / 60, minuteOfDay % 60)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()
        return epochMillis.coerceAtMost(maxMillis)
    }

    private fun JSONObject.optNullableString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key).trim().takeIf { it.isNotEmpty() }
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return List(length()) { index -> getString(index) }
    }
}
