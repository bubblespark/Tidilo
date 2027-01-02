package me.bubblespark.tidilo.data.db

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.bubblespark.tidilo.data.backup.RestoreOptions
import me.bubblespark.tidilo.data.backup.RestoredCollection
import me.bubblespark.tidilo.data.db.RestoreFixture.Companion.backup
import me.bubblespark.tidilo.data.db.RestoreFixture.Companion.bookmark
import me.bubblespark.tidilo.data.db.RestoreFixture.Companion.event
import me.bubblespark.tidilo.data.db.RestoreFixture.Companion.json
import me.bubblespark.tidilo.data.db.RestoreFixture.Companion.plain
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** What a restore writes and leaves alone. The rules for single kinds of items are in [BackupRestoreRulesRoomTest]. */
class BackupRestoreRoomTest {
    private val fixture = RestoreFixture()
    private val db = fixture.db

    @After fun tearDown() = fixture.close()

    private fun sample() = JSONObject(InstrumentationRegistry.getInstrumentation().context.assets
        .open("backup-v1.json").bufferedReader().use { it.readText() })

    /** The file as the restored library writes it again. Only RSS dates change, the feed's date moves to `published`, and later optional keys are added. */
    private fun expected(source: JSONObject): JSONObject = JSONObject(source.toString()).apply {
        remove("exportedAt")
        getJSONArray("collections").let { rows -> repeat(rows.length()) { rows.getJSONObject(it).put("pinnedAt", JSONObject.NULL) } }
        val bookmarks = getJSONArray("bookmarks").let { rows -> List(rows.length()) { rows.getJSONObject(it) } }
        bookmarks.forEach { row ->
            row.put("taggingState", JSONObject.NULL)
            row.put("modelCandidates", JSONArray())
            val feedDate = row.remove("rssPublishedAt")
            row.put("published", if (feedDate == JSONObject.NULL) feedDate
                else JSONObject(mapOf("at" to feedDate, "dateOnly" to false, "source" to "FEED")))
        }
        val rss = bookmarks.filter { !it.isNull("rssFeedId") }
        rss.sortedByDescending { it.getLong("createdAt") }.forEachIndexed { rank, row ->
            if (row.isNull("lastInteractedAt")) row.put("createdAt", fixture.now - rank) else row.put("lastInteractedAt", fixture.now)
        }
    }

    @Test fun version1SampleIsRestoredCompletely(): Unit = runBlocking {
        val result = fixture.restore(sample())
        assertEquals(plain(expected(sample())), plain(fixture.snapshot()))
        assertEquals(listOf(13, 0, 1), listOf(result.added, result.existing, result.subscriptions))
        assertEquals(9, result.collections.size)
        assertEquals(RestoredCollection("collection-0", "Collection 0", 2, created = true), result.collections.first())
        assertEquals(emptyList<Any>(), result.problems)
    }

    @Test fun restoringTwiceAddsNothing(): Unit = runBlocking {
        fixture.restore(sample())
        val library = plain(fixture.snapshot())
        fixture.now += 1_000_000
        val result = fixture.restore(sample(), RestoreOptions(reassign = true))
        assertEquals(library, plain(fixture.snapshot()))
        assertEquals(listOf(0, 13, 0), listOf(result.added, result.existing, result.subscriptions))
        assertEquals(emptyList<Any>(), result.collections)
        assertEquals(listOf(0, 0, 0, 0), listOf(result.aliases, result.dismissals, result.mutes, result.privateDomains))
        assertFalse(result.hasChanges)
        assertEquals(listOf(0, 13, 0), fixture.preview.let { listOf(it.newBookmarks, it.existingBookmarks, it.reassignable) })
    }

    private suspend fun seedCollectedBookmark() {
        db.collectionDao().insertAll(listOf(CollectionEntity("kept", "Kept here", "", null, null, 1, 1, 1)))
        db.bookmarkDao().insertAll(listOf(BookmarkEntity("here", "Mine", "https://site.example/a", "Mine", entities = listOf("Mine"),
            createdAt = 5, updatedAt = 6, note = "Mine", lastInteractedAt = 7)))
        db.collectionDao().insertMemberships(listOf(BookmarkCollectionCrossRef("here", "kept")))
    }

    private val collected = backup(
        bookmark("a", values = arrayOf("isLiked" to true, "entities" to listOf("Other"), "events" to listOf(event(2, 9)),
            "collectionIds" to listOf("kept", "gone", "unknown"))),
        bookmark("b", values = arrayOf("collectionIds" to listOf("kept", "kept"))),
        bookmark("b2", url = "https://site.example/b", values = arrayOf("collectionIds" to listOf("gone"))),
        collections = listOf(json("id" to "kept", "title" to "Renamed"), json("id" to "gone", "title" to "Gone"))
    )

    @Test fun existingBookmarksKeepEverythingByDefault(): Unit = runBlocking {
        seedCollectedBookmark()
        val before = db.bookmarkDao().getBookmarkById("here")
        val result = fixture.restore(collected)
        assertEquals(before, db.bookmarkDao().getBookmarkById("here"))
        assertEquals(listOf("kept"), db.collectionDao().membershipIds("here"))
        assertEquals(emptyList<Any>(), db.engagementDao().eventsFor("here"))
        assertEquals("Kept here", db.collectionDao().getById("kept")?.title)
        assertEquals(listOf("kept"), db.collectionDao().membershipIds("b"))
        assertEquals(listOf(RestoredCollection("gone", "Gone", 0, created = true), RestoredCollection("kept", "Kept here", 1, created = false)), result.collections)
        // The URL of "b" is in the file twice.
        assertEquals(listOf(1, 2), listOf(result.added, result.existing))
        assertEquals(listOf(3, 1, 2, 1), fixture.preview.let { listOf(it.bookmarks, it.newBookmarks, it.existingBookmarks, it.reassignable) })
    }

