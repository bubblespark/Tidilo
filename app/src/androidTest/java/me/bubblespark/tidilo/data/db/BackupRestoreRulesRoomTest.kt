package me.bubblespark.tidilo.data.db

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.data.BookmarkRepository
import me.bubblespark.tidilo.data.TrashMutationResult
import me.bubblespark.tidilo.data.backup.RestoreOptions
import me.bubblespark.tidilo.data.db.RestoreFixture.Companion.backup
import me.bubblespark.tidilo.data.db.RestoreFixture.Companion.bookmark
import me.bubblespark.tidilo.data.db.RestoreFixture.Companion.event
import me.bubblespark.tidilo.data.db.RestoreFixture.Companion.json
import me.bubblespark.tidilo.data.db.RestoreFixture.Companion.plain
import me.bubblespark.tidilo.data.maintenance.LibraryMaintenanceRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules for what counts as already in the library, and how each kind of item is merged. */
class BackupRestoreRulesRoomTest {
    private val fixture = RestoreFixture()
    private val db = fixture.db
    private val day = 24L * 60 * 60 * 1000

    @After fun tearDown() = fixture.close()

    private suspend fun byUrl(url: String) = db.bookmarkDao().getBookmarkByUrl(url)
    private suspend fun get(id: String) = db.bookmarkDao().getBookmarkById(id)
    private suspend fun insert(vararg rows: BookmarkEntity) = db.bookmarkDao().insertAll(rows.toList())
    private fun entity(id: String, url: String = "https://site.example/$id", entities: List<String> = emptyList(), isPrivate: Boolean = false) =
        BookmarkEntity(id, "Here $id", url, "", entities = entities, createdAt = 1, updatedAt = 2, isPrivate = isPrivate)
    private fun domain(name: String, isPrivate: Boolean, displayName: String = "") =
        json("domain" to name, "isPrivate" to isPrivate, "displayName" to displayName)

    @Test fun privateDomainRules(): Unit = runBlocking {
        insert(entity("turned", "https://turned.example/1"), entity("public", "https://already.example/1"))
        db.domainPolicyDao().upsertAll(listOf(DomainPolicyEntity("turned.example", false, ""), DomainPolicyEntity("already.example", true, "Mine"),
            DomainPolicyEntity("only-here.example", true, "")))
        val file = backup(
            bookmark("t2", "https://turned.example/2"), bookmark("a2", "https://already.example/2"),
            bookmark("a3", "https://already.example/3", "isPrivate" to true), bookmark("o", "https://only-here.example/1"),
            domains = listOf(domain("turned.example", true, "Turned"), domain("already.example", true, "Theirs")))
        repeat(2) {
            fixture.restore(file)
            // What the in-memory policies get, without reading the table again.
            assertEquals(setOf("turned.example", "already.example"), fixture.committedDomains.filter { it.isPrivate }.map { it.domain }.toSet())
            assertTrue(get("turned")!!.isPrivate)
            assertFalse("Already Private here: the user made it public", get("public")!!.isPrivate)
            assertFalse("Public in a file that knows the domain is Private", get("t2")!!.isPrivate)
            assertFalse(get("a2")!!.isPrivate)
            assertTrue(get("a3")!!.isPrivate)
            assertTrue(get("o")!!.isPrivate)
            assertEquals(DomainPolicyEntity("turned.example", true, "Turned"), db.domainPolicyDao().getByDomain("turned.example"))
            assertEquals("Mine", db.domainPolicyDao().getByDomain("already.example")?.displayName)
        }
    }

    @Test fun problemsOnAPrivateDomainArePrivate(): Unit = runBlocking {
        db.domainPolicyDao().upsert(DomainPolicyEntity("here.example", true, ""))
        fun broken(url: String) = json("url" to url, "isPrivate" to false)
        val result = fixture.restore(backup(broken("https://www.here.example/1"), broken("https://file.example/1"), broken("https://public.example/1"),
            domains = listOf(domain("file.example", true))))
        assertEquals(listOf(true, true, false), result.problems.map { it.isPrivate })
    }

    @Test fun restoredPinsFillOnlyFreePlaces(): Unit = runBlocking {
        fun here(id: String, pinnedAt: Long?) = CollectionEntity(id, id, "", null, null, 0, 1, 1, pinnedAt)
        fun inFile(id: String, pinnedAt: Long?) = json("id" to id, "title" to id, "pinnedAt" to pinnedAt)
        suspend fun pins() = db.collectionDao().observeCollections(true).first()
            .mapNotNull { row -> row.collection.pinnedAt?.let { row.collection.id to it } }.toMap()
        db.collectionDao().insertAll(listOf(here("a", 100), here("b", 101), here("plain", null)))
        fixture.restore(backup(collections = listOf(inFile("late", 9), inFile("early", 5), inFile("plain", 1), inFile("a", 2), inFile("none", null))))
        assertEquals(mapOf("a" to 100L, "b" to 101L, "early" to 5L), pins())
        assertEquals(6, db.collectionDao().getCount())
        fixture.restore(backup(collections = listOf(inFile("more", 1))))
        assertEquals("No free place", mapOf("a" to 100L, "b" to 101L, "early" to 5L), pins())
    }

