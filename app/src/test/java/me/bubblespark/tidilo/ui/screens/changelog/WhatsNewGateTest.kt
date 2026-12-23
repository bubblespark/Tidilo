package me.bubblespark.tidilo.ui.screens.changelog

import me.bubblespark.tidilo.WhatsNewGate
import me.bubblespark.tidilo.data.backup.BackupPhase
import me.bubblespark.tidilo.data.backup.BackupState
import me.bubblespark.tidilo.data.backup.RunKind
import me.bubblespark.tidilo.data.notifications.NotificationCategory
import me.bubblespark.tidilo.ui.navigation.Screen
import me.bubblespark.tidilo.whatsNewGate
import org.junit.Assert.assertEquals
import org.junit.Test

class WhatsNewGateTest {
    private fun gate(
        backupState: BackupState = BackupState.Idle,
        currentRoute: String? = Screen.Discover.route,
        settledRoute: String? = currentRoute,
        notificationRoute: String? = null,
        pendingSharedUrl: Boolean = false,
        manualImportOpen: Boolean = false,
        navigationRailOpen: Boolean = false
    ) = whatsNewGate(
        backupState, currentRoute, settledRoute, notificationRoute, pendingSharedUrl, manualImportOpen, navigationRailOpen
    )

    @Test fun showsOnSettledDiscoverAndLibrary() {
        assertEquals(WhatsNewGate.SHOW, gate())
        assertEquals(WhatsNewGate.SHOW, gate(currentRoute = Screen.Library.route))
    }

    @Test fun waitsWhileSomethingElseIsOpen() {
        val waiting = mapOf(
            "running backup" to gate(backupState = BackupState.Running(BackupPhase.COLLECTING)),
            "backup screen" to gate(currentRoute = Screen.BackupRestore.route),
            "settings" to gate(currentRoute = Screen.Settings.route),
            "no route" to gate(currentRoute = null),
            "navigating" to gate(settledRoute = Screen.Settings.route),
            "shared URL" to gate(pendingSharedUrl = true),
            "manual import" to gate(manualImportOpen = true),
            "rail" to gate(navigationRailOpen = true)
        )
        for ((case, result) in waiting) assertEquals(case, WhatsNewGate.WAIT, result)
    }

    @Test fun onlyErrorNotificationsSkipTheLaunch() {
        for (category in NotificationCategory.entries) {
            val expected = if (category == NotificationCategory.RSS_UPDATES) WhatsNewGate.WAIT else WhatsNewGate.SKIP
            assertEquals(category.name, expected, gate(notificationRoute = category.destination))
            assertEquals("${category.name} before the first route", expected,
                gate(currentRoute = null, notificationRoute = category.destination))
        }
    }

    @Test fun interruptedBackupSkipsTheLaunch() {
        val interrupted = BackupState.Interrupted("backup.json", RunKind.BACKUP)
        assertEquals(WhatsNewGate.SKIP, gate(backupState = interrupted))
        assertEquals(WhatsNewGate.SKIP, gate(backupState = interrupted, currentRoute = null))
    }
}
