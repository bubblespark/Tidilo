package me.bubblespark.tidilo.ui.screens.library

import me.bubblespark.tidilo.data.EntityCandidateExtractor
import me.bubblespark.tidilo.data.engagement.EngagementSurface

import me.bubblespark.tidilo.ui.theme.currentThemeSurfaces
import me.bubblespark.tidilo.ui.theme.ThemeCorner
import me.bubblespark.tidilo.ui.theme.themeCorner
import me.bubblespark.tidilo.ui.components.HeaderDefaults
import me.bubblespark.tidilo.ui.components.screenSystemInsets
import me.bubblespark.tidilo.ui.components.screenActionInsets
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import me.bubblespark.tidilo.ui.components.PageLoading
import me.bubblespark.tidilo.ui.components.TidiloScreenScaffold
import me.bubblespark.tidilo.ui.components.rememberLoadingFade
import kotlinx.coroutines.ensureActive
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import me.bubblespark.tidilo.ui.theme.collectionMembershipColor
import me.bubblespark.tidilo.ui.components.TidiloClassificationContent
import me.bubblespark.tidilo.ui.components.ChromeBlurBackground
import me.bubblespark.tidilo.ui.components.rememberScreenBackdropInput
import me.bubblespark.tidilo.ui.components.TidiloSurface
import me.bubblespark.tidilo.ui.components.TidiloIconButton
import me.bubblespark.tidilo.ui.components.TidiloIconToggleButton
import me.bubblespark.tidilo.ui.theme.SurfaceRole
import me.bubblespark.tidilo.ui.theme.SurfaceVariant
import me.bubblespark.tidilo.ui.theme.ThemeSurfaceState
import me.bubblespark.tidilo.data.DomainPolicyManager
import me.bubblespark.tidilo.ui.util.TimeFormatter
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.text.style.TextAlign

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.isImeVisible
import me.bubblespark.tidilo.ui.theme.modernRaisedTextStyle
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.testTag
import me.bubblespark.tidilo.ui.navigation.PlateKey
import me.bubblespark.tidilo.ui.navigation.PlateTransition
import me.bubblespark.tidilo.ui.navigation.aboveSharedPlate
import me.bubblespark.tidilo.ui.navigation.rememberPlateTransition
import me.bubblespark.tidilo.ui.navigation.sharedPlate
import me.bubblespark.tidilo.ui.navigation.sharedPlateWhileVisible
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import me.bubblespark.tidilo.ui.components.DomainWatermark
import me.bubblespark.tidilo.ui.components.EmptyFrame
import me.bubblespark.tidilo.ui.components.LocalCacheVisualSource
import me.bubblespark.tidilo.ui.components.focusFade
import me.bubblespark.tidilo.ui.components.focusZoom
import me.bubblespark.tidilo.ui.components.rememberDomainVisual
import me.bubblespark.tidilo.ui.components.rememberImageFocus
import me.bubblespark.tidilo.ui.components.rememberOgImage
import androidx.compose.ui.res.vectorResource
import me.bubblespark.tidilo.ui.components.TidiloAlertDialog
import me.bubblespark.tidilo.ui.components.iconPop
import me.bubblespark.tidilo.ui.components.rememberIconPop
import me.bubblespark.tidilo.ui.components.rememberLikeTouch
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.viewModelScope
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.computedStateOf
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.lifecycle.withResumed
import androidx.lifecycle.viewmodel.compose.viewModel as composeViewModel
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import android.content.ClipData
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.config.AiAnalysisMode
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.data.AiCoreAvailability
import me.bubblespark.tidilo.data.AiCoreReadiness
import me.bubblespark.tidilo.data.AiCoreStatusStore
import me.bubblespark.tidilo.data.Category
import me.bubblespark.tidilo.data.CollectionRepository
import me.bubblespark.tidilo.data.Subcategory
import me.bubblespark.tidilo.data.db.AppDatabase
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

private val DETAIL_DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm")

internal enum class DetailCollectionSheetPhase {
    CLOSED,
    SELECTING,
    OPENING_CREATOR,
    CREATING,
    RETURNING_TO_SELECTION;

    fun settleRestored(cancelCreatorTransition: Boolean): DetailCollectionSheetPhase = when (this) {
        OPENING_CREATOR -> if (cancelCreatorTransition) SELECTING else CREATING
        RETURNING_TO_SELECTION -> SELECTING
        else -> this
    }

    fun onMembershipClosed(cancelCreatorTransition: Boolean): DetailCollectionSheetPhase = when (this) {
        OPENING_CREATOR -> if (cancelCreatorTransition) SELECTING else CREATING
        else -> CLOSED
    }
}

@androidx.compose.runtime.Stable
internal class DetailCollectionSheetState(
    phase: DetailCollectionSheetPhase = DetailCollectionSheetPhase.CLOSED,
    membershipSessionId: String = UUID.randomUUID().toString(),
    membershipSheetInstanceId: Int = 0,
    creatorSessionId: String = UUID.randomUUID().toString(),
    focusedCollectionId: String? = null,
    cancelCreatorTransition: Boolean = false
) {
    var phase by mutableStateOf(phase)
    var membershipSessionId by mutableStateOf(membershipSessionId)
    var membershipSheetInstanceId by mutableIntStateOf(membershipSheetInstanceId)
    var creatorSessionId by mutableStateOf(creatorSessionId)
    var focusedCollectionId by mutableStateOf(focusedCollectionId)
    var cancelCreatorTransition by mutableStateOf(cancelCreatorTransition)
    var restoredPhaseSettled by mutableStateOf(false)

    fun openSelector() {
        if (phase == DetailCollectionSheetPhase.CLOSED) {
            membershipSessionId = UUID.randomUUID().toString()
            membershipSheetInstanceId++
            focusedCollectionId = null
            cancelCreatorTransition = false
            phase = DetailCollectionSheetPhase.SELECTING
        }
    }

    companion object {
        val Saver = androidx.compose.runtime.saveable.listSaver<DetailCollectionSheetState, Any?>(
            save = {
                listOf(
                    it.phase.name,
                    it.membershipSessionId,
                    it.membershipSheetInstanceId,
                    it.creatorSessionId,
                    it.focusedCollectionId,
                    it.cancelCreatorTransition
                )
            },
            restore = { saved ->
                DetailCollectionSheetState(
                    phase = DetailCollectionSheetPhase.valueOf(saved[0] as String),
                    membershipSessionId = saved[1] as String,
                    membershipSheetInstanceId = saved[2] as Int,
                    creatorSessionId = saved[3] as String,
                    focusedCollectionId = saved[4] as String?,
                    cancelCreatorTransition = saved[5] as Boolean
                )
            }
        )
    }
}