    /** As versions up to 0.6.5 added it to an empty library. */
    private val sample = entity("b1", "https://github.com/bubblespark/Tidilo", listOf("Android", "GitHub")).copy(createdAt = 700, updatedAt = 700)
    private fun alias(from: String, to: String) =
        json("fromKey" to from, "fromValue" to from, "fromPrivateOnly" to false, "toKey" to to, "toValue" to to, "createdAt" to 1L)

    @Test fun untouchedSampleCountsAsMissing(): Unit = runBlocking {
        val edited = backup(bookmark(sample.id, sample.url, "note" to "My note", "isLiked" to true, "updatedAt" to 20L,
            "collectionIds" to listOf("c")), collections = listOf(json("id" to "c", "title" to "C")))
        insert(sample)
        assertEquals(1, fixture.restore(edited).added)
        assertEquals(listOf(1, 0, 0), fixture.preview.let { listOf(it.newBookmarks, it.existingBookmarks, it.reassignable) })
        assertEquals("My note", get(sample.id)!!.note)
        assertEquals(listOf("c"), db.collectionDao().membershipIds(sample.id))

        // Not in the file: it goes, and one of its keywords can be an alias source.
        db.bookmarkDao().deleteAll()
        insert(sample)
        fixture.restore(backup(aliases = listOf(alias("github", "git"))))
        assertNull(get(sample.id))
        assertNotNull(db.bookmarkDao().aliasFor("github"))
    }

    @Test fun sampleFromTheSameFileOrEditedHereStays(): Unit = runBlocking {
        val file = backup(bookmark(sample.id, sample.url, "createdAt" to 30L, "lastInteractedAt" to 40L))
        insert(sample)
        assertEquals(1, fixture.restore(file).added)
        val library = plain(fixture.snapshot())
        assertEquals(0, fixture.restore(file).added)
        assertEquals(0, fixture.preview.newBookmarks)
        assertEquals(library, plain(fixture.snapshot()))

        db.bookmarkDao().deleteAll()
        insert(sample.copy(isLiked = true, title = "Edited here"))
        assertEquals(0, fixture.restore(file).added)
        assertEquals("Edited here", get(sample.id)!!.title)
    }

    @Test fun idOfAnotherPageIsNotReused(): Unit = runBlocking {
        insert(entity("b1", "https://old-sample.example/"), entity("trashed", "https://trashed.example/other"))
        db.engagementDao().insert(EngagementEventEntity(bookmarkId = "b1", type = 2, surface = 1, at = 3))
        val repository = BookmarkRepository(db, autoInitialize = false)
        repository.moveToTrash("trashed")
        val details = arrayOf("collectionIds" to listOf("c"), "events" to listOf(event(2, 50)), "pageTags" to listOf("Tag"),
            "suppression" to json("until" to null, "permanent" to true))
        val file = backup(bookmark("b1", "https://new.example/1", *details), bookmark("trashed", "https://new.example/2", *details),
            bookmark("same", "https://new.example/3"), bookmark("same", "https://new.example/4"),
            collections = listOf(json("id" to "c", "title" to "C")))
        assertEquals(4, fixture.restore(file).added)
        for (url in listOf("https://new.example/1", "https://new.example/2")) {
            val id = byUrl(url)!!.id
            assertFalse(id in listOf("b1", "trashed"))
            assertEquals(listOf("c"), db.collectionDao().membershipIds(id))
            assertEquals(listOf(50L), db.engagementDao().eventsFor(id).map { it.at })
            assertEquals(listOf("Tag"), db.entityCandidateDao().forBookmark(id).map { it.value })
            assertTrue(id in db.discoverDao().activeSuppressedIds(0))
        }
        assertEquals("https://old-sample.example/", get("b1")!!.url)
        assertEquals(listOf(3L), db.engagementDao().eventsFor("b1").map { it.at })
        assertNotEquals(byUrl("https://new.example/3")!!.id, byUrl("https://new.example/4")!!.id)
        assertEquals(0, fixture.restore(file).added)

        repository.moveToTrash(byUrl("https://new.example/2")!!.id)
        assertEquals("https://trashed.example/other", db.trashDao().getById("trashed")?.url)
        assertEquals(2, db.trashDao().getCount())
    }

