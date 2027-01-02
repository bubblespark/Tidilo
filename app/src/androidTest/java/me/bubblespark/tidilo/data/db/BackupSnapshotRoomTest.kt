package me.bubblespark.tidilo.data.db

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.data.PublishedDate
import me.bubblespark.tidilo.data.PublishedSource
import me.bubblespark.tidilo.data.backup.BackupCounts
import me.bubblespark.tidilo.data.backup.BackupSnapshotWriter
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BackupSnapshotRoomTest {
    private lateinit var db: AppDatabase
    private lateinit var counts: BackupCounts
    private val progress = mutableListOf<Pair<Int, Int>>()

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java).build()
    }

    @After fun tearDown() = db.close()

    private suspend fun write(includePrivate: Boolean = true): String {
        val out = ByteArrayOutputStream()
        counts = BackupSnapshotWriter(db, appVersion = "9.9.9", clock = { 500 })
            .write(out, includePrivate) { done, total -> progress += done to total }
        return out.toByteArray().decodeToString()
    }

    private fun bookmark(
        id: String, domain: String = "public.example", isPrivate: Boolean = false, entities: List<String> = emptyList(),
        subcategory: String? = null, rssFeedId: String? = null
    ) = BookmarkEntity(id, "Title $id", "https://$domain/$id", "", subcategory = subcategory, entities = entities,
        createdAt = 1, updatedAt = 2, isPrivate = isPrivate, rssFeedId = rssFeedId)

    private fun feed(
        id: String, url: String = "https://$id.example/rss", deleted: Boolean = false, enabled: Boolean = true,
        iconUrl: String? = null, siteUrl: String? = null
    ) = RssFeedEntity(id, url, "Feed $id", deleted = deleted, enabled = enabled, iconUrl = iconUrl, siteUrl = siteUrl)

    private fun JSONObject.values(section: String, key: String): List<String> =
        getJSONArray(section).let { rows -> List(rows.length()) { rows.getJSONObject(it).getString(key) } }

    /** Key order does not matter, so compare as maps. */
    private fun plain(value: Any?): Any? = when (value) {
        is JSONObject -> value.keys().asSequence().associateWith { plain(value.get(it)) }
        is JSONArray -> List(value.length()) { plain(value.get(it)) }
        is Int -> value.toLong()
        else -> value
    }

    @Test fun writesEveryIncludedFieldAndNothingLeftOut(): Unit = runBlocking {
        db.collectionDao().insertAll(listOf(CollectionEntity("c", "Reading", "Later", "folder", null, 3, 10, 11, pinnedAt = 12),
            CollectionEntity("d", "Plain", "", null, null, 0, 13, 14)))
        db.rssDao().putFeed(feed("f", enabled = false, siteUrl = "https://f.example"))
        db.bookmarkDao().insertAll(listOf(
            BookmarkEntity("a", "Title", "https://f.example/a", "Summary", "Article", "Tech", listOf("Android", "Kotlin"),
                createdAt = 20, updatedAt = 21, note = "Note", isPrivate = true, isLiked = true, lastInteractedAt = 22,
                ogImageUrl = "https://f.example/a.png", rssFeedId = "f", published = PublishedDate(19, dateOnly = true, PublishedSource.PAGE)),
            BookmarkEntity("b", "Plain", "https://b.example/b", "", createdAt = 30, updatedAt = 31)
        ))
        db.collectionDao().insertMemberships(listOf(BookmarkCollectionCrossRef("a", "c")))
        db.entityCandidateDao().insertAll(listOf(EntityCandidateEntity("a", 0, "Compose"),
            EntityCandidateEntity("a", 0, "FromTheModel", source = CandidateSource.MODEL, percentage = 0.8)))
        db.keywordTaggingDao().insertNew(listOf(KeywordTaggingEntity("a", TaggingState.CHECKED, inRun = true)))
        db.keywordTaggingDao().insertAdditions(listOf(KeywordRunAddition("a", "zqleftout")))
        db.engagementDao().insertAll(listOf(
            EngagementEventEntity(bookmarkId = "a", type = 2, surface = 1, at = 22),
            EngagementEventEntity(bookmarkId = "a", type = 3, surface = 2, at = 21)
        ))
        db.discoverDao().upsertSuppression(RediscoverySuppressionEntity("a", null, true))
        db.discoverDao().insertMute(RediscoveryTopicMuteEntity(1, "android"))
        db.domainPolicyDao().upsert(DomainPolicyEntity("f.example", true, "F"))
        db.entityMergeDao().upsertAlias(EntityAliasEntity("androidos", "Android OS", true, "android", "Android", 40))
        db.entityMergeDao().insertDismissals(listOf(EntityMergeDismissalEntity("android", "kotlin", "USER", 41)))
        db.trashDao().insert(TrashedBookmarkEntity("t", "zqleftout", "https://zqleftout.example", "", createdAt = 1,
            updatedAt = 1, note = "", isPrivate = false, trashedAt = 1))
        db.importTaskDao().insertOrUpdate(ImportTaskEntity("i", "https://zqleftout.example/i", "zqleftout", "QUEUED", "", createdAt = 1))
        db.rssDao().recordSeen(RssSeenItemEntity("f", "zqleftout", "https://zqleftout.example/s"))

        val text = write()
        assertFalse(text.contains("zqleftout"))
        val expected = """{
            "format": "tidilo-backup", "version": 1, "exportedAt": 500, "appVersion": "9.9.9", "includesPrivate": true,
            "bookmarks": [
              {"id": "a", "url": "https://f.example/a", "title": "Title", "description": "Summary", "note": "Note",
               "category": "Article", "subcategory": "Tech", "entities": ["Android", "Kotlin"], "isPrivate": true, "isLiked": true,
               "createdAt": 20, "updatedAt": 21, "lastInteractedAt": 22, "ogImageUrl": "https://f.example/a.png",
               "rssFeedId": "f", "published": {"at": 19, "dateOnly": true, "source": "PAGE"}, "collectionIds": ["c"], "pageTags": ["Compose"],
               "taggingState": "CHECKED", "modelCandidates": [{"value": "FromTheModel", "percentage": 0.8}],
               "events": [{"type": 3, "surface": 2, "at": 21}, {"type": 2, "surface": 1, "at": 22}],
               "suppression": {"until": null, "permanent": true}},
              {"id": "b", "url": "https://b.example/b", "title": "Plain", "description": "", "note": "",
               "category": null, "subcategory": null, "entities": [], "isPrivate": false, "isLiked": false,
               "createdAt": 30, "updatedAt": 31, "lastInteractedAt": null, "ogImageUrl": null,
               "rssFeedId": null, "published": null, "collectionIds": [], "pageTags": [],
               "taggingState": null, "modelCandidates": [], "events": [], "suppression": null}
            ],
            "collections": [{"id": "c", "title": "Reading", "description": "Later", "presetIconId": "folder", "customSymbol": null,
              "colorIndex": 3, "createdAt": 10, "updatedAt": 11, "pinnedAt": 12},
              {"id": "d", "title": "Plain", "description": "", "presetIconId": null, "customSymbol": null,
              "colorIndex": 0, "createdAt": 13, "updatedAt": 14, "pinnedAt": null}],
            "feeds": [{"id": "f", "url": "https://f.example/rss", "title": "Feed f", "enabled": false, "subscribed": true,
              "iconUrl": null, "siteUrl": "https://f.example"}],
            "domains": [{"domain": "f.example", "isPrivate": true, "displayName": "F"}],
            "aliases": [{"fromKey": "androidos", "fromValue": "Android OS", "fromPrivateOnly": true, "toKey": "android",
              "toValue": "Android", "createdAt": 40}],
            "dismissals": [{"firstKey": "android", "secondKey": "kotlin", "reason": "USER", "createdAt": 41}],
            "topicMutes": [{"axis": 1, "key": "android"}]
        }"""
        assertEquals(plain(JSONObject(expected)), plain(JSONObject(text)))
        assertEquals(BackupCounts(2, 2, 1), counts)
    }

    @Test fun keepsTextUnchanged(): Unit = runBlocking {
        val value = "日本語 😀👨‍👩‍👧 \"quoted\" back\\slash\nline\ttab   </script>"
        db.bookmarkDao().insertAll(listOf(
            bookmark("a", entities = listOf("日本語😀")).copy(title = value, description = value, note = value)))
        val saved = JSONObject(write()).getJSONArray("bookmarks").getJSONObject(0)
        for (field in listOf("title", "description", "note")) assertEquals(value, saved.getString(field))
        assertEquals("日本語😀", saved.getJSONArray("entities").getString(0))
    }

    @Test fun withoutPrivateContentNothingRevealsIt(): Unit = runBlocking {
        val secret = "zqsecret"
        db.collectionDao().insertAll(listOf(CollectionEntity("c", "Shown", "", null, null, 0, 1, 1)))
        db.bookmarkDao().insertAll(listOf(
            bookmark("public", entities = listOf("Android", "Kotlin"), subcategory = "Tech", rssFeedId = "ok"),
            bookmark("publicOnPrivateDomain", domain = "mixed.example"),
            bookmark("$secret-id", domain = "$secret.example", isPrivate = true, entities = listOf("${secret}word"),
                subcategory = "${secret}sub", rssFeedId = "$secret-origin")
        ))
        db.collectionDao().insertMemberships(listOf(BookmarkCollectionCrossRef("$secret-id", "c")))
        db.entityCandidateDao().insertAll(listOf(
            EntityCandidateEntity("$secret-id", 0, "${secret}tag"),
            EntityCandidateEntity("$secret-id", 0, "${secret}model", source = CandidateSource.MODEL, percentage = 0.85)
        ))
        db.keywordTaggingDao().insertNew(listOf(KeywordTaggingEntity("$secret-id", TaggingState.CHECKED)))
        db.discoverDao().upsertSuppression(RediscoverySuppressionEntity("$secret-id", null, true))
        // Values with "gone" are what a deleted Private bookmark leaves behind.
        db.domainPolicyDao().upsertAll(listOf(
            DomainPolicyEntity("public.example", false, "Public"),
            DomainPolicyEntity("mixed.example", true, "${secret}name"),
            DomainPolicyEntity("$secret.example", false, "x"),
            DomainPolicyEntity("$secret-gone.example", false, "x"),
            DomainPolicyEntity("$secret-policy.example", true, "x")
        ))
        db.discoverDao().insertMutes(listOf(
            RediscoveryTopicMuteEntity(1, "android"), RediscoveryTopicMuteEntity(1, "${secret}word"),
            RediscoveryTopicMuteEntity(1, "${secret}gone"), RediscoveryTopicMuteEntity(2, "Tech"),
            RediscoveryTopicMuteEntity(2, "${secret}sub"), RediscoveryTopicMuteEntity(3, "public.example"),
            RediscoveryTopicMuteEntity(3, "$secret.example"), RediscoveryTopicMuteEntity(3, "mixed.example"),
            RediscoveryTopicMuteEntity(9, "${secret}axis")
        ))
        db.entityMergeDao().upsertAliases(listOf(
            EntityAliasEntity("androidos", "Android OS", false, "android", "Android", 1),
            EntityAliasEntity("${secret}from", "x", true, "android", "Android", 1),
            EntityAliasEntity("x1", "x1", false, "${secret}word", "x", 1),
            EntityAliasEntity("x2", "x2", false, "${secret}gone", "x", 1)
        ))
        db.entityMergeDao().insertDismissals(listOf(
            EntityMergeDismissalEntity("android", "kotlin", "USER", 1),
            EntityMergeDismissalEntity("android", "${secret}word", "USER", 1)
        ))
        for (row in listOf(
            feed("ok", iconUrl = "https://$secret-policy.example/icon.png"),
            feed("f1", url = "https://www.$secret-policy.example/rss"),
            feed("f2", siteUrl = "https://$secret-policy.example/"),
            feed("f3", url = "HTTPS://WWW.${secret.uppercase()}-Policy.example/rss"),
            feed("f4", siteUrl = "Https://${secret.uppercase()}-policy.Example/"),
            feed("ok2", iconUrl = "HTTPS://Www.${secret.uppercase()}-policy.example/icon.png"),
            feed("$secret-origin", deleted = true)
        )) db.rssDao().putFeed(row)

        val text = write(includePrivate = false)
        assertFalse(text, text.contains(secret, ignoreCase = true))
        val json = JSONObject(text)
        assertFalse(json.getBoolean("includesPrivate"))
        assertEquals(listOf("public", "publicOnPrivateDomain"), json.values("bookmarks", "id"))
        assertEquals(listOf("c"), json.values("collections", "id"))
        assertEquals(listOf("ok", "ok2"), json.values("feeds", "id"))
        for (i in 0..1) assertTrue(json.getJSONArray("feeds").getJSONObject(i).isNull("iconUrl"))
        assertEquals(listOf("public.example"), json.values("domains", "domain"))
        assertEquals(listOf("androidos"), json.values("aliases", "fromKey"))
        assertEquals(listOf("kotlin"), json.values("dismissals", "secondKey"))
        assertEquals(listOf("android", "Tech", "public.example"), json.values("topicMutes", "key"))
        assertEquals(BackupCounts(2, 1, 2), counts)
    }

    @Test fun onlyUnsubscribedFeedsAreLeftOutOfTheCount(): Unit = runBlocking {
        db.bookmarkDao().insertAll(listOf(bookmark("a", rssFeedId = "origin")))
        for (row in listOf(feed("active"), feed("off", enabled = false), feed("origin", deleted = true), feed("unused", deleted = true))) {
            db.rssDao().putFeed(row)
        }
        val feeds = JSONObject(write()).getJSONArray("feeds")
        val subscribed = List(feeds.length()) { feeds.getJSONObject(it) }.associate { it.getString("id") to it.getBoolean("subscribed") }
        assertEquals(mapOf("active" to true, "off" to true, "origin" to false), subscribed)
        assertEquals(2, counts.subscriptions)
    }

    @Test fun emptyLibraryIsValid(): Unit = runBlocking {
        val json = JSONObject(write())
        for (section in listOf("bookmarks", "collections", "feeds", "domains", "aliases", "dismissals", "topicMutes")) {
            assertEquals(section, 0, json.getJSONArray(section).length())
        }
        assertEquals(BackupCounts(0, 0, 0), counts)
    }

    @Test fun waitingBookmarksAreSavedAsLeftOverWithoutRunRecord(): Unit = runBlocking {
        db.bookmarkDao().insertAll(listOf(
            bookmark("a"),
            bookmark("b", entities = listOf("Kotlin")),
            bookmark("c"),
            bookmark("d")
        ))
        db.keywordTaggingDao().insertNew(listOf(
            KeywordTaggingEntity("b", TaggingState.WAITING, inRun = true),
            KeywordTaggingEntity("c", TaggingState.LEFT_OVER, inRun = true),
            KeywordTaggingEntity("d", TaggingState.CHECKED, inRun = true)
        ))
        db.keywordTaggingDao().insertAdditions(listOf(KeywordRunAddition("b", "kotlin")))

        val text = write()
        assertFalse(text.contains("inRun"))
        assertFalse(text.contains("WAITING"))
        val saved = JSONObject(text).getJSONArray("bookmarks")
        val states = List(saved.length()) { saved.getJSONObject(it) }
            .associate { it.getString("id") to if (it.isNull("taggingState")) null else it.getString("taggingState") }
        assertEquals(mapOf("a" to null, "b" to "LEFT_OVER", "c" to "LEFT_OVER", "d" to "CHECKED"), states)
    }

    @Test fun pagesCoverEveryBookmark(): Unit = runBlocking {
        val ids = List(101) { "id-%03d".format(it) }
        db.bookmarkDao().insertAll(ids.map { bookmark(it) })
        assertEquals(ids, JSONObject(write()).values("bookmarks", "id"))
        assertEquals(listOf(0 to 101, 100 to 101, 101 to 101), progress)
    }
}
