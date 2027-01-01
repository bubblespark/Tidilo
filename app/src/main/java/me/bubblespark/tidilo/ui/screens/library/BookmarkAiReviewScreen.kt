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
import me.bubblespark.tidilo.ui.components.PageLoading
import me.bubblespark.tidilo.ui.components.TidiloScreenScaffold
import me.bubblespark.tidilo.ui.components.rememberLoadingFade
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.minus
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
import me.bubblespark.tidilo.ui.components.TidiloAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import kotlinx.coroutines.flow.update
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.Category
import me.bubblespark.tidilo.data.AiCoreReadiness
import me.bubblespark.tidilo.data.EntityTagPolicy
import me.bubblespark.tidilo.data.Subcategory
import me.bubblespark.tidilo.data.entitySkeletonKey
import me.bubblespark.tidilo.service.AiGenerationBlocked
import me.bubblespark.tidilo.service.AiProposalPageException
import me.bubblespark.tidilo.service.AiCoreExecutionException
import me.bubblespark.tidilo.service.GeminiTaggingService
import me.bubblespark.tidilo.service.TaggingResult
import me.bubblespark.tidilo.ui.components.AxisChoice
import me.bubblespark.tidilo.ui.components.AxisRow
import me.bubblespark.tidilo.ui.components.KeywordChips
import me.bubblespark.tidilo.ui.components.TagChip
import me.bubblespark.tidilo.ui.components.aiCoreStatusText
import me.bubblespark.tidilo.ui.components.axisChoice
import me.bubblespark.tidilo.ui.components.toggled
import me.bubblespark.tidilo.ui.util.currentAppLanguage

internal const val AI_REVIEW_STATUS_INFO_TAG = "ai_review_status_info"
internal const val AI_REVIEW_STATUS_ERROR_TAG = "ai_review_status_error"
internal const val AI_REVIEW_CURRENT_KEYWORDS_TAG = "ai_review_current_keywords"
internal const val AI_REVIEW_PROPOSED_KEYWORDS_TAG = "ai_review_proposed_keywords"

enum class ProposalSource {
    CURRENT,
    PROPOSAL
}

internal sealed interface AiReviewUiState {
    data object Loading : AiReviewUiState
    data object RestoredAttempt : AiReviewUiState
    data class Success(val review: AiReview) : AiReviewUiState
    data class Error(@StringRes val message: Int) : AiReviewUiState
    data class Unavailable(val readiness: AiCoreReadiness?) : AiReviewUiState
}

/**
 * A proposal and what the user takes from it. [keywords] holds the bookmark's [current] keywords, then the proposed ones,
 * in one list because the limit covers both; a chip never moves when it is toggled.
 */
internal data class AiReview(
    val proposal: TaggingResult,
    val current: List<String>,
    val initial: List<TagChip>,
    val category: AxisChoice?,
    val subcategory: AxisChoice?,
    val keywords: List<TagChip> = initial,
    /** Keywords the user turned off and left off, unlike those that only started unselected. */
    val declined: List<String> = emptyList(),
    /** The last tap was refused because the limit was reached. */
    val limitReached: Boolean = false
) {
    val currentChips get() = keywords.take(current.size)
    val proposedChips get() = keywords.drop(current.size)
    val selectedCount get() = keywords.count { it.selected }

    /** Proposed keywords to add. With [declined] this is all Apply changes, so a keyword added elsewhere meanwhile stays. */
    val added: List<String> get() = proposedChips.filter { it.selected }.map { it.value }

    /** Empty when the user turned every keyword off, which clears the stored list; otherwise null. */
    val entities: List<String>? get() = emptyList<String>().takeIf { selectedCount == 0 && keywords != initial }

    fun toggleKeyword(value: String): AiReview {
        val next = keywords.toggled(value)
        if (next == keywords) return copy(limitReached = true)
        val turnedOn = next.any { it.value == value && it.selected }
        return copy(keywords = next, declined = if (turnedOn) declined - value else declined + value, limitReached = false)
    }
}

/**
 * Every current keyword starts selected; proposals found in the text take the places left, in order. A proposal that is
 * a weaker form of a current keyword is not offered.
 */
internal fun reviewOf(proposal: TaggingResult, current: Tag): AiReview {
    val currentKeys = current.entities.mapTo(mutableSetOf(), ::entitySkeletonKey)
    val proposed = proposal.keywords.filterNot { keyword ->
        entitySkeletonKey(keyword.value) in currentKeys || current.entities.any { EntityTagPolicy.givesWayTo(keyword.value, it) }
    }
    val free = (Tag.MAX_ENTITIES - current.entities.size).coerceAtLeast(0)
    val taken = proposed.filter { it.inText }.take(free).toSet()
    return AiReview(
        proposal, current.entities,
        initial = current.entities.map { TagChip(it, selected = true) } +
            proposed.map { TagChip(it.value, selected = it in taken) },
        category = axisChoice(proposal.category, current.category),
        subcategory = axisChoice(proposal.subcategory, current.subcategory)
    )
}