    @Test fun reassigningAddsOnlyMissingMemberships(): Unit = runBlocking {
        seedCollectedBookmark()
        val result = fixture.restore(collected, RestoreOptions(reassign = true))
        assertEquals(setOf("kept", "gone"), db.collectionDao().membershipIds("here").toSet())
        assertEquals(listOf(RestoredCollection("gone", "Gone", 1, created = true), RestoredCollection("kept", "Kept here", 1, created = false)), result.collections)
        assertEquals(emptyList<Any>(), db.engagementDao().eventsFor("here"))
    }

    @Test fun failureOrCancelBeforeTheCommitLeavesTheLibraryUnchanged(): Unit = runBlocking {
        seedCollectedBookmark()
        val before = plain(fixture.snapshot())
        suspend fun assertRolledBack() {
            try {
                fixture.restore(collected, RestoreOptions(reassign = true))
                fail("Expected the restore to end")
            } catch (_: CancellationException) {
            } catch (_: IllegalArgumentException) {
            }
            assertEquals(before, plain(fixture.snapshot()))
            assertFalse("domains" in fixture.log)
        }
        fixture.onProgress = { done, _ -> require(done == 0) }
        assertRolledBack()
        fixture.onProgress = { _, _ -> }
        fixture.onCommit = { throw CancellationException("Cancelled") }
        assertRolledBack()
    }

    @Test fun otherWritersWaitForTheRestore(): Unit = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = java.util.concurrent.CountDownLatch(1)
        fixture.onProgress = { done, _ -> if (done == 0) { started.complete(Unit); release.await() } }
        val restore = async(Dispatchers.IO) { fixture.restore(collected) }
        started.await()
        val share = async(Dispatchers.IO) { db.importTaskDao().insertOrUpdate(ImportTaskEntity("i", "https://shared.example", "Shared", "QUEUED", "", createdAt = 1)) }
        release.countDown()
        withTimeout(10_000) {
            restore.await()
            share.await()
        }
        assertNotNull(db.importTaskDao().getTaskById("i"))
        assertEquals(1, db.bookmarkDao().getCount() - 1)
    }

    @Test fun previewCarriesPrivacyFlagAndProblemCount(): Unit = runBlocking {
        val file = backup(
            bookmark("ok"),
            json("title" to "No URL", "isPrivate" to false),
            json("url" to "https://site.example/bad", "title" to "Missing flag")
        ).apply { put("includesPrivate", false) }
        val result = fixture.restore(file)
        assertEquals(false, fixture.preview.includesPrivate)
        assertEquals(2, fixture.preview.problems)
        assertEquals(1, result.added)
        assertEquals(2, result.problems.size)
        assertEquals("https://site.example/bad", result.problems[1].url)
    }

    @Test fun auxiliaryChangesCountForRestoreResult(): Unit = runBlocking {
        val aliasOnly = backup(aliases = listOf(json("fromKey" to "js", "fromValue" to "JS", "fromPrivateOnly" to false,
            "toKey" to "javascript", "toValue" to "JavaScript", "createdAt" to 1L)))
        val aliasFirst = fixture.restore(aliasOnly)
        assertEquals(1, aliasFirst.aliases)
        assertTrue(aliasFirst.hasChanges)
        assertFalse(fixture.restore(aliasOnly).hasChanges)

        val dismissalOnly = backup(dismissals = listOf(json("firstKey" to "a", "secondKey" to "b", "reason" to "USER", "createdAt" to 1L)))
        val dismissalFirst = fixture.restore(dismissalOnly)
        assertEquals(1, dismissalFirst.dismissals)
        assertTrue(dismissalFirst.hasChanges)
        assertFalse(fixture.restore(dismissalOnly).hasChanges)

        val muteOnly = backup(mutes = listOf(json("axis" to 1, "key" to "ads")))
        val muteFirst = fixture.restore(muteOnly)
        assertEquals(1, muteFirst.mutes)
        assertTrue(muteFirst.hasChanges)
        assertFalse(fixture.restore(muteOnly).hasChanges)

        val domainOnly = backup(domains = listOf(
            json("domain" to "public.example", "isPrivate" to false, "displayName" to "Public"),
            json("domain" to "secret.example", "isPrivate" to true, "displayName" to "")
        ))
        val domainFirst = fixture.restore(domainOnly)
        assertEquals(1, domainFirst.privateDomains)
        assertTrue(domainFirst.hasChanges)
        assertFalse(fixture.restore(domainOnly).hasChanges)

        val displayNameOnly = backup(domains = listOf(
            json("domain" to "secret.example", "isPrivate" to true, "displayName" to "Secret")
        ))
        val displayNameResult = fixture.restore(displayNameOnly)
        assertEquals(0, displayNameResult.privateDomains)
        assertFalse(displayNameResult.hasChanges)
    }

    @Test fun derivedDataFollowsTheCommit(): Unit = runBlocking {
        db.discoverDao().upsertMeta(DiscoverSnapshotMetaEntity(DiscoverSnapshotMetaEntity.SCOPE_DAILY, 1, 0, true, 1))
        fixture.onCommit = { fixture.log += "commit" }
        fixture.restore(collected)
        assertTrue(db.discoverDao().meta(DiscoverSnapshotMetaEntity.SCOPE_DAILY, 1)!!.stale)
        fixture.refresh() // Its first step fails, which must not stop the second.
        assertEquals(listOf("await", "lock", "commit", "domains", "unlock", "refresh", "schedule"), fixture.log)
    }
}
