package me.bubblespark.tidilo.data.rss

import android.annotation.SuppressLint
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** How often subscriptions are fetched automatically; [OFF] fetches only on request. */
enum class RssFetchInterval(val hours: Int) {
    OFF(0), HOUR_1(1), HOURS_3(3), HOURS_6(6), HOURS_12(12), HOURS_24(24);

    companion object {
        private val BY_HOURS = entries.associateBy { it.hours }

        /** A stored value that is not one of the choices reads as [OFF]. */
        fun fromHours(hours: Int): RssFetchInterval = BY_HOURS[hours] ?: OFF
    }
}

data class RssSettings(val fetchInterval: RssFetchInterval = RssFetchInterval.OFF, val wifiOnly: Boolean = true) {
    val autoFetch: Boolean get() = fetchInterval != RssFetchInterval.OFF
}

private const val SCHEDULE_VERSION = 2

internal class RssPreferences internal constructor(context: Context) {
    private val preferences = context.getSharedPreferences("tidilo_rss", Context.MODE_PRIVATE)
    private val mutex = Mutex()
    private var loaded = false
    private var migrationPending = false
    private val _state = MutableStateFlow(RssSettings())
    val state = _state.asStateFlow()

    /** Trigger times (version 1) and the single time before it are discarded; automatic fetching starts OFF. */
    @SuppressLint("UseKtx") // KTX edit() returns Unit; this write needs the result of commit()
    suspend fun initialize() = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!loaded) {
                migrationPending = migrationPending || preferences.getInt("scheduleVersion", 0) < SCHEDULE_VERSION
                if (migrationPending) {
                    if (!preferences.edit().putInt("scheduleVersion", SCHEDULE_VERSION)
                            .putInt("fetchIntervalHours", RssFetchInterval.OFF.hours)
                            .remove("triggerMinutes").remove("dailyEnabled").remove("hour").remove("minute").commit())
                        throw java.io.IOException("Could not initialize RSS settings")
                    migrationPending = false
                }
                _state.value = RssSettings(RssFetchInterval.fromHours(preferences.getInt("fetchIntervalHours", 0)),
                    preferences.getBoolean("wifi", true))
                loaded = true
            }
        }
    }

    @SuppressLint("UseKtx") // KTX edit() returns Unit; this write needs the result of commit()
    suspend fun save(settings: RssSettings) = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!preferences.edit().putInt("scheduleVersion", SCHEDULE_VERSION)
                    .putInt("fetchIntervalHours", settings.fetchInterval.hours)
                    .remove("triggerMinutes").remove("dailyEnabled").remove("hour").remove("minute")
                    .putBoolean("wifi", settings.wifiOnly)
                    .commit()) throw java.io.IOException("Could not save RSS settings")
            _state.value = settings
            migrationPending = false
            loaded = true
        }
    }

    suspend fun legacyManualRequestedAt(): Long = withContext(Dispatchers.IO) { preferences.getLong("manualAt", 0) }

    companion object {
        @Volatile private var instance: RssPreferences? = null
        fun getInstance(context: Context): RssPreferences = instance ?: synchronized(this) {
            instance ?: RssPreferences(context.applicationContext).also { instance = it }
        }
    }
}
