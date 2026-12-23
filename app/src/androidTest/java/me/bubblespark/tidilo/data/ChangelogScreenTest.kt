package me.bubblespark.tidilo.data

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import java.time.LocalDate
import java.util.Locale
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.changelog.ChangelogEntry
import me.bubblespark.tidilo.data.changelog.ChangelogRelease
import me.bubblespark.tidilo.data.changelog.ChangelogSection
import me.bubblespark.tidilo.ui.screens.changelog.ChangelogContent
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The list of released versions and the sheet each one opens. */
class ChangelogScreenTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun release(version: String, date: LocalDate) =
        ChangelogRelease(version, date, listOf(ChangelogSection("New features", listOf(ChangelogEntry("Entry $version", "Text.")))))

    private val releases = listOf(release("1.1.0", LocalDate.of(2026, 2, 3)), release("1.0.0", LocalDate.of(2026, 1, 2)))

    private fun string(id: Int, vararg args: Any) = composeRule.activity.getString(id, *args)
    private fun row(version: String) =
        composeRule.onNode(hasText(string(R.string.whats_new_version, version)) and hasClickAction())
    private val sheet get() = composeRule.onNode(hasText(string(R.string.whats_new_title)))

    private fun closeSheet() {
        composeRule.onNode(hasText(string(R.string.common_close)) and hasClickAction()).performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodes(hasText(string(R.string.whats_new_title))).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun showContent() = composeRule.setContent {
        TidiloTheme(blurEnabled = false, dynamicColor = false) { ChangelogContent(releases, onNavigateBack = {}) }
    }

    @Test fun listsVersionsNewestFirstWithDates() {
        composeRule.setContent {
            val english = Configuration(LocalConfiguration.current).apply { setLocale(Locale.ENGLISH) }
            CompositionLocalProvider(LocalConfiguration provides english) {
                TidiloTheme(blurEnabled = false, dynamicColor = false) { ChangelogContent(releases, onNavigateBack = {}) }
            }
        }
        val newest = row("1.1.0").assertIsDisplayed().assert(hasText("February 3, 2026"))
        val oldest = row("1.0.0").assertIsDisplayed().assert(hasText("January 2, 2026"))
        assertTrue(newest.getUnclippedBoundsInRoot().bottom <= oldest.getUnclippedBoundsInRoot().top)
        newest.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        composeRule.onNode(hasText("Entry", substring = true)).assertDoesNotExist()
    }

    @Test fun datesFollowTheAppLanguage() {
        composeRule.setContent {
            val japanese = Configuration(LocalConfiguration.current).apply { setLocale(Locale.JAPANESE) }
            CompositionLocalProvider(LocalConfiguration provides japanese) {
                TidiloTheme(blurEnabled = false, dynamicColor = false) { ChangelogContent(releases, onNavigateBack = {}) }
            }
        }
        composeRule.onNode(hasText("2026年2月3日")).assertIsDisplayed()
    }

    @Test fun versionOpensItsChangesAndCloseReturnsToTheList() {
        showContent()
        row("1.0.0").performClick()
        sheet.assertIsDisplayed()
        composeRule.onNode(hasText("Entry 1.0.0")).assertIsDisplayed()
        composeRule.onNode(hasText("Entry 1.1.0")).assertDoesNotExist()
        composeRule.onNode(hasText(string(R.string.whats_new_history))).assertDoesNotExist()

        closeSheet()
        row("1.1.0").performClick()
        composeRule.onNode(hasText("Entry 1.1.0")).assertIsDisplayed()
        closeSheet()
        row("1.0.0").assertIsDisplayed()
    }

    /** The versions load again after recreation, so the restored state has to outlast a moment without them. */
    @Test fun recreationKeepsTheScrollPositionAndTheOpenVersion() {
        val many = List(60) { release("1.${60 - it}.0", LocalDate.of(2026, 1, 1)) }
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent {
            var loaded by remember { mutableStateOf<List<ChangelogRelease>?>(null) }
            LaunchedEffect(Unit) {
                withFrameNanos { }
                loaded = many
            }
            TidiloTheme(blurEnabled = false, dynamicColor = false) { ChangelogContent(loaded, onNavigateBack = {}) }
        }
        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(30)
        val top = row("1.30.0").assertIsDisplayed().getUnclippedBoundsInRoot().top

        restoration.emulateSavedInstanceStateRestore()
        assertEquals(top, row("1.30.0").assertIsDisplayed().getUnclippedBoundsInRoot().top)

        row("1.30.0").performClick()
        composeRule.onNode(hasText("Entry 1.30.0")).assertIsDisplayed()
        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNode(hasText("Entry 1.30.0")).assertIsDisplayed()
        closeSheet()
        row("1.30.0").assertIsDisplayed()
    }
}
