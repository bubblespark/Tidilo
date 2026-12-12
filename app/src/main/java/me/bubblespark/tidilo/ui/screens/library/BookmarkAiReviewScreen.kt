package me.bubblespark.tidilo.ui.screens.library

import me.bubblespark.tidilo.ui.theme.SurfaceRole
import me.bubblespark.tidilo.ui.theme.currentThemeSurfaces
import me.bubblespark.tidilo.ui.theme.ThemeCorner
import me.bubblespark.tidilo.ui.theme.themeCorner
import me.bubblespark.tidilo.ui.theme.modernRaisedTextStyle
import me.bubblespark.tidilo.ui.components.TidiloFrostedHeader
import me.bubblespark.tidilo.ui.components.HeaderDefaults
import me.bubblespark.tidilo.ui.components.screenSystemInsets
import me.bubblespark.tidilo.ui.components.screenActionInsets
import me.bubblespark.tidilo.ui.components.TidiloScreenScaffold
import me.bubblespark.tidilo.ui.components.TidiloPageHeader
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Info
import me.bubblespark.tidilo.ui.components.TidiloAlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel as composeViewModel
import com.google.mlkit.genai.common.GenAiException.ErrorCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.config.AppTheme
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.data.Category
import me.bubblespark.tidilo.data.AiCoreReadiness
import me.bubblespark.tidilo.data.Subcategory
import me.bubblespark.tidilo.data.isEmptyAxis
import me.bubblespark.tidilo.service.AiGenerationBlocked
import me.bubblespark.tidilo.service.AiProposalPageException
import me.bubblespark.tidilo.service.AiCoreExecutionException
import me.bubblespark.tidilo.service.GeminiTaggingService
import me.bubblespark.tidilo.service.TaggingResult
import me.bubblespark.tidilo.ui.components.aiCoreStatusText

internal const val AI_REVIEW_STATUS_INFO_TAG = "ai_review_status_info"
internal const val AI_REVIEW_STATUS_ERROR_TAG = "ai_review_status_error"

enum class ProposalSource {
    CURRENT,
    PROPOSAL
}

internal sealed interface AiReviewUiState {
    data object Loading : AiReviewUiState
    data object RestoredAttempt : AiReviewUiState
    data class Success(val proposal: TaggingResult) : AiReviewUiState
    data class Error(@StringRes val message: Int) : AiReviewUiState
    data class Unavailable(val readiness: AiCoreReadiness?) : AiReviewUiState
}

internal class BookmarkAiReviewViewModel(private val savedState: SavedStateHandle) : ViewModel() {
    private val _state = MutableStateFlow<AiReviewUiState>(
        if (savedState.get<Boolean>("attemptStarted") == true) AiReviewUiState.RestoredAttempt else AiReviewUiState.Loading
    )
    val state = _state.asStateFlow()

