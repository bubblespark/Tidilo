package me.bubblespark.tidilo.ui.screens.library

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.engagement.EngagementSurface
import me.bubblespark.tidilo.ui.components.CardPress
import me.bubblespark.tidilo.ui.components.LiftFromStart
import me.bubblespark.tidilo.ui.components.pressLift
import me.bubblespark.tidilo.ui.components.rememberCardPress
import me.bubblespark.tidilo.ui.navigation.PlateKey
import me.bubblespark.tidilo.ui.navigation.PlateTransition
import me.bubblespark.tidilo.ui.navigation.sharedPlate
import me.bubblespark.tidilo.ui.screens.discover.DiscoverPlate
import me.bubblespark.tidilo.ui.screens.discover.PLATE_RATIO
import me.bubblespark.tidilo.ui.screens.discover.PlateSize
import me.bubblespark.tidilo.ui.screens.discover.rememberDomainLabel
import me.bubblespark.tidilo.ui.screens.discover.rememberReducedMotion
import me.bubblespark.tidilo.ui.util.TimeFormatter

/** Minimum grid cell: two S plates side by side on a 412dp phone, more columns on wider windows. */
internal val LibraryPlateMinCellWidth = 160.dp

/** Passed to cards only while selecting. A card reads [isSelected] in its own scope, so a toggle recomposes one card. */
@Stable
internal class CardSelection(val isSelected: (String) -> Boolean, val toggle: (String) -> Unit)

/** Null while nothing is being selected. Read through computedStateOf: a toggle changes the ids, which only the cards and the panel read. */
@Composable
internal fun rememberCardSelection(model: BookmarkSelectionModel): CardSelection? {
    val state = model.state.collectAsStateWithLifecycle()
    val selecting by remember(state) { computedStateOf { state.value != null } }
    return remember(selecting, state, model) {
        if (selecting) CardSelection({ id -> state.value?.let { id in it.ids } == true }, model::toggle) else null
    }
}

@Composable
internal fun rememberHighlightSpec(): AnimationSpec<Float> =
    if (rememberReducedMotion()) snap() else MaterialTheme.motionScheme.defaultEffectsSpec()

/**
 * A 2dp outline and a tint, [outset] outside the card's bounds, so nothing moves. They are behind the card, which keeps a
 * plate clear, or [over] a card that is opaque.
 */
internal fun Modifier.selectionHighlight(
    progress: () -> Float, color: Color, shape: Shape, outset: DpSize = DpSize.Zero, over: Boolean = false
): Modifier = drawWithCache {
    val left = outset.width.toPx()
    val top = outset.height.toPx()
    val outline = shape.createOutline(Size(size.width + left * 2, size.height + top * 2), layoutDirection, this)
    val stroke = Stroke(2.dp.toPx())
    onDrawWithContent {
        if (over) drawContent()
        val shown = progress()
        if (shown > 0f) translate(-left, -top) {
            drawOutline(outline, color, alpha = 0.12f * shown)
            drawOutline(outline, color, alpha = shown, style = stroke)
        }
        if (!over) drawContent()
    }
}

private val GridHighlightOutset = DpSize(6.dp, 6.dp)
/** Rows are 4dp apart and already pad their content vertically. */
private val RowHighlightOutset = DpSize(6.dp, 0.dp)

/**
 * Tap opens and long-press peeks, or both toggle while selecting; one merged description of title, domain, time, and
 * the RSS source.
 */
@Composable
private fun Modifier.libraryCard(
    item: BookmarkItem,
    tag: String,
    showRssSource: Boolean,
    domain: String,
    time: String,
    onOpen: (String) -> Unit,
    onPeek: (BookmarkItem) -> Unit,
    selection: CardSelection?,
    selected: Boolean,
    press: CardPress
): Modifier {
    val haptic = LocalHapticFeedback.current
    val detailSeed = LocalDetailSeed.current
    val rss = stringResource(R.string.rss_title)
    val description = listOfNotNull(item.title, domain, time, rss.takeIf { showRssSource })
        .filter { it.isNotBlank() }.joinToString(", ")
    val state = stringResource(if (selected) R.string.selection_selected else R.string.selection_not_selected)
    return this
        .testTag(tag)
        .combinedClickable(
            interactionSource = press.interaction,
            indication = LocalIndication.current,
            role = if (selection == null) Role.Button else Role.Checkbox,
            onClickLabel = if (selection == null) stringResource(R.string.discover_open) else null,
            onLongClickLabel = if (selection == null) stringResource(R.string.discover_peek) else null,
            onLongClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                if (selection == null) onPeek(item) else selection.toggle(item.id)
            },
            onClick = {
                if (selection == null) {
                    detailSeed?.put(item)
                    onOpen(item.id)
                } else selection.toggle(item.id)
            }
        )
        .semantics(mergeDescendants = true) {
            contentDescription = description
            if (selection != null) {
                toggleableState = ToggleableState(selected)
                stateDescription = state
            }
        }
}

