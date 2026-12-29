package me.bubblespark.tidilo.data.browserimport

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.data.backup.BackupFormatException
import me.bubblespark.tidilo.data.backup.BrowserBookmarkOptions
import me.bubblespark.tidilo.data.backup.BrowserBookmarkPreview
import me.bubblespark.tidilo.data.backup.BrowserBookmarkResult
import me.bubblespark.tidilo.data.backup.RestoreFailure
import me.bubblespark.tidilo.data.backup.RestoreProblemReason
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.BookmarkCollectionCrossRef
import me.bubblespark.tidilo.data.db.BookmarkEnrichmentEntity
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.CollectionEntity
import me.bubblespark.tidilo.data.db.DiscoverSnapshotMetaEntity
import me.bubblespark.tidilo.data.db.DomainPolicyEntity
import me.bubblespark.tidilo.data.db.TaggingState
import me.bubblespark.tidilo.data.db.TrashedBookmarkEntity
import me.bubblespark.tidilo.data.keywordmodel.KeywordTagging
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** What adding a browser bookmark file writes, reuses, and leaves alone. */
class BrowserBookmarkAdderTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db: AppDatabase = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val file = File.createTempFile("bookmarks", ".html", context.cacheDir)
    private val now = 1_800_000_000_000
    private var onCommit: () -> Unit = {}
    private var taggingOn = false
    private var committedDomains = emptyList<DomainPolicyEntity>()
    private val adder = BrowserBookmarkAdder(
        database = db,
        awaitLibrary = {},
        snapshotLock = { block -> block() },
        untitledFolder = { "Untitled folder" },
        onDomainsCommitted = { committedDomains = it },
        refreshers = emptyList(),
        keywordTagging = object : KeywordTagging {
            override suspend fun prepare() = Unit
            override val isOn get() = taggingOn
        },
        clock = { now }
    )

    @After fun tearDown() {
        db.close()
        file.delete()
    }

    private fun link(url: String, title: String = url.substringAfterLast('/'), extra: String = "") =
        """<DT><A HREF="$url" ADD_DATE="1700000000" $extra>$title</A>"""

    private fun folder(name: String, vararg rows: String) = "<DT><H3>$name</H3>\n<DL><p>\n${rows.joinToString("\n")}\n</DL><p>"

    private fun write(vararg rows: String) = file.writeText(
        "<!DOCTYPE NETSCAPE-Bookmark-file-1>\n<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n" +
            "<TITLE>Bookmarks</TITLE>\n<H1>Bookmarks</H1>\n<DL><p>\n${rows.joinToString("\n")}\n</DL><p>\n"
    )

    private suspend fun inspect(): InspectedBrowserFile = adder.inspect(file)

    private suspend fun add(options: BrowserBookmarkOptions = BrowserBookmarkOptions()): BrowserBookmarkResult =
        adder.write(file, inspect(), options, { _, _ -> }, { onCommit() })

    private suspend fun allBookmarks() = db.backupDao().bookmarks(after = "", includePrivate = true, limit = 1_000)

    private suspend fun bookmark(url: String) = allBookmarks().single { it.url == url }

    private suspend fun collectionTitles(url: String): Set<String> {
        val titles = db.backupDao().collections().associate { it.id to it.title }
        return db.backupDao().memberships(listOf(bookmark(url).id)).mapTo(HashSet()) { titles.getValue(it.collectionId) }
    }

    private fun existing(id: String, url: String) = BookmarkEntity(id, "Mine", url, "My description", entities = listOf("Kotlin"),
        createdAt = 5, updatedAt = 6, note = "My note", isLiked = true)

    @Test fun addsBookmarksCollectionsMembershipsAndQueue(): Unit = runBlocking {
        write(
            folder("News", link("https://news.example/a", extra = "TAGS=\"Android, Kotlin\""), "<DD>A note"),
            folder("Work", folder("Tidilo", link("https://work.example/b")))
        )

        val result = add()

        assertEquals(2, result.added)
        assertEquals(0, result.existing)
        val a = bookmark("https://news.example/a")
        assertEquals("a", a.title)
        assertEquals("A note", a.note)
        assertEquals("", a.description)
        assertEquals(1_700_000_000_000, a.createdAt)
        assertEquals(a.createdAt, a.updatedAt)
        assertFalse(a.isLiked)
        assertEquals(listOf("Android", "Kotlin"), db.backupDao().pageTags(listOf(a.id)).map { it.value })
        val collections = db.backupDao().collections().sortedBy { it.colorIndex }
        assertEquals(listOf("News", "Tidilo"), collections.map { it.title })
        assertEquals(listOf("folder", "folder"), collections.map { it.presetIconId })
        assertEquals(listOf(0, 1), collections.map { it.colorIndex })
        assertEquals(setOf("News"), collectionTitles("https://news.example/a"))
        assertEquals(setOf("Tidilo"), collectionTitles("https://work.example/b"))
        assertEquals(listOf("News", "Tidilo"), result.collections.map { it.title })
        assertTrue(result.collections.all { it.created && it.added == 1 })
        assertEquals(setOf(a.id, bookmark("https://work.example/b").id), db.bookmarkEnrichmentDao().all().mapTo(HashSet()) { it.bookmarkId })
        assertTrue(result.fetchingDetails)
    }

    @Test fun addingTheSameFileTwice_addsNothing(): Unit = runBlocking {
        write(folder("News", link("https://news.example/a")), link("https://loose.example/b"))
        add()
        val bookmarks = db.bookmarkDao().getCount()
        val collections = db.backupDao().collections()

        val second = add()

        assertEquals(0, second.added)
        assertEquals(2, second.existing)
        assertEquals(bookmarks, db.bookmarkDao().getCount())
        assertEquals(collections, db.backupDao().collections())
        assertTrue(second.collections.isEmpty())
        assertFalse(second.hasChanges)
    }

    @Test fun newBookmarksWaitOnlyWhileTaggingIsOn(): Unit = runBlocking {
        suspend fun state(url: String) = db.keywordTaggingDao().find(bookmark(url).id)?.state
        write(link("https://news.example/off"))
        add()
        assertEquals(null, state("https://news.example/off"))

        taggingOn = true
        write(link("https://news.example/off"), link("https://news.example/on"))
        add()
        assertEquals("already in the library", null, state("https://news.example/off"))
        assertEquals(TaggingState.WAITING, state("https://news.example/on"))
        assertEquals("its details are on the way", null, db.keywordTaggingDao().nextWaiting())
        write(link("https://news.example/plain"))
        add(BrowserBookmarkOptions(fetchDetails = false))
        assertEquals(bookmark("https://news.example/plain").id, db.keywordTaggingDao().nextWaiting()?.bookmarkId)
    }

    @Test fun existingBookmark_isUntouched(): Unit = runBlocking {
        val mine = existing("mine", "https://news.example/a")
        db.bookmarkDao().insertOrUpdate(mine)
        write(folder("News", link("https://news.example/a", "From the browser")), "<DD>Browser note")

        add()

        val after = bookmark(mine.url)
        assertEquals(mine.copy(searchTitle = after.searchTitle, searchDescription = after.searchDescription,
            searchUrl = after.searchUrl, domain = after.domain, ogImageKey = after.ogImageKey), after)
        assertEquals(emptySet<String>(), collectionTitles(mine.url))
        assertTrue(db.backupDao().collections().isEmpty())
        assertTrue(db.bookmarkEnrichmentDao().all().isEmpty())

        val reassigned = add(BrowserBookmarkOptions(reassign = true))
        assertEquals(setOf("News"), collectionTitles(mine.url))
        assertEquals("Mine", bookmark(mine.url).title)
        assertEquals(1, reassigned.collections.single().added)
    }

    @Test fun rssArticle_isKeptInTheLibrary(): Unit = runBlocking {
        val article = existing("article", "https://feed.example/a").copy(rssFeedId = "feed")
        db.bookmarkDao().insertAll(listOf(article))
        write(link(article.url, "From the browser"), "<DD>Browser note")

        val result = add()

        assertEquals(1, result.existing)
        val after = bookmark(article.url)
        assertEquals(article.copy(rssFeedId = null, searchTitle = after.searchTitle, searchDescription = after.searchDescription,
            searchUrl = after.searchUrl, domain = after.domain, ogImageKey = after.ogImageKey), after)
    }

    @Test fun existingTitle_reusesOldestCollection(): Unit = runBlocking {
        db.collectionDao().insertAll(listOf(
            CollectionEntity("newer", "News", "", "star", null, 3, createdAt = 20, updatedAt = 20),
            CollectionEntity("older", "News", "", "star", null, 3, createdAt = 10, updatedAt = 10)
        ))
        write(folder("News", link("https://news.example/a")))

        val result = add()

        assertEquals(listOf(BookmarkCollectionCrossRef(bookmark("https://news.example/a").id, "older")),
            db.backupDao().memberships(listOf(bookmark("https://news.example/a").id)))
        assertEquals(2, db.backupDao().collections().size)
        assertFalse(result.collections.single().created)
    }

    @Test fun privateDomain_savesPrivate(): Unit = runBlocking {
        db.domainPolicyDao().upsert(DomainPolicyEntity("secret.example", isPrivate = true))
        write(link("https://secret.example/a"), link("https://open.example/b"), link("https://secret.example:x/broken"))

        val result = add()

        assertTrue(bookmark("https://secret.example/a").isPrivate)
        assertFalse(bookmark("https://open.example/b").isPrivate)
        assertTrue(committedDomains.any { it.domain == "open.example" })
        val problem = result.problems.single()
        assertEquals(RestoreProblemReason.INVALID_URL, problem.reason)
        assertTrue(problem.isPrivate)
    }

    @Test fun uppercaseSchemeOnPrivateDomain_savesPrivate(): Unit = runBlocking {
        db.domainPolicyDao().upsert(DomainPolicyEntity("secret.example", isPrivate = true))
        write(link("HTTPS://secret.example/a"), link("https://WWW.Secret.Example/b"), link("HTTPS://secret.example:x/broken"))

        val result = add()

        for (bookmark in allBookmarks()) {
            assertEquals("secret.example", bookmark.domain)
            assertTrue(bookmark.isPrivate)
        }
        assertEquals(2, allBookmarks().size)
        assertTrue(result.problems.single().isPrivate)
    }

    @Test fun newCollections_keepTheFileFolderOrder(): Unit = runBlocking {
        write(folder("Zeta", link("https://a.example/1")), folder("Alpha", link("https://b.example/2")),
            folder("Mid", link("https://c.example/3")))

        add()

        assertEquals(listOf("Zeta", "Alpha", "Mid"), db.collectionDao().observeCollections(true).first().map { it.collection.title })
    }

    @Test fun longUnreadableLinks_areCutToTheRestoreLimits(): Unit = runBlocking {
        val script = "javascript:" + "x".repeat(5_000)
        val data = "data:text/plain," + "y".repeat(5_000)
        write(link(script, "Tool"), link(data, ""), link("chrome://a", "t".repeat(300)))

        val (named, titleless, longName) = add().problems

        assertEquals("Tool", named.name)
        assertEquals(script.take(2_048), named.url)
        assertEquals(data.take(2_048), titleless.name)
        assertEquals(null, titleless.url)
        assertEquals(200, longName.name?.length)
    }

    @Test fun nonWebLink_isAProblem(): Unit = runBlocking {
        write(link("chrome://settings", "Settings"), link("https://open.example/b"))

        val problem = add().problems.single()

        assertEquals(RestoreProblemReason.NOT_WEB, problem.reason)
        assertEquals("Settings", problem.name)
        assertEquals("chrome://settings", problem.url)
        assertFalse(problem.isPrivate)
    }

    @Test fun sameUrlInTwoFolders_isOneBookmarkInTwoCollections(): Unit = runBlocking {
        write(folder("A", link("https://same.example/x")), folder("B", link("https://same.example/x")))

        assertEquals(1, add().added)

        assertEquals(setOf("A", "B"), collectionTitles("https://same.example/x"))
    }

    @Test fun noCollectionsOption_addsNoMemberships(): Unit = runBlocking {
        write(folder("News", link("https://news.example/a")))

        add(BrowserBookmarkOptions(collections = false, reassign = true))

        assertTrue(db.backupDao().collections().isEmpty())
        assertEquals(emptySet<String>(), collectionTitles("https://news.example/a"))
    }

    @Test fun fetchDetailsOff_queuesNothing(): Unit = runBlocking {
        write(link("https://news.example/a"))

        val result = add(BrowserBookmarkOptions(fetchDetails = false))

        assertTrue(db.bookmarkEnrichmentDao().all().isEmpty())
        assertFalse(result.fetchingDetails)
    }

    @Test fun onlyInTrash_isAddedAsNew(): Unit = runBlocking {
        db.trashDao().insert(TrashedBookmarkEntity("t", "Old", "https://trash.example/a", "", createdAt = 1,
            updatedAt = 1, note = "", isPrivate = false, trashedAt = 1))
        write(link("https://trash.example/a"))

        assertEquals(1, add().added)

        assertNotNull(db.trashDao().getById("t"))
    }

    @Test fun allExistingFolder_createsNoEmptyCollection(): Unit = runBlocking {
        db.bookmarkDao().insertOrUpdate(existing("mine", "https://news.example/a"))
        write(folder("News", link("https://news.example/a")), folder("Fresh", link("https://fresh.example/b")))

        val result = add()

        assertEquals(listOf("Fresh"), db.backupDao().collections().map { it.title })
        assertEquals(listOf("Fresh"), result.collections.map { it.title })
    }

    @Test fun urlSavedAfterInspect_isNotAddedTwice(): Unit = runBlocking {
        write(link("https://news.example/a"))
        val inspected = inspect()
        db.bookmarkDao().insertOrUpdate(existing("mine", "https://news.example/a"))

        val result = adder.write(file, inspected, BrowserBookmarkOptions(), { _, _ -> }, {})

        assertEquals(0, result.added)
        assertEquals(1, allBookmarks().count { it.url == "https://news.example/a" })
    }

    @Test fun collectionCreatedAfterInspect_isReused(): Unit = runBlocking {
        write(folder("News", link("https://news.example/a")))
        val inspected = inspect()
        db.collectionDao().insertAll(listOf(CollectionEntity("mine", "News", "", "star", null, 3, createdAt = 10, updatedAt = 10)))

        adder.write(file, inspected, BrowserBookmarkOptions(), { _, _ -> }, {})

        assertEquals(listOf("mine"), db.backupDao().collections().map { it.id })
        assertEquals(setOf("News"), collectionTitles("https://news.example/a"))
    }

    @Test fun failureAtCommit_leavesDatabaseUnchanged(): Unit = runBlocking {
        db.discoverDao().upsertMeta(DiscoverSnapshotMetaEntity(DiscoverSnapshotMetaEntity.SCOPE_DAILY, 10, 2, true, 5))
        write(folder("News", link("https://news.example/a", extra = "TAGS=\"Android\"")))
        onCommit = { throw CancellationException("Cancelled") }

        try {
            add()
            fail("The write must not commit")
        } catch (_: CancellationException) {
        }

        assertEquals(0, db.bookmarkDao().getCount())
        assertTrue(db.backupDao().collections().isEmpty())
        assertTrue(db.bookmarkEnrichmentDao().all().isEmpty())
        assertFalse(db.discoverDao().meta(DiscoverSnapshotMetaEntity.SCOPE_DAILY, 10)!!.stale)
    }

    @Test fun marksDiscoverStale(): Unit = runBlocking {
        db.discoverDao().upsertMeta(DiscoverSnapshotMetaEntity(DiscoverSnapshotMetaEntity.SCOPE_DAILY, 10, 2, true, 5))
        write(link("https://news.example/a"))

        add()

        assertTrue(db.discoverDao().meta(DiscoverSnapshotMetaEntity.SCOPE_DAILY, 10)!!.stale)
    }

    @Test fun inspect_countsNewExistingReassignableAndProblems(): Unit = runBlocking {
        db.bookmarkDao().insertOrUpdate(existing("mine", "https://news.example/a"))
        db.bookmarkDao().insertOrUpdate(existing("loose", "https://loose.example/c"))
        write(folder("News", link("https://news.example/a"), link("https://news.example/b")), link("https://loose.example/c"),
            link("javascript:void(0)"))

        assertEquals(BrowserBookmarkPreview(bookmarks = 3, folders = 1, newBookmarks = 1, existingBookmarks = 2,
            reassignable = 1, problems = 1), inspect().preview)
        assertEquals(0, db.bookmarkDao().getCount() - 2)
    }

    @Test fun notABookmarkFile_throwsNotBookmarks(): Unit = runBlocking {
        file.writeText("<html><body><a href=\"https://news.example\">x</a></body></html>")

        try {
            inspect()
            fail("A plain page is no bookmark file")
        } catch (e: BackupFormatException) {
            assertEquals(RestoreFailure.NOT_BOOKMARKS, e.reason)
        }
    }
}
