package me.bubblespark.tidilo.ui.screens.settings

import me.bubblespark.tidilo.data.backup.BackupCounts
import me.bubblespark.tidilo.data.backup.BackupFailure
import me.bubblespark.tidilo.data.backup.BackupPhase
import me.bubblespark.tidilo.data.backup.BackupState
import me.bubblespark.tidilo.data.backup.RestoreFailure
import me.bubblespark.tidilo.data.backup.RestorePreview
import me.bubblespark.tidilo.data.backup.RestoreResult
import me.bubblespark.tidilo.data.backup.RunKind
import me.bubblespark.tidilo.shouldShowInterruptedBackupNotice
import me.bubblespark.tidilo.ui.navigation.Screen
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InterruptedBackupNoticeGateTest {
    private val interrupted = BackupState.Interrupted("tidilo-backup.json", RunKind.BACKUP)

    private fun check(
        state: BackupState = interrupted,
        currentRoute: String? = Screen.Discover.route,
        settledRoute: String? = currentRoute,
        notificationRoute: String? = null,
        pendingSharedUrl: Boolean = false,
        manualImportOpen: Boolean = false,
        navigationRailOpen: Boolean = false
    ) = shouldShowInterruptedBackupNotice(
        state = state,
        currentRoute = currentRoute,
        settledRoute = settledRoute,
        notificationRoute = notificationRoute,
        pendingSharedUrl = pendingSharedUrl,
        manualImportOpen = manualImportOpen,
        navigationRailOpen = navigationRailOpen
    )

    @Test fun showsOnSettledDiscoverLibraryAndBackupRestore() {
        assertTrue(check(currentRoute = Screen.Discover.route))
        assertTrue(check(currentRoute = Screen.Library.route))
        assertTrue(check(currentRoute = Screen.BackupRestore.route))
    }

    @Test fun hidesForNonInterruptedStates() {
        val others = listOf(
            BackupState.Idle,
            BackupState.Running(BackupPhase.COLLECTING),
            BackupState.Finished(BackupCounts(1, 0, 0), "a.json"),
            BackupState.Failed(BackupFailure.WRITE),
            BackupState.Confirming("a.json", RestorePreview(0, 1, 0, 0, 1, 0, 0)),
            BackupState.Restored(RestoreResult(1, 0, emptyList(), 0, false, emptyList())),
            BackupState.RestoreFailed(RestoreFailure.DAMAGED)
        )
        for (state in others) {
            assertFalse(state.toString(), check(state = state))
        }
    }

    @Test fun hidesOnNonHomeAndErrorNotificationRoutes() {
        val blockedRoutes = listOf(
            null,
            Screen.Notifications.route,
            Screen.RssSettings.route,
            Screen.Settings.route,
            Screen.Search.route,
            Screen.BookmarkDetail.route,
            Screen.Trash.route
        )
        for (route in blockedRoutes) {
            assertFalse("route=$route", check(currentRoute = route))
        }
    }

    @Test fun hidesDuringOneFrameNotificationNavigationLag() {
        assertFalse(
            check(
                currentRoute = Screen.Discover.route,
                settledRoute = Screen.Notifications.route,
                notificationRoute = null
            )
        )
        assertFalse(
            check(
                currentRoute = Screen.Discover.route,
                settledRoute = null,
                notificationRoute = null
            )
        )
    }

    @Test fun hidesWhileOtherStartupOrModalBlockersAreActive() {
        assertFalse(check(notificationRoute = Screen.Notifications.route))
        assertFalse(check(pendingSharedUrl = true))
        assertFalse(check(manualImportOpen = true))
        assertFalse(check(navigationRailOpen = true))
    }
}
