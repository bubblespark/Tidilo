package me.bubblespark.tidilo.ui.screens.howto

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.AiCoreStatusStore
import me.bubblespark.tidilo.data.keywordmodel.isKeywordModelRuntimeAvailable
import me.bubblespark.tidilo.ui.components.HeaderDefaults
import me.bubblespark.tidilo.ui.components.TidiloPageHeader
import me.bubblespark.tidilo.ui.components.TidiloScreenScaffold
import me.bubblespark.tidilo.ui.components.screenSystemInsets
import me.bubblespark.tidilo.ui.screens.library.isDetailAiActionVisible

private val Gap = 16.dp
private val MaxWidth = 840.dp
private val MaxWidthLargeText = 480.dp
private const val MAX_COLUMNS = 4

/** From this font scale the guide stays in one column. */
internal const val LARGE_TEXT = 1.5f

/** The space around the content of a guide page, below the header and inside the insets. */
@Composable
internal fun guidePadding(scaffold: PaddingValues, margin: Dp): PaddingValues {
    val direction = LocalLayoutDirection.current
    return PaddingValues(
        start = scaffold.calculateStartPadding(direction) - HeaderDefaults.HorizontalPadding + margin,
        top = scaffold.calculateTopPadding(),
        end = scaffold.calculateEndPadding(direction) - HeaderDefaults.HorizontalPadding + margin,
        bottom = scaffold.calculateBottomPadding() + margin
    )
}

@Composable
internal fun PaddingValues.horizontal(): Dp =
    calculateStartPadding(LocalLayoutDirection.current) + calculateEndPadding(LocalLayoutDirection.current)

/** [wide] cards fill a phone's width. The save card has no [body], [scene], and [page]: it shows steps with their own scene. */
private class HowToCard(
    @StringRes val title: Int,
    @StringRes val body: Int?,
    val scene: Scene?,
    val page: HowToPage? = null,
    val wide: Boolean = false
)

private val cards = listOf(
    HowToCard(R.string.how_to_save_title, null, null, wide = true),
    HowToCard(R.string.how_to_meet_title, R.string.how_to_meet_body, MeetScene, HowToPage.MEET, wide = true),
    HowToCard(R.string.how_to_library_title, R.string.how_to_library_body, GroupScene, HowToPage.LIBRARY),
    HowToCard(R.string.how_to_find_title, R.string.how_to_find_body, FindScene, HowToPage.FIND),
    HowToCard(R.string.how_to_rss_title, R.string.how_to_rss_body, RssScene, HowToPage.RSS),
    HowToCard(R.string.how_to_hide_title, R.string.how_to_hide_body, HideScene, HowToPage.HIDE),
    HowToCard(R.string.how_to_backup_title, R.string.how_to_backup_body, BackupScene, HowToPage.BACKUP),
    HowToCard(R.string.how_to_browser_title, R.string.how_to_browser_body, BrowserScene, HowToPage.BROWSER),
    HowToCard(R.string.keyword_model_intro_title, R.string.how_to_keywords_body, KeywordsScene, HowToPage.KEYWORDS, wide = true),
    HowToCard(R.string.how_to_ai_title, R.string.how_to_ai_body, AiScene, HowToPage.AI, wide = true)
)

/** What Tidilo does and how, in moving pictures (docs/how_to_guide.md). */
@Composable
fun HowToScreen(
    onNavigateBack: () -> Unit,
    onOpen: (HowToPage) -> Unit,
    aiCoreStatus: StateFlow<Int?> = AiCoreStatusStore.shared.status,
    canRunModel: Boolean = remember { isKeywordModelRuntimeAvailable() }
) {
    val aiStatus by aiCoreStatus.collectAsStateWithLifecycle()
    val showAi = isDetailAiActionVisible(aiStatus)
    TidiloScreenScaffold(contentWindowInsets = screenSystemInsets(), header = {
        TidiloPageHeader(title = stringResource(R.string.how_to_title), onNavigateBack = onNavigateBack)
    }) { padding ->
        val margins = guidePadding(padding, Gap)
        // Measured once around the list: the rows are lazy items.
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val largeText = LocalDensity.current.fontScale >= LARGE_TEXT
            val width = (maxWidth - margins.horizontal()).coerceAtMost(if (largeText) MaxWidthLargeText else MaxWidth)
            val columns = if (largeText || width < 308.dp) 1
                else ((width + Gap) / (150.dp + Gap)).toInt().coerceIn(2, MAX_COLUMNS)
            val cell = (width - Gap * (columns - 1)) / columns
            val rows = remember(columns, showAi, canRunModel) {
                rows(cards.filter { (showAi || it.page != HowToPage.AI) && (canRunModel || it.page != HowToPage.KEYWORDS) }, columns)
            }
            LazyColumn(
                Modifier.fillMaxSize().testTag("how_to_list"),
                contentPadding = margins,
                verticalArrangement = Arrangement.spacedBy(Gap),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                items(rows, key = { it.first().title }, contentType = { it.size }) { row ->
                    Row(Modifier.width(width).height(IntrinsicSize.Min), Arrangement.spacedBy(Gap)) {
                        for (card in row) {
                            val span = card.span(columns)
                            GuideCard(card, cell * span + Gap * (span - 1), onOpen)
                        }
                    }
                }
            }
        }
    }
}

private fun HowToCard.span(columns: Int) = if (!wide) 1 else if (columns == MAX_COLUMNS) 2 else columns

/** Fills rows of [columns] in order. */
private fun rows(cards: List<HowToCard>, columns: Int): List<List<HowToCard>> {
    val rows = mutableListOf<MutableList<HowToCard>>()
    var free = 0
    for (card in cards) {
        val span = card.span(columns)
        if (span > free) {
            rows += mutableListOf<HowToCard>()
            free = columns
        }
        rows.last() += card
        free -= span
    }
    return rows
}

@Composable
private fun GuideCard(card: HowToCard, width: Dp, onOpen: (HowToPage) -> Unit) {
    val color = MaterialTheme.colorScheme.surfaceContainerHigh
    val modifier = Modifier.width(width).fillMaxHeight()
    val scene = card.scene
    val page = card.page
    if (scene == null || page == null) Surface(modifier, MaterialTheme.shapes.large, color) { SaveContent(width) }
    else Surface({ onOpen(page) }, modifier.semantics { role = Role.Button }, shape = MaterialTheme.shapes.medium, color = color) {
        CardContent(card, scene)
    }
}

@Composable
private fun CardContent(card: HowToCard, scene: Scene) {
    Column {
        HowToScene(scene, Modifier.background(MaterialTheme.colorScheme.primaryContainer).fillMaxWidth())
        val side = if (card.wide) 20.dp else 16.dp
        Column(Modifier.padding(start = side, top = 12.dp, end = side, bottom = if (card.wide) 20.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(if (card.wide) 4.dp else 2.dp)) {
            Text(stringResource(card.title), style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface)
            card.body?.let {
                Text(stringResource(it), style = MaterialTheme.typography.bodyMedium.byPhrase(), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun SaveContent(width: Dp) {
    val scene = rememberSaveScene()
    val progress = rememberSceneProgress(scene)
    Column {
        HowToScene(scene, Modifier.background(MaterialTheme.colorScheme.primaryContainer).fillMaxWidth(), progress)
        Text(stringResource(R.string.how_to_save_title), Modifier.padding(start = 20.dp, top = 14.dp, end = 20.dp).semantics { heading() },
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        SaveSteps(progress, width - 32.dp, Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 20.dp))
    }
}
