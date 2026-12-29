package me.bubblespark.tidilo.config

import android.content.pm.PackageManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal const val AICORE_PACKAGE_NAME = "com.google.android.aicore"

/** Unknown install history preserves the existing default instead of failing startup. */
internal fun detectFreshInstallation(readTimes: () -> Pair<Long, Long>): Boolean = try {
    val (installed, updated) = readTimes()
    installed == updated
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    false
}

/** Reports false only when PackageManager confirms the package is absent; unexpected lookup errors keep saved settings. */
internal fun isPackageInstalled(lookup: () -> Unit): Boolean = try {
    lookup()
    true
} catch (e: CancellationException) {
    throw e
} catch (_: PackageManager.NameNotFoundException) {
    false
} catch (_: Exception) {
    true
}

/** Owns the saved AI Analysis mode; missing settings start disabled without probing AICore. */
internal class AiAnalysisPreference(initialMode: AiAnalysisMode?, private val persist: (AiAnalysisMode) -> Unit) {
    private val selectionLock = Any()
    private val initializationLock = Mutex()
    private var hasSavedMode = initialMode != null
    private val currentMode = MutableStateFlow(initialMode ?: AiAnalysisMode.DISABLE)
    val mode = currentMode.asStateFlow()

    fun setMode(mode: AiAnalysisMode) = synchronized(selectionLock) {
        persist(mode)
        hasSavedMode = true
        currentMode.value = mode
    }

    /**
     * Reconciles the stored mode at app launch without starting ML Kit unless AI Analysis is on
     * and the AICore package is installed.
     */
    suspend fun initializeAtLaunch(
        isAiCoreAppInstalled: () -> Boolean,
        check: suspend () -> Boolean
    ) = initializationLock.withLock {
        val shouldInspect = synchronized(selectionLock) {
            if (!hasSavedMode) {
                setMode(AiAnalysisMode.DISABLE)
                false
            } else {
                currentMode.value == AiAnalysisMode.AICORE
            }
        }
        if (!shouldInspect) return@withLock

        val installed = try {
            isAiCoreAppInstalled()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            true
        }
        if (!installed) {
            synchronized(selectionLock) {
                if (currentMode.value == AiAnalysisMode.AICORE) setMode(AiAnalysisMode.DISABLE)
            }
            return@withLock
        }
        if (synchronized(selectionLock) { currentMode.value == AiAnalysisMode.AICORE }) {
            val _ = check()
        }
    }
}