    @Test fun aliasesNeverChain(): Unit = runBlocking {
        insert(entity("k", entities = listOf("keyword")))
        db.entityMergeDao().upsertAliases(listOf(EntityAliasEntity("source", "source", false, "target", "target", 1)))
        fixture.restore(backup(
            bookmark("x", values = arrayOf("entities" to listOf("free", "source"), "pageTags" to listOf("free", "new", "goal"))),
            aliases = listOf(alias("keyword", "goal"), alias("source", "goal"), alias("target", "goal"), alias("a", "source"),
                alias("free", "goal"), alias("goal", "further"), alias("b", "free"))))
        assertEquals(mapOf("source" to "target", "free" to "goal"), db.entityMergeDao().allAliases().associate { it.fromKey to it.toKey })
        assertEquals(listOf("goal", "target"), get("x")!!.entities)
        assertEquals(listOf("new"), db.entityCandidateDao().forBookmark("x").map { it.value })
        assertEquals(listOf("keyword"), get("k")!!.entities)
    }

    @Test fun existingDismissalsMutesAndHiddenCardsStay(): Unit = runBlocking {
        insert(entity("gone"))
        BookmarkRepository(db, autoInitialize = false).moveToTrash("gone")
        db.entityMergeDao().insertDismissals(listOf(EntityMergeDismissalEntity("a", "b", "AI", 1)))
        db.discoverDao().insertMute(RediscoveryTopicMuteEntity(1, "a"))
        db.discoverDao().upsertSuppression(RediscoverySuppressionEntity("gone", 5, false))
        fixture.restore(backup(bookmark("gone", values = arrayOf("suppression" to json("until" to null, "permanent" to true))),
            dismissals = listOf(json("firstKey" to "b", "secondKey" to "a"), json("firstKey" to "a", "secondKey" to "c")),
            mutes = listOf(json("axis" to 1, "key" to "a"), json("axis" to 2, "key" to "Tech"))))
        assertEquals(listOf("AI", "USER"), db.entityMergeDao().dismissedPairs().map { it.reason })
        assertEquals(2, db.discoverDao().mutes().size)
        assertEquals(listOf(5L), db.backupDao().suppressions(listOf("gone")).map { it.until })
    }

    private fun feed(id: String, url: String, subscribed: Boolean = true) =
        json("id" to id, "url" to url, "title" to "Feed $id", "enabled" to false, "subscribed" to subscribed)

    @Test fun feedsAreMatchedByUrl(): Unit = runBlocking {
        val rss = db.rssDao()
        rss.putFeed(RssFeedEntity("mine", "https://same.example/rss", "Mine", etag = "e", revision = 4))
        rss.putFeed(RssFeedEntity("left", "https://left.example/rss", "Left", deleted = true, etag = "e", lastSuccessAt = 9, revision = 4))
        rss.putFeed(RssFeedEntity("taken", "https://taken.example/rss", "Taken"))
        fixture.dailyFetchOn = false
        val file = backup(
            bookmark("s", values = arrayOf("rssFeedId" to "theirs")), bookmark("l", values = arrayOf("rssFeedId" to "left2")),
            bookmark("o", values = arrayOf("rssFeedId" to "origin")), bookmark("t", values = arrayOf("rssFeedId" to "taken")),
            bookmark("m", values = arrayOf("rssFeedId" to "missing", "lastInteractedAt" to 60L)),
            feeds = listOf(feed("theirs", "https://same.example/rss"), feed("left2", "https://left.example/rss"),
                feed("origin", "https://origin.example/rss", subscribed = false), feed("taken", "https://new.example/rss")))
        val result = fixture.restore(file)
        assertEquals(2, result.subscriptions)
        assertTrue(result.dailyFetchOff)
        assertEquals(RssFeedEntity("mine", "https://same.example/rss", "Mine", etag = "e", revision = 4), rss.feed("mine"))
        assertEquals("mine", get("s")!!.rssFeedId)
        assertEquals(RssFeedEntity("left", "https://left.example/rss", "Feed left2", enabled = false, revision = 5), rss.feed("left"))
        assertEquals("left", get("l")!!.rssFeedId)
        assertTrue(rss.feed("origin")!!.deleted)
        assertEquals("Taken", rss.feed("taken")?.title)
        assertEquals(rss.feedByUrl("https://new.example/rss")!!.id, get("t")!!.rssFeedId)
        assertNull(get("m")!!.rssFeedId)
        assertEquals(listOf<Long?>(10, 60), get("m")!!.let { listOf(it.createdAt, it.lastInteractedAt) })

        assertFalse("No subscription was added", fixture.restore(file).dailyFetchOff)
    }

