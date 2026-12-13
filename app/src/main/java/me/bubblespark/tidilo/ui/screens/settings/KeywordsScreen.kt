package me.bubblespark.tidilo.ui.screens.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.filled.CallMerge
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.InputChip
import androidx.compose.material3.Surface
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import me.bubblespark.tidilo.ui.components.TidiloSurface
import me.bubblespark.tidilo.ui.theme.SurfaceRole
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.data.AiCoreStatusStore
import me.bubblespark.tidilo.data.AiCoreUsageRepository
import me.bubblespark.tidilo.data.EntityMergeRepository
import me.bubblespark.tidilo.data.MergeSide
import me.bubblespark.tidilo.data.db.AliasRow
import me.bubblespark.tidilo.data.db.DismissalRow
import me.bubblespark.tidilo.data.db.EntityMergeDismissalEntity
import me.bubblespark.tidilo.data.db.KeywordRow
import me.bubblespark.tidilo.data.entitySkeletonKey
import me.bubblespark.tidilo.service.openMergeChoiceModel
import me.bubblespark.tidilo.ui.components.TidiloAlertDialog
import me.bubblespark.tidilo.ui.components.TidiloPageHeader
import me.bubblespark.tidilo.ui.components.TidiloScreenScaffold
import me.bubblespark.tidilo.ui.components.screenSystemInsets
import me.bubblespark.tidilo.ui.navigation.LocalNavAnimatedScope

/** Callbacks of [KeywordsContent]; each defaults to doing nothing so UI tests pass only what they check. */
data class KeywordsActions(
    val flip: (SuggestionUi) -> Unit = {},
    val notTheSame: (SuggestionUi) -> Unit = {},
    val askAi: (SuggestionUi) -> Unit = {},
    val requestMerge: (SuggestionUi) -> Unit = {},
    val toggleSelection: (String) -> Unit = {},
    val requestManualMerge: () -> Unit = {},
    val deleteAlias: (String) -> Unit = {},
    val restoreDismissal: (DismissalRow) -> Unit = {},
    val flipConfirm: () -> Unit = {},
    val confirmMerge: () -> Unit = {},
    val dismissConfirm: () -> Unit = {},
    val undo: (KeywordsNotice.Merged) -> Unit = {},
    val noticeShown: () -> Unit = {}
)