internal data class DetailCollectionSheetRestoration(
    val activePhase: DetailCollectionSheetPhase,
    val activeMembershipSheetInstanceId: Int,
    val phaseChanged: Boolean
)

internal fun resolveDetailCollectionSheetRestoration(
    phase: DetailCollectionSheetPhase,
    cancelCreatorTransition: Boolean,
    membershipSheetInstanceId: Int,
    restoredPhaseSettled: Boolean
): DetailCollectionSheetRestoration {
    if (restoredPhaseSettled) {
        return DetailCollectionSheetRestoration(
            activePhase = phase,
            activeMembershipSheetInstanceId = membershipSheetInstanceId,
            phaseChanged = false
        )
    }
    val settledPhase = phase.settleRestored(cancelCreatorTransition)
    val nextInstanceId = if (phase == DetailCollectionSheetPhase.OPENING_CREATOR && cancelCreatorTransition) {
        membershipSheetInstanceId + 1
    } else {
        membershipSheetInstanceId
    }
    return DetailCollectionSheetRestoration(
        activePhase = settledPhase,
        activeMembershipSheetInstanceId = nextInstanceId,
        phaseChanged = settledPhase != phase
    )
}

@Composable
internal fun DetailCollectionSheetHost(
    bookmarkId: String,
    sheetState: DetailCollectionSheetState
) {
    val context = LocalContext.current
    val restoration = resolveDetailCollectionSheetRestoration(
        phase = sheetState.phase,
        cancelCreatorTransition = sheetState.cancelCreatorTransition,
        membershipSheetInstanceId = sheetState.membershipSheetInstanceId,
        restoredPhaseSettled = sheetState.restoredPhaseSettled
    )
    SideEffect(bookmarkId, sheetState) {
        if (restoration.phaseChanged) {
            sheetState.membershipSheetInstanceId = restoration.activeMembershipSheetInstanceId
            sheetState.cancelCreatorTransition = false
            sheetState.phase = restoration.activePhase
        }
        sheetState.restoredPhaseSettled = true
    }
    if (restoration.activePhase == DetailCollectionSheetPhase.CLOSED) return

    val membershipModel = collectionSheetModel("collection-membership-${sheetState.membershipSessionId}") { saved ->
        CollectionMembershipViewModel(CollectionRepository(AppDatabase.getInstance(context)).asMembershipStore(bookmarkId), saved = saved)
    }
    val membershipScrollState = rememberScrollState()
    BackHandler(
        enabled = restoration.activePhase == DetailCollectionSheetPhase.OPENING_CREATOR ||
            restoration.activePhase == DetailCollectionSheetPhase.RETURNING_TO_SELECTION
    ) {
        if (restoration.activePhase == DetailCollectionSheetPhase.OPENING_CREATOR) {
            sheetState.cancelCreatorTransition = true
        }
    }
    if (restoration.activePhase == DetailCollectionSheetPhase.SELECTING ||
        restoration.activePhase == DetailCollectionSheetPhase.OPENING_CREATOR
    ) {
        val membershipSheetInstanceId = restoration.activeMembershipSheetInstanceId
        key(membershipSheetInstanceId) {
            CollectionMembershipBottomSheet(
                bookmarkId = bookmarkId,
                onDismiss = {
                    val wasCancelledTransition = sheetState.phase == DetailCollectionSheetPhase.OPENING_CREATOR &&
                        sheetState.cancelCreatorTransition
                    val next = sheetState.phase.onMembershipClosed(sheetState.cancelCreatorTransition)
                    sheetState.cancelCreatorTransition = false
                    if (wasCancelledTransition) {
                        sheetState.membershipSheetInstanceId++
                    }
                    sheetState.phase = next
                    if (next == DetailCollectionSheetPhase.CLOSED) {
                        sheetState.focusedCollectionId = null
                    }
                },
                onNewCollection = {
                    sheetState.cancelCreatorTransition = false
                    sheetState.creatorSessionId = UUID.randomUUID().toString()
                    sheetState.phase = DetailCollectionSheetPhase.OPENING_CREATOR
                },
                model = membershipModel,
                scrollState = membershipScrollState,
                focusedCollectionId = sheetState.focusedCollectionId,
                onFocusHandled = { sheetState.focusedCollectionId = null },
                onCancelTransition = { sheetState.cancelCreatorTransition = true },
                sheetInstanceId = membershipSheetInstanceId
            )
        }
    }
    if (restoration.activePhase == DetailCollectionSheetPhase.CREATING ||
        restoration.activePhase == DetailCollectionSheetPhase.RETURNING_TO_SELECTION
    ) {
        CollectionEditorBottomSheet(
            collectionId = null,
            assignToBookmarkId = bookmarkId,
            sessionId = sheetState.creatorSessionId,
            onClosing = { createdId ->
                if (createdId != null) {
                    sheetState.focusedCollectionId = createdId
                }
                if (sheetState.phase == DetailCollectionSheetPhase.CREATING) {
                    sheetState.phase = DetailCollectionSheetPhase.RETURNING_TO_SELECTION
                }
            },
            onDismiss = {
                sheetState.membershipSheetInstanceId++
                sheetState.phase = DetailCollectionSheetPhase.SELECTING
            },
            onCreated = { createdId ->
                sheetState.focusedCollectionId = createdId
                sheetState.membershipSheetInstanceId++
                sheetState.phase = DetailCollectionSheetPhase.SELECTING
            }
        )
    }
}