    fun generate(retry: Boolean = false, proposal: suspend () -> Result<TaggingResult>) {
        if (retry) {
            if (_state.value !is AiReviewUiState.Error && _state.value != AiReviewUiState.RestoredAttempt) return
        } else if (savedState.get<Boolean>("attemptStarted") == true) {
            return
        }
        savedState["attemptStarted"] = true
        _state.value = AiReviewUiState.Loading
        viewModelScope.launch {
            val result = try {
                proposal()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            ensureActive()
            _state.value = result.fold(
                onSuccess = { AiReviewUiState.Success(it) },
                onFailure = { error ->
                    when (error) {
                        is AiGenerationBlocked -> AiReviewUiState.Unavailable(error.readiness)
                        is AiProposalPageException -> AiReviewUiState.Error(R.string.ai_review_page_unavailable)
                        else -> AiReviewUiState.Error(
                            when ((error as? AiCoreExecutionException)?.errorCode) {
                                ErrorCode.BUSY -> R.string.ai_review_busy
                                ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED -> R.string.ai_review_quota
                                ErrorCode.BACKGROUND_USE_BLOCKED -> R.string.ai_review_background
                                else -> R.string.ai_review_try_again
                            }
                        )
                    }
                }
            )
        }
    }
}

/** This bookmark as Apply would store [proposal]: the current value where nothing is proposed. */
internal fun BookmarkItem.withProposal(proposal: TaggingResult): BookmarkItem = copy(
    description = proposal.summary ?: description,
    tag = Tag(
        category = proposal.category ?: tag.category,
        subcategory = proposal.subcategory ?: tag.subcategory,
        entities = proposal.entities ?: tag.entities
    )
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BookmarkAiReviewScreen(
    bookmarkId: String,
    viewModel: LibraryViewModel,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    generateProposal: suspend (String, me.bubblespark.tidilo.config.AppLanguage) -> Result<TaggingResult> = GeminiTaggingService::generateProposal
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val currentLanguage by AppConfig.currentLanguage.collectAsStateWithLifecycle()
    var isSaving by remember { mutableStateOf(false) }
    val persistenceScope = androidx.compose.runtime.rememberCoroutineScope()
    var detailRetry by remember(bookmarkId) { mutableIntStateOf(0) }
    val detailFlow = remember(viewModel, bookmarkId, detailRetry) { viewModel.bookmarkDetails(bookmarkId) }
    val detailState by detailFlow.collectAsStateWithLifecycle(initialValue = BookmarkDetailState())
    val bookmark = detailState.bookmark
    if (detailState.loading || detailState.error != null || bookmark == null) {
        TidiloScreenScaffold(contentWindowInsets = screenSystemInsets(), 
            modifier = modifier,
            header = { TidiloPageHeader(stringResource(R.string.ai_review_title), onNavigateBack, raisedTitle = true) }
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                when {
                    detailState.loading -> androidx.compose.material3.CircularProgressIndicator()
                    detailState.error != null -> PagingFeedback(
                        androidx.paging.LoadState.Error(requireNotNull(detailState.error)), { detailRetry++ }
                    )
                    else -> Text(stringResource(R.string.detail_item_not_found), color = MaterialTheme.colorScheme.outline)
                }
            }
        }
        return
    }

    val reviewModel = composeViewModel<BookmarkAiReviewViewModel>(key = "ai-review-$bookmarkId")
    val uiState by reviewModel.state.collectAsStateWithLifecycle()
    var selectedSummarySource by rememberSaveable { mutableStateOf(ProposalSource.PROPOSAL) }
    var selectedTagSource by rememberSaveable { mutableStateOf(ProposalSource.PROPOSAL) }
    var showDiscardConfirmDialog by remember { mutableStateOf(false) }

    // Intercept back gesture only when reviewing proposal with unsaved changes
    BackHandler(enabled = uiState is AiReviewUiState.Success) {
        showDiscardConfirmDialog = true
    }

    LaunchedEffect(bookmarkId, reviewModel) {
        reviewModel.generate { generateProposal(bookmark.url, currentLanguage) }
    }

    TidiloScreenScaffold(contentWindowInsets = screenSystemInsets(), 
        modifier = modifier,
        bottomContentPadding = if (uiState is AiReviewUiState.Success) HeaderDefaults.AiReviewActionClearance else 0.dp,
        header = {
            TidiloFrostedHeader(
                title = {
                    Text(
                        text = stringResource(R.string.ai_review_title),
                        style = modernRaisedTextStyle(MaterialTheme.typography.headlineMedium),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (uiState is AiReviewUiState.Success) {
                                showDiscardConfirmDialog = true
                            } else {
                                onNavigateBack()
                            }
                        },
                        modifier = Modifier
                            .padding(end = 4.dp)
                            .size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                            tint = MaterialTheme.colorScheme.onBackground
                        )
                    }
                }
            )
        },
        overlay = {
            // Floating Checkmark FAB (matches Detail screen design and position: 86dp circular container, 40dp icon, 16dp margins)
            if (uiState is AiReviewUiState.Success) {
                val proposal = (uiState as AiReviewUiState.Success).proposal
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .screenActionInsets()
                        .padding(bottom = 16.dp, end = 16.dp),
                    contentAlignment = Alignment.BottomEnd
                ) {
                    Surface(
                        onClick = {
                            if (isSaving) return@Surface
                            isSaving = true
                            // Only fields taken from the proposal are written; null keeps the stored value,
                            // so a concurrently saved edit is never reverted from this screen's snapshot.
                            val takesTags = selectedTagSource == ProposalSource.PROPOSAL

                            persistenceScope.launch {
                                try {
                                    viewModel.applyAiProposal(
                                        id = bookmark.id,
                                        description = proposal.summary.takeIf { selectedSummarySource == ProposalSource.PROPOSAL },
                                        category = proposal.category.takeIf { takesTags },
                                        subcategory = proposal.subcategory.takeIf { takesTags },
                                        entities = proposal.entities.takeIf { takesTags },
                                        pageTags = proposal.pageTags,
                                        declined = emptyList()
                                    )

                                    Toast.makeText(
                                        context,
                                        resources.getString(R.string.ai_review_applied_toast),
                                        Toast.LENGTH_SHORT
                                    ).show()

                                    onNavigateBack()
                                } catch (e: Exception) {
                                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                    Toast.makeText(context, resources.getString(R.string.common_save_failed), Toast.LENGTH_LONG).show()
                                } finally {
                                    isSaving = false
                                }
                            }
                        },
                        modifier = Modifier.size(HeaderDefaults.AiReviewActionSize),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        shadowElevation = 10.dp,
                        tonalElevation = 6.dp
                    ) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = stringResource(R.string.ai_review_apply_changes),
                                modifier = Modifier.size(40.dp)
                            )
                        }
                    }
                }
            }
        }
    ) { contentPadding ->
        // Body according to state
        when (val state = uiState) {
            AiReviewUiState.Loading, AiReviewUiState.RestoredAttempt,
            is AiReviewUiState.Error, is AiReviewUiState.Unavailable -> {
                val loading = state == AiReviewUiState.Loading
                val restored = state == AiReviewUiState.RestoredAttempt
                val blocked = state is AiReviewUiState.Unavailable
                val message = when (state) {
                    AiReviewUiState.Loading -> stringResource(R.string.ai_review_loading_subtitle)
                    AiReviewUiState.RestoredAttempt -> stringResource(R.string.ai_review_restored_message)
                    is AiReviewUiState.Error -> stringResource(state.message)
                    is AiReviewUiState.Unavailable -> stringResource(
                        state.readiness?.let(::aiCoreStatusText) ?: R.string.ai_review_disabled_message
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(contentPadding).padding(vertical = 24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        if (loading) {
                            CircularProgressIndicator(modifier = Modifier.size(48.dp), strokeWidth = 4.dp)
                        } else if (!restored) {
                            val (image, tag) = if (blocked) Icons.Outlined.Info to AI_REVIEW_STATUS_INFO_TAG
                            else Icons.Default.ErrorOutline to AI_REVIEW_STATUS_ERROR_TAG
                            Icon(
                                imageVector = image,
                                contentDescription = null,
                                tint = if (blocked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(48.dp).testTag(tag)
                            )
                        }
                        Spacer(modifier = Modifier.height(20.dp))
                        Text(
                            text = stringResource(
                                when {
                                    loading -> R.string.ai_review_loading_title
                                    restored -> R.string.ai_review_restored_title
                                    blocked -> R.string.ai_review_unavailable_title
                                    else -> R.string.ai_review_error_title
                                }
                            ),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (state is AiReviewUiState.Error) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                        )
                        if (!loading) {
                            if (blocked || restored) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = stringResource(R.string.detail_ai_manual_fallback),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.height(24.dp))
                            Button(
                                onClick = {
                                    if (blocked) onNavigateBack()
                                    else reviewModel.generate(retry = true) {
                                        generateProposal(bookmark.url, currentLanguage)
                                    }
                                },
                                shape = themeCorner(ThemeCorner.FIELD)
                            ) {
                                val label = if (blocked) R.string.ai_review_back_to_detail else R.string.common_retry
                                Text(stringResource(label), style = modernRaisedTextStyle(LocalTextStyle.current))
                            }
                            if (restored) {
                                TextButton(onClick = onNavigateBack) {
                                    Text(stringResource(R.string.ai_review_back_to_detail))
                                }
                            }
                        }
                    }
                }
            }

            is AiReviewUiState.Success -> {
                val proposed = bookmark.withProposal(state.proposal)
                val scrollState = rememberScrollState()

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                        .padding(contentPadding)
                ) {
                    // Target item overview header
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        shape = themeCorner(ThemeCorner.FIELD),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                        ),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(
                                text = bookmark.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = bookmark.url,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    // 1. Section: Summary
                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.ai_review_section_summary),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Text(
                        text = stringResource(R.string.ai_review_select_summary),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(top = 2.dp, bottom = 10.dp)
                    )

                    // Option 1: AI Proposal
                    SummaryComparisonCard(
                        title = stringResource(R.string.ai_review_proposal_badge),
                        text = proposed.description.ifBlank {
                            stringResource(R.string.ai_review_no_summary)
                        },
                        isSelected = selectedSummarySource == ProposalSource.PROPOSAL,
                        isAi = true,
                        onClick = { selectedSummarySource = ProposalSource.PROPOSAL }
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    // Option 2: Current
                    SummaryComparisonCard(
                        title = stringResource(R.string.ai_review_current_badge),
                        text = bookmark.description.ifBlank {
                            stringResource(R.string.ai_review_no_summary)
                        },
                        isSelected = selectedSummarySource == ProposalSource.CURRENT,
                        isAi = false,
                        onClick = { selectedSummarySource = ProposalSource.CURRENT }
                    )

                    Spacer(modifier = Modifier.height(24.dp))

                    // 2. Section: Category & Tags
                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Folder,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.ai_review_section_tags),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Text(
                        text = stringResource(R.string.ai_review_select_tags),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(top = 2.dp, bottom = 10.dp)
                    )

                    // Option 1: AI Proposal
                    TagComparisonCard(
                        title = stringResource(R.string.ai_review_proposal_badge),
                        category = proposed.tag.category,
                        subcategory = proposed.tag.subcategory,
                        entities = proposed.tag.entities,
                        isSelected = selectedTagSource == ProposalSource.PROPOSAL,
                        isAi = true,
                        onClick = { selectedTagSource = ProposalSource.PROPOSAL }
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    // Option 2: Current
                    TagComparisonCard(
                        title = stringResource(R.string.ai_review_current_badge),
                        category = bookmark.tag.category,
                        subcategory = bookmark.tag.subcategory,
                        entities = bookmark.tag.entities,
                        isSelected = selectedTagSource == ProposalSource.CURRENT,
                        isAi = false,
                        onClick = { selectedTagSource = ProposalSource.CURRENT }
                    )

                    Spacer(modifier = Modifier.height(24.dp))

                    // 3. Section: Note Info Notice
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.EditNote,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.ai_review_note_notice),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }

                    // Space for floating check button
                    
                }
            }
        }
    }

    // Discard confirmation dialog
    if (showDiscardConfirmDialog) {
        TidiloAlertDialog(
            containerColor = currentThemeSurfaces().resolve(SurfaceRole.DIALOG).containerColor,
            shape = currentThemeSurfaces().resolve(SurfaceRole.DIALOG).shape,
            onDismissRequest = { showDiscardConfirmDialog = false },
            title = {
                Text(
                    text = stringResource(R.string.ai_review_dialog_discard_title),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.ai_review_dialog_discard_message)
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDiscardConfirmDialog = false
                        onNavigateBack()
                    }
                ) {
                    Text(
                        text = stringResource(R.string.ai_review_dialog_discard_confirm),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDiscardConfirmDialog = false }
                ) {
                    Text(
                        text = stringResource(R.string.common_cancel)
                    )
                }
            }
        )
    }
}

