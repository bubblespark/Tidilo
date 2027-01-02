package me.bubblespark.tidilo.ui.screens.library

import android.view.accessibility.AccessibilityManager
import androidx.annotation.PluralsRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.paddingFromBaseline
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.CollectionRepository
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.ui.components.SelectionPanel
import me.bubblespark.tidilo.ui.components.TidiloAlertDialog
import me.bubblespark.tidilo.ui.components.iconPop
import me.bubblespark.tidilo.ui.components.rememberIconPop
import me.bubblespark.tidilo.ui.components.rememberLikeTouch
import me.bubblespark.tidilo.ui.components.screenSystemInsets
import me.bubblespark.tidilo.ui.theme.SurfaceRole
import me.bubblespark.tidilo.ui.theme.ThemeCorner
import me.bubblespark.tidilo.ui.theme.currentThemeSurfaces
import me.bubblespark.tidilo.ui.theme.themeCorner

private val ActionPadding = 4.dp

/** Compose reports focus only on nodes it has already reported, every 100 ms, so a screen reader misses focus on a new one. */
private const val SCREEN_READER_SETTLE_MS = 300L

/** Callbacks of [BookmarkSelectionPanel]; each defaults to nothing so UI tests pass only what they check. */
internal data class SelectionActions(
    val selectAll: () -> Unit = {},
    val deselectAll: () -> Unit = {},
    val cancel: () -> Unit = {},
    val delete: () -> Unit = {},
    val collections: () -> Unit = {},
    val setLiked: (Boolean) -> Unit = {},
    val setPrivate: (Boolean) -> Unit = {},
    val remove: () -> Unit = {}
)

/** Where accessibility focus goes: [count] when a selection starts, then back to the [card] it started from, or to [button]. */
internal class SelectionFocus(private val accessibility: AccessibilityManager) {
    val screenReader: Boolean get() = accessibility.isTouchExplorationEnabled
    val count = FocusRequester()
    val button = FocusRequester()
    val card = FocusRequester()
    /** The card the last selection started from. */
    var origin by mutableStateOf<String?>(null)

    /** Buttons refuse focus in touch mode, which is the mode a screen reader runs in. */
    fun target(requester: FocusRequester): Modifier =
        Modifier.focusRequester(requester).focusProperties { if (screenReader) canFocus = true }
}

@Composable
internal fun rememberSelectionFocus(model: BookmarkSelectionModel, selecting: Boolean): SelectionFocus {
    val context = LocalContext.current
    val focus = remember(context) { SelectionFocus(context.getSystemService(AccessibilityManager::class.java)) }
    var wasSelecting by remember { mutableStateOf(false) }
    LaunchedEffect(selecting) {
        if (!selecting && !wasSelecting) return@LaunchedEffect
        wasSelecting = selecting
        if (selecting) focus.origin = model.state.value?.origin
        // The user is already elsewhere, such as typing in Search: taking focus would close the keyboard.
        else if (model.endedByListChange) return@LaunchedEffect
        // The target is composed in the frame this effect belongs to; a card scrolled away is not composed at all.
        withFrameNanos { }
        if (focus.screenReader) delay(SCREEN_READER_SETTLE_MS)
        fun FocusRequester.request() = runCatching { requestFocus() }.getOrDefault(false)
        val _ = if (selecting) focus.count.request() else focus.card.request() || focus.button.request()
    }
    return focus
}

/** The header button that starts an empty selection. */
@Composable
internal fun SelectButton(focus: SelectionFocus, tag: String, onClick: () -> Unit) {
    IconButton(onClick, Modifier.size(48.dp).then(focus.target(focus.button)).testTag(tag)) {
        Icon(
            ImageVector.vectorResource(R.drawable.ic_select), stringResource(R.string.selection_select),
            tint = MaterialTheme.colorScheme.onSurface
        )
    }
}

/** Keeps the panel's content while it slides out. */
private class LastSelection { var value: BookmarkSelection? = null }

