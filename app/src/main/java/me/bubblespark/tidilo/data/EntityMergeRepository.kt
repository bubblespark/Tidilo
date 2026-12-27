package me.bubblespark.tidilo.data

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.data.db.AliasRow
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.DismissalRow
import me.bubblespark.tidilo.data.db.EntityAliasEntity
import me.bubblespark.tidilo.data.db.EntityCandidateEntity
import me.bubblespark.tidilo.data.db.EntityMergeDismissalEntity
import me.bubblespark.tidilo.data.db.EntityRewrite
import me.bubblespark.tidilo.data.db.KeywordRow
import me.bubblespark.tidilo.data.db.RediscoveryTopicMuteEntity
import me.bubblespark.tidilo.data.discover.DiscoverRepository
import me.bubblespark.tidilo.data.discover.TopicAxis

/** What a merge changed, kept in memory so one Undo can revert it. No merge history is persisted. */
data class MergeUndo(
    val fromKey: String,
    val toKey: String,
    val fromValue: String,
    val toValue: String,
    val rewrites: List<EntityRewrite>,
    /** bookmarkId -> its candidates before and after the merge. */
    val candidates: Map<String, Pair<List<EntityCandidateEntity>, List<EntityCandidateEntity>>>,
    /** Whole tables before and right after the merge; Undo applies only while all three still equal [after]. */
    val before: MergeTables,
    val after: MergeTables
)

/**
 * The alias, topic mute, and dismissal tables, compared whole (every column) so a superseded Undo is detected
 * however it was superseded. Restoring [MergeTables] that held before a merge keeps aliases one hop.
 */
data class MergeTables(
    val aliases: List<EntityAliasEntity>,
    val mutes: Set<RediscoveryTopicMuteEntity>,
    val dismissals: List<EntityMergeDismissalEntity>
)

/**
 * One bookmark's candidates after a merge: [fromKey] becomes [toValue], or goes where the bookmark has [toKey] as a keyword
 * ([owned]) or as a candidate of the same source. Two names of the model become one with the higher percentage.
 */
internal fun mergeCandidates(
    before: List<EntityCandidateEntity>, owned: Set<String>, fromKey: String, toKey: String, toValue: String
): List<EntityCandidateEntity> = before.mapNotNull { row ->
    val target = before.firstOrNull { it.source == row.source && it.skeletonKey == toKey }
    when (row.skeletonKey) {
        fromKey -> if (toKey in owned || target != null) null else row.copy(value = toValue, skeletonKey = toKey)
        toKey -> row.copy(percentage = before.filter { it.source == row.source && (it.skeletonKey == fromKey || it.skeletonKey == toKey) }
            .mapNotNull { it.percentage }.maxOrNull())
        else -> row
    }
}.mapIndexed { position, row -> row.copy(position = position) }

/**
 * Merge suggestions, merges, Undo, aliases, and dismissals. Merge and Undo each run in one transaction under
 * Discover's snapshot lock, then ask Discover to recompute; a failed recompute leaves the stale mark for the next refresh.
 */