@Composable
fun KeywordsScreen(onNavigateBack: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val viewModel: KeywordsViewModel = viewModel {
        KeywordsViewModel(
            source = RepositoryKeywordsSource(EntityMergeRepository.getInstance(context)) {
                openMergeChoiceModel({ AppConfig.aiAnalysisMode.value }, AiCoreUsageRepository.getInstance(context))
            },
            privateVisible = AppConfig.isPrivateContentVisible,
            aiMode = AppConfig.aiAnalysisMode,
            aiStatus = AiCoreStatusStore.shared.status
        )
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    KeywordsContent(
        state = state,
        onNavigateBack = onNavigateBack,
        actions = KeywordsActions(
            flip = { viewModel.flip(it.suggestion) },
            notTheSame = { viewModel.notTheSame(it.suggestion) },
            askAi = { viewModel.askAi(it.suggestion) },
            requestMerge = { viewModel.requestMerge(it.suggestion) },
            toggleSelection = viewModel::toggleSelection,
            requestManualMerge = viewModel::requestManualMerge,
            deleteAlias = viewModel::deleteAlias,
            restoreDismissal = viewModel::restoreDismissal,
            flipConfirm = viewModel::flipConfirm,
            confirmMerge = viewModel::confirmMerge,
            dismissConfirm = viewModel::dismissConfirm,
            undo = viewModel::undo,
            noticeShown = viewModel::noticeShown
        )
    )
}

@Composable
internal fun KeywordsContent(state: KeywordsUiState, onNavigateBack: () -> Unit, actions: KeywordsActions) {
    val listState = rememberLazyListState()
    var filter by rememberSaveable { mutableStateOf("") }
    var suggestionsExpanded by rememberSaveable { mutableStateOf(false) }
    var aliasesExpanded by rememberSaveable { mutableStateOf(false) }
    var dismissedExpanded by rememberSaveable { mutableStateOf(false) }
    var filterFocused by remember { mutableStateOf(false) }
    val partnersByKey = remember(state.suggestions, state.keywords) { suggestedPartners(state.suggestions, state.keywords) }
    val shownKeywords = remember(state.keywords, state.selected, filter) {
        val key = entitySkeletonKey(filter)
        if (key.isEmpty()) state.keywords else state.keywords.filter { it.key.contains(key) || it.key in state.selected }
    }
    val collapsed = remember(state.suggestions) {
        state.suggestions.filterIndexed { index, row -> index < INITIAL_SUGGESTIONS || row.ai != AiCheck.Idle }
    }
    val onToggleSuggestions: () -> Unit = {
        if (suggestionsExpanded) {
            val info = listState.layoutInfo
            val toggle = info.visibleItemsInfo.firstOrNull { it.key == SUGGESTIONS_TOGGLE_KEY }
            val hiddenCount = state.suggestions.size - collapsed.size
            val collapsedIndex = (toggle?.let { it.index - hiddenCount } ?: (collapsed.size + 1)).coerceAtLeast(0)
            val targetOffset = toggle?.let {
                val maxOffset = (info.viewportEndOffset - info.afterContentPadding - it.size).coerceAtLeast(0)
                it.offset.coerceIn(0, maxOffset)
            } ?: 0
            suggestionsExpanded = false
            listState.requestScrollToItem(collapsedIndex, -targetOffset)
        } else {
            suggestionsExpanded = true
        }
    }
    // Bring the filter to the top on focus, and again if the IME shrinks the viewport while it is visible.
    LaunchedEffect(filterFocused) {
        if (!filterFocused) return@LaunchedEffect
        val initialIndex = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == FILTER_ITEM_KEY }?.index
        suspend fun scrollFilterToTop(fallbackIndex: Int? = null) {
            // Wait a frame so TextField's BringIntoView settles first and does not cancel our scroll.
            withFrameNanos {}
            val index = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == FILTER_ITEM_KEY }?.index
                ?: fallbackIndex ?: return
            repeat(2) {
                try {
                    listState.animateScrollToItem(index)
                    return
                } catch (_: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    withFrameNanos {}
                }
            }
        }
        var lastHeight = listState.layoutInfo.viewportSize.height
        scrollFilterToTop(fallbackIndex = initialIndex)
        snapshotFlow { listState.layoutInfo.viewportSize.height }
            .collectLatest { height ->
                if (height > 0 && lastHeight > 0 && height < lastHeight) {
                    lastHeight = height
                    scrollFilterToTop()
                } else if (height > 0) {
                    lastHeight = height
                }
            }
    }

    // One snackbar at a time; a new mutation dismisses it because its Undo no longer applies.
    val snackbar = remember { SnackbarHostState() }
    val snackbarScope = rememberCoroutineScope()
    LaunchedEffect(state.busy) { if (state.busy) snackbar.currentSnackbarData?.dismiss() }
    val notice = state.notice
    val noticeText = when (notice) {
        is KeywordsNotice.Merged -> stringResource(R.string.keywords_merged, notice.fromValue, notice.toValue)
        KeywordsNotice.Failed -> stringResource(R.string.keywords_action_failed)
        KeywordsNotice.UndoRejected -> stringResource(R.string.keywords_undo_rejected)
        null -> null
    }
    val undoLabel = stringResource(R.string.keywords_undo)
    LaunchedEffect(notice) {
        if (notice == null || noticeText == null) return@LaunchedEffect
        actions.noticeShown()
        snackbarScope.launch {
            val isMerged = notice is KeywordsNotice.Merged
            val action = if (isMerged) undoLabel else null
            val duration = if (isMerged) SnackbarDuration.Long else SnackbarDuration.Short
            if (snackbar.showSnackbar(noticeText, action, duration = duration) == SnackbarResult.ActionPerformed &&
                notice is KeywordsNotice.Merged) {
                actions.undo(notice)
            }
        }
    }

    // Selected rows in the order they were checked; kept while the bar slides out after the last one is cleared.
    val selectedRows = state.selected.mapNotNull { key -> state.keywords.firstOrNull { it.key == key } }
    val offeredPartners = if (selectedRows.size == 1) partnersByKey[selectedRows[0].key].orEmpty().take(MAX_PARTNER_OFFERS) else emptyList()
    // A plain holder, not state: this composition already reruns whenever the selection changes.
    val lastSelection = remember { LastSelection() }
    if (selectedRows.isNotEmpty()) {
        lastSelection.rows = selectedRows
        lastSelection.partners = offeredPartners
    } else {
        lastSelection.partners = lastSelection.partners.filter { it.key in partnersByKey }
    }
    val density = LocalDensity.current
    var barHeight by remember { mutableStateOf(0.dp) }
    val navTransition = LocalNavAnimatedScope.current?.transition
    // Latch once the screen has finished entering so rotation or popping back never restores the loading state.
    var transitionSettled by rememberSaveable {
        mutableStateOf(
            navTransition == null ||
                (navTransition.currentState == EnterExitState.Visible && !navTransition.isRunning)
        )
    }
    if (!transitionSettled && navTransition != null) {
        LaunchedEffect(navTransition) {
            snapshotFlow { navTransition.currentState == EnterExitState.Visible && !navTransition.isRunning }
                .first { it }
            transitionSettled = true
        }
    }
    val showLoading = state.loading || !transitionSettled

    TidiloScreenScaffold(
        contentWindowInsets = screenSystemInsets(),
        avoidIme = true,
        bottomContentPadding = if (selectedRows.isEmpty()) 0.dp else barHeight,
        header = { TidiloPageHeader(stringResource(R.string.settings_keywords_title), onNavigateBack, scrollState = listState) },
        overlay = {
            // The union keeps the bar above the keyboard without counting the navigation bar twice.
            Column(Modifier.align(Alignment.BottomCenter).windowInsetsPadding(
                screenSystemInsets().union(WindowInsets.ime).only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
            ), horizontalAlignment = Alignment.CenterHorizontally) {
                SnackbarHost(snackbar)
                AnimatedVisibility(selectedRows.isNotEmpty(), enter = slideInVertically { it } + fadeIn(),
                    exit = slideOutVertically { it } + fadeOut()) {
                    SelectionBar(lastSelection.rows, lastSelection.partners,
                        canMerge = selectedRows.size == MAX_MANUAL_SELECTION && !state.busy, actions,
                        Modifier.onSizeChanged { barHeight = with(density) { it.height.toDp() } })
                }
            }
        }
    ) { contentPadding ->
        Crossfade(
            targetState = showLoading,
            animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
            modifier = Modifier.fillMaxSize(),
            label = "keywordsBody"
        ) { isLoading ->
            if (isLoading) {
                KeywordsLoadingBody(contentPadding)
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    LazyColumn(
                        Modifier.widthIn(max = SettingsContentMaxWidth).fillMaxSize().testTag("keywords_list"),
                        state = listState,
                        contentPadding = contentPadding,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        suggestionsSection(state, collapsed, suggestionsExpanded, onToggleSuggestions, actions)
                        aliasesSection(state.aliases, aliasesExpanded, { aliasesExpanded = !aliasesExpanded }, actions)
                        dismissedSection(state.dismissals, dismissedExpanded, { dismissedExpanded = !dismissedExpanded }, actions)
                        keywordsSection(state, partnersByKey, filter, { filter = it }, shownKeywords, { filterFocused = it }, actions)
                    }
                }
            }
        }
    }

    state.confirm?.let { request ->
        TidiloAlertDialog(
            onDismissRequest = actions.dismissConfirm,
            title = { Text(stringResource(R.string.keywords_confirm_title), fontWeight = FontWeight.Bold) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MergePill(stringResource(R.string.keywords_confirm_from), request.fromValue, emphasized = false)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.ArrowDownward, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        IconButton(onClick = actions.flipConfirm, modifier = Modifier.testTag("keywords_confirm_flip")) {
                            Icon(Icons.Default.SwapVert, contentDescription = stringResource(R.string.keywords_flip))
                        }
                    }
                    MergePill(stringResource(R.string.keywords_confirm_into), request.toValue, emphasized = true)
                    Text(stringResource(R.string.keywords_confirm_body, request.fromValue, request.toValue),
                        Modifier.fillMaxWidth().padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = { TextButton(onClick = actions.confirmMerge) { Text(stringResource(R.string.keywords_merge)) } },
            dismissButton = { TextButton(onClick = actions.dismissConfirm) { Text(stringResource(R.string.common_cancel)) } }
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun KeywordsLoadingBody(contentPadding: PaddingValues) {
    val description = stringResource(R.string.keywords_loading)
    Box(
        modifier = Modifier.fillMaxSize().padding(contentPadding),
        contentAlignment = Alignment.Center
    ) {
        LoadingIndicator(
            modifier = Modifier
                .semantics {
                    contentDescription = description
                    liveRegion = LiveRegionMode.Polite
                }
                .testTag("keywords_loading")
        )
    }
}

private fun LazyListScope.emptyRow(key: String, text: Int) = item(key = key, contentType = "empty") {
    Text(stringResource(text), Modifier.padding(start = 4.dp), style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun LazyListScope.suggestionsSection(
    state: KeywordsUiState,
    collapsed: List<SuggestionUi>,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    actions: KeywordsActions
) {
    item(key = "suggestions_title", contentType = "title") {
        val title = if (state.suggestions.isEmpty()) stringResource(R.string.keywords_suggestions)
        else stringResource(R.string.keywords_suggestions_count, state.suggestions.size)
        SettingsSectionTitle(title, Modifier.padding(top = 16.dp))
    }
    if (state.suggestions.isEmpty()) emptyRow("suggestions_empty", R.string.keywords_no_suggestions)
    val visible = if (expanded) state.suggestions else collapsed
    items(visible, key = { "s:${it.suggestion.source.key}:${it.suggestion.target.key}" }, contentType = { "suggestion" }) { row ->
        SuggestionCard(row, state, actions)
    }
    val hiddenCount = state.suggestions.size - collapsed.size
    if (hiddenCount > 0) {
        item(key = SUGGESTIONS_TOGGLE_KEY, contentType = "suggestions_toggle") {
            val stateLabel = stringResource(if (expanded) R.string.common_expanded else R.string.common_collapsed)
            TextButton(
                onClick = onToggleExpanded,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics { stateDescription = stateLabel }
                    .testTag(SUGGESTIONS_TOGGLE_KEY)
            ) {
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.IconSize)
                )
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(
                    if (expanded) stringResource(R.string.keywords_suggestions_show_fewer)
                    else stringResource(R.string.keywords_suggestions_show_more, hiddenCount)
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SuggestionCard(row: SuggestionUi, state: KeywordsUiState, actions: KeywordsActions) {
    SettingsGroup(Modifier.testTag("keywords_suggestion")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${row.from.value} → ${row.to.value}", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold)
                IconButton(onClick = { actions.flip(row) }, enabled = !state.busy && row.ai != AiCheck.Running) {
                    Icon(Icons.Default.SwapVert, contentDescription = stringResource(R.string.keywords_flip))
                }
            }
            Text(
                pluralStringResource(R.plurals.keywords_bookmark_count, row.from.holders, row.from.holders) + " → " +
                    pluralStringResource(R.plurals.keywords_bookmark_count, row.to.holders, row.to.holders),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (state.aiReady) AiRow(row, state.canAskAi, onAsk = { actions.askAi(row) })
            val keepSeparate = state.aiReady && row.ai == AiCheck.Different
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SuggestionAction(R.string.keywords_not_same, recommended = keepSeparate, enabled = !state.busy) { actions.notTheSame(row) }
                SuggestionAction(R.string.keywords_merge, recommended = !keepSeparate, enabled = !state.busy) { actions.requestMerge(row) }
            }
        }
    }
}

/** Filled when [recommended], outlined otherwise; one node with one size, so the emphasis moves but the button does not. */
@Composable
private fun SuggestionAction(label: Int, recommended: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = if (recommended) ButtonDefaults.buttonColors() else ButtonDefaults.outlinedButtonColors(),
        border = if (recommended) null else ButtonDefaults.outlinedButtonBorder(enabled)
    ) { Text(stringResource(label)) }
}

/** The AI button, its progress, and its answer in one place. Each is at least as tall as two lines of text in an [AiAnswer]. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AiRow(row: SuggestionUi, canAsk: Boolean, onAsk: () -> Unit) {
    val fade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val resize = MaterialTheme.motionScheme.defaultSpatialSpec<IntSize>()
    val colors = MaterialTheme.colorScheme
    AnimatedContent(
        targetState = row.ai,
        transitionSpec = { fadeIn(fade) togetherWith fadeOut(fade) using SizeTransform { _, _ -> resize } },
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.CenterStart,
        label = "keywordsAiRow"
    ) { ai ->
        when (ai) {
            AiCheck.Idle -> FilledTonalButton(onClick = onAsk, enabled = canAsk, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
                Icon(Icons.Default.AutoAwesome, contentDescription = null, Modifier.size(ButtonDefaults.IconSize))
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(stringResource(R.string.keywords_ai_check))
            }
            AiCheck.Running -> Row(Modifier.heightIn(min = AiRowMinHeight), verticalAlignment = Alignment.CenterVertically) {
                LoadingIndicator(Modifier.size(32.dp))
                Spacer(Modifier.width(8.dp))
                AiStatusText(stringResource(R.string.keywords_ai_running))
            }
            AiCheck.Failed -> Row(Modifier.fillMaxWidth().heightIn(min = AiRowMinHeight), verticalAlignment = Alignment.CenterVertically) {
                AiStatusText(stringResource(R.string.keywords_ai_failed), Modifier.weight(1f))
                TextButton(onClick = onAsk, enabled = canAsk) { Text(stringResource(R.string.common_retry)) }
            }
            is AiCheck.Same -> AiAnswer(Icons.AutoMirrored.Filled.CallMerge,
                stringResource(R.string.keywords_ai_same, row.side(ai.keptKey).value), colors.primaryContainer, colors.onPrimaryContainer)
            AiCheck.Different -> AiAnswer(Icons.AutoMirrored.Filled.CallSplit,
                stringResource(R.string.keywords_ai_different), colors.tertiaryContainer, colors.onTertiaryContainer)
            AiCheck.Undecided -> AiAnswer(Icons.AutoMirrored.Filled.HelpOutline,
                stringResource(R.string.keywords_ai_undecided), colors.surfaceContainerHighest, colors.onSurface)
        }
    }
}

@Composable
private fun AiAnswer(icon: ImageVector, text: String, container: Color, content: Color) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small, color = container, contentColor = content) {
        Row(Modifier.heightIn(min = AiRowMinHeight).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            AiStatusText(text)
        }
    }
}

/** Announced by TalkBack when it appears. */
@Composable
private fun AiStatusText(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodySmall)

/** Fits two `bodySmall` lines and the panel's padding at the default font size, taller Japanese lines included; also a button's touch height. */
private val AiRowMinHeight = 48.dp

private fun LazyListScope.keywordsSection(
    state: KeywordsUiState,
    partnersByKey: Map<String, List<MergeSide>>,
    filter: String,
    onFilter: (String) -> Unit,
    shown: List<KeywordRow>,
    onFilterFocusChange: (Boolean) -> Unit,
    actions: KeywordsActions
) {
    item(key = "keywords_title", contentType = "title") {
        SettingsSectionTitle(stringResource(R.string.keywords_list), Modifier.padding(top = 16.dp),
            description = stringResource(R.string.keywords_list_hint))
    }
    item(key = FILTER_ITEM_KEY, contentType = "filter") {
        OutlinedTextField(
            value = filter,
            onValueChange = onFilter,
            modifier = Modifier.fillMaxWidth().onFocusChanged { onFilterFocusChange(it.hasFocus) }.testTag(FILTER_ITEM_KEY),
            singleLine = true,
            label = { Text(stringResource(R.string.keywords_filter)) }
        )
    }
    if (shown.isEmpty()) emptyRow("keywords_empty", R.string.keywords_no_keywords)
    items(shown, key = { "k:${it.key}" }, contentType = { "keyword" }) { row ->
        KeywordItem(row, partnersByKey[row.key].orEmpty(), state, actions)
    }
}

@Composable
private fun KeywordItem(row: KeywordRow, partners: List<MergeSide>, state: KeywordsUiState, actions: KeywordsActions) {
    val checked = row.key in state.selected
    SettingsGroup {
        // One checkbox node for the whole row (spelling, suggestion mark, and count included), toggled by a tap anywhere on it.
        Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
            .toggleable(value = checked, enabled = checked || state.selected.size < MAX_MANUAL_SELECTION, role = Role.Checkbox,
                onValueChange = { actions.toggleSelection(row.key) })
            .padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked, onCheckedChange = null, Modifier.minimumInteractiveComponentSize(),
                enabled = checked || state.selected.size < MAX_MANUAL_SELECTION)
            Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                Text(row.value, style = MaterialTheme.typography.bodyLarge)
                if (partners.isNotEmpty()) {
                    val mark = if (partners.size == 1) stringResource(R.string.keywords_row_suggestion, partners[0].value)
                    else stringResource(R.string.keywords_row_suggestion_more, partners[0].value, partners.size - 1)
                    Text(mark, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(pluralStringResource(R.plurals.keywords_bookmark_count, row.count, row.count), Modifier.padding(end = 12.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun LazyListScope.collapsibleSectionHeader(
    toggleKey: String,
    titleRes: Int,
    count: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    topPadding: Dp = 0.dp
) = item(key = toggleKey, contentType = "collapsible_header") {
    val stateLabel = stringResource(if (expanded) R.string.common_expanded else R.string.common_collapsed)
    SettingsGroup(Modifier.padding(top = topPadding)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .clickable(role = Role.Button, onClick = onToggle)
                .semantics {
                    heading()
                    stateDescription = stateLabel
                }
                .testTag(toggleKey)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(stringResource(titleRes), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(8.dp))
            Text(count.toString(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun LazyListScope.aliasesSection(aliases: List<AliasRow>, expanded: Boolean, onToggle: () -> Unit, actions: KeywordsActions) {
    collapsibleSectionHeader("keywords_aliases_toggle", R.string.keywords_aliases, aliases.size, expanded, onToggle, topPadding = 8.dp)
    if (!expanded) return
    if (aliases.isEmpty()) emptyRow("aliases_empty", R.string.keywords_no_aliases)
    items(aliases, key = { "a:${it.fromKey}" }, contentType = { "alias" }) { row ->
        SettingsGroup {
            Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${row.fromValue} → ${row.toValue}", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                IconButton(onClick = { actions.deleteAlias(row.fromKey) }) {
                    Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.keywords_delete_alias))
                }
            }
        }
    }
}

private fun LazyListScope.dismissedSection(rows: List<DismissalRow>, expanded: Boolean, onToggle: () -> Unit, actions: KeywordsActions) {
    collapsibleSectionHeader("keywords_dismissed_toggle", R.string.keywords_dismissed, rows.size, expanded, onToggle)
    if (!expanded) return
    if (rows.isEmpty()) emptyRow("dismissed_empty", R.string.keywords_no_dismissed)
    items(rows, key = { "d:${it.firstKey}:${it.secondKey}" }, contentType = { "dismissed" }) { row ->
        SettingsGroup {
            Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${row.firstValue} / ${row.secondValue}", style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(if (row.reason == EntityMergeDismissalEntity.AI) R.string.keywords_dismissed_by_ai
                        else R.string.keywords_dismissed_by_user),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { actions.restoreDismissal(row) }) { Text(stringResource(R.string.keywords_restore)) }
            }
        }
    }
}

private const val FILTER_ITEM_KEY = "keywords_filter"
private const val SUGGESTIONS_TOGGLE_KEY = "keywords_suggestions_toggle"

/** One side of the confirm dialog: the source outlined and quiet, the target filled and bold. */
@Composable
private fun MergePill(label: String, value: String, emphasized: Boolean) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (emphasized) colors.primaryContainer else Color.Transparent,
        contentColor = if (emphasized) colors.onPrimaryContainer else colors.onSurface,
        border = if (emphasized) null else BorderStroke(1.dp, colors.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall,
                color = if (emphasized) colors.onPrimaryContainer else colors.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                fontWeight = if (emphasized) FontWeight.Bold else FontWeight.Normal)
        }
    }
}

/** Shown while keywords are checked: the count with Merge selected, selected chips, and optional partner offers. */
@Composable
private fun SelectionBar(
    rows: List<KeywordRow>,
    partners: List<MergeSide>,
    canMerge: Boolean,
    actions: KeywordsActions,
    modifier: Modifier = Modifier
) {
    TidiloSurface(
        role = SurfaceRole.TOOLBAR, // Fixed corners: the pill of FLOATING_BAR clips the count when the bar grows.
        modifier = modifier.widthIn(max = SettingsContentMaxWidth).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag("keywords_selection_bar")
    ) {
        // The count and Merge share the first row so the chips get the full width below them.
        Column(Modifier.padding(horizontal = 24.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.keywords_selected_count, rows.size, MAX_MANUAL_SELECTION), Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                Button(onClick = actions.requestManualMerge, enabled = canMerge) {
                    Text(stringResource(R.string.keywords_merge_selected))
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (row in rows) {
                    val remove = stringResource(R.string.keywords_unselect, row.value)
                    InputChip(
                        selected = false,
                        onClick = { actions.toggleSelection(row.key) },
                        label = { Text(row.value, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        trailingIcon = { Icon(Icons.Default.Close, contentDescription = null, Modifier.size(18.dp)) },
                        modifier = Modifier.semantics { contentDescription = remove }
                    )
                }
            }
            if (partners.isNotEmpty()) {
                val colors = MaterialTheme.colorScheme
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (partner in partners) {
                        AssistChip(
                            onClick = { actions.toggleSelection(partner.key) },
                            label = {
                                Text(stringResource(R.string.keywords_add_partner, partner.value),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                            leadingIcon = { Icon(Icons.Default.Add, contentDescription = null, Modifier.size(AssistChipDefaults.IconSize)) },
                            colors = AssistChipDefaults.assistChipColors(
                                containerColor = colors.secondaryContainer,
                                labelColor = colors.onSecondaryContainer,
                                leadingIconContentColor = colors.onSecondaryContainer
                            ),
                            border = null
                        )
                    }
                }
            }
        }
    }
}

/** The last non-empty selection, kept so the bar shows its chips while it slides out. */
private class LastSelection {
    var rows: List<KeywordRow> = emptyList()
    var partners: List<MergeSide> = emptyList()
}