/**
 * Snackbar, panel, dialogs and sheets of [model]'s selection. [listCount] is the size of the list, [onHeight] reports
 * the panel's height for the list's bottom padding, and the snackbar stays [restingClearance] above the edge without a panel.
 */
@Composable
internal fun BoxScope.BookmarkSelectionOverlay(
    model: BookmarkSelectionModel,
    listCount: Int,
    restingClearance: Dp,
    countFocus: FocusRequester,
    onHeight: (Dp) -> Unit
) {
    val selection by model.state.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    val density = LocalDensity.current
    val actions = remember(model) {
        SelectionActions(model::selectAll, model::deselectAll, model::end, model::requestDelete, model::openCollections,
            model::setLiked, model::setPrivate, model::removeFromCollection)
    }
    val last = remember { LastSelection() }
    selection?.let { last.value = it }

    Column(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            .windowInsetsPadding(screenSystemInsets().only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SelectionSnackbar(model)
        Box(Modifier.heightIn(min = restingClearance), contentAlignment = Alignment.BottomCenter) {
            val motion = MaterialTheme.motionScheme
            // Qualified, because the name alone finds the ColumnScope variant of the outer Column.
            androidx.compose.animation.AnimatedVisibility(
                selection != null,
                enter = slideInVertically(motion.defaultSpatialSpec()) { it } + fadeIn(motion.defaultEffectsSpec()),
                exit = slideOutVertically(motion.defaultEffectsSpec()) { it } + fadeOut(motion.defaultEffectsSpec())
            ) {
                last.value?.let { shown ->
                    BookmarkSelectionPanel(shown, busy, listCount, actions,
                        Modifier.onSizeChanged { onHeight(with(density) { it.height.toDp() }) }, countFocus)
                }
            }
        }
    }

    when (val overlay = selection?.overlay) {
        is SelectionOverlay.ConfirmDelete -> DeleteSelectionDialog(overlay, model::confirmDelete, model::closeOverlay)
        is SelectionOverlay.Collections -> SelectionCollectionsSheet(model, overlay.ids)
        is SelectionOverlay.NewCollection -> SelectionNewCollectionSheet(model, overlay.ids)
        null -> Unit
    }
}

/** Shows the model's notice. The notice lives in the model, so it comes back after rotation; a new action replaces it. */
@Composable
private fun SelectionSnackbar(model: BookmarkSelectionModel) {
    val notice by model.notice.collectAsStateWithLifecycle()
    val host = remember { SnackbarHostState() }
    val text = notice?.let { noticeText(it) }
    val undo = stringResource(R.string.keywords_undo)
    LaunchedEffect(notice) {
        val shown = notice ?: return@LaunchedEffect
        val failed = shown == SelectionNotice.Failed || shown == SelectionNotice.LoadFailed
        val result = host.showSnackbar(
            text.orEmpty(), undo.takeUnless { failed }, duration = if (failed) SnackbarDuration.Short else SnackbarDuration.Long
        )
        if (result == SnackbarResult.ActionPerformed) model.undo() else model.noticeShown(shown)
    }
    SnackbarHost(host)
}

@Composable
private fun noticeText(notice: SelectionNotice): String = when (notice) {
    is SelectionNotice.Liked ->
        counted(if (notice.change.liked) R.plurals.selection_liked else R.plurals.selection_unliked, notice.change.previous.size)
    is SelectionNotice.Private -> counted(
        when {
            notice.hidden -> R.plurals.selection_made_private_hidden
            notice.isPrivate -> R.plurals.selection_made_private
            else -> R.plurals.selection_made_not_private
        }, notice.ids.size
    )
    is SelectionNotice.Memberships ->
        counted(R.plurals.selection_collections_updated, (notice.change.added + notice.change.removed).distinctBy { it.bookmarkId }.size)
    SelectionNotice.Failed -> stringResource(R.string.common_save_failed)
    SelectionNotice.LoadFailed -> stringResource(R.string.library_load_failed)
}

@Composable
private fun counted(@PluralsRes id: Int, count: Int) = pluralStringResource(id, count, count)

/** [on] is the state that the icon shows, for an action that has one. [burst] scatters hearts when turned on. */
private class PanelAction(val label: String, val description: String, val icon: ImageVector, val tint: Color, val tag: String,
    val on: Boolean = false, val burst: Boolean = false, val run: () -> Unit)

/** The count with Select all and Cancel, above one equal-width button per action. */
@Composable
internal fun BookmarkSelectionPanel(
    selection: BookmarkSelection,
    busy: Boolean,
    listCount: Int,
    actions: SelectionActions,
    modifier: Modifier = Modifier,
    countFocus: FocusRequester = remember { FocusRequester() }
) {
    val count = selection.ids.size
    SelectionPanel(modifier.testTag("selection_panel")) {
        FlowRow(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                counted(R.plurals.selection_count, count),
                Modifier.testTag("selection_count").focusRequester(countFocus).focusable().semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold
            )
            FlowRow(itemVerticalAlignment = Alignment.CenterVertically) {
                if (selection.canSelectAll) {
                    val all = count > 0 && count == listCount
                    TextButton(
                        onClick = if (all) actions.deselectAll else actions.selectAll,
                        enabled = !selection.loadingAll && listCount > 0,
                        modifier = Modifier.testTag("selection_all")
                    ) { Text(stringResource(if (all) R.string.selection_deselect_all else R.string.selection_select_all)) }
                }
                TextButton(onClick = actions.cancel, modifier = Modifier.testTag("selection_cancel")) { Text(stringResource(R.string.common_cancel)) }
            }
        }
        ActionGrid(panelActions(selection, actions), enabled = count > 0 && !busy)
    }
}