class EntityMergeRepository internal constructor(
    private val database: AppDatabase,
    private val transactionRunner: TransactionRunner,
    private val snapshotLock: suspend (suspend () -> Unit) -> Unit,
    private val recompute: suspend () -> Unit,
    private val extractor: EntityCandidateExtractor,
    private val nowMillis: () -> Long,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default
) {
    private val dao = database.entityMergeDao()
    private val bookmarks = database.bookmarkDao()
    private val candidateDao = database.entityCandidateDao()
    private val discoverDao = database.discoverDao()

    private val cacheLock = Mutex()
    private var cacheVocabulary: Set<String> = emptySet()
    // bookmarkId -> ((updatedAt, description), mentioned vocabulary keys); valid while the vocabulary only shrinks.
    // The description is part of the key because a page details fill writes it without a new updatedAt.
    private val mentionCache = HashMap<String, Pair<Pair<Long, String>, Set<String>>>()

    suspend fun suggestions(showPrivate: Boolean): List<MergeSuggestion> {
        val (entries, texts, aliases, dismissed) = withContext(Dispatchers.IO) {
            transactionRunner.run {
                Inputs(dao.vocabulary(), dao.evidenceTexts(), dao.allAliases(), dao.dismissedPairs())
            }
        }
        return withContext(computeDispatcher) {
            val evidence = evidence(entries, texts)
            mergeSuggestions(entries, evidence, aliases.mapTo(HashSet()) { it.fromKey },
                dismissed.mapTo(HashSet()) { it.firstKey to it.secondKey }, showPrivate)
        }
    }

    private data class Inputs(
        val entries: List<VocabularyEntry>,
        val texts: List<me.bubblespark.tidilo.data.db.EvidenceText>,
        val aliases: List<EntityAliasEntity>,
        val dismissed: List<EntityMergeDismissalEntity>
    )

    private suspend fun evidence(entries: List<VocabularyEntry>, texts: List<me.bubblespark.tidilo.data.db.EvidenceText>): List<EvidenceBookmark> =
        cacheLock.withLock {
            val vocabulary = entries.mapTo(HashSet()) { it.key }
            if (!cacheVocabulary.containsAll(vocabulary)) mentionCache.clear()
            cacheVocabulary = vocabulary
            val index by lazy { VocabularyIndex(vocabulary) }
            val keysById = entries.groupBy({ it.bookmarkId }, { it.key }).mapValues { it.value.toSet() }
            val live = texts.mapTo(HashSet()) { it.id }
            mentionCache.keys.retainAll(live)
            texts.map { text ->
                val key = text.updatedAt to text.description
                val cached = mentionCache[text.id]?.takeIf { it.first == key }?.second
                val mentioned = cached?.filterTo(HashSet()) { it in vocabulary }
                    ?: mentionedKeys(extractor, text.title, text.description, text.url, index)
                mentionCache[text.id] = key to mentioned
                EvidenceBookmark(text.id, text.isPrivate, keysById[text.id].orEmpty(), mentioned)
            }
        }

    fun keywords(showPrivate: Boolean): Flow<List<KeywordRow>> = dao.observeKeywords(showPrivate)
    fun aliases(showPrivate: Boolean): Flow<List<AliasRow>> = dao.observeAliases(showPrivate)
    fun dismissals(showPrivate: Boolean): Flow<List<DismissalRow>> = dao.observeDismissals(showPrivate)

    /**
     * Merges [fromKey] into [toKey]; [fromValue] is the spelling shown when the user confirmed, used if the source
     * lost every holder since. Returns null, changing nothing, when no active bookmark holds [toKey] and it is not
     * the source of an alias (a reverse merge).
     */
    suspend fun merge(fromKey: String, fromValue: String, toKey: String): MergeUndo? = withContext(NonCancellable + Dispatchers.IO) {
        require(fromKey.isNotEmpty() && fromKey != toKey) { "A merge needs two different keys" }
        var undo: MergeUndo? = null
        snapshotLock { undo = transactionRunner.run { mergeInTransaction(fromKey, fromValue, toKey) } }
        if (undo != null) recomputeDiscover()
        undo
    }

    private suspend fun mergeInTransaction(fromKey: String, fromValue: String, toKey: String): MergeUndo? {
        val reverse = dao.alias(toKey)
        // A reverse merge targets a key the earlier merge emptied; its alias row still knows the spelling.
        val toValue = bookmarks.canonicalEntityValue(toKey) ?: reverse?.fromValue ?: return null
        val tablesBefore = tables()
        val holders = candidateDao.entityPrivacy(fromKey)
        val replaced = dao.alias(fromKey)
        // A source with no holder left keeps what its existing alias captured, so a Private-only spelling stays hidden.
        val sourceValue = bookmarks.canonicalEntityValue(fromKey) ?: replaced?.fromValue ?: fromValue
        val privateOnly = if (holders.isEmpty()) replaced?.fromPrivateOnly ?: false else holders.all { it }
        val now = nowMillis()
        val rewrites = bookmarks.rewriteEntityKey(fromKey, toValue, now)

        if (reverse != null) dao.deleteAlias(toKey)
        dao.repoint(fromKey, toKey, toValue)
        dao.upsertAlias(EntityAliasEntity(fromKey, sourceValue, privateOnly, toKey, toValue, now))

        val candidates = mutableMapOf<String, Pair<List<EntityCandidateEntity>, List<EntityCandidateEntity>>>()
        for (id in candidateDao.bookmarksWithKey(fromKey)) {
            val before = candidateDao.forBookmark(id)
            val owned = bookmarks.getBookmarkById(id)?.entities.orEmpty().mapTo(HashSet(), ::entitySkeletonKey)
            val after = mergeCandidates(before, owned, fromKey, toKey, toValue)
            candidateDao.deleteForBookmark(id)
            if (after.isNotEmpty()) candidateDao.insertAll(after)
            candidates[id] = before to after
        }

        val entity = TopicAxis.ENTITY.code
        if (discoverDao.hasMute(entity, fromKey)) {
            discoverDao.insertMute(RediscoveryTopicMuteEntity(entity, toKey))
            discoverDao.deleteMute(entity, fromKey)
        }

        dao.deleteDismissalsMentioning(fromKey)
        discoverDao.markAllStale()
        return MergeUndo(fromKey, toKey, sourceValue, toValue, rewrites, candidates, tablesBefore, tables())
    }

    private suspend fun tables() = MergeTables(dao.allAliases(), discoverDao.mutes().toSet(), dao.dismissedPairs())

    /**
     * Reverts [undo]; bookmarks and candidates changed since the merge keep their changes. Returns false, changing
     * nothing, unless the alias, mute, and dismissal tables still equal their state right after the merge, so a
     * superseded Undo can never leave a multi-hop chain. The check and the restore share one transaction under the lock.
     */
    suspend fun undo(undo: MergeUndo): Boolean = withContext(NonCancellable + Dispatchers.IO) {
        var applied = false
        snapshotLock {
            applied = transactionRunner.run {
                if (tables() != undo.after) return@run false
                dao.deleteAllAliases()
                if (undo.before.aliases.isNotEmpty()) dao.upsertAliases(undo.before.aliases)
                discoverDao.clearMutes()
                if (undo.before.mutes.isNotEmpty()) discoverDao.insertMutes(undo.before.mutes.toList())
                dao.deleteAllDismissals()
                if (undo.before.dismissals.isNotEmpty()) dao.insertDismissals(undo.before.dismissals)
                bookmarks.restoreEntities(undo.rewrites, nowMillis())
                for ((id, change) in undo.candidates) {
                    val (before, after) = change
                    if (bookmarks.getBookmarkById(id) == null || candidateDao.forBookmark(id) != after) continue
                    candidateDao.deleteForBookmark(id)
                    if (before.isNotEmpty()) candidateDao.insertAll(before)
                }
                discoverDao.markAllStale()
                true
            }
        }
        if (applied) recomputeDiscover()
        applied
    }

    suspend fun titlesFor(key: String, showPrivate: Boolean, limit: Int): List<String> =
        withContext(Dispatchers.IO) { dao.titlesFor(key, showPrivate, limit) }

    /** Stops future resolution of [fromKey]; stored entities stay as they are. */
    suspend fun deleteAlias(fromKey: String) = withContext(Dispatchers.IO) { dao.deleteAlias(fromKey) }

    suspend fun dismiss(a: String, b: String, reason: String) {
        withContext(Dispatchers.IO) {
            dao.insertDismissals(listOf(EntityMergeDismissalEntity.of(a, b, reason, nowMillis())))
        }
    }

    suspend fun restoreDismissal(firstKey: String, secondKey: String) = withContext(Dispatchers.IO) {
        dao.deleteDismissal(firstKey, secondKey)
    }

    private suspend fun recomputeDiscover() {
        try {
            recompute()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val _ = runCatching { Log.w(TAG, "Discover recompute failed; the stale mark retries it on the next refresh", e) }
        }
    }

    companion object {
        private const val TAG = "EntityMergeRepository"

        @Volatile private var INSTANCE: EntityMergeRepository? = null

        /** Process-wide, so the mention cache survives screen visits. */
        fun getInstance(context: Context): EntityMergeRepository = INSTANCE ?: synchronized(this) {
            INSTANCE ?: create(context.applicationContext).also { INSTANCE = it }
        }

        private fun create(context: Context): EntityMergeRepository {
            val database = AppDatabase.getInstance(context)
            val discover = DiscoverRepository.getInstance(context)
            return EntityMergeRepository(
                database = database,
                transactionRunner = object : TransactionRunner {
                    override suspend fun <R> run(block: suspend () -> R): R = database.withTransaction { block() }
                },
                snapshotLock = { block -> discover.withSnapshotLock { block() } },
                recompute = discover::recomputeToday,
                extractor = EntityCandidateExtractor.default(),
                nowMillis = System::currentTimeMillis
            )
        }
    }
}
