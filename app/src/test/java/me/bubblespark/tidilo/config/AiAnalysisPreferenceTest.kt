package me.bubblespark.tidilo.config

import android.content.pm.PackageManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AiAnalysisPreferenceTest {
    @Test fun installationDetectionPreservesCancellationAndRecognizesUpdates() {
        assertTrue(detectFreshInstallation { 100L to 100L })
        assertFalse(detectFreshInstallation { 100L to 200L })
        assertFalse(detectFreshInstallation { error("Package inspection failed") })
        val cancellation = CancellationException("Cancelled")
        try {
            detectFreshInstallation { throw cancellation }
            fail("Cancellation must propagate")
        } catch (caught: CancellationException) {
            assertSame(cancellation, caught)
        }
    }

    @Test fun packageInstalledCheckDistinguishesMissingPackageFromUnexpectedErrors() {
        assertTrue(isPackageInstalled { })
        assertFalse(isPackageInstalled { throw PackageManager.NameNotFoundException("com.google.android.aicore") })
        assertTrue(isPackageInstalled { throw IllegalStateException("Transient PM error") })
        val cancellation = CancellationException("Cancelled")
        try {
            isPackageInstalled { throw cancellation }
            fail("Cancellation must propagate")
        } catch (caught: CancellationException) {
            assertSame(cancellation, caught)
        }
    }

    @Test fun missingSavedModeStartsDisabledWithoutCheckingOrQueryingPackages() = runBlocking {
        val saved = mutableListOf<AiAnalysisMode>()
        val preference = AiAnalysisPreference(null) { saved.add(it) }
        assertEquals(AiAnalysisMode.DISABLE, preference.mode.value)

        preference.initializeAtLaunch(
            isAiCoreAppInstalled = { error("Missing mode must not query PackageManager") },
            check = { error("Missing mode must not start ML Kit") }
        )

        assertEquals(listOf(AiAnalysisMode.DISABLE), saved)
        assertEquals(AiAnalysisMode.DISABLE, preference.mode.value)
    }

    @Test fun savedDisableSkipsLaunchCheckAndDoesNotWrite() = runBlocking {
        val preference = AiAnalysisPreference(AiAnalysisMode.DISABLE) { error("Must not overwrite saved DISABLE") }

        preference.initializeAtLaunch(
            isAiCoreAppInstalled = { error("Disabled mode must not query PackageManager") },
            check = { error("Disabled mode must not start ML Kit") }
        )

        assertEquals(AiAnalysisMode.DISABLE, preference.mode.value)
    }

    @Test fun savedAiCoreWithoutAiCoreAppSavesDisableWithoutStartingMlKit() = runBlocking {
        val saved = mutableListOf<AiAnalysisMode>()
        val preference = AiAnalysisPreference(AiAnalysisMode.AICORE) { saved.add(it) }
        var packageChecks = 0

        preference.initializeAtLaunch(
            isAiCoreAppInstalled = { packageChecks++; false },
            check = { error("Must not start ML Kit when com.google.android.aicore is absent") }
        )

        assertEquals(1, packageChecks)
        assertEquals(listOf(AiAnalysisMode.DISABLE), saved)
        assertEquals(AiAnalysisMode.DISABLE, preference.mode.value)
    }

    @Test fun savedAiCoreWithAiCoreAppInstalledRunsOneCheckAndKeepsAiCoreRegardlessOfResult() = runBlocking {
        for (available in listOf(true, false)) {
            val saved = mutableListOf<AiAnalysisMode>()
            val preference = AiAnalysisPreference(AiAnalysisMode.AICORE) { saved.add(it) }
            var packageChecks = 0
            var mlKitChecks = 0

            preference.initializeAtLaunch(
                isAiCoreAppInstalled = { packageChecks++; true },
                check = { mlKitChecks++; available }
            )

            assertEquals(1, packageChecks)
            assertEquals(1, mlKitChecks)
            assertTrue("Saved AICORE must not be overwritten when AICore app is installed", saved.isEmpty())
            assertEquals(AiAnalysisMode.AICORE, preference.mode.value)
        }
    }

    @Test fun savedAiCoreWithUnexpectedPackageLookupErrorKeepsAiCoreAndChecksOnce() = runBlocking {
        val saved = mutableListOf<AiAnalysisMode>()
        val preference = AiAnalysisPreference(AiAnalysisMode.AICORE) { saved.add(it) }
        var mlKitChecks = 0

        preference.initializeAtLaunch(
            isAiCoreAppInstalled = { isPackageInstalled { throw IllegalStateException("Transient PM error") } },
            check = { mlKitChecks++; true }
        )

        assertEquals(1, mlKitChecks)
        assertTrue(saved.isEmpty())
        assertEquals(AiAnalysisMode.AICORE, preference.mode.value)
    }

    @Test fun manualDisableDuringPackageCheckSkipsMlKitCheck() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val saved = mutableListOf<AiAnalysisMode>()
        val preference = AiAnalysisPreference(AiAnalysisMode.AICORE) { saved.add(it) }
        val launch = async {
            preference.initializeAtLaunch(
                isAiCoreAppInstalled = {
                    started.complete(Unit)
                    runBlocking { release.await() }
                    true
                },
                check = { error("Must not start ML Kit after user switched to DISABLE") }
            )
        }
        started.await()
        preference.setMode(AiAnalysisMode.DISABLE)
        release.complete(Unit)
        launch.await()

        assertEquals(listOf(AiAnalysisMode.DISABLE), saved)
        assertEquals(AiAnalysisMode.DISABLE, preference.mode.value)
    }

    @Test fun manualAiCoreBeforeLaunchInitChecksNormally() = runBlocking {
        val saved = mutableListOf<AiAnalysisMode>()
        val preference = AiAnalysisPreference(null) { saved.add(it) }
        preference.setMode(AiAnalysisMode.AICORE)
        var mlKitChecks = 0

        preference.initializeAtLaunch(
            isAiCoreAppInstalled = { true },
            check = { mlKitChecks++; true }
        )

        assertEquals(1, mlKitChecks)
        assertEquals(listOf(AiAnalysisMode.AICORE), saved)
        assertEquals(AiAnalysisMode.AICORE, preference.mode.value)
    }
}
