package me.bubblespark.tidilo.data.changelog

import android.content.Context
import androidx.annotation.VisibleForTesting
import androidx.core.content.edit
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.BuildConfig
import me.bubblespark.tidilo.config.AppLanguage
import me.bubblespark.tidilo.config.detectFreshInstallation

/** Holds the changelog section of [currentVersion] from an update until the user has seen it. */
class WhatsNewNotice internal constructor(
    private val currentVersion: String,
    private val readSeenVersion: () -> String?,
    private val writeSeenVersion: (String) -> Unit,
    private val isFreshInstallation: () -> Boolean,
    private val readChangelog: (AppLanguage) -> String,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val lock = Any()

    /** Seen, or skipped for this launch. Kept in memory only, so a later process shows a skipped version. */
    private var done = false
    private val _release = MutableStateFlow<ChangelogRelease?>(null)

    /** The section to show, or null. */
    val release: StateFlow<ChangelogRelease?> = _release.asStateFlow()

    /** Fills [release] in [language] when the version is still unseen. A new installation has nothing new to show. */
    suspend fun load(language: AppLanguage) = withContext(ioDispatcher) {
        if (synchronized(lock) { done }) return@withContext
        val seen = readSeenVersion()
        if (seen == currentVersion) return@withContext
        if (seen == null && isFreshInstallation()) return@withContext markSeen()
        val text = try {
            readChangelog(language)
        } catch (_: IOException) {
            return@withContext
        }
        val section = parseChangelog(text).find { it.version == currentVersion } ?: return@withContext markSeen()
        synchronized(lock) { if (!done) _release.value = section }
    }

    /** An error claimed this launch. The version stays unseen for a later one. */
    fun skipThisLaunch() = finish()

    fun markSeen() {
        writeSeenVersion(currentVersion)
        finish()
    }

    private fun finish() = synchronized(lock) {
        done = true
        _release.value = null
    }

    companion object {
        private const val PREFS_NAME = "tidilo_app_config_prefs"
        private const val KEY_SEEN_VERSION = "whats_new_seen_version"

        @Volatile
        private var instance: WhatsNewNotice? = null

        fun getInstance(context: Context): WhatsNewNotice = instance ?: synchronized(this) {
            instance ?: create(context.applicationContext).also { instance = it }
        }

        /** Installs [notice] as the app-wide instance before anything creates the default one. */
        @VisibleForTesting
        internal fun initialize(notice: WhatsNewNotice) = synchronized(this) {
            check(instance == null) { "WhatsNewNotice is already initialized" }
            instance = notice
        }

        private fun create(app: Context): WhatsNewNotice {
            val prefs by lazy { app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
            return WhatsNewNotice(
                currentVersion = BuildConfig.VERSION_NAME,
                readSeenVersion = { prefs.getString(KEY_SEEN_VERSION, null) },
                writeSeenVersion = { prefs.edit { putString(KEY_SEEN_VERSION, it) } },
                isFreshInstallation = {
                    detectFreshInstallation {
                        val info = app.packageManager.getPackageInfo(app.packageName, 0)
                        info.firstInstallTime to info.lastUpdateTime
                    }
                },
                readChangelog = { language ->
                    val name = if (language.isJapanese) "CHANGELOG.ja.md" else "CHANGELOG.md"
                    app.assets.open(name).bufferedReader().use { it.readText() }
                }
            )
        }
    }
}