@Composable
private fun panelActions(selection: BookmarkSelection, actions: SelectionActions): List<PanelAction> {
    val count = selection.ids.size
    val colors = MaterialTheme.colorScheme
    val liked = selection.allLiked
    val private = selection.allPrivate
    return listOfNotNull(
        PanelAction(stringResource(R.string.common_delete), counted(R.plurals.selection_delete_description, count),
            ImageVector.vectorResource(R.drawable.ic_delete), colors.error, "selection_delete", run = actions.delete),
        PanelAction(stringResource(R.string.selection_collection), counted(R.plurals.selection_collection_description, count),
            ImageVector.vectorResource(R.drawable.ic_star), colors.onSurfaceVariant, "selection_collections", run = actions.collections),
        PanelAction(stringResource(if (liked) R.string.bookmark_unlike else R.string.bookmark_like),
            counted(if (liked) R.plurals.selection_unlike_description else R.plurals.selection_like_description, count),
            ImageVector.vectorResource(if (liked) R.drawable.ic_favorite_filled else R.drawable.ic_favorite),
            if (liked) colors.error else colors.onSurfaceVariant, "selection_like", on = liked, burst = true) { actions.setLiked(!liked) },
        PanelAction(stringResource(if (private) R.string.selection_not_private else R.string.selection_private),
            counted(if (private) R.plurals.selection_not_private_description else R.plurals.selection_private_description, count),
            ImageVector.vectorResource(if (private) R.drawable.ic_lock_open else R.drawable.ic_lock), colors.onSurfaceVariant, "selection_private") { actions.setPrivate(!private) },
        if (selection.filter.collectionId == null) null
        else PanelAction(stringResource(R.string.selection_remove), counted(R.plurals.selection_remove_description, count),
            ImageVector.vectorResource(R.drawable.ic_do_not_disturb_on), colors.onSurfaceVariant, "selection_remove", run = actions.remove)
    )
}

/** How many equal columns fit the widest label, so that large fonts add rows instead of cutting labels off. */
internal fun selectionColumns(available: Dp, widestLabel: Dp, actions: Int): Int = (available / widestLabel).toInt().coerceIn(1, actions)

