package me.bubblespark.tidilo.data

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.paging.PagingData
import androidx.paging.compose.collectAsLazyPagingItems
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.config.BackgroundMotion
import me.bubblespark.tidilo.config.BackgroundPalette
import me.bubblespark.tidilo.ui.components.AmbientLightingState
import me.bubblespark.tidilo.ui.components.CenteredCardLight
import me.bubblespark.tidilo.ui.components.LocalAmbientLighting
import me.bubblespark.tidilo.ui.components.LocalCacheVisualSource
import me.bubblespark.tidilo.ui.components.SingletonCacheVisualAdapter
import me.bubblespark.tidilo.ui.components.centerCardKey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test

/** The moving background's card color on lists that have no light of their own (Library's newest list, Search). */
class CenteredCardLightTest {
    @get:Rule val composeRule = createComposeRule()
    private val motion = AppConfig.backgroundMotion.value
    private val palette = AppConfig.backgroundPalette.value
    private val lighting = AmbientLightingState()
    private val list = LazyListState()
    private val domains = listOf("one.example", "two.example", "three.example", "four.example")

    @After fun restore() {
        AppConfig.setBackgroundMotion(motion)
        AppConfig.setBackgroundPalette(palette)
    }

    private fun show(motion: BackgroundMotion) {
        AppConfig.setBackgroundMotion(motion)
        AppConfig.setBackgroundPalette(BackgroundPalette.CARDS)
        val pages = flowOf(PagingData.from(domains))
        composeRule.setContent {
            CompositionLocalProvider(LocalAmbientLighting provides lighting, LocalCacheVisualSource provides SingletonCacheVisualAdapter) {
                val items = pages.collectAsLazyPagingItems()
                CenteredCardLight(AmbientLightingState.SEARCH_OWNER, items,
                    isScrolling = { list.isScrollInProgress },
                    centerKey = { list.centerCardKey { it != "header" } }, keyOf = { it }, domainOf = { it })
                LazyColumn(Modifier.size(100.dp).testTag("list"), list) {
                    // Taller than a card and nearest the center, but not a card.
                    item(key = "header") { Box(Modifier.fillMaxWidth().height(60.dp)) }
                    items(items.itemCount, key = { items.peek(it)!! }) { Box(Modifier.fillMaxWidth().height(100.dp)) }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun light() = lighting.colorOf(AmbientLightingState.SEARCH_OWNER)
    private fun accent(domain: String) = SingletonCacheVisualAdapter.resolveInstantDomainAccentColor(domain)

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
        assertNotEquals("one.example", composeRule.runOnUiThread { list.centerCardKey { it != "header" } })
        assertEquals("while the finger is down", accent("one.example"), light())
        composeRule.onNodeWithTag("list").performTouchInput { up() }
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        composeRule.waitUntil(5_000) { light() != accent("one.example") }
        assertEquals(accent(composeRule.runOnUiThread { list.centerCardKey { it != "header" } } as String), light())
    }

    @Test fun publishesNothingWithoutAMovingBackground() {
        show(BackgroundMotion.NONE)
        assertEquals(null, light())
    }
}
