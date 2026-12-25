package me.bubblespark.tidilo.data

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.platform.app.InstrumentationRegistry
import java.util.Locale
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.ui.navigation.TidiloFloatingNavigation
import me.bubblespark.tidilo.ui.navigation.TopLevelDestination
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The bottom bar alone, with the Japanese names of its tabs. */
class FloatingNavigationTest {
    @get:Rule val composeRule = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val japanese = context.createConfigurationContext(
        Configuration(context.resources.configuration).apply { setLocale(Locale.JAPAN) }).resources
    private var selected by mutableStateOf(TopLevelDestination.DISCOVER)
    private var width by mutableStateOf(360)
    private var fontScale by mutableStateOf(1f)

    private fun show() = composeRule.setContent {
        CompositionLocalProvider(LocalResources provides japanese) {
            ViewportBox(width, 640, fontScale) {
                TidiloTheme(dynamicColor = false, blurEnabled = false) {
                    Box(Modifier.fillMaxSize()) {
                        TidiloFloatingNavigation(selected, visible = true, onSelect = {}, onSave = {},
                            modifier = Modifier.align(Alignment.BottomCenter))
                    }
                }
            }
        }
    }

    @Test fun theBarStaysOnTheScreenWithLargeText() {
        show()
        for (dp in listOf(360, 320)) for (scale in listOf(1f, 2f)) for (destination in TopLevelDestination.entries) {
            composeRule.runOnIdle { width = dp; fontScale = scale; selected = destination }
            composeRule.waitForIdle()
            val viewport = composeRule.onNodeWithTag(VIEWPORT_TAG).fetchSemanticsNode().boundsInRoot
            for (tag in listOf("floating_nav", "floating_nav_discover", "floating_nav_search", "floating_nav_save")) {
                val node = composeRule.onNodeWithTag(tag).fetchSemanticsNode()
                val left = node.positionInRoot.x
                assertTrue("$tag at $left leaves $viewport: $destination, $dp dp, font $scale",
                    left >= viewport.left - 1 && left + node.size.width <= viewport.right + 1)
            }
        }
    }

    @Test fun theLibraryTabKeepsItsNameWithOrWithoutItsLabel() {
        selected = TopLevelDestination.LIBRARY
        show()
        val name = japanese.getString(R.string.nav_library)
        composeRule.onNodeWithTag("floating_nav_library").assertTextEquals(name)
        composeRule.runOnIdle { width = 320; fontScale = 2f }
        val tab = composeRule.onNodeWithTag("floating_nav_library").assertContentDescriptionEquals(name)
        assertTrue(tab.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text).isNullOrEmpty())
    }
}
