package me.bubblespark.tidilo.data

import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.bubblespark.tidilo.ui.components.HeaderDefaults
import me.bubblespark.tidilo.ui.components.TidiloFrostedHeader
import me.bubblespark.tidilo.ui.components.TidiloHeaderRow
import me.bubblespark.tidilo.ui.components.TidiloScreenScaffold
import me.bubblespark.tidilo.ui.components.TidiloPageHeader
import me.bubblespark.tidilo.ui.components.screenSystemInsets
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Measures actual layouts rather than asserting on the geometry implementation. */
class HeaderScaffoldTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Composable
    private fun expectedPinnedBodyTopPadding(): Dp = screenSystemInsets().asPaddingValues().calculateTopPadding() +
        HeaderDefaults.rowHeight() + HeaderDefaults.FadeHeight + HeaderDefaults.ClearanceGap

    private fun mount(content: @Composable () -> Unit) {
        // MainActivity draws edge to edge; header clearance includes the status-bar inset.
        composeRule.runOnUiThread { composeRule.activity.enableEdgeToEdge() }
        composeRule.setContent { TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) { content() } }
    }

    @Test fun pageHeaderKeepsSubtitleAndActionSlots() {
        var resets = 0
        mount {
            TidiloPageHeader("Debug", {}, subtitle = { Text("Device details") }, actions = {
                IconButton({ resets++ }) { Text("Reset") }
            })
        }
        composeRule.awaitNode(hasText("Device details"))
        composeRule.clickNode(composeRule.awaitNode(hasText("Reset")))
        assertEquals(1, resets)
    }

    @Test fun stableGeometryAcrossTitleSizesSubtitlesAndFontScales() {
        val scale = mutableStateOf(1f)
        val titleSize = mutableStateOf(28)
        val subtitle = mutableStateOf(true)
        var action = Rect.Zero
        var header = Rect.Zero
        var body = Rect.Zero
        var expectedTop = 0f
        var rowHeight = 0f
        var density = 1f
        var titleLeft = 0f
        mount {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale.value)) {
                val d = LocalDensity.current
                density = d.density
                expectedTop = with(d) { expectedPinnedBodyTopPadding().toPx() }
                rowHeight = with(d) { HeaderDefaults.rowHeight().toPx() }
                Box(Modifier.size(320.dp, 500.dp)) {
                    TidiloScreenScaffold(header = {
                        TidiloFrostedHeader(
                            title = { Text("日本語 Long collection", modifier = Modifier.onGloballyPositioned { titleLeft = it.boundsInRoot().left }, fontSize = titleSize.value.sp, maxLines = 1) },
                            modifier = Modifier.onGloballyPositioned { header = it.boundsInRoot() },
                            subtitle = if (subtitle.value) ({ Text("12 bookmarks") }) else null,
                            navigationIcon = if (titleSize.value == 23) ({
                                IconButton({}, Modifier.padding(end = 4.dp).size(48.dp)) { Text("B") }
                            }) else null,
                            actions = { IconButton({}, Modifier.size(48.dp).onGloballyPositioned { action = it.boundsInRoot() }) { Text("A") } }
                        )
                    }) { padding ->
                        Box(Modifier.fillMaxSize().padding(padding)) {
                            Box(Modifier.size(24.dp).onGloballyPositioned { body = it.boundsInRoot() })
                        }
                    }
                }
            }
        }
        for (fontScale in listOf(1f, 1.3f, 2f)) {
            composeRule.runOnUiThread { scale.value = fontScale }
            composeRule.waitForIdle()
            val centers = mutableListOf<Float>()
            for (size in listOf(28, 23, 20, 17)) {
                composeRule.runOnUiThread { titleSize.value = size; subtitle.value = size != 20 }
                composeRule.waitForIdle()
                composeRule.runOnUiThread {
                    centers += action.center.y
                    assertEquals(expectedTop, body.top, 1.1f)
                    assertEquals((if (size == 23) 60f else 20f) * density, titleLeft, 1.1f)
                    assertEquals(6f * density, body.top - header.bottom, 1.1f)
                    assertTrue(action.width >= 48f * density - 1f)
                    assertEquals(312f * density, action.right, 1.1f)
                    assertTrue(action.top >= header.top)
                    assertTrue(action.bottom <= header.bottom - 18f * density + 1f)
                    if (fontScale == 1f) assertEquals(80f * density, rowHeight, 1.1f)
                }
            }
            assertEquals(centers.min(), centers.max(), 1f)
        }
    }

    @Test fun pinnedHeaderKeepsFadeClearanceAndRespectsHeaderVisible() {
        val visible = mutableStateOf(true)
        var attached = false
        var bodyTop = 0f
        var expectedTop = 0f
        mount {
            val density = LocalDensity.current
            expectedTop = with(density) { expectedPinnedBodyTopPadding().toPx() }
            TidiloScreenScaffold(
                header = {
                    TidiloFrostedHeader(title = { Text("Settings") })
                    DisposableEffect(Unit) { attached = true; onDispose { attached = false } }
                },
                headerVisible = visible.value
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding)) {
                    Box(Modifier.size(24.dp).onGloballyPositioned { bodyTop = it.boundsInRoot().top })
                }
            }
        }
        composeRule.waitForIdle()
        assertTrue(attached)
        assertEquals(expectedTop, bodyTop, 1.1f)
        composeRule.runOnUiThread { visible.value = false }
        composeRule.waitForIdle()
        assertFalse(attached)
        assertEquals(expectedTop, bodyTop, 1.1f)
    }

    @Test fun scrollAwayHeaderTracksShortLeadingItemAndControlsScrim() {
        val active = mutableStateOf(true)
        var header = Rect.Zero
        var density = 1f
        lateinit var listState: androidx.compose.foundation.lazy.LazyListState
        mount {
            density = LocalDensity.current.density
            listState = rememberLazyListState()
            Box(Modifier.size(320.dp, 500.dp)) {
                TidiloScreenScaffold(
                    header = {
                        TidiloHeaderRow(
                            title = { Text("Scroll Header") },
                            modifier = Modifier.onGloballyPositioned { header = it.boundsInRoot() }
                        )
                    },
                    headerScrollState = listState,
                    headerScrollActive = { active.value }
                ) { padding ->
                    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = padding) {
                        item(key = "short_first") {
                            Box(Modifier.fillMaxWidth().height(48.dp)) { Text("Short item") }
                        }
                        items(40, key = { "row_$it" }) { index ->
                            Box(Modifier.fillMaxWidth().height(80.dp)) { Text("Row $index") }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val initialTop = header.top
        fun scrimNodes() = composeRule.onAllNodes(hasTestTag("header_status_bar_scrim"), useUnmergedTree = true)
            .fetchSemanticsNodes()
        fun scrollByPx(deltaY: Float) {
            composeRule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy))[0]
                .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, deltaY) }
            composeRule.waitForIdle()
        }

        assertTrue("Scrim must be hidden at scroll 0", scrimNodes().isEmpty())

        // Scroll <= 8.dp: header moves 1:1 and scrim stays hidden.
        scrollByPx(5f * density)
        assertEquals(initialTop - 5f * density, header.top, 2f)
        assertTrue("Scrim must stay hidden at <= 8dp", scrimNodes().isEmpty())

        // Scroll > 8.dp: scrim appears and header keeps tracking item 0.
        scrollByPx(5f * density)
        assertEquals(initialTop - 10f * density, header.top, 2f)
        assertTrue("Scrim must appear past 8dp", scrimNodes().isNotEmpty())

        // Scroll to 64.dp (past the 48.dp leading item, within headerHeight) with no teleport.
        scrollByPx(54f * density)
        assertTrue("Leading 48dp item should have passed contentPadding.top", listState.firstVisibleItemIndex > 0)
        assertEquals(0, listState.layoutInfo.visibleItemsInfo.first().index)
        assertEquals(initialTop - 64f * density, header.top, 2f)

        // Scroll past header height without mid-list re-entry, then return smoothly through 64.dp.
        scrollByPx(156f * density)
        assertTrue("Header must scroll completely out of view", header.bottom <= 1f)
        scrollByPx(-20f * density)
        assertTrue("Slight upward scroll mid-list must not re-show header", header.bottom <= 1f)
        scrollByPx(-136f * density)
        assertEquals(initialTop - 64f * density, header.top, 2f)

        // Inactive scroll state resets header offset to 0 and hides scrim.
        composeRule.runOnUiThread { active.value = false }
        composeRule.waitForIdle()
        assertEquals(initialTop, header.top, 1.1f)
        assertTrue("Scrim must be hidden when headerScrollActive is false", scrimNodes().isEmpty())
    }

    @Test fun scrollAwayHeaderTracksShortFullSpanLeadingGridItemInBothDirections() {
        var header = Rect.Zero
        var density = 1f
        lateinit var gridState: LazyGridState
        mount {
            density = LocalDensity.current.density
            gridState = rememberLazyGridState()
            Box(Modifier.size(320.dp, 500.dp)) {
                TidiloScreenScaffold(
                    header = {
                        TidiloHeaderRow(
                            title = { Text("Search Grid Header") },
                            modifier = Modifier.onGloballyPositioned { header = it.boundsInRoot() }
                        )
                    },
                    headerScrollState = gridState
                ) { padding ->
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        state = gridState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = padding
                    ) {
                        item(key = "short_full_span", span = { GridItemSpan(maxLineSpan) }) {
                            Box(Modifier.fillMaxWidth().height(56.dp)) { Text("Search input") }
                        }
                        items(40, key = { "cell_$it" }) { index ->
                            Box(Modifier.fillMaxWidth().height(100.dp)) { Text("Cell $index") }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val initialTop = header.top
        fun scrimNodes() = composeRule.onAllNodes(hasTestTag("header_status_bar_scrim"), useUnmergedTree = true)
            .fetchSemanticsNodes()
        fun scrollByPx(deltaY: Float) {
            composeRule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy))[0]
                .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, deltaY) }
            composeRule.waitForIdle()
        }

        assertTrue("Scrim must be hidden at scroll 0", scrimNodes().isEmpty())

        // Scroll 64.dp (past 56.dp full-span leading item, within header height) with no teleport.
        scrollByPx(64f * density)
        assertTrue("Full-span 56dp leading item should have passed contentPadding.top", gridState.firstVisibleItemIndex > 0)
        assertEquals(0, gridState.layoutInfo.visibleItemsInfo.first().index)
        assertEquals(initialTop - 64f * density, header.top, 2f)
        assertTrue("Scrim must appear past 8dp", scrimNodes().isNotEmpty())

        // Scroll past header height without mid-grid re-entry, then scroll smoothly back to top.
        scrollByPx(156f * density)
        assertTrue("Header must scroll completely out of view", header.bottom <= 1f)
        scrollByPx(-20f * density)
        assertTrue("Slight upward scroll mid-grid must not re-show header", header.bottom <= 1f)
        scrollByPx(-136f * density)
        assertEquals(initialTop - 64f * density, header.top, 2f)
        scrollByPx(-64f * density)
        assertEquals(initialTop, header.top, 2f)
        assertTrue("Scrim must hide again at scroll 0", scrimNodes().isEmpty())
    }
}
