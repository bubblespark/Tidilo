package me.bubblespark.tidilo.data

import android.content.Context
import androidx.annotation.VisibleForTesting
import androidx.core.content.edit
import com.google.mlkit.genai.common.FeatureStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import me.bubblespark.tidilo.TidiloApplication
import me.bubblespark.tidilo.config.AiAnalysisMode

/** AI Analysis is on and the last passive Prompt API check reported the model as available. */
internal fun isAiReady(mode: AiAnalysisMode, status: Int?): Boolean =
    mode == AiAnalysisMode.AICORE && status == FeatureStatus.AVAILABLE

/**
 * Latest Prompt API [FeatureStatus] code from a passive check, or null
 * when none is stored or the last check failed. A null [persist] makes the store read-only.
 */
internal class AiCoreStatusStore(initial: Int?, private val persist: ((Int?) -> Unit)?) {
    private val writeLock = Any()
    private val current = MutableStateFlow(initial)
    val status: StateFlow<Int?> = current.asStateFlow()

    fun record(readiness: AiCoreReadiness) {
        val save = persist ?: return
        val code = (readiness as? AiCoreReadiness.Status)?.code
        // Checks finish on IO threads; persist and publish together so both keep the same latest value.
        synchronized(writeLock) {
            save(code)
            current.value = code
        }
    }

    companion object {
        private const val PREFS_NAME = "tidilo_ai_core_status_prefs"
        private const val KEY_FEATURE_STATUS = "feature_status"

        @Volatile
        private var instance: AiCoreStatusStore? = null

        internal val shared: AiCoreStatusStore
            get() = instance ?: synchronized(this) {
                instance ?: buildDefaultStore().also { instance = it }
            }

        /**
         * Installs [store] as the process-wide instance before anything creates the default one.
         * Only the instrumentation runner calls this, once, so no test depends on the device's status.
         */
        @VisibleForTesting
        internal fun initialize(store: AiCoreStatusStore) = synchronized(this) {
            check(instance == null) { "AiCoreStatusStore is already initialized" }
            instance = store
        }

        private fun buildDefaultStore(): AiCoreStatusStore {
            // JVM tests have no Application; the store then lives in memory only.
            val prefs = runCatching {
                TidiloApplication.instance.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }.getOrNull()
            val initial = runCatching {
                prefs?.takeIf { it.contains(KEY_FEATURE_STATUS) }?.getInt(KEY_FEATURE_STATUS, 0)
            }.getOrNull()
            return AiCoreStatusStore(initial) { code ->
                val _ = runCatching {
                    prefs?.edit { if (code == null) remove(KEY_FEATURE_STATUS) else putInt(KEY_FEATURE_STATUS, code) }
                }
            }
        }
    }
}
