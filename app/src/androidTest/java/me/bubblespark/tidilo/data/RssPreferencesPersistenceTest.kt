package me.bubblespark.tidilo.data

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.platform.app.InstrumentationRegistry
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.data.rss.RssFetchInterval
import me.bubblespark.tidilo.data.rss.RssPreferences
import me.bubblespark.tidilo.data.rss.RssSettings
import org.junit.Assert.*
import org.junit.Test

class RssPreferencesPersistenceTest {
    private fun isolated(test: suspend (Context, SharedPreferences) -> Unit) = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "rss-test-${UUID.randomUUID()}"
        val prefs = base.getSharedPreferences(name, Context.MODE_PRIVATE)
        val context = object : ContextWrapper(base) {
            override fun getSharedPreferences(ignored: String, mode: Int) = prefs
        }
        try { test(context, prefs) } finally { base.deleteSharedPreferences(name) }
    }

    @Test fun freshInstallDefaultsOff() = isolated { context, prefs ->
        val initial = RssPreferences(context)
        initial.initialize()
        assertEquals(RssFetchInterval.OFF, initial.state.value.fetchInterval)
        assertTrue(initial.state.value.wifiOnly)
        assertEquals(2, prefs.getInt("scheduleVersion", 0))
    }

    @Test fun versionOneSettingsMigrateToOffAndKeepWifi() = isolated { context, prefs ->
        prefs.edit().putInt("scheduleVersion", 1).putString("triggerMinutes", "480,1110").putBoolean("dailyEnabled", true)
            .putInt("hour", 9).putInt("minute", 45).putBoolean("wifi", false).putLong("manualAt", 123).commit()
        val initial = RssPreferences(context)
        initial.initialize()
        assertEquals(RssFetchInterval.OFF, initial.state.value.fetchInterval)
        assertFalse(initial.state.value.wifiOnly)
        assertEquals(123L, initial.legacyManualRequestedAt())
        for (key in listOf("triggerMinutes", "dailyEnabled", "hour", "minute")) assertFalse(key, prefs.contains(key))
        assertEquals(2, prefs.getInt("scheduleVersion", 0))
        initial.save(RssSettings(RssFetchInterval.HOURS_12, wifiOnly = false))
        repeat(2) {
            val restored = RssPreferences(context)
            restored.initialize()
            assertEquals("A saved interval survives later launches", RssFetchInterval.HOURS_12, restored.state.value.fetchInterval)
            assertFalse(restored.state.value.wifiOnly)
        }
    }

    @Test fun failedMigrationAndSaveDoNotPublishSuccess() = isolated { context, prefs ->
        var failingCommit = true
        var commits = 0
        val failing = object : SharedPreferences by prefs {
            override fun edit(): SharedPreferences.Editor {
                val editor = prefs.edit()
                return object : SharedPreferences.Editor by editor {
                    override fun putInt(key: String, value: Int) = apply { editor.putInt(key, value) }
                    override fun putString(key: String, value: String?) = apply { editor.putString(key, value) }
                    override fun putBoolean(key: String, value: Boolean) = apply { editor.putBoolean(key, value) }
                    override fun remove(key: String) = apply { editor.remove(key) }
                    override fun commit(): Boolean { commits++; editor.commit(); return !failingCommit }
                }
            }
        }
        val wrapped = object : ContextWrapper(context) {
            override fun getSharedPreferences(ignored: String, mode: Int) = failing
        }
        val initial = RssPreferences(wrapped)
        try { initial.initialize(); fail("Expected migration failure") } catch (_: IOException) { }
        assertEquals(RssFetchInterval.OFF, initial.state.value.fetchInterval)
        failingCommit = false
        initial.initialize()
        assertEquals(2, commits)
        val saved = initial.state.value
        failingCommit = true
        try { initial.save(saved.copy(fetchInterval = RssFetchInterval.HOURS_3)); fail("Expected save failure") }
        catch (_: IOException) { }
        assertEquals(saved, initial.state.value)
    }

    @Test fun unknownIntervalReadsAsOff() = isolated { context, prefs ->
        prefs.edit().putInt("scheduleVersion", 2).putInt("fetchIntervalHours", 5).commit()
        val restored = RssPreferences(context)
        restored.initialize()
        assertEquals(RssFetchInterval.OFF, restored.state.value.fetchInterval)
    }
}