@Composable
internal fun BookmarkDetailScreen(
    bookmarkId: String,
    viewModel: LibraryViewModel,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    onNavigateToAiReview: (String) -> Unit = {},
    openSurface: EngagementSurface = EngagementSurface.DETAIL,
    openedFrom: String? = null,
    onNavigateToAiSettings: () -> Unit = {},
    onNavigateToRelated: (String) -> Unit = {},
    onCloseAll: () -> Unit = {},
    checkAiCoreReadiness: suspend () -> AiCoreReadiness = { AiCoreAvailability.inspect() },
    aiCoreStatus: StateFlow<Int?> = AiCoreStatusStore.shared.status
) {
    // Only a Detail opened from another Detail has more than one to close.
    val closeAll = onCloseAll.takeIf { openedFrom != null }
    val context = LocalContext.current
    val resources = LocalResources.current
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    var detailRetry by remember(bookmarkId) { mutableIntStateOf(0) }
    val detailFlow = remember(viewModel, bookmarkId, detailRetry) { viewModel.bookmarkDetails(bookmarkId) }
    val detailState = detailFlow.collectAsStateWithLifecycle(initialValue = BookmarkDetailState()).value
    // Retain the last loaded bookmark across transient loading re-emissions on STARTED lifecycle restarts.
    // Until Room's first emission it holds the opening card's bookmark, or what this Detail last showed when the user
    // comes back to it, so the page never fades in empty.
    val retained = composeViewModel<DetailRetainedViewModel>(key = "detail-retained-$bookmarkId")
    var retainedBookmark by remember(viewModel, bookmarkId) {
        mutableStateOf(viewModel.detailSeed.take(bookmarkId) ?: retained.bookmark)
    }
    var storedOnce by remember(viewModel, bookmarkId) { mutableStateOf(false) }
    if (!detailState.loading) {
        SideEffect {
            retainedBookmark = detailState.bookmark
            retained.bookmark = detailState.bookmark
            storedOnce = true
        }
    }
    val bookmark = detailState.bookmark ?: if (detailState.loading) retainedBookmark else null
    // False while the page shows a seed or retained content: nothing may be edited or recorded from it.
    val isStored = storedOnce || !detailState.loading
    var detailRecorded by rememberSaveable(bookmarkId) { mutableStateOf(false) }
    SideEffect(bookmarkId, bookmark?.id, isStored) {
        if (bookmark != null && isStored && !detailRecorded) {
            detailRecorded = true
            viewModel.recordDetailView(bookmarkId, openSurface)
        }
    }
    val loadingFade = rememberLoadingFade(bookmark == null && detailState.loading)
    // Movable, so that the indicator goes on from the same picture when the page below it changes.
    val pageLoading = remember { movableContentOf<Modifier> { PageLoading(it) } }
    if (bookmark == null || detailState.error != null) {
        TidiloScreenScaffold(contentWindowInsets = screenSystemInsets(),
            modifier = modifier,
            header = {
                DetailFloatingHeaderOverlay(onBackClick = onNavigateBack, onCloseAllClick = closeAll)
            },
            overlay = { if (loadingFade.showsLoading) pageLoading(loadingFade.loadingLayer) }
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding).then(loadingFade.contentLayer), contentAlignment = Alignment.Center) {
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

    val edit = rememberSaveable(bookmark.id, saver = BookmarkDetailEditState.Saver) {
        BookmarkDetailEditState(bookmark.note)
    }
    val hasCollection by remember(viewModel, bookmark.id) { viewModel.bookmarkHasCollections(bookmark.id) }
        .collectAsStateWithLifecycle(initialValue = false)
    val noteText = edit.noteText
    val storedTag = bookmark.tag
    val storedIsPrivate = bookmark.isPrivate
    // The note autosaves on the shared ViewModel scope so a pending write outlives this screen.
    val noteAutosaver = remember(viewModel, bookmark.id) {
        DebouncedAutosaver<NoteWrite>(
            scope = viewModel.viewModelScope,
            writeLock = viewModel.noteWriteLock
        ) { write ->
            viewModel.saveNote(bookmark.id, write.text)
            edit.onNoteWritten(write)
        }
    }
    val noteSaveStatus by noteAutosaver.status.collectAsStateWithLifecycle()
    // Room only drives the note while the user has no unsaved edit (EditedFields model).
    // Retained content may hold a note older than the one just saved, so only Room's row counts as stored.
    SideEffect(bookmark.id, bookmark.note, isStored) {
        if (isStored) edit.onNoteStored(bookmark.note)
    }
    // A draft restored after recreation may not be stored yet.
    SideEffect(noteAutosaver) { edit.pendingNoteWrite()?.let(noteAutosaver::submit) }
    DisposableEffect(noteAutosaver) {
        onDispose {
            // Owe nothing → write nothing; otherwise send the latest edit (also re-sends a failed one).
            edit.pendingNoteWrite()?.let { write ->
                noteAutosaver.submit(write)
                noteAutosaver.flush()
            }
        }
    }
    // The commit runs on the shared ViewModel, so its saving state and result survive rotation.
    val tagSaves by viewModel.tagSaves.collectAsStateWithLifecycle()
    val entityCandidates by remember(viewModel, bookmarkId) { viewModel.entityCandidates(bookmarkId) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val tagSave = tagSaves[bookmark.id]
    // Saved still blocks the dialog until the effect below closes it, so no frame re-enables OK/Cancel.
    val isTagSaving = tagSave == TagSaveStatus.Saving || (edit.showTagEditDialog && tagSave == TagSaveStatus.Saved)
    SideEffect(bookmark.id, tagSave) {
        when (tagSave) {
            TagSaveStatus.Saved -> { edit.closeTagEditor(); viewModel.consumeTagSave(bookmark.id) }
            TagSaveStatus.Failed -> { edit.onTagSaveFailed(); viewModel.consumeTagSave(bookmark.id) }
            TagSaveStatus.Saving, null -> Unit
        }
    }
    var showDeleteConfirmDialog by remember { mutableStateOf(false) }
    val collectionSheetState = rememberSaveable(bookmark.id, saver = DetailCollectionSheetState.Saver) {
        DetailCollectionSheetState()
    }
    val detailAiModel = composeViewModel<DetailAiActionViewModel>(key = "detail-ai-${bookmark.id}")
    val detailAiState = detailAiModel.state.collectAsStateWithLifecycle().value
    val aiMode by AppConfig.aiAnalysisMode.collectAsStateWithLifecycle()
    val storedAiStatus by aiCoreStatus.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val navigateToAiReview by rememberUpdatedState(onNavigateToAiReview)
    val navigateToAiSettings by rememberUpdatedState(onNavigateToAiSettings)
    val checkForAiReview = {
        detailAiModel.check({ AppConfig.aiAnalysisMode.value }, checkAiCoreReadiness)
    }
    var entityLibraryRetry by remember { mutableIntStateOf(0) }
    val libraryFlow = remember(viewModel, entityLibraryRetry) { viewModel.entityLibrary() }
    val libraryState = rememberEntityLibraryState(edit.showAddEntityDialog || edit.showEntityBottomSheet, libraryFlow)

    val isPrivateContentVisible by AppConfig.isPrivateContentVisible.collectAsStateWithLifecycle()

    // Retained as it arrives: only the page body reads it, so an effect here would miss its updates.
    val relatedFlow = remember(viewModel, bookmark.id) {
        viewModel.relatedBookmarks(bookmark.id).onEach { retained.related = it }
    }
    val related by relatedFlow.collectAsStateWithLifecycle(
        initialValue = remember(retained) { retained.related.filter { isPrivateContentVisible || !it.item.isPrivate } }
    )
    val relatedPeek = rememberLibraryPeekState()

    DetailCollectionSheetHost(
        bookmarkId = bookmark.id,
        sheetState = collectionSheetState
    )

    val localizedCategory = remember(storedTag.category, context) {
        storedTag.category?.let { Category.toLocalized(it, context) } ?: ""
    }
    val localizedSubcategory = remember(storedTag.subcategory, context) {
        storedTag.subcategory?.let { Subcategory.toLocalized(it, context) } ?: ""
    }

    val formattedCreatedAt = remember(bookmark.createdAt) {
        DETAIL_DATE_TIME_FORMATTER.format(Instant.ofEpochMilli(bookmark.createdAt).atZone(ZoneId.systemDefault()))
    }
    val formattedUpdatedAt = remember(bookmark.updatedAt) {
        DETAIL_DATE_TIME_FORMATTER.format(Instant.ofEpochMilli(bookmark.updatedAt).atZone(ZoneId.systemDefault()))
    }

    val scrollState = rememberScrollState()
    val focusManager = LocalFocusManager.current
    var isNoteFocused by remember { mutableStateOf(false) }
    val isImeVisible = WindowInsets.isImeVisible

    // Clear focus on system back gesture while Note field is focused
    BackHandler(enabled = isNoteFocused) {
        focusManager.clearFocus()
    }

    // Clear focus when soft keyboard is dismissed
    LaunchedEffect(isImeVisible) {
        if (!isImeVisible && isNoteFocused) {
            focusManager.clearFocus()
        }
    }


    val visualSource = LocalCacheVisualSource.current
    val domain = remember(bookmark.domain, bookmark.url, visualSource) {
        bookmark.domain ?: visualSource.extractDomain(bookmark.url)
    }
    val policies by DomainPolicyManager.policies.collectAsStateWithLifecycle()
    val domainDisplayName = remember(domain, policies) {
        domain?.let { DomainPolicyManager.getDisplayName(it) } ?: domain ?: ""
    }
    val relativeCreatedAt = remember(bookmark.createdAt, context) {
        TimeFormatter.formatRelativeTime(bookmark.createdAt, context)
    }
    val sourceAttributionText = remember(domainDisplayName, relativeCreatedAt) {
        if (domainDisplayName.isNotBlank()) "$domainDisplayName • $relativeCreatedAt" else relativeCreatedAt
    }
    val privateLabel = stringResource(R.string.detail_tag_private_label)
    val classificationBreadcrumb = remember(localizedCategory, localizedSubcategory, storedIsPrivate, privateLabel) {
        formatClassificationBreadcrumb(localizedCategory, localizedSubcategory, storedIsPrivate, privateLabel)
    }

    val ogFilename = bookmark.ogImageFilename
    val plateTransition = rememberPlateTransition()
    val ogState by rememberOgImage(bookmark.url, domain, bookmark.ogImageUrl, ogFilename, context = context, source = visualSource)
    val bannerPlace = rememberSaveable(bookmark.id, saver = DetailBannerPlace.Saver) { DetailBannerPlace() }
    val bannerRatio = remember(bannerPlace, ogState) { bannerPlace.ratioFor(ogState) }
    // An image that gets its address while the page is open has no place until the next opening.
    val ogBitmap = ogState.bitmap.takeIf { bannerRatio != null }
    val emptyFrame = remember(bookmark.id) { EmptyFrame() }
    val imageFocus = if (ogBitmap != null) rememberImageFocus(emptyFrame, zooms = true) else null
    // The domain icon holds the place of the image and fades out as a late one comes into focus.
    val showsDomainIcon = ogBitmap == null || imageFocus != null
    val fallbackDomainVisual by rememberDomainVisual(
        domain = if (showsDomainIcon) domain else null,
        // An image that is still loading may make the icon unnecessary, so until then only a cached one is used.
        allowNetwork = ogState.shouldShowFallback || bannerRatio == null,
        context = context,
        source = visualSource
    )
    val heroPaletteState = rememberDetailHeroPalette(
        bookmarkId = bookmark.id,
        domain = domain,
        imageKey = ogFilename,
        bitmap = ogBitmap,
        showFallback = showsDomainIcon,
        fallbackVisual = fallbackDomainVisual
    )
    // Each gradient follows only its own color, so another color's animation does not rebuild its brush.
    val detailAccent = remember(heroPaletteState) { computedStateOf { heroPaletteState.value.accentColor } }
    val detailTopEdge = remember(heroPaletteState) { computedStateOf { heroPaletteState.value.topEdgeColor } }
    val detailBottomEdge = remember(heroPaletteState) { computedStateOf { heroPaletteState.value.bottomEdgeColor } }
    val statusBarTopPadding = screenSystemInsets().asPaddingValues().calculateTopPadding()
    val surfaces = currentThemeSurfaces()
    val darkLighting = surfaces.isDark

    // A seeded tag may be stale, so the editor opens only from Room's data.
    fun openTagEditorDialog() { if (isStored) edit.openTagEditor(storedTag, storedIsPrivate) }

    fun cancelTagEditor() = edit.dismissTagEditor(isTagSaving)

    fun confirmTagEditor() {
        if (isTagSaving) return
        val commit = edit.beginTagCommit()
        viewModel.commitBookmarkTags(bookmark.id, commit.tag, commit.isPrivate, commit.replacements, commit.opened)
    }

    TidiloScreenScaffold(contentWindowInsets = screenSystemInsets(),
        modifier = modifier,
        avoidIme = true,
        bottomContentPadding = if (isImeVisible) 0.dp else HeaderDefaults.DetailActionClearance,
        bodyModifier = loadingFade.contentLayer.detailAmbientLight(
            color = detailAccent,
            dark = darkLighting,
            scrollYProvider = { scrollState.value },
            bannerAspectRatio = bannerRatio,
            statusBarTopPadding = statusBarTopPadding
        ),
        header = {
            DetailFloatingHeaderOverlay(
                onBackClick = onNavigateBack,
                onCloseAllClick = closeAll,
                topScrimColorProvider = {
                    val topEdge = detailTopEdge.value
                    if (ogBitmap != null && topEdge != Color.Transparent) {
                        topEdge
                    } else {
                        surfaces.canvasColor
                    }
                }
            )
        },
        overlay = {
            if (loadingFade.showsLoading) pageLoading(loadingFade.loadingLayer)
            val motion = MaterialTheme.motionScheme
            AnimatedVisibility(
                visible = !isImeVisible,
                // The related row sits right above the toolbar, so its plate would morph over it.
                modifier = Modifier.align(Alignment.BottomCenter).aboveSharedPlate(plateTransition).then(loadingFade.contentLayer),
                enter = slideInVertically(motion.defaultSpatialSpec()) { it },
                exit = slideOutVertically(motion.defaultEffectsSpec()) { it }
            ) {
                Row(
                    modifier = Modifier
                        .screenActionInsets()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = HeaderDefaults.FloatingNavigationPillOffset)
                        .testTag("detail_toolbar"),
                    horizontalArrangement = Arrangement.spacedBy(HeaderDefaults.DetailToolbarFabGap),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TidiloSurface(
                        role = SurfaceRole.TOOLBAR,
                        blurBackground = true,
                        modifier = Modifier.height(HeaderDefaults.FloatingNavigationHeight)
                    ) {
                        Row(
                            modifier = Modifier.padding(HeaderDefaults.DetailToolbarPadding),
                            horizontalArrangement = Arrangement.spacedBy(HeaderDefaults.DetailToolbarItemGap),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TidiloIconButton(role = SurfaceRole.TOOLBAR_ACTION, onClick = {
                                if (detailAiModel.state.value == DetailAiState.Idle) showDeleteConfirmDialog = true
                            }, modifier = Modifier.size(HeaderDefaults.DetailActionSize)) {
                                Icon(ImageVector.vectorResource(R.drawable.ic_delete),
                                    contentDescription = stringResource(R.string.detail_action_delete),
                                    tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(22.dp))
                            }
                            if (isDetailAiActionVisible(storedAiStatus)) {
                                DetailAiActionButton(
                                    disabledInSettings = aiMode == AiAnalysisMode.DISABLE,
                                    onClick = dropUnlessResumed {
                                        if (collectionSheetState.phase == DetailCollectionSheetPhase.CLOSED &&
                                            !showDeleteConfirmDialog) {
                                            checkForAiReview()
                                        }
                                    }
                                )
                            }
                            // The sheet covers the star while collections change, so it springs once the sheet has closed.
                            val starPop = rememberIconPop(hasCollection, hold = collectionSheetState.phase != DetailCollectionSheetPhase.CLOSED)
                            TidiloIconButton(
                                role = SurfaceRole.TOOLBAR_ACTION,
                                onClick = {
                                    if (detailAiModel.state.value == DetailAiState.Idle) {
                                        starPop.arm()
                                        collectionSheetState.openSelector()
                                    }
                                },
                                modifier = Modifier.size(HeaderDefaults.DetailActionSize).semantics { selected = hasCollection }
                            ) {
                                Icon(ImageVector.vectorResource(if (hasCollection) R.drawable.ic_star_filled else R.drawable.ic_star),
                                    contentDescription = stringResource(R.string.bookmark_collection_action),
                                    tint = if (hasCollection) collectionMembershipColor(MaterialTheme.colorScheme.surfaceContainerHighest)
                                        else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(22.dp).iconPop(starPop))
                            }
                            val likePop = rememberIconPop(bookmark.isLiked)
                            val likeTouch = rememberLikeTouch(likePop)
                            TidiloIconToggleButton(role = SurfaceRole.LIKE_ACTION, checked = bookmark.isLiked, onCheckedChange = {
                                // Like flips the stored flag; the seed's flag may be stale, so wait for Room's row.
                                if (isStored) {
                                    likeTouch.onTap(!bookmark.isLiked)
                                    viewModel.toggleLike(bookmark.id, EngagementSurface.DETAIL)
                                }
                            }, modifier = Modifier.size(HeaderDefaults.DetailActionSize)) {
                                Icon(
                                    imageVector = ImageVector.vectorResource(if (bookmark.isLiked) R.drawable.ic_favorite_filled else R.drawable.ic_favorite),
                                    contentDescription = stringResource(if (bookmark.isLiked) R.string.bookmark_unlike else R.string.bookmark_like),
                                    tint = if (bookmark.isLiked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(22.dp).then(likeTouch.anchor).iconPop(likePop)
                                )
                            }
                        }
                    }
                    TidiloSurface(
                        onClick = { openBookmarkInBrowser(context, bookmark.url) { viewModel.recordBrowserOpen(bookmark.id, EngagementSurface.DETAIL) } },
                        role = SurfaceRole.PRIMARY_ACTION,
                        blurBackground = true,
                        variant = SurfaceVariant.COMPACT,
                        modifier = Modifier.size(HeaderDefaults.DetailPrimaryActionSize)
                    ) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Icon(ImageVector.vectorResource(R.drawable.ic_open_in_browser),
                                contentDescription = stringResource(R.string.bookmark_open_in_browser),
                                tint = LocalContentColor.current,
                                modifier = Modifier.size(22.dp))
                        }
                    }
                }
            }

            LibraryPeekSheets(relatedPeek, viewModel, EngagementSurface.DETAIL_RELATED)

            DetailAiStatusDialog(
                state = detailAiState,
                onDismiss = detailAiModel::dismiss,
                onOpenSettings = dropUnlessResumed { detailAiModel.requestSettings() },
                onRetry = checkForAiReview
            )

            // Navigation runs after the dialog is removed from the composition.
            LaunchedEffect(bookmark.id, lifecycle, detailAiState) {
                when (detailAiState) {
                    DetailAiState.OpeningSettings -> lifecycle.withResumed {
                        if (detailAiModel.consumeSettingsRequest()) navigateToAiSettings()
                    }
                    DetailAiState.Ready -> lifecycle.withResumed {
                        if (detailAiModel.consumeReady(AppConfig.aiAnalysisMode.value)) navigateToAiReview(bookmark.id)
                    }
                    else -> Unit
                }
            }

            // Delete confirmation dialog
            if (showDeleteConfirmDialog) {
                TidiloAlertDialog(
            containerColor = currentThemeSurfaces().resolve(SurfaceRole.DIALOG).containerColor,
                    onDismissRequest = { showDeleteConfirmDialog = false },
                    title = {
                        Text(
                            text = stringResource(R.string.detail_dialog_delete_title),
                            fontWeight = FontWeight.Bold
                        )
                    },
                    text = {
                        Text(
                            text = stringResource(R.string.detail_dialog_delete_message)
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                showDeleteConfirmDialog = false
                                coroutineScope.launch {
                                    try {
                                        if (viewModel.deleteBookmark(bookmark.id)) onNavigateBack()
                                    } catch (e: Exception) {
                                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                        Toast.makeText(context, resources.getString(R.string.common_save_failed), Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                        ) {
                            Text(
                                text = stringResource(R.string.common_delete),
                                color = MaterialTheme.colorScheme.error,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showDeleteConfirmDialog = false }) {
                            Text(stringResource(R.string.common_cancel))
                        }
                    },
                    shape = themeCorner(ThemeCorner.PROMINENT_CARD)
                )
            }

            // Tag edit dialogs & bottom sheet
            if (edit.showTagEditDialog) {
                BookmarkTagEditDialog(
                    blurBackground = !edit.showEntityBottomSheet,
                    selectedCategory = edit.draftCategory,
                    selectedSubcategory = edit.draftSubcategory,
                    selectedEntities = edit.draftEntities,
                    isPrivate = edit.draftIsPrivate,
                    isPrivateContentVisible = isPrivateContentVisible,
                    onCategoryChanged = edit::updateDraftCategory,
                    onSubcategoryChanged = edit::updateDraftSubcategory,
                    onPrivateChanged = edit::updateDraftPrivate,
                    onAddEntityClick = edit::openAddEntityDialog,
                    onOpenEntityPickerClick = edit::openEntityPicker,
                    onConfirm = { confirmTagEditor() },
                    onDismiss = { cancelTagEditor() },
                    saving = isTagSaving,
                    saveFailed = edit.tagSaveFailed,
                    aliasNote = edit.aliasNote
                )
            }

            if (edit.showAddEntityDialog) {
                val suggestionCandidates = remember(bookmark.title, bookmark.description) {
                    EntityCandidateExtractor.default()
                        .extractSuggestionTokens(bookmark.title, bookmark.description)
                }
                AddEntityDialog(
                    onDismiss = edit::dismissAddEntityDialog,
                    text = edit.entityInput,
                    onTextChange = edit::updateEntityInput,
                    onSuggestionClick = edit::appendEntitySuggestionToInput,
                    libraryState = libraryState,
                    onRetry = { entityLibraryRetry++ },
                    candidates = suggestionCandidates,
                    onConfirm = { rawInput ->
                        edit.submitEntityInput(libraryState.spellings, rawInput, libraryState.aliases)
                    }
                )
            }
            edit.pendingConflict?.let { conflict ->
                EntityTagConflictDialog(
                    entered = conflict.entered,
                    existing = conflict.existing,
                    onDismiss = edit::dismissEntityConflict,
                    onChoice = edit::resolveEntityConflict
                )
            }

            if (edit.showEntityBottomSheet) {
                EntityTagPickerBottomSheet(
                    selectedEntities = edit.draftEntities,
                    allEntities = edit.pickerEntities(libraryState.spellings, entityCandidates),
                    suggestions = entityCandidates,
                    onToggleEntity = edit::togglePickerEntity,
                    onRemoveEntity = edit::removePickerEntity,
                    onDismiss = edit::dismissEntityPicker
                )
            }
        }
    ) { contentPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(onTap = {
                        focusManager.clearFocus()
                    })
                }
                .verticalScroll(scrollState)
                // Even a short page scrolls by the header band, so nothing stays under the floating buttons.
                .layout { measurable, constraints ->
                    val band = (statusBarTopPadding + DetailHeaderBand).roundToPx()
                    val placeable = measurable.measure(constraints.copy(minHeight = constraints.minHeight + band))
                    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                }
        ) {
            // Hero + Above-Title Metadata Container (full-bleed og:image or DomainWatermark fallback)
            Box(
                modifier = Modifier.fillMaxWidth().drawBehind {
                    bannerPlace.onDrawn()
                    if (!ogState.resolved) emptyFrame.onDrawn()
                }
            ) {
                // Upper right domain watermark, while there is no og:image or a late one is fading in
                if (showsDomainIcon) {
                    DomainWatermark(
                        visual = fallbackDomainVisual,
                        modifier = Modifier.align(Alignment.TopEnd).graphicsLayer { alpha = 1f - (imageFocus?.alpha ?: 0f) }
                    )
                }

                Column(modifier = Modifier.fillMaxWidth()) {
                    val canvasColor = surfaces.canvasColor
                    if (bannerRatio != null) {
                        // Upward gradient extension above the image (status bar band, mirroring downward extension)
                        if (statusBarTopPadding > 0.dp) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(statusBarTopPadding)
                                    .drawWithCache {
                                        val topEdge = detailTopEdge.value
                                        if (topEdge == Color.Transparent) return@drawWithCache onDrawBehind {}
                                        val brush = Brush.verticalGradient(
                                            colorStops = arrayOf(
                                                0.0f to Color.Transparent,
                                                0.45f to topEdge.copy(alpha = 0.50f),
                                                1.0f to topEdge
                                            )
                                        )
                                        onDrawBehind { drawRect(brush = brush) }
                                    }
                            )
                        }
                        BoxWithConstraints(
                            modifier = Modifier
                                .fillMaxWidth()
                                // Receives the plate that opened Detail (§7.2); the status-bar band stays outside.
                                // A failed image has a poster on its card, which must not grow out of the empty place.
                                .then(
                                    if (ogState.shouldShowFallback) Modifier
                                    else Modifier.sharedPlate(plateTransition, PlateKey(bookmark.id, openSurface.code, openedFrom))
                                )
                                .testTag("detail_hero")
                        ) {
                            val bannerSize = Modifier
                                .fillMaxWidth()
                                .height(minOf(maxWidth / bannerRatio, DETAIL_HERO_MAX_BANNER_HEIGHT))
                            if (ogBitmap == null) Spacer(bannerSize) else Image(
                                bitmap = ogBitmap,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = bannerSize
                                    .focusFade(imageFocus)
                                    .drawWithCache {
                                        // Minimal edge feathering: just enough to soften the 1px seam without covering the artwork
                                        val topFeatherPx = minOf(12.dp.toPx(), size.height * 0.08f)
                                        val bottomFeatherPx = minOf(14.dp.toPx(), size.height * 0.10f)
                                        val bottomStartY = size.height - bottomFeatherPx
                                        val topEdge = detailTopEdge.value.takeIf { it != Color.Transparent } ?: canvasColor
                                        val bottomEdge = detailBottomEdge.value
                                        val topBrush = if (topFeatherPx > 0f && topEdge != Color.Transparent) {
                                            Brush.verticalGradient(
                                                colors = listOf(topEdge, Color.Transparent),
                                                startY = 0f,
                                                endY = topFeatherPx
                                            )
                                        } else {
                                            null
                                        }
                                        val bottomBrush = if (bottomFeatherPx > 0f && bottomEdge != Color.Transparent) {
                                            Brush.verticalGradient(
                                                colors = listOf(Color.Transparent, bottomEdge),
                                                startY = bottomStartY,
                                                endY = size.height
                                            )
                                        } else {
                                            null
                                        }
                                        onDrawWithContent {
                                            drawContent()
                                            if (topBrush != null) {
                                                drawRect(
                                                    brush = topBrush,
                                                    size = Size(size.width, topFeatherPx)
                                                )
                                            }
                                            if (bottomBrush != null) {
                                                drawRect(
                                                    brush = bottomBrush,
                                                    topLeft = Offset(0f, bottomStartY),
                                                    size = Size(size.width, bottomFeatherPx)
                                                )
                                            }
                                        }
                                    }
                                    // Inside the feather, which stays on the edges of the frame.
                                    .focusZoom(imageFocus)
                            )
                        }
                    } else {
                        // Fallback top clearance so the floating buttons never overlap text
                        Spacer(modifier = Modifier.height(statusBarTopPadding + 72.dp))
                    }

                    // Downward gradient extension (starts at bottomEdgeColor when og:image is present)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .drawWithCache {
                                val bottomEdge = detailBottomEdge.value
                                if (ogBitmap == null || bottomEdge == Color.Transparent) return@drawWithCache onDrawBehind {}
                                val brush = Brush.verticalGradient(
                                    colorStops = arrayOf(
                                        0.0f to bottomEdge,
                                        0.55f to bottomEdge.copy(alpha = 0.35f),
                                        1.0f to Color.Transparent
                                    )
                                )
                                onDrawBehind { drawRect(brush = brush) }
                            }
                            .padding(screenSystemInsets().only(WindowInsetsSides.Horizontal).asPaddingValues())
                            .padding(
                                start = HeaderDefaults.HorizontalPadding,
                                end = HeaderDefaults.HorizontalPadding,
                                top = if (bannerRatio != null) 12.dp else 0.dp,
                                bottom = 14.dp
                            )
                    ) {
                        // Line 1: Source Attribution Row (Domain • Relative Time)
                        Text(
                            text = sourceAttributionText,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        // Line 2: Plain-Text Classification Breadcrumb (omitted with 0dp gap when empty)
                        if (classificationBreadcrumb != null) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = classificationBreadcrumb,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        // Line 3: Bookmark Title
                        Text(
                            text = bookmark.title,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground,
                            lineHeight = MaterialTheme.typography.titleLarge.lineHeight * 1.15f,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            // Below-Title Body Sections (padded by HorizontalPadding)
            val horizontalInsets = screenSystemInsets().only(WindowInsetsSides.Horizontal).asPaddingValues()
            val bodyModifier = Modifier
                .fillMaxWidth()
                .padding(horizontalInsets)
                .padding(horizontal = HeaderDefaults.HorizontalPadding)
            Column(modifier = bodyModifier) {
                // 4. Below-Title Entity-Only Tag Row + Edit Button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 12.dp)
                    ) {
                        val addTags: @Composable () -> Unit = {
                            Surface(
                                onClick = { openTagEditorDialog() },
                                shape = themeCorner(ThemeCorner.CONTROL),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f)
                            ) {
                                Text(
                                    text = stringResource(R.string.detail_add_tags_placeholder),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                        // Starts again with Room's data, so correcting a seed plays nothing.
                        key(isStored) {
                            TidiloClassificationContent(
                                decorated = {
                                    BookmarkEntityChipsFlow(entities = storedTag.entities, whenEmpty = addTags)
                                },
                                material = {
                                    val tagIcon = ImageVector.vectorResource(R.drawable.ic_tag)
                                    AnimatedChipGroup(storedTag.entities, horizontalGap = 6.dp, verticalGap = 8.dp, empty = addTags) { entity ->
                                        CompositionLocalProvider(
                                            LocalMinimumInteractiveComponentSize provides Dp.Unspecified
                                        ) {
                                            AssistChip(
                                                onClick = {},
                                                label = { Text(entity) },
                                                leadingIcon = {
                                                    Icon(
                                                        imageVector = tagIcon,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                },
                                                colors = AssistChipDefaults.assistChipColors(
                                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.8f),
                                                    labelColor = MaterialTheme.colorScheme.onSurface
                                                ),
                                                shape = themeCorner(ThemeCorner.CONTROL)
                                            )
                                        }
                                    }
                                }
                            )
                        }
                    }

                    CompositionLocalProvider(
                        LocalMinimumInteractiveComponentSize provides Dp.Unspecified
                    ) {
                        IconButton(
                            onClick = { openTagEditorDialog() },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = ImageVector.vectorResource(R.drawable.ic_edit),
                                contentDescription = stringResource(R.string.detail_edit_tags),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))

                // 5. Section: Summary, hidden with its heading when there is no description
                if (bookmark.description.isNotBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.ic_summarize),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.detail_section_summary),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    val defaultSummaryAccent = MaterialTheme.colorScheme.primary
                    val summaryWashStart = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f)
                    val summaryWashEnd = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.16f)
                    val summaryEndCorner = surfaces.preset.shapeScale.field
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                            .clip(
                                RoundedCornerShape(
                                    topStart = 4.dp,
                                    bottomStart = 4.dp,
                                    topEnd = summaryEndCorner,
                                    bottomEnd = summaryEndCorner
                                )
                            )
                            .drawWithCache {
                                val washBrush = Brush.horizontalGradient(
                                    colors = listOf(summaryWashStart, summaryWashEnd)
                                )
                                onDrawBehind {
                                    drawRect(brush = washBrush)
                                }
                            }
                    ) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .width(3.dp)
                                .fillMaxHeight()
                                .drawBehind {
                                    val accent = detailAccent.value
                                    drawRect(color = if (accent != Color.Transparent) accent else defaultSummaryAccent)
                                }
                        )
                        Text(
                            text = bookmark.description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            lineHeight = MaterialTheme.typography.bodyMedium.lineHeight * 1.3f,
                            modifier = Modifier.padding(start = 16.dp, end = 14.dp, top = 14.dp, bottom = 14.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(24.dp))
                }

                // 6. Section: Note (Note label + character count counter)
                Column(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = ImageVector.vectorResource(R.drawable.ic_edit_note),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.detail_section_note),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        Text(
                            text = "${noteText.length}/200",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (noteText.length >= 200) FontWeight.Bold else FontWeight.Medium,
                            color = if (noteText.length >= 200) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    OutlinedTextField(
                        value = noteText,
                        // A seeded note may be stale; typing waits for Room's note.
                        readOnly = !isStored,
                        onValueChange = { input ->
                            val limited = if (input.length > 200) input.take(200) else input
                            noteAutosaver.submit(edit.onNoteTyped(limited))
                        },
                        placeholder = {
                            Text(
                                text = stringResource(R.string.detail_note_placeholder),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 100.dp, max = 150.dp)
                            .onFocusChanged { focusState ->
                                if (isNoteFocused && !focusState.isFocused) noteAutosaver.flush()
                                isNoteFocused = focusState.isFocused
                            },
                        shape = themeCorner(ThemeCorner.FIELD),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f)
                        )
                    )

                    AutosaveStatusLine(
                        status = noteSaveStatus,
                        onRetry = noteAutosaver::retry,
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                    )
                }

            }

            // 7. Section: Related bookmarks, full width so its cards scroll under the body margins
            RelatedBookmarksSection(
                related = related,
                onOpen = { onNavigateToRelated(it.id) },
                onPeek = {
                    focusManager.clearFocus()
                    relatedPeek.peekId = it.id
                    viewModel.recordSummaryPeek(it.id, EngagementSurface.DETAIL_RELATED)
                },
                // The note's status line already reserves most of the 24dp section gap.
                modifier = Modifier.padding(horizontalInsets).padding(top = 4.dp),
                plateModifier = {
                    Modifier.sharedPlateWhileVisible(plateTransition, PlateKey(it.id, EngagementSurface.DETAIL_RELATED.code, from = bookmark.id))
                }
            )

            Column(modifier = bodyModifier) {
                Spacer(modifier = Modifier.height(28.dp))

                // 8. Footer Metadata: Full URL + Date watermark (Created / Updated)
                // Android shows its own confirmation for a copy.
                val copyUrlToClipboard: () -> Unit = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    coroutineScope.launch {
                        val clipData = ClipData.newPlainText("URL", bookmark.url)
                        clipboard.setClipEntry(clipData.toClipEntry())
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 20.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    Text(
                        text = bookmark.url,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.End,
                        modifier = Modifier
                            .clip(themeCorner(ThemeCorner.SMALL))
                            .combinedClickable(
                                onClick = copyUrlToClipboard,
                                onLongClick = copyUrlToClipboard
                            )
                            .padding(vertical = 2.dp)
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.detail_created_at, formattedCreatedAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.detail_updated_at, formattedUpdatedAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } // End of below-title body Column

            // Bottom spacer to prevent overlap with the toolbar
            Spacer(modifier = Modifier.height(contentPadding.calculateBottomPadding()))
        }
    } // End of shared screen scaffold
} // End of BookmarkDetailScreen

