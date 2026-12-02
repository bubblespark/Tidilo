package me.bubblespark.tidilo.ui.screens.settings

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RssSettingsViewModelTest {

    @Test
    fun verifyConstructorSupportsSavedStateFactory() {
        val constructors = RssSettingsViewModel::class.java.declaredConstructors
        val hasDefaultConstructor = constructors.any { constructor ->
            val types = constructor.parameterTypes
            types.size == 4 &&
                types[0] == Application::class.java &&
                types[1] == SavedStateHandle::class.java &&
                types[2] == java.lang.Integer.TYPE &&
                types[3].name == "kotlin.jvm.internal.DefaultConstructorMarker"
        }
        assertFalse(
            "RssSettingsViewModel must not generate a synthetic default-SavedStateHandle constructor",
            hasDefaultConstructor
        )

        val hasTwoArgConstructor = RssSettingsViewModel::class.java.constructors.any { constructor ->
            constructor.parameterTypes.contentEquals(
                arrayOf(Application::class.java, SavedStateHandle::class.java)
            )
        }
        assertTrue(
            "RssSettingsViewModel should have public (Application, SavedStateHandle) constructor",
            hasTwoArgConstructor
        )
    }

    @Test
    fun verifyProguardRulesRetainViewModels() {
        val proguardCandidates = listOf(
            File("proguard-rules.pro"),
            File("app/proguard-rules.pro")
        )
        val proguardFile = proguardCandidates.firstOrNull { it.exists() }
            ?: throw AssertionError("Could not find proguard-rules.pro in $proguardCandidates")
        val content = proguardFile.readText()

        assertTrue(
            "Proguard rules must keep ViewModel class members with <init>(...)",
            content.contains("-keepclassmembers class * extends androidx.lifecycle.ViewModel")
        )
        assertTrue(
            "Proguard rules must keep ViewModel classes",
            content.contains("-keep class * extends androidx.lifecycle.ViewModel")
        )
    }

    @Test
    fun cancelledSettingsInitializationIsNotReportedAsLoadFailure() = runTest {
        val thrown = runCatching { loadRssSettings { throw CancellationException("Fixture cancellation") } }.exceptionOrNull()
        assertTrue("Cancellation must propagate instead of becoming a load state", thrown is CancellationException)
    }

    @Test
    fun settingsInitializationFailureIsReportedAndSuccessIsReady() = runTest {
        assertEquals(StorageLoad.Error, loadRssSettings { throw IOException("Fixture settings failure") })
        assertEquals(StorageLoad.Ready(Unit), loadRssSettings { })
    }
}
