package me.bubblespark.tidilo.data.db

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.data.EntityCandidateExtractor
import me.bubblespark.tidilo.data.EntityMergeRepository
import me.bubblespark.tidilo.data.StandardTextSegmenter
import me.bubblespark.tidilo.data.TransactionRunner
import me.bubblespark.tidilo.data.discover.TopicAxis
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class EntityMergeRoomTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var db: AppDatabase
    private lateinit var repo: EntityMergeRepository
    private var recomputes = 0
    private var failRecompute = false

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        repo = EntityMergeRepository(
            database = db,
            transactionRunner = object : TransactionRunner {
                override suspend fun <R> run(block: suspend () -> R): R = db.withTransaction { block() }
            },
            snapshotLock = { it() },
            recompute = { recomputes++; if (failRecompute) error("recompute failed") },
            extractor = EntityCandidateExtractor(StandardTextSegmenter()),
            nowMillis = { 100 }
        )
    }

    @After fun tearDown() = db.close()

    private fun row(id: String, vararg entities: String, isPrivate: Boolean = false, domain: String = "x.example") = BookmarkEntity(
        id, id, "https://$domain/$id", "", entities = entities.toList(), createdAt = 1, updatedAt = 1, isPrivate = isPrivate
    )

    private fun seed(vararg rows: BookmarkEntity) = runBlocking { db.bookmarkDao().insertAll(rows.toList()) }
    private suspend fun entities(id: String) = db.bookmarkDao().getBookmarkById(id)!!.entities
    private suspend fun aliases() = db.entityMergeDao().allAliases().associate { it.fromKey to it.toKey }
    private suspend fun candidates(id: String) = db.entityCandidateDao().forBookmark(id).map { it.value }
    private fun alias(from: String, fromValue: String, to: String, toValue: String, privateOnly: Boolean = false) =
        EntityAliasEntity(from, fromValue, privateOnly, to, toValue, 1)

    private suspend fun assertNoCycle() {
        val rows = db.entityMergeDao().allAliases()
        assertTrue(rows.none { row -> rows.any { it.fromKey == row.toKey } })
    }

    @Test fun mergeRewritesAllBookmarksIncludingHiddenPrivate() = runBlocking {
        seed(row("a", "Coroutine", "Kotlin"), row("b", "Coroutines"), row("p", "Coroutine", isPrivate = true))
        assertNotNull(repo.merge("coroutine", "Coroutine", "coroutines"))
        assertEquals(listOf("Coroutines", "Kotlin"), entities("a"))
        assertEquals(listOf("Coroutines"), entities("p"))
        assertEquals(mapOf("coroutine" to "coroutines"), aliases())
        assertEquals(1, recomputes)
    }

    @Test fun vocabularyRanksByFrequency() = runBlocking {
        seed(row("a", "Kotlin", "Android"), row("b", "Kotlin", "Rust"), row("c", "Kotlin", "Android"))
        assertEquals(listOf("Kotlin", "Android", "Rust"), db.entityMergeDao().entitiesByFrequency(showPrivate = false))
    }

    @Test fun vocabularyExcludesPrivateOnlyEntitiesWhenHidden() = runBlocking {
        seed(row("public", "Shared"), row("p", "Secret", "Shared", isPrivate = true))
        assertEquals(listOf("Shared"), db.entityMergeDao().entitiesByFrequency(showPrivate = false))
        assertEquals(listOf("Shared", "Secret"), db.entityMergeDao().entitiesByFrequency(showPrivate = true))
    }

    @Test fun mergeRecordsSourceSpellingAndPrivacy() = runBlocking {
        seed(row("a", "Google"), row("p", "Google LLC", isPrivate = true), row("q", "Container", isPrivate = true),
            row("r", "Container"), row("s", "Containers"))
        repo.merge("googlellc", "shown", "google")
        repo.merge("container", "Container", "containers")
        val rows = db.entityMergeDao().allAliases().associateBy { it.fromKey }
        assertEquals("Google LLC", rows.getValue("googlellc").fromValue)
        assertTrue(rows.getValue("googlellc").fromPrivateOnly)
        assertFalse(rows.getValue("container").fromPrivateOnly)
    }

    @Test fun missingTargetChangesNothing() = runBlocking {
        seed(row("a", "Coroutine"))
        assertNull(repo.merge("coroutine", "Coroutine", "coroutines"))
        assertEquals(listOf("Coroutine"), entities("a"))
        assertTrue(aliases().isEmpty())
        assertEquals(0, recomputes)
    }

    @Test fun mergeInsertsAliasAndRepointsChains() = runBlocking {
        seed(row("a", "Coroutine"), row("b", "Coroutines"))
        db.entityMergeDao().upsertAlias(alias("korutin", "コルーチン", "coroutine", "Coroutine", privateOnly = true))
        repo.merge("coroutine", "Coroutine", "coroutines")
        assertEquals(mapOf("korutin" to "coroutines", "coroutine" to "coroutines"), aliases())
        val chained = db.entityMergeDao().alias("korutin")!!
        assertEquals("コルーチン", chained.fromValue)
        assertTrue(chained.fromPrivateOnly)
        assertEquals("Coroutines", chained.toValue)
        assertNoCycle()
    }

    @Test fun chainedMergeRepointsToFinalTarget() = runBlocking {
        seed(row("a", "Compose"), row("b", "Jetpack Compose"), row("c", "Jetpack Compose UI"))
        repo.merge("compose", "Compose", "jetpackcompose")
        repo.merge("jetpackcompose", "Jetpack Compose", "jetpackcomposeui")
        assertEquals(mapOf("compose" to "jetpackcomposeui", "jetpackcompose" to "jetpackcomposeui"), aliases())
        assertEquals("Compose", db.entityMergeDao().alias("compose")!!.fromValue)
        assertEquals(listOf("Jetpack Compose UI"), entities("a"))
        assertNoCycle()
    }

    @Test fun reverseMergeDeletesOldRowAndLeavesNoCycle() = runBlocking {
        seed(row("a", "Coroutine"), row("b", "Coroutines"))
        repo.merge("coroutine", "Coroutine", "coroutines")
        assertNotNull(repo.merge("coroutines", "Coroutines", "coroutine"))
        assertEquals(mapOf("coroutines" to "coroutine"), aliases())
        assertEquals(listOf("Coroutine"), entities("a"))
        assertEquals(listOf("Coroutine"), entities("b"))
        assertNoCycle()
    }

    @Test fun mergeRewritesCandidatesAndDropsDuplicates() = runBlocking {
        seed(row("a", "Coroutines"), row("b"), row("c"), row("e"))
        db.entityCandidateDao().insertAll(listOf(
            EntityCandidateEntity("a", 0, "coroutine"),
            EntityCandidateEntity("b", 0, "Rust"), EntityCandidateEntity("b", 1, "coroutine"),
            EntityCandidateEntity("c", 0, "coroutine"), EntityCandidateEntity("c", 1, "coroutines"),
            EntityCandidateEntity("e", 0, "coroutines"),
            EntityCandidateEntity("e", 0, "coroutine", source = CandidateSource.MODEL, percentage = 0.8)
        ))
        db.bookmarkDao().insertOrUpdate(row("d", "Coroutine"))
        repo.merge("coroutine", "Coroutine", "coroutines")
        assertEquals(emptyList<String>(), candidates("a"))
        assertEquals(listOf("Rust", "Coroutines"), candidates("b"))
        assertEquals(listOf("coroutines"), candidates("c"))
        assertEquals("one row per source", listOf(0.8, null), db.entityCandidateDao().forBookmark("e").map { it.percentage })
        assertEquals(setOf("coroutines"), db.entityCandidateDao().forBookmark("e").map { it.skeletonKey }.toSet())
    }

    @Test fun mergeMovesMuteAndMarksMetaStale() = runBlocking {
        seed(row("a", "Coroutine"), row("b", "Coroutines"))
        db.discoverDao().insertMute(RediscoveryTopicMuteEntity(TopicAxis.ENTITY.code, "coroutine"))
        db.discoverDao().upsertMeta(DiscoverSnapshotMetaEntity(DiscoverSnapshotMetaEntity.SCOPE_DAILY, 1, 0, true, 1))
        repo.merge("coroutine", "Coroutine", "coroutines")
        assertEquals(listOf("coroutines"), db.discoverDao().mutes().map { it.key })
        assertTrue(db.discoverDao().meta(DiscoverSnapshotMetaEntity.SCOPE_DAILY, 1)!!.stale)
    }

    @Test fun mergeRollsBackWhenAnyStepFails() = runBlocking {
        seed(row("a", "Coroutine"), row("b", "Coroutines"))
        db.entityCandidateDao().insertAll(listOf(EntityCandidateEntity("b", 0, "coroutine")))
        db.discoverDao().insertMute(RediscoveryTopicMuteEntity(TopicAxis.ENTITY.code, "coroutine"))
        db.entityMergeDao().insertDismissals(listOf(EntityMergeDismissalEntity.of("coroutine", "rust", EntityMergeDismissalEntity.USER, 1)))
        db.discoverDao().upsertMeta(DiscoverSnapshotMetaEntity(DiscoverSnapshotMetaEntity.SCOPE_DAILY, 1, 0, true, 1))
        db.openHelper.writableDatabase.execSQL(
            "CREATE TEMP TRIGGER fail_stale BEFORE UPDATE ON discover_snapshot_meta BEGIN SELECT RAISE(ABORT, 'stale blocked'); END")
        assertTrue(runCatching { repo.merge("coroutine", "Coroutine", "coroutines") }.isFailure)
        assertEquals(listOf("Coroutine"), entities("a"))
        assertTrue(aliases().isEmpty())
        assertEquals(listOf("coroutine"), candidates("b"))
        assertEquals(listOf("coroutine"), db.discoverDao().mutes().map { it.key })
        assertEquals(1, db.entityMergeDao().dismissedPairs().size)
        assertFalse(db.discoverDao().meta(DiscoverSnapshotMetaEntity.SCOPE_DAILY, 1)!!.stale)
        assertEquals(0, recomputes)
    }

    @Test fun recomputeFailureKeepsTheMerge() = runBlocking {
        seed(row("a", "Coroutine"), row("b", "Coroutines"))
        db.discoverDao().upsertMeta(DiscoverSnapshotMetaEntity(DiscoverSnapshotMetaEntity.SCOPE_DAILY, 1, 0, true, 1))
        failRecompute = true
        assertNotNull(repo.merge("coroutine", "Coroutine", "coroutines"))
        assertEquals(1, recomputes)
        assertEquals(mapOf("coroutine" to "coroutines"), aliases())
        assertTrue(db.discoverDao().meta(DiscoverSnapshotMetaEntity.SCOPE_DAILY, 1)!!.stale)
    }

    @Test fun undoRestoresAliasesMutesCandidatesDismissalsAndBookmarks() = runBlocking {
        seed(row("a", "Coroutine", "Kotlin"), row("b", "Coroutines"), row("c"))
        val chain = alias("korutin", "コルーチン", "coroutine", "Coroutine", privateOnly = true)
        db.entityMergeDao().upsertAlias(chain)
        db.entityCandidateDao().insertAll(listOf(EntityCandidateEntity("c", 0, "coroutine")))
        db.discoverDao().insertMute(RediscoveryTopicMuteEntity(TopicAxis.ENTITY.code, "coroutine"))
        val dismissal = EntityMergeDismissalEntity.of("coroutine", "coroutines", EntityMergeDismissalEntity.AI, 1)
        db.entityMergeDao().insertDismissals(listOf(dismissal))
        val undo = repo.merge("coroutine", "Coroutine", "coroutines")!!
        assertTrue(db.entityMergeDao().dismissedPairs().isEmpty())
        assertTrue(repo.undo(undo))
        assertEquals(listOf(chain), db.entityMergeDao().allAliases())
        assertEquals(listOf("Coroutine", "Kotlin"), entities("a"))
        assertEquals(listOf("Coroutines"), entities("b"))
        assertEquals(listOf("coroutine"), candidates("c"))
        assertEquals(listOf("coroutine"), db.discoverDao().mutes().map { it.key })
        assertEquals(listOf(dismissal), db.entityMergeDao().dismissedPairs())
        assertEquals(2, recomputes)
    }

    @Test fun undoRestoresReverseRow() = runBlocking {
        seed(row("a", "Coroutine"), row("b", "Coroutines"))
        repo.merge("coroutine", "Coroutine", "coroutines")
        val first = db.entityMergeDao().allAliases()
        val undo = repo.merge("coroutines", "Coroutines", "coroutine")!!
        repo.undo(undo)
        assertEquals(first, db.entityMergeDao().allAliases())
        assertEquals(listOf("Coroutines"), entities("a"))
    }

    @Test fun undoSkipsBookmarksChangedSinceMerge() = runBlocking {
        seed(row("a", "Coroutine"), row("b", "Coroutine"), row("c", "Coroutines"))
        val undo = repo.merge("coroutine", "Coroutine", "coroutines")!!
        db.bookmarkDao().updateTagAndPrivate("b", null, null, listOf("Coroutines", "Rust"), false, 200)
        repo.undo(undo)
        assertEquals(listOf("Coroutine"), entities("a"))
        assertEquals(listOf("Coroutines", "Rust"), entities("b"))
    }

    @Test fun aliasListHidesPrivateOnlySourcesAndTargets() = runBlocking {
        seed(row("pub", "Google"), row("priv", "Swift", isPrivate = true))
        val dao = db.entityMergeDao()
        dao.upsertAlias(alias("googlellc", "Google LLC", "google", "Google"))
        dao.upsertAlias(alias("hidden", "Hidden Spelling", "google", "Google", privateOnly = true))
        dao.upsertAlias(alias("swiftlang", "Swift Lang", "swift", "Swift"))
        dao.upsertAlias(alias("orphan", "Orphan", "gone", "Gone"))
        assertEquals(listOf("Google LLC", "Orphan"), dao.observeAliases(false).first().map { it.fromValue })
        assertEquals(listOf("Google LLC", "Hidden Spelling", "Orphan", "Swift Lang"), dao.observeAliases(true).first().map { it.fromValue })
        assertEquals("Google LLC" to "Google", dao.observeAliases(false).first().first().let { it.fromValue to it.toValue })
    }

    @Test fun aliasListShowsLiveTargetSpelling() = runBlocking {
        seed(row("a", "kotlin"))
        db.entityMergeDao().upsertAlias(alias("コトリン", "コトリン", "kotlin", "Kotlin"))
        assertEquals("kotlin", db.entityMergeDao().observeAliases(true).first().single().toValue)
        db.bookmarkDao().deleteById("a")
        assertEquals("Kotlin", db.entityMergeDao().observeAliases(true).first().single().toValue)
    }

    @Test fun mergingAnAliasedSourceWithoutHoldersKeepsPrivateOnly() = runBlocking {
        seed(row("p", "Secret", isPrivate = true), row("a", "Alpha"), row("b", "Beta"))
        repo.merge("secret", "Secret", "alpha")
        assertNotNull(repo.merge("secret", "shown", "beta"))
        val row = db.entityMergeDao().alias("secret")!!
        assertEquals("beta", row.toKey)
        assertTrue(row.fromPrivateOnly)
        assertEquals("Secret", row.fromValue)
        assertTrue(db.entityMergeDao().observeAliases(false).first().none { it.fromKey == "secret" })
    }

    @Test fun staleUndoIsIgnoredAndLeavesOneHopAliases() = runBlocking {
        seed(row("x", "Xray"), row("a", "Alpha"), row("b", "Beta"))
        repo.merge("xray", "Xray", "alpha")
        val stale = repo.merge("alpha", "Alpha", "beta")!!
        assertNotNull(repo.merge("beta", "Beta", "xray"))
        val before = db.entityMergeDao().allAliases()
        assertFalse(repo.undo(stale))
        assertEquals(before, db.entityMergeDao().allAliases())
        assertNoCycle()
        assertEquals(listOf("Xray"), entities("a"))
    }

    @Test fun staleUndoAfterLaterMergeIntoTargetIsIgnored() = runBlocking {
        seed(row("a", "Alpha"), row("b", "Beta"), row("y", "Yankee"))
        repo.merge("beta", "Beta", "alpha")
        val stale = repo.merge("alpha", "Alpha", "beta")!!
        repo.merge("yankee", "Yankee", "beta")
        val before = db.entityMergeDao().allAliases()
        assertFalse(repo.undo(stale))
        assertEquals(before, db.entityMergeDao().allAliases())
        assertNoCycle()
    }

    @Test fun staleUndoAfterRestoredTargetWasMergedIsIgnored() = runBlocking {
        seed(row("a", "Alpha"), row("z", "Zulu"), row("w", "Whiskey"), row("b", "Beta"))
        repo.merge("alpha", "Alpha", "zulu")
        // Alpha has no holder left, so this merge replaces its alias alpha -> zulu.
        val stale = repo.merge("alpha", "Alpha", "beta")!!
        repo.merge("zulu", "Zulu", "whiskey")
        val before = db.entityMergeDao().allAliases()
        assertFalse(repo.undo(stale))
        assertEquals(before, db.entityMergeDao().allAliases())
        assertNoCycle()
    }

    @Test fun undoIsIgnoredOnceMutesOrDismissalsChanged() = runBlocking {
        seed(row("a", "Coroutine"), row("b", "Coroutines"), row("r", "Rust"))
        val afterMute = repo.merge("coroutine", "Coroutine", "coroutines")!!
        db.discoverDao().insertMute(RediscoveryTopicMuteEntity(TopicAxis.ENTITY.code, "rust"))
        assertFalse(repo.undo(afterMute))
        repo.deleteAlias("coroutine")
        db.discoverDao().clearMutes()
        db.bookmarkDao().insertOrUpdate(row("c", "Coroutine"))
        val afterDismissal = repo.merge("coroutine", "Coroutine", "coroutines")!!
        repo.dismiss("rust", "coroutines", EntityMergeDismissalEntity.USER)
        assertFalse(repo.undo(afterDismissal))
        assertEquals(listOf("Coroutines"), entities("c"))
    }

    /** Random merges, reverse merges, alias deletes, and Undo (stale ones included) never leave a chain or a cycle. */
    @Test fun randomOperationsKeepAliasesOneHop() = runBlocking {
        val keys = listOf("alpha", "bravo", "charlie", "delta", "echo", "foxtrot")
        seed(*keys.map { row(it, it.replaceFirstChar(Char::uppercase)) }.toTypedArray())
        val random = kotlin.random.Random(457)
        val undos = mutableListOf<me.bubblespark.tidilo.data.MergeUndo>()
        var applied = 0
        var ignored = 0
        repeat(400) { step ->
            when (random.nextInt(4)) {
                0, 1 -> {
                    val from = keys.random(random)
                    val to = (keys - from).random(random)
                    repo.merge(from, from, to)?.let { undos += it }
                }
                2 -> db.entityMergeDao().allAliases().randomOrNull(random)?.let { repo.deleteAlias(it.fromKey) }
                else -> undos.randomOrNull(random)?.let { if (repo.undo(it)) applied++ else ignored++ }
            }
            val rows = db.entityMergeDao().allAliases()
            val sources = rows.mapTo(HashSet()) { it.fromKey }
            assertTrue("step $step: $rows", rows.none { it.toKey in sources || it.toKey == it.fromKey })
        }
        assertTrue("applied=$applied ignored=$ignored", applied > 0 && ignored > 0)
    }

    @Test fun undoAfterAliasDeleteIsIgnored() = runBlocking {
        seed(row("a", "Coroutine"), row("b", "Coroutines"))
        val undo = repo.merge("coroutine", "Coroutine", "coroutines")!!
        repo.deleteAlias("coroutine")
        assertFalse(repo.undo(undo))
        assertEquals(listOf("Coroutines"), entities("a"))
    }

    @Test fun titlesForHidesPrivateAndLimits() = runBlocking {
        seed(row("a", "Kotlin").copy(createdAt = 1), row("b", "Kotlin").copy(createdAt = 3),
            row("c", "Kotlin").copy(createdAt = 2), row("p", "Kotlin", isPrivate = true).copy(createdAt = 4))
        assertEquals(listOf("b", "c"), repo.titlesFor("kotlin", showPrivate = false, limit = 2))
        assertEquals(listOf("p", "b", "c"), repo.titlesFor("kotlin", showPrivate = true, limit = 3))
    }

    @Test fun keywordCountsFollowPrivateVisibility() = runBlocking {
        seed(row("a", "Kotlin"), row("p", "Kotlin", isPrivate = true), row("q", "Swift", isPrivate = true))
        assertEquals(listOf(KeywordRow("kotlin", "Kotlin", 1)), repo.keywords(false).first())
        assertEquals(listOf(KeywordRow("kotlin", "Kotlin", 2), KeywordRow("swift", "Swift", 1)), repo.keywords(true).first())
    }

    @Test fun deleteAliasLeavesEntitiesAsTheyAre() = runBlocking {
        seed(row("a", "Coroutine"), row("b", "Coroutines"))
        repo.merge("coroutine", "Coroutine", "coroutines")
        repo.deleteAlias("coroutine")
        assertTrue(aliases().isEmpty())
        assertEquals(listOf("Coroutines"), entities("a"))
        db.bookmarkDao().updateTagAndPrivate("a", null, null, listOf("Coroutine"), false, 200)
        assertEquals(listOf("Coroutine"), entities("a"))
    }

    @Test fun mergeDeletesDismissalsMentioningSource() = runBlocking {
        seed(row("a", "Coroutine"), row("b", "Coroutines"))
        val dao = db.entityMergeDao()
        dao.insertDismissals(listOf(
            EntityMergeDismissalEntity.of("coroutine", "coroutines", EntityMergeDismissalEntity.USER, 1),
            EntityMergeDismissalEntity.of("coroutine", "rust", EntityMergeDismissalEntity.USER, 1),
            EntityMergeDismissalEntity.of("coroutines", "kotlin", EntityMergeDismissalEntity.AI, 1)
        ))
        // A dismissed pair can still be merged manually.
        assertNotNull(repo.merge("coroutine", "Coroutine", "coroutines"))
        assertEquals(listOf("coroutines" to "kotlin"), dao.dismissedPairs().map { it.firstKey to it.secondKey })
    }

    @Test fun dismissedPairLeavesSuggestionsAndRestoreBringsItBack() = runBlocking {
        seed(row("a", "Coroutine"), row("b", "Coroutines"))
        assertEquals(1, repo.suggestions(true).size)
        repo.dismiss("coroutines", "coroutine", EntityMergeDismissalEntity.USER)
        assertTrue(repo.suggestions(true).isEmpty())
        val dismissed = repo.dismissals(true).first().single()
        assertEquals(listOf("Coroutine", "Coroutines", EntityMergeDismissalEntity.USER),
            listOf(dismissed.firstValue, dismissed.secondValue, dismissed.reason))
        repo.restoreDismissal(dismissed.firstKey, dismissed.secondKey)
        assertEquals(1, repo.suggestions(true).size)
    }

    @Test fun dismissalListHidesKeysWithoutVisibleHolder() = runBlocking {
        seed(row("a", "Coroutine"), row("p", "Coroutines", isPrivate = true))
        repo.dismiss("coroutine", "coroutines", EntityMergeDismissalEntity.USER)
        assertTrue(repo.dismissals(false).first().isEmpty())
        assertEquals(1, repo.dismissals(true).first().size)
    }

    @Test fun descriptionFilledWithoutNewUpdatedAt_countsAsEvidence() = runBlocking {
        seed(row("a", "Coroutine"), row("b", "Coroutine"), row("c", "Coroutines"))
        assertEquals("Coroutine", repo.suggestions(true).single().target.value)

        // A background fill writes the description and keeps updatedAt.
        listOf("a", "b").forEach { id ->
            db.bookmarkDao().insertOrUpdate(db.bookmarkDao().getBookmarkById(id)!!.copy(description = "All about coroutines"))
        }

        assertEquals("Coroutines", repo.suggestions(true).single().target.value)
    }

    @Test fun suggestionsHidePrivateOnlyKeysWhileHidden() = runBlocking {
        seed(row("a", "Coroutine"), row("p", "Coroutines", isPrivate = true))
        assertTrue(repo.suggestions(false).isEmpty())
        assertEquals(1, repo.suggestions(true).size)
    }
}