@Composable
private fun ActionGrid(actions: List<PanelAction>, enabled: Boolean) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val style = MaterialTheme.typography.labelMedium
    val labels = actions.map { it.label }
    val measured = remember(labels, style, measurer) { labels.map { measurer.measure(it, style, maxLines = 1) } }
    val widest = with(density) { measured.maxOf { it.size.width }.toDp() } + ActionPadding * 2
    // A label in a fallback font (Japanese) has a taller line than a Latin one, so equal tops would not align the text.
    val baseline = with(density) { measured.maxOf { it.firstBaseline }.toDp() }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = selectionColumns(maxWidth, widest, actions.size)
        Column {
            actions.chunked(columns).forEach { row ->
                Row {
                    row.forEach { ActionButton(it, enabled, baseline, Modifier.weight(1f)) }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun ActionButton(action: PanelAction, enabled: Boolean, labelBaseline: Dp, modifier: Modifier) {
    val disabled = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    val pop = rememberIconPop(action.on)
    val likeTouch = if (action.burst) rememberLikeTouch(pop) else null
    Column(
        modifier.clip(MaterialTheme.shapes.medium)
            .clickable(enabled = enabled, role = Role.Button, onClick = {
                if (likeTouch != null) likeTouch.onTap(!action.on) else pop.arm()
                action.run()
            })
            .semantics(mergeDescendants = true) { contentDescription = action.description }
            .heightIn(min = 48.dp).padding(horizontal = ActionPadding, vertical = 6.dp).testTag(action.tag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)
    ) {
        Icon(action.icon, contentDescription = null, tint = if (enabled) action.tint else disabled,
            modifier = Modifier.size(22.dp).then(likeTouch?.anchor ?: Modifier).iconPop(pop))
        // The description names the action and the count, so the label is not read again.
        Text(action.label, Modifier.paddingFromBaseline(top = labelBaseline).clearAndSetSemantics {}, style = MaterialTheme.typography.labelMedium,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else disabled, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun DeleteSelectionDialog(request: SelectionOverlay.ConfirmDelete, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val count = request.ids.size
    TidiloAlertDialog(
        containerColor = currentThemeSurfaces().resolve(SurfaceRole.DIALOG).containerColor,
        onDismissRequest = onDismiss,
        title = { Text(counted(R.plurals.selection_delete_title, count), fontWeight = FontWeight.Bold) },
        text = {
            Text(counted(if (request.permanent) R.plurals.selection_delete_permanent_message else R.plurals.selection_delete_message, count))
        },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag("selection_delete_confirm")) {
                Text(stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
        shape = themeCorner(ThemeCorner.PROMINENT_CARD)
    )
}

@Composable
private fun SelectionCollectionsSheet(model: BookmarkSelectionModel, ids: Set<String>) {
    val sheet = collectionSheetModel("selection-collections") { saved ->
        CollectionMembershipViewModel(model.membershipStore(ids), saved = saved)
    }
    val state by sheet.state.collectAsStateWithLifecycle()
    CollectionMembershipSheet(
        saveKey = "selection-collections", state = state, onToggle = sheet::toggle, onRetry = sheet::retry,
        onDismiss = model::closeOverlay, onNewCollection = model::openNewCollection
    )
}

@Composable
private fun SelectionNewCollectionSheet(model: BookmarkSelectionModel, ids: Set<String>) {
    val context = LocalContext.current
    val editor = collectionSheetModel("selection-new-collection") { saved ->
        CollectionEditorViewModel(
            saved, CollectionRepository(AppDatabase.getInstance(context)), collectionId = null, assignTo = ids.toList(),
            createAssigned = { id, draft -> model.createCollection(id, draft, ids) }
        )
    }
    val state by editor.state.collectAsStateWithLifecycle()
    val autosaveStatus by editor.autosaveStatus.collectAsStateWithLifecycle()
    CollectionEditorSheet(
        sessionId = "selection-new-collection", editing = false, createdId = editor.createdId, state = state,
        autosaveStatus = autosaveStatus, onEdit = editor::edit, onSave = editor::create, onConfirmDelete = editor::confirmDelete,
        onDelete = editor::delete, onRetry = editor::retryLoad, onRetrySave = editor::retrySave, onDismiss = model::closeOverlay
    )
}