/** Height of the floating header below the status bar: 10dp above and 8dp below its 48dp buttons. */
private val DetailHeaderBand = 66.dp

/**
 * Persistent top overlay for [BookmarkDetailScreen] providing a status-bar protection gradient scrim
 * and fixed circular floating actions: **Back** (top-left) and, with [onCloseAllClick], **Close all details**
 * (top-right). Edits persist through autosave or their own dialogs, so there is no screen-wide Save action.
 */
@Composable
private fun DetailFloatingHeaderOverlay(
    onBackClick: () -> Unit,
    onCloseAllClick: (() -> Unit)? = null,
    topScrimColorProvider: () -> Color = { Color.Unspecified }
) {
    val surfaces = currentThemeSurfaces()
    val fallbackScrimColor = surfaces.canvasColor
    val statusBarHeight = screenSystemInsets().asPaddingValues().calculateTopPadding()
    val transition = rememberPlateTransition()
    Box(modifier = Modifier.fillMaxWidth().aboveSharedPlate(transition)) {
        // Permanent top status-bar protection gradient scrim (confined to the status bar + 8dp soft edge)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(statusBarHeight + 8.dp)
                .drawWithCache {
                    val provided = topScrimColorProvider()
                    val scrimBase = if (provided != Color.Unspecified && provided != Color.Transparent) {
                        provided
                    } else {
                        fallbackScrimColor
                    }
                    val brush = Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to scrimBase.copy(alpha = 0.68f),
                            0.72f to scrimBase.copy(alpha = 0.24f),
                            1.0f to Color.Transparent
                        )
                    )
                    onDrawBehind { drawRect(brush = brush) }
                }
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(screenSystemInsets().only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(
                    start = HeaderDefaults.HorizontalPadding,
                    end = HeaderDefaults.HorizontalPadding,
                    top = 10.dp,
                    bottom = 8.dp
                ),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            DetailHeaderButton(ImageVector.vectorResource(R.drawable.ic_arrow_back), stringResource(R.string.common_back), "detail_back", transition, onBackClick)
            onCloseAllClick?.let {
                DetailHeaderButton(ImageVector.vectorResource(R.drawable.ic_close), stringResource(R.string.detail_close_all), "detail_close_all", transition, it)
            }
        }
    }
}

