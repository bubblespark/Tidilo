package me.bubblespark.tidilo.data

import android.accessibilityservice.AccessibilityService
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.changelog.ChangelogEntry
import me.bubblespark.tidilo.data.changelog.ChangelogRelease
import me.bubblespark.tidilo.data.changelog.ChangelogSection
import me.bubblespark.tidilo.ui.screens.changelog.ChangelogSections
import me.bubblespark.tidilo.ui.screens.changelog.PinnedSheetContent
import me.bubblespark.tidilo.ui.screens.changelog.WhatsNewSheet
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Layout and closing of the sheet that shows an update's changes. */
class WhatsNewSheetTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val sections = listOf(ChangelogSection("New features", List(12) {
        ChangelogEntry("Title ${it + 1}", "A description that is long enough to wrap onto more than one line. ".repeat(2))
    }))

    private val release = ChangelogRelease("1.1.0", LocalDate.of(2026, 2, 3), sections)

    @Test fun titleAndCloseStayWhileEntriesScroll() {
        composeRule.setContent {
            TidiloTheme(blurEnabled = false, dynamicColor = false) {
                Box(Modifier.size(360.dp, 600.dp)) { SheetContent() }
            }
        }
        val title = composeRule.onNode(hasText("Title"))
        val close = composeRule.onNode(hasText("Close") and hasClickAction())
        val titleTop = title.getUnclippedBoundsInRoot().top
        val closeTop = close.getUnclippedBoundsInRoot().top

        val last = composeRule.onNode(hasText("Title 12")).performScrollTo().assertIsDisplayed()

        assertEquals(titleTop, title.getUnclippedBoundsInRoot().top)
        assertEquals(closeTop, close.assertIsDisplayed().getUnclippedBoundsInRoot().top)
        assertTrue(last.getUnclippedBoundsInRoot().bottom <= closeTop)
    }

    @Test fun shortWindowWithLargeFontScrollsTheTitleAndKeepsClose() {
        composeRule.setContent {
            TidiloTheme(blurEnabled = false, dynamicColor = false) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                    Box(Modifier.size(DpSize(360.dp, 340.dp))) { SheetContent() }
                }
            }
        }
        val close = composeRule.onNode(hasText("Close") and hasClickAction()).assertIsDisplayed()
        composeRule.onNode(hasText("Title")).assertIsDisplayed()

        composeRule.onNode(hasText("Title 12")).performScrollTo().assertIsDisplayed()

        composeRule.onNode(hasText("Title")).assertIsNotDisplayed()
        close.assertIsDisplayed()
    }

    @Test fun closeButtonAndBackEachReportClosedOnce() {
        var shown by mutableStateOf(true)
        var closed = 0
        composeRule.setContent {
            TidiloTheme(blurEnabled = false, dynamicColor = false) {
                if (shown) WhatsNewSheet(release, onClosed = { closed++; shown = false })
            }
        }
        val title = hasText(composeRule.activity.getString(R.string.whats_new_title))
        composeRule.onNode(title).assertIsDisplayed()
        composeRule.onNode(historyButton).assertDoesNotExist()
        composeRule.onNode(closeButton).performClick()
        composeRule.waitUntil(5_000) { !shown }
        composeRule.onNode(title).assertDoesNotExist()
        composeRule.runOnIdle { assertEquals(1, closed) }

        shown = true
        composeRule.onNode(title).assertIsDisplayed()
        check(InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
        composeRule.waitUntil(5_000) { !shown }
        composeRule.runOnIdle { assertEquals(2, closed) }
    }

    @Test fun historyButtonClosesTheSheetBeforeOpeningTheHistory() {
        val events = showWithHistory()
        val closeTop = composeRule.onNode(closeButton).getUnclippedBoundsInRoot().top
        val history = composeRule.onNode(historyButton).performScrollTo().assertIsDisplayed()
        assertTrue(history.getUnclippedBoundsInRoot().bottom <= closeTop)

        history.performClick()
        composeRule.waitUntil(5_000) { events.size >= 2 }
        composeRule.runOnIdle { assertEquals(listOf("closed", "history"), events) }
    }

    @Test fun closingWithoutTheHistoryButtonDoesNotOpenTheHistory() {
        val events = showWithHistory()
        composeRule.onNode(closeButton).performClick()
        composeRule.waitUntil(5_000) { events.isNotEmpty() }
        composeRule.runOnIdle { assertEquals(listOf("closed"), events) }
    }

    private val closeButton get() = hasText(composeRule.activity.getString(R.string.common_close)) and hasClickAction()
    private val historyButton get() = hasText(composeRule.activity.getString(R.string.whats_new_history)) and hasClickAction()

    /** Shows the sheet as after an update and returns its callbacks in the order they ran. */
    private fun showWithHistory(): List<String> {
        val events = mutableListOf<String>()
        var shown by mutableStateOf(true)
        composeRule.setContent {
            TidiloTheme(blurEnabled = false, dynamicColor = false) {
                if (shown) {
                    WhatsNewSheet(release, onClosed = { events += "closed"; shown = false }, onOpenHistory = { events += "history" })
                }
            }
        }
        return events
    }

    @Composable
    private fun SheetContent() = PinnedSheetContent("Title", "Version 1.1.0", "Close", onClose = {}) {
        ChangelogSections(sections)
    }
}