@Composable
private fun SummaryComparisonCard(
    title: String,
    text: String,
    isSelected: Boolean,
    isAi: Boolean,
    onClick: () -> Unit
) {
    val borderColor = if (isSelected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    }
    val containerColor = if (isSelected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = themeCorner(ThemeCorner.FIELD),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = BorderStroke(if (isSelected) 2.dp else 1.dp, borderColor)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ComparisonLabel(title, isAi)

                RadioButton(
                    selected = isSelected,
                    onClick = null,
                    modifier = Modifier.size(24.dp)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                lineHeight = MaterialTheme.typography.bodyMedium.lineHeight * 1.3f
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagComparisonCard(
    title: String,
    category: String?,
    subcategory: String?,
    entities: List<String>,
    isSelected: Boolean,
    isAi: Boolean,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val borderColor = if (isSelected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    }
    val containerColor = if (isSelected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
    }

    val classification = listOfNotNull(
        category?.takeUnless(::isEmptyAxis)?.let { Category.toLocalized(it, context) },
        subcategory?.takeUnless(::isEmptyAxis)?.let { Subcategory.toLocalized(it, context) }
    ).joinToString(" › ")

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = themeCorner(ThemeCorner.FIELD),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = BorderStroke(if (isSelected) 2.dp else 1.dp, borderColor)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ComparisonLabel(title, isAi)

                RadioButton(
                    selected = isSelected,
                    onClick = null,
                    modifier = Modifier.size(24.dp)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Category & Subcategory chip
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (classification.isNotEmpty()) {
                    Surface(
                        shape = themeCorner(ThemeCorner.SMALL),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ) {
                        Text(
                            text = classification,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                } else {
                    Surface(
                        shape = themeCorner(ThemeCorner.SMALL),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    ) {
                        Text(
                            text = stringResource(R.string.ai_review_uncategorized),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            // Entities chips
            if (entities.isNotEmpty()) {
                CompositionLocalProvider(
                    LocalMinimumInteractiveComponentSize provides Dp.Unspecified
                ) {
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        entities.forEach { entity ->
                            AssistChip(
                                onClick = {},
                                label = { Text(entity.removePrefix("#"), style = MaterialTheme.typography.labelSmall) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Tag,
                                        contentDescription = null,
                                        modifier = Modifier.size(12.dp)
                                    )
                                },
                                colors = AssistChipDefaults.assistChipColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.8f),
                                    labelColor = MaterialTheme.colorScheme.onSurface
                                ),
                                shape = themeCorner(ThemeCorner.SMALL)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ComparisonLabel(title: String, isAi: Boolean) {
    val colors = MaterialTheme.colorScheme
    val useFixedAccentPair = isAi && currentThemeSurfaces().preset.theme == AppTheme.MODERN
    Surface(
        shape = themeCorner(ThemeCorner.LINE),
        color = when {
            useFixedAccentPair -> colors.primaryContainer
            isAi -> colors.primary.copy(alpha = 0.15f)
            else -> colors.surfaceContainerHighest
        },
        contentColor = when {
            useFixedAccentPair -> colors.onPrimaryContainer
            isAi -> colors.primary
            else -> colors.onSurfaceVariant
        }
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}
