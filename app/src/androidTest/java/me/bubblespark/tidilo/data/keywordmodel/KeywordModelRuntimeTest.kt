package me.bubblespark.tidilo.data.keywordmodel

import ai.onnxruntime.OnnxTensor
import android.content.pm.PackageManager
import android.system.Os
import androidx.test.platform.app.InstrumentationRegistry
import dalvik.system.PathClassLoader
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.LongBuffer

class KeywordModelRuntimeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun runtimeIsFoundOnlyWhereItsLibraryIs() {
        assertTrue(isKeywordModelRuntimeAvailable())
        assertFalse(isKeywordModelRuntimeAvailable(PathClassLoader("", null)))
    }

    /** An update of ONNX Runtime can bring the provider back, under this or another name. */
    @Test
    fun runtimeTelemetryIsNotInTheApp() {
        val app = instrumentation.targetContext
        val providers = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PROVIDERS).providers.orEmpty()

        assertEquals(emptyList<String>(), providers.map { it.name }.filter { it.startsWith("ai.onnxruntime") })
    }

    /** `tools/make_tiny_keyword_model.py` makes the model: each score is 0.4 * (output + 1) * round(id / 0.4). */
    @Test
    fun openedRuntimeRunsAModelWithTelemetryOff() {
        val model = instrumentation.context.assets.open("tiny-keyword-model.onnx").use { it.readBytes() }

        val runtime = openKeywordModelRuntime()

        assertEquals("1", Os.getenv("ORT_DISABLE_TELEMETRY"))
        val shape = longArrayOf(1, 3)
        runtime.createSession(model).use { session ->
            OnnxTensor.createTensor(runtime, LongBuffer.wrap(longArrayOf(51, 102, 255)), shape).use { ids ->
                OnnxTensor.createTensor(runtime, LongBuffer.wrap(longArrayOf(1, 1, 0)), shape).use { mask ->
                    session.run(mapOf("ids" to ids, "mask" to mask)).use { result ->
                        val logits = result[0] as OnnxTensor
                        assertArrayEquals(longArrayOf(1, 3, 29), logits.info.shape)
                        val expected = listOf(51.2f, 102f, 0f).flatMap { piece -> List(29) { piece * (it + 1) } }
                        val actual = FloatArray(expected.size).also(logits.floatBuffer::get)
                        assertArrayEquals(expected.toFloatArray(), actual, 0.001f)
                    }
                }
            }
        }
    }
}
