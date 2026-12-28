package me.bubblespark.tidilo.ui.screens.howto

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import me.bubblespark.tidilo.ui.components.TidiloPageHeader
import me.bubblespark.tidilo.ui.components.TidiloScreenScaffold
import me.bubblespark.tidilo.ui.components.screenSystemInsets

private val Gap = 16.dp
private val PaneGap = 24.dp
private val MaxWidth = 480.dp

/** From this width the picture stands next to its rows, so that a landscape phone shows both. */
private val TwoPaneWidth = 600.dp
private val TwoPaneMaxWidth = 840.dp
private val MinPictureHeight = 200.dp

/** How one feature works: a moving picture, a few short lines, and a button that opens it (docs/how_to_guide.md). */
@Composable
fun HowToPageScreen(page: HowToPage, onNavigateBack: () -> Unit, onOpen: (HowToTarget) -> Unit) {
    TidiloScreenScaffold(contentWindowInsets = screenSystemInsets(), header = {
        TidiloPageHeader(title = stringResource(page.title), onNavigateBack = onNavigateBack)
    }) { padding ->
        val margins = guidePadding(padding, Gap)
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val content = maxWidth - margins.horizontal()
            val twoPane = content >= TwoPaneWidth && LocalDensity.current.fontScale < LARGE_TEXT
            val width = content.coerceAtMost(if (twoPane) TwoPaneMaxWidth else MaxWidth)
            val visible = maxHeight - margins.calculateTopPadding() - margins.calculateBottomPadding()
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).testTag("how_to_page").padding(margins),
                Arrangement.spacedBy(PaneGap), Alignment.CenterHorizontally
            ) {
                for (part in page.parts) {
                    val progress = rememberSceneProgress(part.scene)
                    val last = part === page.parts.last()
                    if (twoPane) {
                        Row(Modifier.width(width), Arrangement.spacedBy(PaneGap, Alignment.CenterHorizontally)) {
                            // Low windows get a smaller picture, so that all of it shows at once.
                            Picture(part, progress, Modifier.weight(1f, fill = false).heightIn(max = visible.coerceAtLeast(MinPictureHeight)))
                            Column(Modifier.weight(1f), Arrangement.spacedBy(Gap)) {
                                Rows(part, progress)
                                if (last) Ending(page, onOpen)
                            }
                        }
                    } else {
                        Column(Modifier.width(width), Arrangement.spacedBy(Gap)) {
                            Picture(part, progress)
                            Rows(part, progress)
                            if (last) Ending(page, onOpen)
                        }
                    }
                }
            }
        }
    }
}

/** Ends a Japanese line between phrases, not in the middle of a word or of the name of a control. */
internal fun TextStyle.byPhrase() = copy(lineBreak = LineBreak.Paragraph.copy(wordBreak = LineBreak.WordBreak.Phrase))

@Composable
private fun Picture(part: HowToPart, progress: SceneProgress, modifier: Modifier = Modifier) {
    Column(modifier, Arrangement.spacedBy(12.dp)) {
        part.heading?.let {
            Text(stringResource(it), Modifier.padding(horizontal = 4.dp).semantics { heading() },
                style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
        }
        HowToScene(part.scene, Modifier.testTag("how_to_picture").clip(MaterialTheme.shapes.extraLarge)
            .background(MaterialTheme.colorScheme.primaryContainer), progress)
    }
}

/** The lines of [part]. The one that the picture shows stands out. */
@Composable
private fun Rows(part: HowToPart, progress: SceneProgress) {
    val active by remember(part, progress) { computedStateOf { part.row(progress.value) } }
    val outer = MaterialTheme.shapes.extraLarge
    val inner = CornerSize(8.dp)
    Column(Modifier.onVisibilityChanged(minFractionVisible = 0f) { progress.stepsInSight = it }, Arrangement.spacedBy(3.dp)) {
        part.rows.forEachIndexed { index, row ->
            val first = index == 0
            val last = index == part.rows.lastIndex
            Surface(
                Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = outer.copy(
                    topStart = if (first) outer.topStart else inner, topEnd = if (first) outer.topEnd else inner,
                    bottomStart = if (last) outer.bottomStart else inner, bottomEnd = if (last) outer.bottomEnd else inner
                )
            ) {
                Row(Modifier.heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 12.dp).semantics(mergeDescendants = true) {},
                    Arrangement.spacedBy(if (LocalDensity.current.fontScale < LARGE_TEXT) 16.dp else 12.dp), Alignment.CenterVertically) {
                    Marker(row, index, index == active)
                    StepLabel(stringResource(row.text), index == active, MaterialTheme.typography.bodyLarge.byPhrase())
                }
            }
        }
    }
}

@Composable
private fun Marker(row: HowToRow, index: Int, active: Boolean) {
    val colors = MaterialTheme.colorScheme
    val content = if (active) colors.onPrimary else colors.onPrimaryContainer
    // Grows with its number, but leaves large text the room for a long Japanese word.
    val size = 40.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.2f)
    Box(Modifier.size(size).background(if (active) colors.primary else colors.primaryContainer, CircleShape), Alignment.Center) {
        if (row.icon != null) Icon(ImageVector.vectorResource(row.icon), contentDescription = null, tint = content)
        else Text("${index + 1}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = content)
    }
}

@Composable
private fun Ending(page: HowToPage, onOpen: (HowToTarget) -> Unit) {
    Text(stringResource(page.hint), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium.byPhrase(),
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    Button({ onOpen(page.target) }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        Text(stringResource(page.button), style = MaterialTheme.typography.titleMedium.byPhrase(), textAlign = TextAlign.Center)
    }
}
