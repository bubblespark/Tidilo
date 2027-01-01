package me.bubblespark.tidilo.ui.screens.library

import me.bubblespark.tidilo.ui.components.TidiloModalBottomSheet
import me.bubblespark.tidilo.ui.components.rememberClosingSheetController
import me.bubblespark.tidilo.ui.components.rememberLoadingFade

import me.bubblespark.tidilo.ui.theme.SurfaceRole
import me.bubblespark.tidilo.ui.theme.currentThemeSurfaces
import me.bubblespark.tidilo.ui.theme.modernRaisedTextStyle
import androidx.activity.compose.BackHandler
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.data.CollectionRepository
import me.bubblespark.tidilo.data.db.AppDatabase
import java.util.UUID
import kotlin.math.roundToInt

@Composable
fun CollectionMembershipBottomSheet(
    bookmarkId: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onNewCollection: () -> Unit = {},
    model: CollectionMembershipViewModel? = null,
    scrollState: ScrollState = rememberScrollState(),
    focusedCollectionId: String? = null,
    onFocusHandled: () -> Unit = {},
    onCancelTransition: () -> Unit = {},
    sheetInstanceId: Int = 0
) {
    val context = LocalContext.current
    val resolvedModel = model ?: run {
        val session = rememberSaveable(bookmarkId) { UUID.randomUUID().toString() }
        collectionSheetModel("collection-membership-$session") { saved ->
            CollectionMembershipViewModel(CollectionRepository(AppDatabase.getInstance(context)).asMembershipStore(bookmarkId), saved = saved)
        }
    }
    val state by resolvedModel.state.collectAsStateWithLifecycle()
    CollectionMembershipSheet(
        saveKey = "$bookmarkId-$sheetInstanceId",
        state = state,
        onToggle = resolvedModel::toggle,
        onRetry = resolvedModel::retry,
        onDismiss = onDismiss,
        onNewCollection = onNewCollection,
        modifier = modifier,
        scrollState = scrollState,
        focusedCollectionId = focusedCollectionId,
        onFocusHandled = onFocusHandled,
        onCancelTransition = onCancelTransition
    )
}

internal fun CollectionRepository.asMembershipStore(bookmarkId: String): MembershipStore = object : MembershipStore {
    override fun observeCollections() = this@asMembershipStore.observeCollections(AppConfig.isPrivateContentVisible.value)
    override fun observeMemberships() = observeMembershipIds(bookmarkId).map { ids -> ids.associateWith { true } }
    override suspend fun setMembership(collectionId: String, member: Boolean) =
        if (member) addMembership(bookmarkId, collectionId) else removeMembership(bookmarkId, collectionId)
}

