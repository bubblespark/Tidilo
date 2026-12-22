package me.bubblespark.tidilo.data

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.config.BackgroundMotion
import me.bubblespark.tidilo.config.BackgroundPalette
import me.bubblespark.tidilo.ui.components.AmbientLightingState
import me.bubblespark.tidilo.ui.components.CacheVisualSource
import me.bubblespark.tidilo.ui.components.CenteredCardLight
import me.bubblespark.tidilo.ui.components.LocalAmbientLighting
import me.bubblespark.tidilo.ui.components.LocalCacheVisualSource
import me.bubblespark.tidilo.ui.components.SingletonCacheVisualAdapter
import me.bubblespark.tidilo.ui.components.centerCardKey
import me.bubblespark.tidilo.ui.components.domainAccent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The moving background's card color on lists that have no light of their own (Library's views, Search). */
class CenteredCardLightTest {
    @get:Rule val composeRule = createComposeRule()
    private val motion = AppConfig.backgroundMotion.value
    private val palette = AppConfig.backgroundPalette.value
    private val lighting = AmbientLightingState()
    private val list = LazyListState()
    private val domains = listOf("one.example", "two.example", "three.example", "four.example")
    private val icons = FakeIcons()
    private var empty by mutableStateOf(false)
    private var reducedMotion by mutableStateOf(false)

    /** Icon colors that arrive when the test says so. */
    private class FakeIcons : CacheVisualSource by SingletonCacheVisualAdapter {
        val loaded = mutableMapOf<String, Color>()
        val updates = MutableSharedFlow<Long>(extraBufferCapacity = 1)
        override fun getCachedIconBitmap(domain: String): ImageBitmap? = if (domain in loaded) ImageBitmap(1, 1) else null
        override fun getCachedDominantColor(domain: String): Color? = loaded[domain]
        override suspend fun getDominantColor(context: Context?, domain: String) = resolveInstantDomainAccentColor(domain)
        override suspend fun loadIconFromDisk(context: Context?, domain: String): ImageBitmap? = getCachedIconBitmap(domain)
        override fun observeIconUpdates(domain: String?) = updates
    }

    @After fun restore() {
        AppConfig.setBackgroundMotion(motion)
        AppConfig.setBackgroundPalette(palette)
    }

    private fun show(motion: BackgroundMotion) {
        AppConfig.setBackgroundMotion(motion)
        AppConfig.setBackgroundPalette(BackgroundPalette.CARDS)
        composeRule.setContent {
            CompositionLocalProvider(LocalAmbientLighting provides lighting, LocalCacheVisualSource provides icons) {
                CenteredCardLight(AmbientLightingState.SEARCH_OWNER,
                    empty = { empty },
                    isScrolling = { list.isScrollInProgress },
                    centerKey = { list.centerCardKey { it != "header" } },
                    reducedMotion = reducedMotion // The device setting must not decide what this test sees.
                ) { domainAccent(it as String) }
                LazyColumn(Modifier.size(100.dp).testTag("list"), list) {
                    // Taller than a card and nearest the center, but not a card.
                    item(key = "header") { Box(Modifier.fillMaxWidth().height(60.dp)) }
                    items(domains, key = { it }) { Box(Modifier.fillMaxWidth().height(100.dp)) }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun light() = lighting.colorOf(AmbientLightingState.SEARCH_OWNER)
    private fun accent(domain: String) = icons.resolveInstantDomainAccentColor(domain)
    private fun centered() = composeRule.runOnUiThread { list.centerCardKey { it != "header" } } as String

    @Test fun followsTheCardInTheCenter() {
        show(BackgroundMotion.AURORA)
        assertNotEquals(accent("one.example"), accent("three.example"))
        assertEquals(accent("one.example"), light())
        composeRule.runOnIdle { runBlocking { list.scrollToItem(3) } }
        composeRule.waitUntil(5_000) { light() == accent("three.example") }
    }

    @Test fun keepsItsColorUntilTheListRests() {
        show(BackgroundMotion.AURORA)
        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithTag("list").performTouchInput {
            down(center)
            repeat(4) { moveBy(Offset(0f, -height * 0.6f)) }
        }
        composeRule.mainClock.advanceTimeBy(1_000)
        assertNotEquals("one.example", centered())
        assertEquals("while the finger is down", accent("one.example"), light())
        composeRule.onNodeWithTag("list").performTouchInput { up() }
        composeRule.mainClock.autoAdvance = true
        composeRule.waitUntil(5_000) { light() != accent("one.example") }
        composeRule.waitForIdle()
        assertEquals(accent(centered()), light())
    }

    @Test fun takesTheIconColorThatLoadsLater() {
        show(BackgroundMotion.AURORA)
        val generated = light()
        assertNotEquals(Color.Red, generated)
        composeRule.runOnIdle {
            icons.loaded["one.example"] = Color.Red
            assertTrue(icons.updates.tryEmit(1L))
        }
        composeRule.waitUntil(5_000) { light() == Color.Red }
    }

    @Test fun dropsTheColorWhenNoCardIsShown() {
        show(BackgroundMotion.AURORA)
        assertEquals(accent("one.example"), light())
        composeRule.runOnIdle { empty = true }
        composeRule.waitForIdle()
        assertEquals(null, light())
        composeRule.runOnIdle { empty = false }
        composeRule.waitForIdle()
        assertEquals(accent("one.example"), light())
    }

    @Test fun dropsTheColorWhenAnimationsAreTurnedOff() {
        show(BackgroundMotion.AURORA)
        assertEquals(accent("one.example"), light())
        composeRule.runOnIdle { reducedMotion = true }
        composeRule.waitForIdle()
        assertEquals(null, light())
    }

    @Test fun publishesNothingWithoutAMovingBackground() {
        show(BackgroundMotion.NONE)
        assertEquals(null, light())
    }
}
