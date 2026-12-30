package me.bubblespark.tidilo

import android.app.Activity
import android.app.Application
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Bundle
import android.os.LocaleList
import me.bubblespark.tidilo.data.ImportRepository
import me.bubblespark.tidilo.data.AiCoreUsageRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import me.bubblespark.tidilo.config.AICORE_PACKAGE_NAME
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.config.AppLanguage
import me.bubblespark.tidilo.config.chooseAppLanguage
import me.bubblespark.tidilo.config.chosenAppLanguage
import me.bubblespark.tidilo.config.isPackageInstalled
import me.bubblespark.tidilo.data.debug.CrashLogManager
import me.bubblespark.tidilo.data.notifications.NotificationCoordinator

class TidiloApplication : Application() {

    /** For work that must outlive the Activity that started it. */
    internal val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    var isAppInForeground: Boolean = false
        private set

    private var channelLocales: LocaleList? = null

    /** Whether this process handed over the language of an older version and has not opened a screen since. */
    private var languageHandedOver = false

    companion object {
        lateinit var instance: TidiloApplication
            private set

    }

    override fun onCreate() {
        super.onCreate()
        CrashLogManager.initialize(this)
        instance = this
        // Before any text is read: after an update, a background worker can start the process before the first screen.
        handOverLegacyLanguage()
        applicationScope.launch {
            AppConfig.initializeAiAnalysisMode {
                isPackageInstalled {
                    packageManager.getPackageInfo(AICORE_PACKAGE_NAME, PackageManager.PackageInfoFlags.of(0))
                }
            }
        }
        applicationScope.launch { AiCoreUsageRepository.getInstance(this@TidiloApplication).initialize() }
        // Deletes a temporary file, possibly with Private content, that a killed backup left behind.
        applicationScope.launch { val _ = me.bubblespark.tidilo.data.backup.BackupRepository.getInstance(this@TidiloApplication) }
        applicationScope.launch {
            try { me.bubblespark.tidilo.data.maintenance.LibraryMaintenanceScheduler.reschedule(this@TidiloApplication) }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (error: Exception) { android.util.Log.w("LibraryMaintenance", "Could not reconcile daily maintenance", error) }
        }
        applicationScope.launch {
            try { me.bubblespark.tidilo.data.rss.RssScheduler.reschedule(this@TidiloApplication) }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (error: Exception) { android.util.Log.w("RssScheduler", "Could not reconcile RSS schedule", error) }
        }
        // Resumes page details of added browser bookmarks that a kill left waiting.
        applicationScope.launch {
            try { me.bubblespark.tidilo.data.browserimport.BookmarkEnrichmentScheduler.schedule(this@TidiloApplication) }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (error: Exception) { android.util.Log.w("BookmarkEnrichment", "Could not schedule page details", error) }
        }
        applicationScope.launch {
            try {
                val store = me.bubblespark.tidilo.data.keywordmodel.KeywordModelStore.getInstance(this@TidiloApplication)
                store.cleanUp()
                val notifications = me.bubblespark.tidilo.data.db.AppDatabase.getInstance(this@TidiloApplication).importNotificationDao()
                me.bubblespark.tidilo.data.keywordmodel.announceKeywordModelUpdate(store, AppConfig.announcedKeywordModel,
                    insert = { val _ = notifications.insert(it) }, remember = { AppConfig.announcedKeywordModel = it })
            }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (error: Exception) { android.util.Log.w("KeywordModel", "Could not check the models", error) }
        }
        applicationScope.launch {
            try {
                me.bubblespark.tidilo.data.keywordmodel.followKeywordTagging(
                    me.bubblespark.tidilo.data.keywordmodel.KeywordModelStore.getInstance(this@TidiloApplication).state, AppConfig.keywordTaggingSwitch,
                    stop = {
                        me.bubblespark.tidilo.data.keywordmodel.KeywordTaggingJob.stop(this@TidiloApplication)
                        me.bubblespark.tidilo.data.db.AppDatabase.getInstance(this@TidiloApplication).keywordTaggingDao().leaveAllOver()
                    },
                    start = { me.bubblespark.tidilo.data.keywordmodel.KeywordTaggingJob.startIfWaiting(this@TidiloApplication) })
            }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (error: Exception) { android.util.Log.w("KeywordTagging", "Could not follow the switch", error) }
        }
        applicationScope.launch {
            try {
                val tagging = me.bubblespark.tidilo.data.db.AppDatabase.getInstance(this@TidiloApplication).keywordTaggingDao()
                me.bubblespark.tidilo.data.keywordmodel.finishRuns(tagging.observeRunIsOver(), tagging::finishRun)
            }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (error: Exception) { android.util.Log.w("KeywordTagging", "Could not follow the run", error) }
        }
        // Left by Tagging Sessions (v0.6.2 to v0.6.6). On every start, because an update can skip versions.
        applicationScope.launch { val _ = deleteSharedPreferences("tidilo_tagging_session_prefs") }
        nameNotificationChannels()
        NotificationCoordinator.getInstance(this).start(applicationScope)
        registerLifecycleCallbacks()
    }

    private fun handOverLegacyLanguage() {
        try {
            AppConfig.handOverLegacyLanguage {
                chooseAppLanguage(it)
                languageHandedOver = true
            }
        } catch (error: Exception) {
            // The choice stays stored, so the next start tries again.
            android.util.Log.w("AppLanguage", "Could not hand over the chosen language", error)
        }
    }

    /**
     * An Activity that was already starting when its process handed over the language keeps the language of the device
     * (seen on API 36). Android applies the choice to it when it is set again.
     */
    private fun showHandedOverLanguage(activity: Activity) {
        if (!languageHandedOver) return
        languageHandedOver = false
        val chosen = chosenAppLanguage() ?: return
        if (AppLanguage.of(activity.resources.configuration.locales[0]) != chosen) chooseAppLanguage(chosen)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (resources.configuration.locales != channelLocales) nameNotificationChannels()
    }

    /** Android shows the channel names it was given last, so a new language needs them again. */
    private fun nameNotificationChannels() {
        channelLocales = resources.configuration.locales
        NotificationCoordinator.getInstance(this).createChannels()
    }

    private fun registerLifecycleCallbacks() {
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var activityReferences = 0
            private var isActivityChangingConfigurations = false

            override fun onActivityStarted(activity: Activity) {
                if (++activityReferences == 1 && !isActivityChangingConfigurations) {
                    isAppInForeground = true
                    onAppBecameActive()
                }
            }

            override fun onActivityStopped(activity: Activity) {
                isActivityChangingConfigurations = activity.isChangingConfigurations
                if (--activityReferences == 0 && !isActivityChangingConfigurations) {
                    isAppInForeground = false
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                // Not for ShareReceiverActivity: its card is gone in seconds, and the next screen gets the language.
                if (activity is MainActivity) showHandedOverLanguage(activity)
            }
            override fun onActivityResumed(activity: Activity) {
                isAppInForeground = true
            }
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    private fun onAppBecameActive() {
        applicationScope.launch {
            NotificationCoordinator.getInstance(this@TidiloApplication).refresh()
            if (isAppInForeground) { val _ = runCatching { ImportRepository.getInstance(this@TidiloApplication).onAppBecameActive() } }
        }
    }

}
