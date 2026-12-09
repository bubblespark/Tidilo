package me.bubblespark.tidilo.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.data.AiCoreStatusStore
import me.bubblespark.tidilo.data.AiCoreUsageRepository
import me.bubblespark.tidilo.data.EntityMergeRepository
import me.bubblespark.tidilo.data.db.AliasRow
import me.bubblespark.tidilo.data.db.DismissalRow
import me.bubblespark.tidilo.data.db.EntityMergeDismissalEntity
import me.bubblespark.tidilo.data.db.KeywordRow
import me.bubblespark.tidilo.data.entitySkeletonKey
import me.bubblespark.tidilo.data.isTaggingAiReady
import me.bubblespark.tidilo.service.MergeChoice
import me.bubblespark.tidilo.service.openMergeChoiceModel
import me.bubblespark.tidilo.ui.components.TidiloAlertDialog
import me.bubblespark.tidilo.ui.components.TidiloPageHeader
import me.bubblespark.tidilo.ui.components.TidiloScreenScaffold
import me.bubblespark.tidilo.ui.components.screenActionInsets
import me.bubblespark.tidilo.ui.components.screenSystemInsets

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
            aiReady = combine(AppConfig.aiAnalysisMode, AiCoreStatusStore.shared.status, ::isTaggingAiReady)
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
            val action = if (notice is KeywordsNotice.Merged) undoLabel else null
            if (snackbar.showSnackbar(noticeText, action, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed &&
                notice is KeywordsNotice.Merged) {
                actions.undo(notice)
            }
        }
    }

    TidiloScreenScaffold(
        contentWindowInsets = screenSystemInsets(),
        header = { TidiloPageHeader(stringResource(R.string.settings_keywords_title), onNavigateBack, scrollState = listState) },
        overlay = { SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).screenActionInsets()) }
    ) { contentPadding ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                Modifier.widthIn(max = SettingsContentMaxWidth).fillMaxSize().testTag("keywords_list"),
                state = listState,
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                suggestionsSection(state, actions)
                keywordsSection(state, filter, { filter = it }, actions)
                aliasesSection(state.aliases, actions)
                dismissedSection(state.dismissals, actions)
            }
        }
    }

    state.confirm?.let { request ->
        TidiloAlertDialog(
            onDismissRequest = actions.dismissConfirm,
            title = { Text(stringResource(R.string.keywords_confirm_title), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.keywords_confirm_body, request.fromValue, request.toValue))
                    TextButton(onClick = actions.flipConfirm, modifier = Modifier.testTag("keywords_confirm_flip")) {
                        Icon(Icons.Default.SwapHoriz, contentDescription = null)
                        Text(stringResource(R.string.keywords_flip), Modifier.padding(start = 8.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = actions.confirmMerge) { Text(stringResource(R.string.keywords_merge)) } },
            dismissButton = { TextButton(onClick = actions.dismissConfirm) { Text(stringResource(R.string.common_cancel)) } }
        )
    }
}

private fun LazyListScope.sectionTitle(key: String, title: Int) = item(key = key, contentType = "title") {
    SettingsSectionTitle(stringResource(title), Modifier.padding(top = 16.dp))
}

private fun LazyListScope.emptyRow(key: String, text: Int) = item(key = key, contentType = "empty") {
    Text(stringResource(text), Modifier.padding(start = 4.dp), style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@OptIn(ExperimentalLayoutApi::class)
private fun LazyListScope.suggestionsSection(state: KeywordsUiState, actions: KeywordsActions) {
    sectionTitle("suggestions_title", R.string.keywords_suggestions)
    if (state.loadingSuggestions && state.suggestions.isEmpty()) {
        item(key = "suggestions_loading") { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
        return
    }
    if (state.suggestions.isEmpty()) emptyRow("suggestions_empty", R.string.keywords_no_suggestions)
    items(state.suggestions, key = { "s:${it.suggestion.source.key}:${it.suggestion.target.key}" }, contentType = { "suggestion" }) { row ->
        SettingsGroup {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${row.from.value} → ${row.to.value}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    pluralStringResource(R.plurals.keywords_bookmark_count, row.from.holders, row.from.holders) + " → " +
                        pluralStringResource(R.plurals.keywords_bookmark_count, row.to.holders, row.to.holders),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val aiText = when (val ai = row.ai) {
                    AiCheck.Running -> stringResource(R.string.keywords_ai_running)
                    AiCheck.Failed -> stringResource(R.string.keywords_ai_failed)
                    is AiCheck.Answered -> if (ai.choice == MergeChoice.UNDECIDED) stringResource(R.string.keywords_ai_undecided) else null
                    AiCheck.Idle -> null
                }
                if (aiText != null) Text(aiText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { actions.flip(row) }, enabled = !state.busy) { Text(stringResource(R.string.keywords_flip)) }
                    TextButton(onClick = { actions.notTheSame(row) }, enabled = !state.busy) { Text(stringResource(R.string.keywords_not_same)) }
                    if (state.canAskAi(row)) {
                        OutlinedButton(onClick = { actions.askAi(row) }, enabled = !state.busy) { Text(stringResource(R.string.keywords_ai_check)) }
                    }
                    Button(onClick = { actions.requestMerge(row) }, enabled = !state.busy) { Text(stringResource(R.string.keywords_merge)) }
                }
            }
        }
    }
}

private fun LazyListScope.keywordsSection(state: KeywordsUiState, filter: String, onFilter: (String) -> Unit, actions: KeywordsActions) {
    sectionTitle("keywords_title", R.string.keywords_list)
    item(key = "keywords_filter", contentType = "filter") {
        // Stacked, so neither the field nor the button is squeezed at large font sizes.
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(filter, onFilter, Modifier.fillMaxWidth().testTag("keywords_filter"), singleLine = true,
                label = { Text(stringResource(R.string.keywords_filter)) })
            Button(onClick = actions.requestManualMerge, enabled = state.selected.size == 2 && !state.busy) {
                Text(stringResource(R.string.keywords_merge_selected))
            }
        }
    }
    val key = entitySkeletonKey(filter)
    val shown = if (key.isEmpty()) state.keywords else state.keywords.filter { it.key.contains(key) || it.key in state.selected }
    if (shown.isEmpty()) emptyRow("keywords_empty", R.string.keywords_no_keywords)
    items(shown, key = { "k:${it.key}" }, contentType = { "keyword" }) { row -> KeywordItem(row, state, actions) }
}

@Composable
private fun KeywordItem(row: KeywordRow, state: KeywordsUiState, actions: KeywordsActions) {
    val checked = row.key in state.selected
    SettingsGroup {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked, { actions.toggleSelection(row.key) }, enabled = checked || state.selected.size < 2)
            Text(row.value, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(pluralStringResource(R.plurals.keywords_bookmark_count, row.count, row.count), Modifier.padding(end = 12.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun LazyListScope.aliasesSection(aliases: List<AliasRow>, actions: KeywordsActions) {
    sectionTitle("aliases_title", R.string.keywords_aliases)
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

private fun LazyListScope.dismissedSection(rows: List<DismissalRow>, actions: KeywordsActions) {
    sectionTitle("dismissed_title", R.string.keywords_dismissed)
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
