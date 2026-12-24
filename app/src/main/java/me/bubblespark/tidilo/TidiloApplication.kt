package me.bubblespark.tidilo

import android.app.Activity
import android.app.Application
import android.content.res.Configuration
import android.os.Bundle
import android.os.LocaleList
import me.bubblespark.tidilo.data.ImportRepository
import me.bubblespark.tidilo.data.AiCoreUsageRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.config.chooseAppLanguage
import me.bubblespark.tidilo.config.detectFreshInstallation
import me.bubblespark.tidilo.data.debug.CrashLogManager
import me.bubblespark.tidilo.data.notifications.NotificationCoordinator

class TidiloApplication : Application() {

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    var isAppInForeground: Boolean = false
        private set

    private var channelLocales: LocaleList? = null

    companion object {
        lateinit var instance: TidiloApplication
            private set

    }

    override fun onCreate() {
        super.onCreate()
        CrashLogManager.initialize(this)
        instance = this
        // Before any text is read: after an update, a background worker can start the process before the first screen.
        AppConfig.handOverLegacyLanguage { chooseAppLanguage(it) }
        applicationScope.launch {
            val isFreshInstallation = detectFreshInstallation {
                val info = packageManager.getPackageInfo(packageName, 0)
                info.firstInstallTime to info.lastUpdateTime
            }
            AppConfig.initializeAiAnalysisMode(isFreshInstallation)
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
        nameNotificationChannels()
        NotificationCoordinator.getInstance(this).start(applicationScope)
        registerLifecycleCallbacks()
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

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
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
