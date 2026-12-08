package me.bubblespark.tidilo.data

import android.content.Context
import androidx.core.content.edit
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import me.bubblespark.tidilo.TidiloApplication
import org.json.JSONObject

internal const val SKIP_DAYS = 30L
private val SKIP_WINDOW_MS = TimeUnit.DAYS.toMillis(SKIP_DAYS)

/** Tagging Session preferences: [KEY_SKIPS] (JSON `{bookmarkId: epochMillis}`) and [KEY_USE_PREFIX_CACHING]. */
internal const val TAGGING_PREFS_NAME = "tidilo_tagging_session_prefs"
internal const val KEY_USE_PREFIX_CACHING = "use_prefix_caching"
private const val KEY_SKIPS = "skips"

/** Bookmarks skipped in a Tagging Session, kept out of sessions for [SKIP_DAYS]. A null [persist] keeps them in memory. */
internal class TaggingSkipStore(initial: Map<String, Long>, private val persist: ((Map<String, Long>) -> Unit)?) {
    private val lock = Any()
    private val current = MutableStateFlow(initial)
    val changes: StateFlow<Map<String, Long>> = current.asStateFlow()

    fun recent(now: Long): Set<String> =
        current.value.filterValues { now - it < SKIP_WINDOW_MS }.keys

    fun record(id: String, now: Long) = synchronized(lock) {
        val next = current.value.filterValues { now - it < SKIP_WINDOW_MS } + (id to now)
        persist?.invoke(next)
        current.value = next
    }

    companion object {
        @Volatile
        private var instance: TaggingSkipStore? = null

        val shared: TaggingSkipStore
            get() = instance ?: synchronized(this) { instance ?: buildDefault().also { instance = it } }

        internal fun decode(raw: String?): Map<String, Long> = runCatching {
            val json = JSONObject(raw ?: return emptyMap())
            json.keys().asSequence().associateWith { json.getLong(it) }
        }.getOrDefault(emptyMap())

        internal fun encode(skips: Map<String, Long>): String =
            JSONObject().apply { skips.forEach { (id, at) -> put(id, at) } }.toString()

        private fun buildDefault(): TaggingSkipStore {
            // JVM tests have no Application; the store then lives in memory only.
            val prefs = runCatching {
                TidiloApplication.instance.getSharedPreferences(TAGGING_PREFS_NAME, Context.MODE_PRIVATE)
            }.getOrNull()
            val initial = decode(runCatching { prefs?.getString(KEY_SKIPS, null) }.getOrNull())
            return TaggingSkipStore(initial) { skips ->
                val _ = runCatching { prefs?.edit { putString(KEY_SKIPS, encode(skips)) } }
            }
        }
    }
}
