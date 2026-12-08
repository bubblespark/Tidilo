package me.bubblespark.tidilo.data

import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Test

class TaggingSkipStoreTest {
    private val day = TimeUnit.DAYS.toMillis(1)

    @Test
    fun recentKeepsSkipsWithin30Days() {
        val now = 100 * day
        val store = TaggingSkipStore(mapOf("in" to now - 29 * day, "out" to now - 30 * day - 1), persist = null)
        assertEquals(setOf("in"), store.recent(now))
    }

    @Test
    fun recordPrunesExpiredAndPersists() {
        val now = 100 * day
        var saved: Map<String, Long>? = null
        val store = TaggingSkipStore(mapOf("old" to now - 31 * day, "kept" to now - day)) { saved = it }
        store.record("new", now)
        assertEquals(mapOf("kept" to now - day, "new" to now), saved)
        assertEquals(saved, store.changes.value)
    }

    @Test
    fun jsonRoundTripsAndCorruptJsonStartsEmpty() {
        val skips = mapOf("a" to 1L, "b" to 2L)
        assertEquals(skips, TaggingSkipStore.decode(TaggingSkipStore.encode(skips)))
        assertEquals(emptyMap<String, Long>(), TaggingSkipStore.decode("{not json"))
        assertEquals(emptyMap<String, Long>(), TaggingSkipStore.decode(null))
    }
}
