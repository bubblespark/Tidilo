package me.bubblespark.tidilo.data.keywordmodel

import ai.onnxruntime.OrtEnvironment
import android.system.Os
import dalvik.system.BaseDexClassLoader
import me.bubblespark.tidilo.BuildConfig

/**
 * Whether the running process can use the runtime of the keyword model. Loads nothing.
 *
 * The app holds the runtime only for some processors, and [classLoader] looks for the one of this process.
 */
internal fun isKeywordModelRuntimeAvailable(
    classLoader: ClassLoader? = BuildConfig::class.java.classLoader
): Boolean = (classLoader as? BaseDexClassLoader)?.findLibrary("onnxruntime4j_jni") != null

// Once per process, because setting an environment variable is not safe on two threads at the same time.
private val runtime by lazy {
    Os.setenv("ORT_DISABLE_TELEMETRY", "1", true)
    OrtEnvironment.getEnvironment()
}

/**
 * The only way to open the runtime. Call it before any other class of ONNX Runtime.
 *
 * ONNX Runtime reports usage to Microsoft unless its switch is set when it starts.
 */
internal fun openKeywordModelRuntime(): OrtEnvironment = runtime