@Composable
private fun DetailHeaderButton(icon: ImageVector, label: String, tag: String, transition: PlateTransition?, onClick: () -> Unit) {
    val surfaces = currentThemeSurfaces()
    val look = detailButtonLook(surfaces.isDark)
    val backdrop = rememberScreenBackdropInput()
    Box(
        modifier = Modifier
            .size(48.dp)
            .testTag(tag)
            .clip(CircleShape)
            .clickable(interactionSource = null, indication = ripple(color = look.icon), role = Role.Button, onClick = onClick)
            .border(1.dp, surfaces.floatingOutline, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        ChromeBlurBackground(
            shape = CircleShape,
            containerColor = look.tint.copy(alpha = 1f),
            // The moving hero is drawn in the overlay, outside the blur source: a blurred button would hide it.
            // Decided while drawing, because a recomposition comes one frame late.
            modifier = Modifier.matchParentSize().drawWithContent {
                if (backdrop != null && transition?.isRunning == true) drawRect(look.tint) else drawContent()
            },
            outline = false,
            // Without blur, sharp text and icons of the page would mix with the icon at the lighter tint.
            unavailableColor = look.tint.copy(alpha = 0.85f),
            tintAlpha = look.tint.alpha,
            // The default radius averages a button this small to one flat color.
            radius = 8.dp,
            input = backdrop
        )
        repeat(look.shadows) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = look.tint.copy(alpha = 1f),
                modifier = Modifier.size(22.dp).blur(3.dp, BlurredEdgeTreatment.Unbounded)
            )
        }
        Icon(imageVector = icon, contentDescription = label, tint = look.icon, modifier = Modifier.size(22.dp))
    }
}

/** [shadows] is how many blurred copies of the icon, in the tint color, lie behind it. */
internal class DetailButtonLook(val tint: Color, val icon: Color, val shadows: Int)

/** Pure black and white allow the lightest tint. The tint alone is below 3:1 over the worst image; the shadow makes up for it. */
internal fun detailButtonLook(isDark: Boolean): DetailButtonLook =
    if (isDark) DetailButtonLook(Color.Black.copy(alpha = 0.25f), Color.White, shadows = 2)
    else DetailButtonLook(Color.White.copy(alpha = 0.30f), Color.Black, shadows = 1)

/** Disposes the lookup with its editors and resets the snapshot on reopen or retry. */
@Composable
internal fun rememberEntityLibraryState(
    needed: Boolean,
    source: kotlinx.coroutines.flow.Flow<EntityLibraryState>
): EntityLibraryState {
    if (!needed) return EntityLibraryState()
    return key(source) {
        val state by source.collectAsStateWithLifecycle(initialValue = EntityLibraryState())
        state
    }
}