/** Library opens Detail with the default surface, so its plates share that code with the hero. */
private fun libraryPlateKey(item: BookmarkItem) = PlateKey(item.id, EngagementSurface.DETAIL.code)

@Composable
private fun rememberRelativeTime(item: BookmarkItem): String {
    val context = LocalContext.current
    return remember(item.createdAt, context) { TimeFormatter.formatRelativeTime(item.createdAt, context) }
}

@Composable
internal fun rememberSelected(selection: CardSelection?, id: String): State<Boolean> =
    remember(selection, id) { computedStateOf { selection?.isSelected(id) == true } }

/** Grid card (§9 Newest): an S plate, then domain, a 3-line title, and the relative time below it. */
@Composable
internal fun LibraryPlateCard(
    item: BookmarkItem,
    showRssSource: Boolean,
    onOpen: (String) -> Unit,
    onPeek: (BookmarkItem) -> Unit,
    modifier: Modifier = Modifier,
    plateTransition: PlateTransition? = null,
    selection: CardSelection? = null,
    highlightSpec: AnimationSpec<Float> = snap()
) {
    val domain = rememberDomainLabel(item)
    val time = rememberRelativeTime(item)
    val selected by rememberSelected(selection, item.id)
    val highlight = animateFloatAsState(if (selected) 1f else 0f, highlightSpec, label = "selection_highlight")
    val press = rememberCardPress()
    Column(
        // No clip: a rounded clip would cut the caption's bottom-left glyph; the plate keeps its own shape.
        modifier.fillMaxWidth()
            .pressLift(press)
            .selectionHighlight({ highlight.value }, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.medium, GridHighlightOutset)
            .libraryCard(item, "library_card_${item.id}", showRssSource, domain, time, onOpen, onPeek, selection, selected, press),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        DiscoverPlate(item, MaterialTheme.shapes.medium,
            Modifier.fillMaxWidth().padding(bottom = 6.dp).sharedPlate(plateTransition, libraryPlateKey(item), press))
        Text(domain, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(item.title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface,
            maxLines = 3, overflow = TextOverflow.Ellipsis)
        SourceTime(time, showRssSource)
    }
}

/** List row (§8.2 XS): a small plate, a 2-line title, and "domain · time". */
@Composable
internal fun LibraryPlateRow(
    item: BookmarkItem,
    showRssSource: Boolean,
    onOpen: (String) -> Unit,
    onPeek: (BookmarkItem) -> Unit,
    modifier: Modifier = Modifier,
    plateTransition: PlateTransition? = null,
    selection: CardSelection? = null,
    highlightSpec: AnimationSpec<Float> = snap()
) {
    val domain = rememberDomainLabel(item)
    val time = rememberRelativeTime(item)
    val selected by rememberSelected(selection, item.id)
    val highlight = animateFloatAsState(if (selected) 1f else 0f, highlightSpec, label = "selection_highlight")
    val press = rememberCardPress()
    Row(
        modifier.fillMaxWidth()
            .selectionHighlight({ highlight.value }, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.medium, RowHighlightOutset)
            .clip(MaterialTheme.shapes.medium)
            .libraryCard(item, "library_row_${item.id}", showRssSource, domain, time, onOpen, onPeek, selection, selected, press)
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        DiscoverPlate(item, MaterialTheme.shapes.medium,
            // The rows are 4dp apart, so only the image lifts.
            Modifier.width(PlateSize.XS.width).pressLift(press, LiftFromStart)
                .sharedPlate(plateTransition, libraryPlateKey(item), press), compact = true)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(item.title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            SourceTime(listOf(domain, time).filter { it.isNotBlank() }.joinToString(" · "), showRssSource)
        }
    }
}

/** A blank slot for a bookmark that is not loaded yet, about the size of the plate it stands for. */
@Composable
internal fun LibraryPlatePlaceholder(grid: Boolean, modifier: Modifier = Modifier) {
    // shortcut: approximate plate height (grid omits the caption); measure real rows if the fill-in jump is noticeable.
    Spacer(
        if (grid) modifier.fillMaxWidth().aspectRatio(PLATE_RATIO)
        else modifier.fillMaxWidth().padding(vertical = 6.dp).height(PlateSize.XS.height)
    )
}

@Composable
private fun SourceTime(text: String, showRssSource: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (showRssSource) {
            Icon(ImageVector.vectorResource(R.drawable.ic_rss_feed), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(14.dp))
        }
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