    @Test fun historyLeftByTrashIsMergedOrRemoved(): Unit = runBlocking {
        suspend fun seed() {
            db.trashDao().deleteAll()
            db.bookmarkDao().deleteAll()
            insert(entity("a"))
            BookmarkRepository(db, autoInitialize = false).moveToTrash("a")
        }
        // Former counters were migrated to identical rows; the latest one is newer than the backup.
        for (at in listOf(5L, 5L, 90L)) db.engagementDao().insert(EngagementEventEntity(bookmarkId = "a", type = 2, surface = 1, at = at))
        val file = backup(bookmark("a", values = arrayOf("isLiked" to true, "lastInteractedAt" to 30L,
            "events" to listOf(event(2, 5), event(2, 5), event(2, 5), event(3, 30)))))
        seed()
        fixture.restore(file)
        val events = db.engagementDao().eventsFor("a")
        assertEquals(listOf(5L, 5L, 5L, 30L, 90L), events.map { it.at })
        assertEquals(90L, events.maxBy { it.id }.at)
        assertEquals(30L, get("a")!!.lastInteractedAt)

        seed()
        fixture.restore(file, RestoreOptions(readingHistory = false))
        assertEquals(emptyList<Any>(), db.engagementDao().eventsFor("a"))
        assertNull(get("a")!!.lastInteractedAt)
        assertTrue(get("a")!!.isLiked)
    }

    @Test fun oldArticlesStartOverAndOpenedBookmarksStayOpened(): Unit = runBlocking {
        val now = fixture.now
        val old = now - 200 * day
        val rss = "rssFeedId" to "f"
        val maintenance = LibraryMaintenanceRepository(InstrumentationRegistry.getInstrumentation().targetContext, db)
        fixture.restore(backup(
            bookmark("manual", values = arrayOf("createdAt" to old, "lastInteractedAt" to old + 1, "events" to listOf(event(3, old + 1), event(2, old)))),
            bookmark("older", values = arrayOf("createdAt" to old, rss)), bookmark("newer", values = arrayOf("createdAt" to old + 5, rss)),
            bookmark("read", values = arrayOf("createdAt" to old, "lastInteractedAt" to old, rss)),
            bookmark("liked", values = arrayOf("createdAt" to old, "isLiked" to true, rss)),
            bookmark("collected", values = arrayOf("createdAt" to old, "collectionIds" to listOf("c"), rss)),
            collections = listOf(json("id" to "c", "title" to "C")), feeds = listOf(feed("f", "https://f.example/rss"))))
        suspend fun left(after: Long): Set<String> {
            maintenance.expireRssBookmarks(now + after)
            return db.backupDao().bookmarks("", true, 10).map { it.id }.toSet()
        }
        assertEquals(now, get("newer")!!.createdAt)
        assertTrue(get("older")!!.createdAt in now - 10 until now)
        assertEquals(listOf<Long?>(old, now), get("read")!!.let { listOf(it.createdAt, it.lastInteractedAt) })
        assertEquals(6, left(10 * day - 1000).size)
        assertEquals(setOf("manual", "read", "liked", "collected"), left(10 * day))
        assertEquals(setOf("manual", "read", "liked", "collected"), left(30 * day - 1))
        assertEquals(setOf("manual", "liked", "collected"), left(30 * day))

        maintenance.pruneEngagement(now)
        assertEquals(listOf(old + 1), db.discoverDao().events(now - 90 * day).map { it.at })
    }

    @Test fun trashRowOfABookmarkThatCameBack(): Unit = runBlocking {
        val repository = BookmarkRepository(db, autoInitialize = false)
        insert(entity("a"))
        repository.moveToTrash("a", now = 5)
        val trashed = db.trashDao().getById("a")
        fixture.restore(backup(bookmark("a")))
        val restored = get("a")
        assertEquals("Saved a", restored?.title)
        assertTrue(db.trashDao().observeTrash(true).first().single().duplicateInLibrary)
        assertEquals(TrashMutationResult.DuplicateInLibrary, repository.restoreFromTrash("a"))
        assertEquals(listOf<Any?>(restored, trashed), listOf(get("a"), db.trashDao().getById("a")))

        repository.moveToTrash("a", now = 6)
        assertEquals(listOf("Saved a"), db.trashDao().getAllTrash().map { it.title })

        fixture.restore(backup(bookmark("a")))
        assertEquals(TrashMutationResult.Deleted, repository.deleteFromTrash("a"))
        assertNotNull(get("a"))
    }
}
