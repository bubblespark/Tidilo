package me.bubblespark.tidilo.data

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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

/** The bottom bar alone on the Library tab, whose Japanese name is the longest. */
class FloatingNavigationTest {
    @get:Rule val composeRule = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val japanese = context.createConfigurationContext(
        Configuration(context.resources.configuration).apply { setLocale(Locale.JAPAN) }).resources
    private var fontScale by mutableFloatStateOf(1f)

    private fun show() = composeRule.setContent {
        CompositionLocalProvider(LocalResources provides japanese) {
            ViewportBox(360, 640, fontScale) {
                TidiloTheme(dynamicColor = false, blurEnabled = false) {
                    Box(Modifier.fillMaxSize()) {
                        TidiloFloatingNavigation(TopLevelDestination.LIBRARY, visible = true, onSelect = {}, onSave = {},
                            modifier = Modifier.align(Alignment.BottomCenter))
                    }
                }
            }
        }
    }

    @Test fun theBarStaysOnTheScreenWithLargeText() {
        fontScale = 2f
        show()
        val viewport = composeRule.onNodeWithTag(VIEWPORT_TAG).fetchSemanticsNode().boundsInRoot
        for (tag in listOf("floating_nav", "floating_nav_save")) {
            // boundsInRoot would be clipped to the screen, so it cannot show that the node leaves it.
            val node = composeRule.onNodeWithTag(tag).fetchSemanticsNode()
            val left = node.positionInRoot.x
            assertTrue("$tag at $left leaves $viewport", left >= viewport.left - 1 && left + node.size.width <= viewport.right + 1)
        }
    }

    @Test fun theLibraryTabKeepsItsNameWithOrWithoutItsLabel() {
        show()
        val name = japanese.getString(R.string.nav_library)
        composeRule.onNodeWithTag("floating_nav_library").assertTextEquals(name)
        composeRule.runOnIdle { fontScale = 2f }
        val tab = composeRule.onNodeWithTag("floating_nav_library").assertContentDescriptionEquals(name)
        assertTrue(tab.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text).isNullOrEmpty())
    }
}
