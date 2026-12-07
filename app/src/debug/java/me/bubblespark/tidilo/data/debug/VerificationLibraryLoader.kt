package me.bubblespark.tidilo.data.debug

import android.content.Context
import androidx.room.withTransaction
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.data.EntityCandidateStore
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.selectPageTags
import me.bubblespark.tidilo.parser.PageTagSource
import me.bubblespark.tidilo.data.db.DomainPolicyEntity

sealed interface VerificationLibraryLoadResult {
    data class Loaded(
        val bookmarkCount: Int,
        val collectionCount: Int,
        val eventCount: Int
    ) : VerificationLibraryLoadResult

    data object LibraryNotEmpty : VerificationLibraryLoadResult

    data class Failed(val message: String) : VerificationLibraryLoadResult
}

/**
 * Loads the bundled debug verification library asset into an empty Room library without network calls.
 */
object VerificationLibraryLoader {
    internal const val ASSET_NAME = "verification_library.json"
    private const val CHUNK_SIZE = 500

    suspend fun loadFromAssets(
        context: Context,
        database: AppDatabase,
        nowMillis: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault()
    ): VerificationLibraryLoadResult = withContext(Dispatchers.IO) {
        val json = try {
            context.assets.open(ASSET_NAME).bufferedReader().use { it.readText() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return@withContext VerificationLibraryLoadResult.Failed(error.message ?: "Failed to read asset")
        }
        loadJson(json, database, nowMillis, zone)
    }

    suspend fun loadJson(
        json: String,
        database: AppDatabase,
        nowMillis: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault()
    ): VerificationLibraryLoadResult = withContext(Dispatchers.IO) {
        try {
            val parsed = VerificationLibraryParser.parse(json, nowMillis, zone)
            database.withTransaction {
                val bookmarkDao = database.bookmarkDao()
                val collectionDao = database.collectionDao()
                if (bookmarkDao.getCount() > 0 || collectionDao.getCount() > 0) {
                    return@withTransaction VerificationLibraryLoadResult.LibraryNotEmpty
                }
                bookmarkDao.insertAll(parsed.bookmarks)
                // Page tags take the Direct save pipeline: each listed tag is one whole source.
                val candidates = EntityCandidateStore(database, clock = { nowMillis })
                for ((id, tags) in parsed.pageTagsByBookmarkId) {
                    candidates.collect(id, selectPageTags(tags.map { PageTagSource(it, delimited = false) }))
                }
                if (parsed.collections.isNotEmpty()) {
                    collectionDao.insertAll(parsed.collections)
                }
                if (parsed.collectionRefs.isNotEmpty()) {
                    parsed.collectionRefs.chunked(CHUNK_SIZE).forEach { chunk ->
                        collectionDao.insertMemberships(chunk)
                    }
                }
                val engagementDao = database.engagementDao()
                if (parsed.events.isNotEmpty()) {
                    parsed.events.chunked(CHUNK_SIZE).forEach { chunk ->
                        engagementDao.insertAll(chunk)
                    }
                }
                if (parsed.domains.isNotEmpty()) {
                    val domainPolicyDao = database.domainPolicyDao()
                    val existingByDomain = domainPolicyDao.getAll().associateBy { it.domain }
                    val entities = parsed.domains.map { entry ->
                        val existing = existingByDomain[entry.domain]
                        if (existing == null) {
                            DomainPolicyEntity(entry.domain, entry.isPrivate, entry.siteName)
                        } else {
                            existing.copy(displayName = existing.displayName.ifBlank { entry.siteName })
                        }
                    }
                    entities.chunked(CHUNK_SIZE).forEach { chunk ->
                        domainPolicyDao.upsertAll(chunk)
                    }
                }
                val discoverDao = database.discoverDao()
                discoverDao.clearSnapshot()
                discoverDao.clearMap()
                discoverDao.clearMeta()
                VerificationLibraryLoadResult.Loaded(
                    bookmarkCount = parsed.bookmarks.size,
                    collectionCount = parsed.collections.size,
                    eventCount = parsed.events.size
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            VerificationLibraryLoadResult.Failed(error.message ?: "Failed to load verification library")
        }
    }
}
