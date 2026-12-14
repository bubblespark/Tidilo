package me.bubblespark.tidilo.data

import android.content.Context
import androidx.core.content.edit
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.TidiloApplication
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.DomainPolicyEntity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Room-backed store for per-domain Private Content policies and display names.
 * Owns one-time idempotent migration from legacy domain_policies.json and updates
 * domain policies and bookmark Private flags in a single atomic transaction.
 */
class DomainPolicyStore internal constructor(
    private val database: AppDatabase,
    private val legacyJsonFile: File? = null,
    private val transactionRunner: TransactionRunner = object : TransactionRunner {
        override suspend fun <R> run(block: suspend () -> R): R = database.withTransaction(block)
    },
    private val storeScope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
    private val isLegacyMigrationCompleted: () -> Boolean = { false },
    private val markLegacyMigrationCompleted: () -> Unit = {},
    private val readFileText: (File) -> String = { it.readText(Charsets.UTF_8) }
) {
    private val domainPolicyDao = database.domainPolicyDao()
    private val bookmarkDao = database.bookmarkDao()

    private val domainMap = ConcurrentHashMap<String, DomainPolicy>()
    private val _policies = MutableStateFlow<List<DomainPolicy>>(emptyList())
    val policies: StateFlow<List<DomainPolicy>> = _policies.asStateFlow()

    private val readyMutex = Mutex()
    private val writeMutex = Mutex()
    private val cacheLock = Any()

    @Volatile
    private var isReady = false

    init {
        storeScope.launch {
            try {
                ensureReady()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Non-critical eager warmup failure; retried on next awaitReady()
            }
        }
    }

    internal suspend fun awaitReady() {
        ensureReady()
    }

    /** Merges any newly persisted Room domain policies into the in-memory cache. */
    internal suspend fun syncFromDatabase() {
        ensureReady()
        mergeLoadedEntitiesIntoCache(withContext(Dispatchers.IO) { domainPolicyDao.getAll() })
    }

    /**
     * Merges rows that another writer just committed. Reads nothing, so it cannot leave a domain public in memory that
     * is Private in the database.
     */
    internal fun mergeCommitted(entities: List<DomainPolicyEntity>) = mergeLoadedEntitiesIntoCache(entities)

    private suspend fun ensureReady() {
        if (isReady) return
        withContext(Dispatchers.IO) {
            readyMutex.withLock {
                if (isReady) return@withLock
                val alreadyMigrated = isLegacyMigrationCompleted()
                val (legacyPolicies, parsedCleanly) = if (alreadyMigrated) {
                    emptyList<DomainPolicy>() to true
                } else {
                    readLegacyJsonPolicies(legacyJsonFile)
                }
                val loaded = transactionRunner.run {
                    val existingList = domainPolicyDao.getAll()
                    if (!alreadyMigrated && legacyPolicies.isNotEmpty()) {
                        val existingByDomain = existingList.associateBy { it.domain }
                        val merged = legacyPolicies.map { legacy ->
                            val existing = existingByDomain[legacy.domain]
                            if (existing == null) {
                                DomainPolicyEntity.fromDomainPolicy(legacy)
                            } else {
                                DomainPolicyEntity(
                                    domain = existing.domain,
                                    isPrivate = existing.isPrivate || legacy.isPrivate,
                                    displayName = existing.displayName.ifBlank { legacy.displayName }
                                )
                            }
                        }
                        merged.chunked(BULK_BATCH_SIZE).forEach { chunk ->
                            domainPolicyDao.upsertAll(chunk)
                        }
                        domainPolicyDao.getAll()
                    } else {
                        existingList
                    }
                }
                if (parsedCleanly) {
                    if (!alreadyMigrated) {
                        markLegacyMigrationCompleted()
                    }
                    deleteLegacyFiles(legacyJsonFile)
                }
                mergeLoadedEntitiesIntoCache(loaded)
                isReady = true
            }
        }
    }

    private fun readLegacyJsonPolicies(file: File?): Pair<List<DomainPolicy>, Boolean> {
        if (file == null || !file.exists()) return emptyList<DomainPolicy>() to true
        if (file.length() == 0L) return emptyList<DomainPolicy>() to true
        return try {
            val content = readFileText(file)
            val jsonArray = JSONArray(content)
            val mergedByDomain = LinkedHashMap<String, DomainPolicy>()
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                val normalized = normalizeDomain(obj.optString("domain")) ?: continue
                val isPrivate = obj.readLegacyCompatiblePrivateFlag()
                val displayName = obj.optString("displayName", "").trim()
                val existing = mergedByDomain[normalized]
                mergedByDomain[normalized] = if (existing == null) {
                    DomainPolicy(normalized, isPrivate, displayName)
                } else {
                    DomainPolicy(
                        domain = normalized,
                        isPrivate = existing.isPrivate || isPrivate,
                        displayName = existing.displayName.ifBlank { displayName }
                    )
                }
            }
            mergedByDomain.values.toList() to true
        } catch (e: IOException) {
            throw e
        } catch (_: Exception) {
            emptyList<DomainPolicy>() to false
        }
    }

    private fun deleteLegacyFiles(file: File?) {
        if (file == null) return
        val _ = runCatching {
            val pendingFile = file.parentFile?.let { File(it, file.name + ".pending") }
            if (pendingFile?.exists() == true) {
                pendingFile.delete()
            }
            if (file.exists()) {
                file.delete()
            }
        }
    }

    private fun mergeLoadedEntitiesIntoCache(entities: List<DomainPolicyEntity>) {
        updateCache { map ->
            var changed = false
            entities.forEach { entity ->
                val fromDb = entity.toDomainPolicy()
                val existing = map[fromDb.domain]
                val merged = if (existing == null) {
                    fromDb
                } else {
                    DomainPolicy(
                        domain = fromDb.domain,
                        isPrivate = existing.isPrivate || fromDb.isPrivate,
                        displayName = existing.displayName.ifBlank { fromDb.displayName }
                    )
                }
                if (existing != merged) {
                    map[fromDb.domain] = merged
                    changed = true
                }
            }
            changed
        }
    }

    private inline fun updateCache(mutate: (MutableMap<String, DomainPolicy>) -> Boolean) {
        synchronized(cacheLock) {
            if (mutate(domainMap)) {
                _policies.value = domainMap.values.sortedBy { it.domain }
            }
        }
    }

    fun isPrivateDomain(domain: String?): Boolean {
        val normalized = normalizeDomain(domain) ?: return false
        return domainMap[normalized]?.isPrivate ?: false
    }

    internal suspend fun isPrivateDomainCommitted(domain: String?): Boolean {
        val normalized = normalizeDomain(domain) ?: return false
        return domainPolicyDao.getByDomain(normalized)?.isPrivate == true
    }

    fun getDisplayName(domain: String?): String {
        val normalized = normalizeDomain(domain) ?: return ""
        val stored = domainMap[normalized]?.displayName
        return if (!stored.isNullOrBlank()) stored else normalized
    }

    fun getDomainDisplayName(domain: String?): String {
        val normalized = normalizeDomain(domain) ?: return ""
        return domainMap[normalized]?.displayName ?: ""
    }

    fun getAllPolicies(): List<DomainPolicy> = _policies.value

    fun registerDomain(domain: String?, isPrivate: Boolean = false, displayName: String = "") {
        val normalized = normalizeDomain(domain) ?: return
        val cleanName = displayName.trim()
        storeScope.launch {
            try {
                registerDomainAndAwait(normalized, isPrivate, cleanName)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Non-critical background persistence failure
            }
        }
    }

    suspend fun registerDomainAndAwait(domain: String?, isPrivate: Boolean = false, displayName: String = "") {
        val normalized = normalizeDomain(domain) ?: return
        val cleanName = displayName.trim()
        ensureReady()
        writeMutex.withLock {
            val saved = transactionRunner.run {
                val existing = domainPolicyDao.getByDomain(normalized)
                if (existing == null) {
                    val created = DomainPolicyEntity(normalized, isPrivate, cleanName)
                    domainPolicyDao.upsert(created)
                    created
                } else if (cleanName.isNotBlank() && existing.displayName.isBlank()) {
                    val updated = existing.copy(displayName = cleanName)
                    domainPolicyDao.upsert(updated)
                    updated
                } else {
                    existing
                }
            }
            val policy = saved.toDomainPolicy()
            updateCache { map ->
                if (map[normalized] != policy) {
                    map[normalized] = policy
                    true
                } else {
                    false
                }
            }
        }
    }

    fun setDomainDisplayName(domain: String, displayName: String) {
        val normalized = normalizeDomain(domain) ?: return
        val cleanName = displayName.trim()
        if (cleanName.isBlank()) return
        storeScope.launch {
            try {
                setDomainDisplayNameAndAwait(normalized, cleanName)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Non-critical background persistence failure
            }
        }
    }

    suspend fun setDomainDisplayNameAndAwait(domain: String, displayName: String) {
        val normalized = normalizeDomain(domain) ?: return
        val cleanName = displayName.trim()
        if (cleanName.isBlank()) return
        ensureReady()
        writeMutex.withLock {
            val saved = transactionRunner.run {
                val existing = domainPolicyDao.getByDomain(normalized)
                if (existing != null) {
                    if (existing.displayName != cleanName) {
                        val updated = existing.copy(displayName = cleanName)
                        domainPolicyDao.upsert(updated)
                        updated
                    } else {
                        existing
                    }
                } else {
                    val created = DomainPolicyEntity(normalized, false, cleanName)
                    domainPolicyDao.upsert(created)
                    created
                }
            }
            val policy = saved.toDomainPolicy()
            updateCache { map ->
                if (map[normalized] != policy) {
                    map[normalized] = policy
                    true
                } else {
                    false
                }
            }
        }
    }

    fun syncDomains(domains: Collection<String?>) {
        val normalizedDomains = domains.mapNotNull { normalizeDomain(it) }.distinct()
        if (normalizedDomains.isEmpty()) return
        storeScope.launch {
            try {
                syncDomainsAndAwait(normalizedDomains)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Non-critical background persistence failure
            }
        }
    }

    suspend fun syncDomainsAndAwait(domains: Collection<String?>) {
        val normalizedDomains = domains.mapNotNull { normalizeDomain(it) }.distinct()
        if (normalizedDomains.isEmpty()) return
        ensureReady()
        writeMutex.withLock {
            val loaded = transactionRunner.run {
                val existing = domainPolicyDao.getAll().mapTo(HashSet()) { it.domain }
                val missing = normalizedDomains.filter { it !in existing }
                if (missing.isEmpty()) return@run null
                missing.map { DomainPolicyEntity(domain = it, isPrivate = false, displayName = "") }
                    .chunked(BULK_BATCH_SIZE)
                    .forEach { chunk ->
                        domainPolicyDao.insertAllIgnore(chunk)
                    }
                domainPolicyDao.getAll()
            }
            if (loaded != null) {
                updateCache { map ->
                    var changed = false
                    loaded.forEach { entity ->
                        val policy = entity.toDomainPolicy()
                        if (map[policy.domain] != policy) {
                            map[policy.domain] = policy
                            changed = true
                        }
                    }
                    changed
                }
            }
        }
    }

    fun setDomainPrivate(domain: String, isPrivate: Boolean) {
        val normalized = normalizeDomain(domain) ?: return
        storeScope.launch {
            try {
                setDomainPrivateAndAwait(normalized, isPrivate)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Non-critical background persistence failure; cache stays consistent with SQLite
            }
        }
    }

    /**
     * Atomically persists the domain Private flag and updates all matching bookmarks
     * in a single transaction on [storeScope], surviving caller cancellation once started.
     */
    suspend fun setDomainPrivateAndAwait(domain: String, isPrivate: Boolean) {
        val normalized = normalizeDomain(domain) ?: return
        storeScope.async {
            ensureReady()
            writeMutex.withLock {
                val updated = transactionRunner.run {
                    val existing = domainPolicyDao.getByDomain(normalized)
                    val entity = existing?.copy(isPrivate = isPrivate)
                        ?: DomainPolicyEntity(domain = normalized, isPrivate = isPrivate, displayName = "")
                    domainPolicyDao.upsert(entity)
                    bookmarkDao.updateDomainPrivate(normalized, isPrivate)
                    entity
                }
                val policy = updated.toDomainPolicy()
                updateCache { map ->
                    if (map[normalized] != policy) {
                        map[normalized] = policy
                        true
                    } else {
                        false
                    }
                }
            }
        }.await()
    }

    companion object {
        private const val LEGACY_FILE_NAME = "domain_policies.json"
        private const val PREFS_NAME = "domain_policy_store_prefs"
        private const val KEY_LEGACY_MIGRATED = "legacy_json_migrated"
        private const val BULK_BATCH_SIZE = 500

        @Volatile
        private var INSTANCE: DomainPolicyStore? = null

        fun getInstance(context: Context = TidiloApplication.instance): DomainPolicyStore {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: createProductionInstance(context.applicationContext).also { INSTANCE = it }
            }
        }

        private fun createProductionInstance(appContext: Context): DomainPolicyStore {
            val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return DomainPolicyStore(
                database = AppDatabase.getInstance(appContext),
                legacyJsonFile = File(appContext.filesDir, LEGACY_FILE_NAME),
                isLegacyMigrationCompleted = { prefs.getBoolean(KEY_LEGACY_MIGRATED, false) },
                markLegacyMigrationCompleted = {
                    prefs.edit(commit = true) { putBoolean(KEY_LEGACY_MIGRATED, true) }
                }
            )
        }

        internal fun normalizeDomain(domain: String?): String? {
            return domain?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
        }
    }
}

/**
 * Reads `isPrivate` from legacy-compatible JSON payloads, falling back to `isNsfw` if absent.
 */
internal fun JSONObject.readLegacyCompatiblePrivateFlag(): Boolean =
    if (has("isPrivate")) optBoolean("isPrivate", false) else optBoolean("isNsfw", false)
