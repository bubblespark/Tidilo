package me.bubblespark.tidilo.data.db

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.data.entitySkeletonKey
import me.bubblespark.tidilo.data.DomainPolicyStore
import me.bubblespark.tidilo.data.VocabularyHealth
import me.bubblespark.tidilo.data.debug.VerificationLibraryLoadResult
import me.bubblespark.tidilo.data.debug.VerificationLibraryLoader
import me.bubblespark.tidilo.data.debug.VerificationLibraryParser
import me.bubblespark.tidilo.data.discover.DiscoverRepository
import me.bubblespark.tidilo.data.discover.discoverDay
import me.bubblespark.tidilo.data.discover.weekStartDay
import me.bubblespark.tidilo.data.observeVocabularyHealth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VocabularyHealthAndVerificationLoaderTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val tokyo = ZoneId.of("Asia/Tokyo")
    private val now = LocalDateTime.of(2026, 11, 23, 12, 0).atZone(tokyo).toInstant().toEpochMilli()

    private fun memory() = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()

    private fun bookmark(
        id: String,
        entities: List<String> = emptyList(),
        isPrivate: Boolean = false
    ) = BookmarkEntity(
        id = id,
        title = id,
        url = "https://fixture.invalid/$id",
        description = "",
        entities = entities,
        createdAt = now,
        updatedAt = now,
        isPrivate = isPrivate
    )

    @Test
    fun vocabularyHealthComputesSharesBoundariesAndPrivateFiltering() = runBlocking {
        val db = memory()
        try {
            val privateVisible = MutableStateFlow(true)
            val healthFlow = observeVocabularyHealth(db.discoverDao(), privateVisible)

            assertEquals(VocabularyHealth(0, 0, 0, 0, 0, 0), healthFlow.first())

            // df=1: SoloPublic, PrivateOnly; df=2: SharedWithPrivate (1 public + 1 private), PairEntity (2 public);
            // df=5: FiveEntity; df=6: SixEntity.
            val seed = listOf(
                bookmark("empty"),
                bookmark("one", listOf("SoloPublic")),
                bookmark("p1", listOf("PairEntity", "SharedWithPrivate", "FiveEntity", "SixEntity")),
                bookmark("p2", listOf("PairEntity", "FiveEntity", "SixEntity")),
                bookmark("p3", listOf("FiveEntity", "SixEntity")),
                bookmark("p4", listOf("FiveEntity", "SixEntity")),
                bookmark("p5", listOf("FiveEntity", "SixEntity")),
                bookmark("p6", listOf("SixEntity")),
                bookmark("priv", listOf("PrivateOnly", "SharedWithPrivate"), isPrivate = true)
            )
            db.bookmarkDao().insertAll(seed)

            // With Private visible: 9 bookmarks (8 >=1 entity, 6 >=2 entities);
            // 6 entities: SoloPublic(1), PrivateOnly(1), PairEntity(2), SharedWithPrivate(2), FiveEntity(5), SixEntity(6)
            assertEquals(
                VocabularyHealth(
                    totalBookmarks = 9,
                    bookmarksWithAtLeast1Entity = 8,
                    bookmarksWithAtLeast2Entities = 6,
                    totalEntities = 6,
                    connectionsPoolEntities = 3,
                    singletonEntities = 2
                ),
                healthFlow.first()
            )

            // With Private hidden: 8 bookmarks (7 >=1 entity, 5 >=2 entities);
            // 5 entities: SoloPublic(1), SharedWithPrivate(1), PairEntity(2), FiveEntity(5), SixEntity(6)
            privateVisible.value = false
            assertEquals(
                VocabularyHealth(
                    totalBookmarks = 8,
                    bookmarksWithAtLeast1Entity = 7,
                    bookmarksWithAtLeast2Entities = 5,
                    totalEntities = 5,
                    connectionsPoolEntities = 2,
                    singletonEntities = 2
                ),
                healthFlow.first()
            )

            // Updating an existing bookmark updates metrics reactively
            db.bookmarkDao().updateTagAndPrivate("empty", null, null, listOf("PairEntity", "NewSolo"), false, now + 1)
            assertEquals(
                VocabularyHealth(
                    totalBookmarks = 8,
                    bookmarksWithAtLeast1Entity = 8,
                    bookmarksWithAtLeast2Entities = 6,
                    totalEntities = 6,
                    connectionsPoolEntities = 2,
                    singletonEntities = 3
                ),
                healthFlow.first()
            )
        } finally {
            db.close()
        }
    }

    @Test
    fun verificationLoaderLoadsEmptyLibraryClearsStaleDiscoverAndRefusesNonEmpty() = runBlocking {
        val db = memory()
        try {
            // Simulate opening Discover on an empty library beforehand
            val privateVisible = MutableStateFlow(true)
            val repo = DiscoverRepository(db, nowMillis = { now }, zone = { tokyo }, privateVisible = privateVisible)
            val emptySnapshot = repo.observeSnapshot().first()
            assertEquals(0, emptySnapshot.libraryCount)

            val appDomainDao = AppDatabase.getInstance(context).domainPolicyDao()
            val appDomainsBefore = appDomainDao.getAll()

            val result = VerificationLibraryLoader.loadFromAssets(context, db, now, tokyo)
            assertTrue("Expected Loaded, got $result", result is VerificationLibraryLoadResult.Loaded)
            val loaded = result as VerificationLibraryLoadResult.Loaded
            assertEquals(300, loaded.bookmarkCount)
            assertEquals(300, db.bookmarkDao().getCount())
            assertTrue(loaded.collectionCount >= 5)
            assertTrue(loaded.eventCount >= 100)

            assertEquals(appDomainsBefore, appDomainDao.getAll())

            val domainStore = DomainPolicyStore(db)
            domainStore.awaitReady()
            val assetJson = context.assets.open(VerificationLibraryLoader.ASSET_NAME).bufferedReader().use { it.readText() }
            val parsedDomains = VerificationLibraryParser.parse(assetJson, now, tokyo).domains
            assertEquals(28, parsedDomains.size)
            for (entry in parsedDomains) {
                assertEquals(entry.siteName, domainStore.getDisplayName(entry.domain))
                assertTrue(domainStore.getDisplayName(entry.domain) != entry.domain)
            }

            // otd_01 pageTags [kotlin, multiplatform, mobile]: kotlin is already an entity, the rest are promoted or stay candidates
            val otd01 = db.bookmarkDao().getBookmarkById("otd_01")!!.entities
            val otd01Candidates = db.entityCandidateDao().forBookmark("otd_01").map { it.value }
            assertEquals(listOf("Kotlin", "Android"), otd01.take(2))
            assertEquals(setOf("multiplatform", "mobile"), (otd01.drop(2) + otd01Candidates).map(::entitySkeletonKey).toSet())

            // Discover recomputes cleanly now that stale meta was cleared
            val snapshot = repo.observeSnapshot().first()
            assertEquals(300, snapshot.libraryCount)
            assertNotNull(snapshot.hero)
            assertEquals(3, snapshot.onThisDay.size)
            assertEquals(5, snapshot.sleepingGems.size)
            assertTrue(snapshot.rising.isNotEmpty())
            assertNotNull(snapshot.connection)
            assertTrue(snapshot.map.isNotEmpty())
            assertTrue(
                "Generic page tag 'engineering' must not appear in Your map: ${snapshot.map.map { it.entity }}",
                snapshot.map.none { it.skeletonKey == "engineering" }
            )
            assertTrue(db.entityCandidateDao().entityPrivacy("engineering").isEmpty())
            assertTrue(db.entityCandidateDao().bookmarksWithKey("engineering").isEmpty())
            assertTrue(db.entityCandidateDao().bookmarksWithKey("types").isEmpty())

            // Refuses non-empty library and leaves existing rows untouched
            val second = VerificationLibraryLoader.loadFromAssets(context, db, now, tokyo)
            assertEquals(VerificationLibraryLoadResult.LibraryNotEmpty, second)
            assertEquals(300, db.bookmarkDao().getCount())
        } finally {
            db.close()
        }
    }

    @Test
    fun recomputeTodayOverridesStaleMetaFromOverlappingDiscoverRefresh() = runBlocking {
        val db = memory()
        try {
            val privateVisible = MutableStateFlow(true)
            val repo = DiscoverRepository(db, nowMillis = { now }, zone = { tokyo }, privateVisible = privateVisible)

            val result = VerificationLibraryLoader.loadFromAssets(context, db, now, tokyo)
            assertTrue(result is VerificationLibraryLoadResult.Loaded)

            // Simulate an in-flight ensureToday() that read empty before load and wrote empty meta afterwards
            val day = discoverDay(now, tokyo)
            val week = weekStartDay(day)
            db.discoverDao().upsertMeta(DiscoverSnapshotMetaEntity(DiscoverSnapshotMetaEntity.SCOPE_DAILY, day, 0, true, now))
            db.discoverDao().upsertMeta(DiscoverSnapshotMetaEntity(DiscoverSnapshotMetaEntity.SCOPE_WEEKLY_MAP, week, 0, true, now))

            repo.recomputeToday()
            val snapshot = repo.observeSnapshot().first()
            assertEquals(300, snapshot.libraryCount)
            assertNotNull(snapshot.hero)
            assertEquals(3, snapshot.onThisDay.size)
            assertEquals(5, snapshot.sleepingGems.size)
            assertTrue(snapshot.rising.isNotEmpty())
            assertNotNull(snapshot.connection)
            assertTrue(snapshot.map.isNotEmpty())
            assertTrue(
                "Generic page tag 'engineering' must not appear in Your map: ${snapshot.map.map { it.entity }}",
                snapshot.map.none { it.skeletonKey == "engineering" }
            )
            assertTrue(db.entityCandidateDao().entityPrivacy("engineering").isEmpty())
            assertTrue(db.entityCandidateDao().bookmarksWithKey("engineering").isEmpty())
            assertTrue(db.entityCandidateDao().bookmarksWithKey("types").isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun verificationLoaderRefusesLibraryWithCollectionsAndReloadAfterBookmarkDeletion() = runBlocking {
        val db = memory()
        try {
            db.collectionDao().insert(CollectionEntity("user_c", "User Collection", "", "folder", null, 0, now, now))
            val withCollectionOnly = VerificationLibraryLoader.loadFromAssets(context, db, now, tokyo)
            assertEquals(VerificationLibraryLoadResult.LibraryNotEmpty, withCollectionOnly)
            assertEquals(0, db.bookmarkDao().getCount())
            assertEquals(1, db.collectionDao().getCount())
        } finally {
            db.close()
        }

        val db2 = memory()
        try {
            val first = VerificationLibraryLoader.loadFromAssets(context, db2, now, tokyo)
            assertTrue(first is VerificationLibraryLoadResult.Loaded)
            db2.bookmarkDao().deleteAll()
            assertEquals(0, db2.bookmarkDao().getCount())
            assertTrue(db2.collectionDao().getCount() > 0)

            val reload = VerificationLibraryLoader.loadFromAssets(context, db2, now, tokyo)
            assertEquals(VerificationLibraryLoadResult.LibraryNotEmpty, reload)
        } finally {
            db2.close()
        }
    }
}