internal class BookmarkAiReviewViewModel(private val savedState: SavedStateHandle) : ViewModel() {
    private val _state = MutableStateFlow<AiReviewUiState>(
        if (savedState.get<Boolean>("attemptStarted") == true) AiReviewUiState.RestoredAttempt else AiReviewUiState.Loading
    )
    val state = _state.asStateFlow()

    /** [current] is the bookmark's tag when generation starts. */
    fun generate(current: Tag, retry: Boolean = false, proposal: suspend () -> Result<TaggingResult>) {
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
                onSuccess = { AiReviewUiState.Success(reviewOf(it, current)) },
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

    fun toggleKeyword(value: String) = updateReview { it.toggleKeyword(value) }

    fun toggleCategory() = updateReview { it.copy(category = it.category?.toggled()) }

    fun toggleSubcategory() = updateReview { it.copy(subcategory = it.subcategory?.toggled()) }

    private fun updateReview(transform: (AiReview) -> AiReview) =
        _state.update { if (it is AiReviewUiState.Success) AiReviewUiState.Success(transform(it.review)) else it }
}

/** The body without a proposal: generating it, or why there is none and what to do. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AiReviewStatus(
    state: AiReviewUiState,
    contentPadding: PaddingValues,
    onRetry: () -> Unit,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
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
        is AiReviewUiState.Success -> return
    }
    Box(
        modifier = modifier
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
                LoadingIndicator()
            } else if (!restored) {
                val (image, tag) = if (blocked) ImageVector.vectorResource(R.drawable.ic_info) to AI_REVIEW_STATUS_INFO_TAG
                else ImageVector.vectorResource(R.drawable.ic_error) to AI_REVIEW_STATUS_ERROR_TAG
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
                    onClick = if (blocked) onNavigateBack else onRetry,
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
    val currentLanguage = currentAppLanguage()
    var isSaving by remember { mutableStateOf(false) }
    val persistenceScope = androidx.compose.runtime.rememberCoroutineScope()
    var detailRetry by remember(bookmarkId) { mutableIntStateOf(0) }
    val detailFlow = remember(viewModel, bookmarkId, detailRetry) { viewModel.bookmarkDetails(bookmarkId) }
    val detailState by detailFlow.collectAsStateWithLifecycle(initialValue = BookmarkDetailState())
    val bookmark = detailState.bookmark
    val pageFade = rememberLoadingFade(detailState.loading)
    // Movable, so that the indicator goes on from the same picture when the page below it changes.
    val pageLoading = remember { movableContentOf<Modifier> { PageLoading(it) } }
    if (detailState.loading || detailState.error != null || bookmark == null) {
        TidiloScreenScaffold(contentWindowInsets = screenSystemInsets(), 
            modifier = modifier,
            header = { TidiloPageHeader(stringResource(R.string.ai_review_title), onNavigateBack, raisedTitle = true) }
        ) { padding ->
            if (pageFade.showsLoading) pageLoading(pageFade.loadingLayer.padding(padding))
            Box(pageFade.contentLayer.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                when {
                    detailState.loading -> Unit
                    detailState.error != null -> PagingFeedback(
                        androidx.paging.LoadState.Error(requireNotNull(detailState.error)), { detailRetry++ }
                    )
                    else -> Text(stringResource(R.string.detail_item_not_found), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        return
    }

    val reviewModel = composeViewModel<BookmarkAiReviewViewModel>(key = "ai-review-$bookmarkId")
    val uiState by reviewModel.state.collectAsStateWithLifecycle()
    var selectedSummarySource by rememberSaveable { mutableStateOf(ProposalSource.PROPOSAL) }
    var showDiscardConfirmDialog by remember { mutableStateOf(false) }

    // Leaving loses the generated proposal, so back asks first whenever one is shown, also when nothing was changed
    BackHandler(enabled = uiState is AiReviewUiState.Success) {
        showDiscardConfirmDialog = true
    }

    LaunchedEffect(bookmarkId, reviewModel) {
        reviewModel.generate(bookmark.tag) { generateProposal(bookmark.url, currentLanguage) }
    }

    val fade = rememberLoadingFade(uiState == AiReviewUiState.Loading)
    val resultLayer = pageFade.contentLayer.then(fade.contentLayer)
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
                            imageVector = ImageVector.vectorResource(R.drawable.ic_arrow_back),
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
                val review = (uiState as AiReviewUiState.Success).review
                Box(
                    modifier = resultLayer
                        .fillMaxSize()
                        .screenActionInsets()
                        .padding(bottom = 16.dp, end = 16.dp),
                    contentAlignment = Alignment.BottomEnd
                ) {
                    Surface(
                        onClick = {
                            if (isSaving) return@Surface
                            isSaving = true
                            // Only what the user took is written; null keeps the stored value,
                            // so a concurrently saved edit is never reverted from this screen's snapshot.
                            persistenceScope.launch {
                                try {
                                    viewModel.applyAiProposal(
                                        id = bookmark.id,
                                        description = review.proposal.summary.takeIf { selectedSummarySource == ProposalSource.PROPOSAL },
                                        category = review.category?.takeIf { it.selected }?.value,
                                        subcategory = review.subcategory?.takeIf { it.selected }?.value,
                                        entities = review.entities,
                                        pageTags = review.proposal.pageTags,
                                        added = review.added,
                                        declined = review.declined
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
                                imageVector = ImageVector.vectorResource(R.drawable.ic_check),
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
        val onRetry = {
            reviewModel.generate(bookmark.tag, retry = true) { generateProposal(bookmark.url, currentLanguage) }
        }
        // The padding of a loading state, so that it does not move when the result brings its button.
        val loadingPadding = if (uiState is AiReviewUiState.Success) contentPadding - PaddingValues(bottom = HeaderDefaults.AiReviewActionClearance)
        else contentPadding
        // Generating has an indicator of its own, which replaces that of the page at once.
        if (pageFade.showsLoading && uiState != AiReviewUiState.Loading) pageLoading(pageFade.loadingLayer.padding(loadingPadding))
        if (fade.showsLoading) {
            AiReviewStatus(AiReviewUiState.Loading, loadingPadding, onRetry, onNavigateBack, fade.loadingLayer)
        }
        when (val state = uiState) {
            AiReviewUiState.Loading -> Unit

            AiReviewUiState.RestoredAttempt, is AiReviewUiState.Error, is AiReviewUiState.Unavailable ->
                AiReviewStatus(state, contentPadding, onRetry, onNavigateBack, resultLayer)

            is AiReviewUiState.Success -> {
                val review = state.review
                val scrollState = rememberScrollState()

                Column(
                    modifier = resultLayer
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
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                            imageVector = ImageVector.vectorResource(R.drawable.ic_auto_awesome),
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
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp, bottom = 10.dp)
                    )

                    // Option 1: AI Proposal
                    SummaryComparisonCard(
                        title = stringResource(R.string.ai_review_proposal_badge),
                        text = (review.proposal.summary ?: bookmark.description).ifBlank {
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
                            imageVector = ImageVector.vectorResource(R.drawable.ic_folder),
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
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp, bottom = 10.dp)
                    )

                    KeywordSelection(review, enabled = !isSaving, onToggle = reviewModel::toggleKeyword)

                    Spacer(modifier = Modifier.height(16.dp))

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        AxisRow(stringResource(R.string.tagging_category_label), bookmark.tag.category, review.category,
                            { Category.fromId(it)?.labelRes }, enabled = !isSaving, onToggle = reviewModel::toggleCategory)
                        AxisRow(stringResource(R.string.tagging_subcategory_label), bookmark.tag.subcategory, review.subcategory,
                            { Subcategory.fromId(it)?.labelRes }, enabled = !isSaving, onToggle = reviewModel::toggleSubcategory)
                    }

                    Spacer(modifier = Modifier.height(24.dp))

                    // 3. Section: Note Info Notice
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.ic_edit_note),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.ai_review_note_notice),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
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

/** The current and the proposed keywords as toggle chips, with one shared count and limit. */
@Composable
private fun KeywordSelection(review: AiReview, enabled: Boolean, onToggle: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "${stringResource(R.string.detail_tag_entity_label)} (${review.selectedCount}/${Tag.MAX_ENTITIES})",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (review.limitReached) EntityLimitBanner(Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        if (review.keywords.isEmpty()) {
            Text(
                text = stringResource(R.string.detail_entity_picker_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        KeywordGroup(R.string.ai_review_current_badge, isAi = false, review.currentChips, enabled, AI_REVIEW_CURRENT_KEYWORDS_TAG, onToggle)
        KeywordGroup(R.string.ai_review_proposal_badge, isAi = true, review.proposedChips, enabled, AI_REVIEW_PROPOSED_KEYWORDS_TAG, onToggle)
    }
}

@Composable
private fun KeywordGroup(
    @StringRes title: Int, isAi: Boolean, chips: List<TagChip>, enabled: Boolean, tag: String, onToggle: (String) -> Unit
) {
    if (chips.isEmpty()) return
    Column(Modifier.testTag(tag)) {
        ComparisonLabel(stringResource(title), isAi, Modifier.semantics(mergeDescendants = true) { heading() })
        KeywordChips(chips, enabled, onToggle)
    }
}

@Composable
private fun ComparisonLabel(title: String, isAi: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = themeCorner(ThemeCorner.LINE),
        color = if (isAi) colors.primaryContainer else colors.surfaceContainerHighest,
        contentColor = if (isAi) colors.onPrimaryContainer else colors.onSurfaceVariant
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}
