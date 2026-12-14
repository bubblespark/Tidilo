package me.bubblespark.tidilo.data.db

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import me.bubblespark.tidilo.data.backup.BackupRestorer
import me.bubblespark.tidilo.data.backup.BackupSnapshotWriter
import me.bubblespark.tidilo.data.backup.RestoreOptions
import me.bubblespark.tidilo.data.backup.RestorePreview
import me.bubblespark.tidilo.data.backup.RestoreResult
import org.json.JSONArray
import org.json.JSONObject

/** Restores JSON into an in-memory library at the time [now]. */
internal class RestoreFixture(var now: Long = 1_800_000_000_000) : AutoCloseable {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = File.createTempFile("restore", ".json", context.cacheDir)
    val db: AppDatabase = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    val log = mutableListOf<String>()
    var dailyFetchOn = true
    var onProgress: (Int, Int) -> Unit = { _, _ -> }
    var onCommit: () -> Unit = {}
    var committedDomains = emptyList<DomainPolicyEntity>()
    lateinit var preview: RestorePreview

    private val restorer = BackupRestorer(
        database = db,
        awaitLibrary = { log += "await" },
        snapshotLock = { block -> log += "lock"; block(); log += "unlock" },
        isDailyFetchOn = { dailyFetchOn },
        onDomainsCommitted = { log += "domains"; committedDomains = it.toList() },
        refreshers = listOf({ log += "refresh"; error("no network") }, { log += "schedule" }),
        clock = { now }
    )

    suspend fun restore(json: JSONObject, options: RestoreOptions = RestoreOptions()): RestoreResult {
        file.writeText(json.toString())
        val backup = restorer.inspect(file)
        preview = backup.preview
        return restorer.restore(file, backup, options, { done, total -> onProgress(done, total) }, { onCommit() })
    }

    suspend fun refresh() = restorer.refresh()

    /** The library as a backup, without the values that differ between two exports. */
    suspend fun snapshot(): JSONObject {
        val out = ByteArrayOutputStream()
        BackupSnapshotWriter(db, "0.6.3", clock = { 0 }).write(out, includePrivate = true) { _, _ -> }
        return JSONObject(out.toByteArray().decodeToString()).apply { remove("exportedAt") }
    }

    override fun close() {
        db.close()
        file.delete()
    }

    companion object {
        fun backup(
            vararg bookmarks: JSONObject, collections: List<JSONObject> = emptyList(), feeds: List<JSONObject> = emptyList(),
            domains: List<JSONObject> = emptyList(), aliases: List<JSONObject> = emptyList(),
            dismissals: List<JSONObject> = emptyList(), mutes: List<JSONObject> = emptyList()
        ) = json("format" to "tidilo-backup", "version" to 1, "exportedAt" to 100L, "bookmarks" to bookmarks.toList(),
            "collections" to collections, "feeds" to feeds, "domains" to domains, "aliases" to aliases,
            "dismissals" to dismissals, "topicMutes" to mutes)

        fun bookmark(id: String, url: String = "https://site.example/$id", vararg values: Pair<String, Any?>) =
            json("id" to id, "url" to url, "title" to "Saved $id", "isPrivate" to false, "createdAt" to 10L, *values)

        fun event(type: Int, at: Long) = json("type" to type, "surface" to 1, "at" to at)

        fun json(vararg values: Pair<String, Any?>) = JSONObject().apply {
            for ((key, value) in values) put(key, if (value is List<*>) JSONArray(value) else value ?: JSONObject.NULL)
        }

        /** Key order does not matter, so compare as maps. */
        fun plain(value: Any?): Any? = when (value) {
            is JSONObject -> value.keys().asSequence().associateWith { plain(value.get(it)) }
            is JSONArray -> List(value.length()) { plain(value.get(it)) }
            is Int -> value.toLong()
            else -> value
        }
    }
}