/** Checkbox changes persist as they are made, so every close path simply hides the sheet. */
@Composable
internal fun CollectionMembershipSheet(
    saveKey: String, state: CollectionMembershipState, onToggle: (String) -> Unit,
    onRetry: () -> Unit, onDismiss: () -> Unit,
    modifier: Modifier = Modifier, onNewCollection: () -> Unit = {},
    scrollState: ScrollState = rememberScrollState(),
    focusedCollectionId: String? = null,
    onFocusHandled: () -> Unit = {},
    onCancelTransition: () -> Unit = {}
) {
    var closing by rememberSaveable(saveKey) { mutableStateOf(false) }
    var openCreatorAfterClose by rememberSaveable(saveKey) { mutableStateOf(false) }
    CollectionMembershipContent(
        state = state,
        onToggle = onToggle,
        onRetry = onRetry,
        onDismiss = {
            if (openCreatorAfterClose) {
                openCreatorAfterClose = false
                onCancelTransition()
            }
            closing = true
        },
        onNewCollection = {
            if (!closing && !state.loading && state.error != "load" && state.pendingIds.isEmpty()) {
                openCreatorAfterClose = true
                closing = true
                onNewCollection()
            }
        },
        onClosed = {
            if (openCreatorAfterClose) {
                openCreatorAfterClose = false
            }
            onDismiss()
        },
        modifier = modifier,
        closing = closing,
        scrollState = scrollState,
        focusedCollectionId = focusedCollectionId,
        onFocusHandled = onFocusHandled,
        onCancelTransition = {
            if (openCreatorAfterClose) {
                openCreatorAfterClose = false
                onCancelTransition()
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun CollectionMembershipContent(
    state: CollectionMembershipState, onToggle: (String) -> Unit,
    onRetry: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier,
    onNewCollection: () -> Unit = {}, onClosed: () -> Unit, closing: Boolean = false,
    scrollState: ScrollState = rememberScrollState(),
    focusedCollectionId: String? = null,
    onFocusHandled: () -> Unit = {},
    onCancelTransition: () -> Unit = {}
) {
    val currentOnFocusHandled by rememberUpdatedState(onFocusHandled)
    val bringIntoViewRequester = remember { BringIntoViewRequester() }
    val focusRequester = remember { FocusRequester() }
    val hasMatchingRow = focusedCollectionId != null && state.rows.any { it.collection.id == focusedCollectionId }
    val controller = rememberClosingSheetController(
        closing = closing,
        blockDismiss = false,
        onRequestClose = onDismiss,
        onClosed = onClosed,
        onCancelWhileClosing = onCancelTransition
    )
    TidiloModalBottomSheet(
            containerColor = currentThemeSurfaces().resolve(SurfaceRole.SHEET).containerColor,
            shape = currentThemeSurfaces().resolve(SurfaceRole.SHEET).shape,
            onDismissRequest = controller.onDismissRequest,
            sheetGesturesEnabled = !closing,
        modifier = modifier, sheetState = controller.sheetState) {
        // The sheet reports Back only after its hide finishes, which loses the race with the close already running.
        BackHandler(enabled = closing) { onCancelTransition() }
        // Runs in the sheet's own window so the focus request waits until that window has focus.
        val sheetWindow = LocalWindowInfo.current
        LaunchedEffect(focusedCollectionId, hasMatchingRow, closing) {
            if (!closing && focusedCollectionId != null && hasMatchingRow) {
                withFrameNanos { }
                try {
                    bringIntoViewRequester.bringIntoView()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
                // A request made before the dialog window gains focus is replaced by its initial focus.
                snapshotFlow { sheetWindow.isWindowFocused }.first { it }
                val _ = runCatching { focusRequester.requestFocus() }
                currentOnFocusHandled()
            }
        }
        Column(Modifier.fillMaxWidth().imePadding().navigationBarsPadding()) {
            Text(stringResource(R.string.collection_assign_title),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
                style = modernRaisedTextStyle(MaterialTheme.typography.titleLarge))
            val error = state.error
            // Rows that are already there stay while they load again.
            val loading = state.loading && state.rows.isEmpty()
            val fade = rememberLoadingFade(loading)
            val rowSpacing = 12.dp
            val sidePadding = 24.dp
            val bottomPadding = 24.dp
            var changedId by remember { mutableStateOf<String?>(null) }
            // Kept for every row, since a write can fail before the row that was tapped is laid out again.
            val rowCoordinates = remember { mutableMapOf<String, LayoutCoordinates>() }
            var listHeight by remember { mutableIntStateOf(0) }
            // The error takes its height from the list. Scrolling in the same layout pass keeps the changed row in sight
            // all the time. If it is hidden even for a moment, TalkBack moves its focus away and can leave out the error.
            val keepChangedRowInSight = Modifier.onSizeChanged { size ->
                rowCoordinates[changedId]?.takeIf { it.isAttached }?.let { row ->
                    val offset = scrollState.value
                    val top = row.positionInParent().y.roundToInt()
                    val hidden = minOf(top + row.size.height - (offset + size.height), top - offset)
                    if (hidden > 0 && top < offset + listHeight) scrollState.dispatchRawDelta(hidden.toFloat())
                }
                listHeight = size.height
            }
            Column(Modifier.weight(1f, fill = false).fillMaxWidth().then(keepChangedRowInSight).verticalScroll(scrollState)
                .padding(horizontal = sidePadding).padding(bottom = if (error == null) rowSpacing else 0.dp),
                verticalArrangement = Arrangement.spacedBy(rowSpacing)) {
                if (!state.loading && state.rows.isEmpty() && state.error == null) {
                    Text(stringResource(R.string.collection_assign_empty), fade.contentLayer)
                }
                val canCreateCollection = !closing && !state.loading && state.error != "load" && state.pendingIds.isEmpty()
                Button(
                    onClick = onNewCollection,
                    enabled = canCreateCollection,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = ImageVector.vectorResource(R.drawable.ic_add),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.collection_new_action),
                        style = modernRaisedTextStyle(LocalTextStyle.current, canCreateCollection)
                    )
                }
                if (loading) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { LoadingIndicator() }
                state.rows.forEach { row ->
                    key(row.collection.id) {
                        val isTarget = row.collection.id == focusedCollectionId
                        val rowModifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .then(
                                if (isTarget) {
                                    Modifier
                                        .bringIntoViewRequester(bringIntoViewRequester)
                                        .focusRequester(focusRequester)
                                } else {
                                    Modifier
                                }
                            )
                            .onPlaced { rowCoordinates[row.collection.id] = it }
                        val membership = when (row.collection.id) {
                            in state.selectedIds -> ToggleableState.On
                            in state.partialIds -> ToggleableState.Indeterminate
                            else -> ToggleableState.Off
                        }
                        Row(
                            rowModifier.then(fade.contentLayer)
                                .triStateToggleable(
                                    state = membership,
                                    enabled = row.collection.id !in state.pendingIds && !closing,
                                    role = Role.Checkbox,
                                    onClick = {
                                        changedId = row.collection.id
                                        onToggle(row.collection.id)
                                    }
                                )
                                .padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TriStateCheckbox(state = membership, onClick = null)
                            Text(row.collection.title, modifier = Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
            // A repeated failure hides its message for a moment, which takes longer than the fade.
            val loadErrorLayer = if (error == "load" && !state.messageHidden) fade.contentLayer else Modifier
            // Below the list, not in it: a long list would keep the error out of sight and unannounced.
            Column(
                Modifier.fillMaxWidth().padding(horizontal = sidePadding)
                    .padding(top = if (error == null) 0.dp else rowSpacing, bottom = if (error == null) 0.dp else bottomPadding),
                verticalArrangement = Arrangement.spacedBy(rowSpacing)
            ) {
                Box(
                    // The empty region and the gap below the last row make up the bottom padding.
                    Modifier.fillMaxWidth().heightIn(min = if (error == null) bottomPadding - rowSpacing else 0.dp)
                        .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
                ) {
                    if (error != null) {
                        Text(
                            stringResource(if (error == "load") R.string.collection_load_failed else R.string.collection_save_failed),
                            // Keeps its height, so neither the list nor Retry moves.
                            modifier = if (state.messageHidden) Modifier.alpha(0f).clearAndSetSemantics {} else loadErrorLayer,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
                if (error != null) {
                    TextButton(onClick = onRetry, modifier = loadErrorLayer,
                        enabled = state.pendingIds.isEmpty() && !state.messageHidden && !closing) {
                        Text(stringResource(R.string.common_retry))
                    }
                }
            }
        }
    }
}
