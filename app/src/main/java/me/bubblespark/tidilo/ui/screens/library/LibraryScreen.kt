package me.bubblespark.tidilo.ui.screens.library

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import me.bubblespark.tidilo.data.engagement.EngagementSurface
import me.bubblespark.tidilo.ui.theme.modernRaisedTextStyle
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.itemContentType
import androidx.paging.compose.itemKey
import androidx.paging.PagingData
import androidx.paging.LoadState
import androidx.activity.compose.BackHandler
import me.bubblespark.tidilo.ui.navigation.rememberPlateTransition
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.minus
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.key
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.data.DomainPolicyManager
import me.bubblespark.tidilo.ui.components.HeaderDefaults
import me.bubblespark.tidilo.ui.components.LocalCacheVisualSource
import me.bubblespark.tidilo.ui.components.AmbientLightingState
import me.bubblespark.tidilo.ui.components.CenteredCardLight
import me.bubblespark.tidilo.ui.components.centerCardKey
import me.bubblespark.tidilo.ui.components.domainAccent
import me.bubblespark.tidilo.ui.components.isKnownEmpty
import me.bubblespark.tidilo.ui.components.itemMotion
import me.bubblespark.tidilo.ui.components.rememberItemMotion
import me.bubblespark.tidilo.ui.components.rememberLoadingFade
import me.bubblespark.tidilo.ui.components.AmbientLightingEffect
import me.bubblespark.tidilo.ui.components.TidiloHeaderRow
import me.bubblespark.tidilo.ui.components.screenSystemInsets
import me.bubblespark.tidilo.ui.components.TidiloScreenScaffold
import me.bubblespark.tidilo.ui.components.rememberDomainVisual
import me.bubblespark.tidilo.ui.components.rememberFeedVisual
import me.bubblespark.tidilo.data.db.RssFeedEntity
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

private sealed interface LibraryDisplayState {
    data object NewestFirst : LibraryDisplayState
    data object DomainGrid : LibraryDisplayState
    data class DomainDrillDown(val domain: String) : LibraryDisplayState
    data object RssFeedGrid : LibraryDisplayState
    data class RssFeedDrillDown(val feed: RssFeedEntity) : LibraryDisplayState
    data object CollectionList : LibraryDisplayState
    data class CollectionDrillDown(val collectionId: String) : LibraryDisplayState
}

@Composable
fun LibraryScreen(
    modifier: Modifier = Modifier,
    viewModel: LibraryViewModel = androidx.lifecycle.viewmodel.compose.viewModel(),
    onOpenNavigation: () -> Unit = {},
    onOpenManualImport: () -> Unit = {},
    onNavigateToDetail: (String) -> Unit = {},
    scrollToTopTrigger: Int = 0,
    onOpenRssSettings: () -> Unit = {}
) {
    val context = LocalContext.current
    val filterMode by viewModel.filterMode.collectAsStateWithLifecycle()
    val selectedDomainFilter by viewModel.selectedDomainFilter.collectAsStateWithLifecycle()
    val selectedRssFeedFilter by viewModel.selectedRssFeedFilter.collectAsStateWithLifecycle()
    val collectionState by viewModel.collectionState.collectAsStateWithLifecycle()
    val collectionRows = collectionState.rows
    val collectionGroups = remember(collectionRows) { collectionRows.map { it.cardItem() } }
    val selectedCollectionId by viewModel.selectedCollectionId.collectAsStateWithLifecycle()
    val collectionLoading = collectionState.loading
    val collectionError = collectionState.error
    val selectedCollection = collectionGroups.firstOrNull { it.id == selectedCollectionId }
    var editingCollectionId by rememberSaveable { mutableStateOf<String?>(null) }
    var showCollectionEditorSheet by rememberSaveable { mutableStateOf(false) }
    SideEffect(collectionRows, collectionLoading, collectionError, selectedCollectionId) {
        if (!collectionLoading && collectionError == null && selectedCollectionId != null && selectedCollection == null) viewModel.selectCollectionFilter(null)
    }
    val visualSource = LocalCacheVisualSource.current
    val rssFeedGroups by viewModel.rssFeedGroups.collectAsStateWithLifecycle()
    val rssFeedGroupsLoading by viewModel.rssFeedGroupsLoading.collectAsStateWithLifecycle()
    val rssSubscriptionCount by viewModel.rssSubscriptionCount.collectAsStateWithLifecycle()
    val selectedFeed = rssFeedGroups.firstOrNull { it.feed.id == selectedRssFeedFilter?.id }?.feed ?: selectedRssFeedFilter
    val selectedFeedIcon = if (selectedFeed != null) rememberFeedVisual(selectedFeed, context = context, source = visualSource).value else null
    val domainGroups by viewModel.domainGroups.collectAsStateWithLifecycle()
    val initializationFailure by viewModel.initializationFailure.collectAsStateWithLifecycle()
    val initialized by viewModel.isInitialized.collectAsStateWithLifecycle()
    val domainGroupsLoading by viewModel.domainGroupsLoading.collectAsStateWithLifecycle()
    val isPrivateVisible by AppConfig.isPrivateContentVisible.collectAsStateWithLifecycle()
    val isLoading = !initialized ||
        (filterMode == LibraryFilterMode.DOMAIN && domainGroupsLoading) ||
        (filterMode == LibraryFilterMode.RSS && rssFeedGroupsLoading) ||
        (filterMode == LibraryFilterMode.COLLECTION && collectionLoading)
    val viewMode by viewModel.viewMode.collectAsStateWithLifecycle()
    val includeRss by viewModel.includeRssInNewestFirst.collectAsStateWithLifecycle()
    val selectedDomainColor = rememberDomainAccentColor(selectedDomainFilter)

    val domainGridState = rememberLazyGridState()
    val newestFirstListState = rememberLazyListState()
    val newestFirstGridState = rememberLazyGridState()
    val domainDetailListState = rememberLazyListState()
    val domainDetailGridState = rememberLazyGridState()
    val rssFeedGridState = rememberLazyGridState()
    val rssDetailListState = rememberLazyListState()
    val rssDetailGridState = rememberLazyGridState()
    val collectionListState = rememberLazyListState()
    // Runs before layout: the list follows its first visible card, which would hide a card pinned above it
    // and leave a new sort in the middle of the list.
    val shownCollections = remember { arrayOf(collectionState) }
    SideEffect {
        val before = shownCollections[0]
        shownCollections[0] = collectionState
        val atTop = collectionListState.firstVisibleItemIndex == 0 && collectionListState.firstVisibleItemScrollOffset == 0
        val moved = before.rows.firstOrNull()?.collection?.id != collectionRows.firstOrNull()?.collection?.id
        if (before.sort != collectionState.sort || (atTop && moved)) collectionListState.requestScrollToItem(0)
    }
    val collectionDetailListState = rememberLazyListState()
    val collectionDetailGridState = rememberLazyGridState()

    ResetScrollOnChange(selectedCollectionId, initial = null) {
        collectionDetailListState.requestScrollToItem(0)
        collectionDetailGridState.requestScrollToItem(0)
    }

    ResetScrollOnChange(filterMode.name) {
        newestFirstListState.requestScrollToItem(0)
        newestFirstGridState.requestScrollToItem(0)
        domainGridState.requestScrollToItem(0)
        rssFeedGridState.requestScrollToItem(0)
        collectionListState.requestScrollToItem(0)
    }

    // A scope change starts the new result at the top; Detail return keeps the saved scope and position.
    ResetScrollOnChange(includeRss) {
        newestFirstListState.requestScrollToItem(0)
        newestFirstGridState.requestScrollToItem(0)
    }

    // Detail return restores the same domain or feed; only an actual filter change resets its position.
    ResetScrollOnChange(selectedFeed?.id, initial = null, skipNull = true) {
        rssDetailListState.requestScrollToItem(0)
        rssDetailGridState.requestScrollToItem(0)
    }
    ResetScrollOnChange(selectedDomainFilter, initial = null, skipNull = true) {
        // The other layout may be detached; request both positions without awaiting layout.
        domainDetailListState.requestScrollToItem(0)
        domainDetailGridState.requestScrollToItem(0)
    }

    val displayState = remember(filterMode, selectedDomainFilter, selectedFeed?.id, selectedCollection?.id) {
        when {
            filterMode == LibraryFilterMode.COLLECTION && selectedCollection != null ->
                LibraryDisplayState.CollectionDrillDown(selectedCollection.id)
            filterMode == LibraryFilterMode.COLLECTION ->
                LibraryDisplayState.CollectionList
            filterMode == LibraryFilterMode.RSS && selectedFeed != null ->
                LibraryDisplayState.RssFeedDrillDown(selectedFeed)
            filterMode == LibraryFilterMode.RSS -> LibraryDisplayState.RssFeedGrid
            filterMode == LibraryFilterMode.DOMAIN && selectedDomainFilter != null ->
                LibraryDisplayState.DomainDrillDown(selectedDomainFilter!!)
            filterMode == LibraryFilterMode.DOMAIN ->
                LibraryDisplayState.DomainGrid
            else ->
                LibraryDisplayState.NewestFirst
        }
    }

    val activeScrollState: ScrollableState = when (displayState) {
        LibraryDisplayState.NewestFirst -> if (viewMode == LibraryViewMode.LIST) newestFirstListState else newestFirstGridState
        LibraryDisplayState.DomainGrid -> domainGridState
        is LibraryDisplayState.DomainDrillDown -> if (viewMode == LibraryViewMode.LIST) domainDetailListState else domainDetailGridState
        LibraryDisplayState.RssFeedGrid -> rssFeedGridState
        is LibraryDisplayState.RssFeedDrillDown -> if (viewMode == LibraryViewMode.LIST) rssDetailListState else rssDetailGridState
        LibraryDisplayState.CollectionList -> collectionListState
        is LibraryDisplayState.CollectionDrillDown -> if (viewMode == LibraryViewMode.LIST) collectionDetailListState else collectionDetailGridState
    }
    val headerScope = key(activeScrollState) { rememberCoroutineScope() }
    var lastScrollTop by rememberSaveable { mutableIntStateOf(scrollToTopTrigger) }
    LaunchedEffect(scrollToTopTrigger) {
        if (scrollToTopTrigger > lastScrollTop) {
            lastScrollTop = scrollToTopTrigger
            when (val state = activeScrollState) {
                is LazyListState -> if (state.firstVisibleItemIndex != 0 || state.firstVisibleItemScrollOffset != 0) {
                    state.animateScrollToItem(0)
                }
                is LazyGridState -> if (state.firstVisibleItemIndex != 0 || state.firstVisibleItemScrollOffset != 0) {
                    state.animateScrollToItem(0)
                }
            }
        }
    }

    val observedCount = key(displayState, isPrivateVisible, includeRss) {
        val initialCount = when (displayState) {
            LibraryDisplayState.DomainGrid, LibraryDisplayState.RssFeedGrid, LibraryDisplayState.CollectionList -> 0
            is LibraryDisplayState.CollectionDrillDown -> selectedCollection?.count ?: 0
            is LibraryDisplayState.DomainDrillDown -> domainGroups.firstOrNull { it.domain == selectedDomainFilter }?.count
            is LibraryDisplayState.RssFeedDrillDown -> rssFeedGroups.firstOrNull { it.feed.id == selectedFeed?.id }?.count
            LibraryDisplayState.NewestFirst -> null
        }
        val count by remember(displayState, includeRss) {
            if (displayState == LibraryDisplayState.DomainGrid || displayState == LibraryDisplayState.RssFeedGrid || displayState == LibraryDisplayState.CollectionList) flowOf(0)
            else if (displayState is LibraryDisplayState.CollectionDrillDown) viewModel.libraryCount(LibraryFilterMode.COLLECTION, null, null, isPrivateVisible, displayState.collectionId)
            else viewModel.libraryCount(
                filterMode, selectedDomainFilter.takeIf { filterMode == LibraryFilterMode.DOMAIN },
                selectedFeed?.id, isPrivateVisible,
                includeRss = displayState == LibraryDisplayState.NewestFirst && includeRss
            )
        }.collectAsStateWithLifecycle(initialValue = initialCount)
        count
    }
    val libraryCount = observedCount ?: 0

    val selection = viewModel.selection
    val cardSelection = rememberCardSelection(selection)
    val selecting = cardSelection != null
    var panelHeight by remember { mutableStateOf(0.dp) }
    val focus = rememberSelectionFocus(selection, selecting)

    val libraryPeek = rememberLibraryPeekState()
    // Long-press opens the Peek sheet (P5-Q1).
    fun openPeek(item: BookmarkItem) {
        libraryPeek.peekId = item.id
        viewModel.recordSummaryPeek(item.id, EngagementSurface.LIBRARY)
    }

    // Restore to domain grid from domain drilldown on system back gesture
    val isDrillDown = (filterMode == LibraryFilterMode.DOMAIN && selectedDomainFilter != null) ||
        (filterMode == LibraryFilterMode.RSS && selectedFeed != null) ||
        (filterMode == LibraryFilterMode.COLLECTION && selectedCollection != null)
    val activeDrillDownColor = when {
        filterMode == LibraryFilterMode.COLLECTION && selectedCollectionId != null ->
            collectionDrillDownLight(selectedCollection?.accentColor, collectionLoading)
        filterMode == LibraryFilterMode.RSS && selectedFeed != null -> {
            val publisherDomain = visualSource.feedPublisherDomain(selectedFeed).orEmpty()
            selectedFeedIcon?.color ?: visualSource.resolveInstantDomainAccentColor(publisherDomain)
        }
        filterMode == LibraryFilterMode.DOMAIN && selectedDomainFilter != null -> {
            selectedDomainColor ?: visualSource.resolveInstantDomainAccentColor(selectedDomainFilter!!)
        }
        else -> null
    }
    // For a moving background in card colors. Kept while Detail covers the drill-down, so the color comes back
    // with the page (see AmbientLightingEffect).
    AmbientLightingEffect(activeDrillDownColor, ownerId = AmbientLightingState.LIBRARY_DRILLDOWN_OWNER, keepOnDispose = true)
    val showTabs = !isDrillDown
    val headerExtraHeight = if (showTabs) LibraryTabsHeight else 0.dp
    val headerHeight = HeaderDefaults.inlineBodyTopPadding(headerExtraHeight)
    // Saveable: a Back return from Detail recreates this screen, and the scrim must be on from its first frame.
    val activeListShown = rememberSaveable { mutableStateOf(false) }
    fun clearCollectionFilter() {
        when (filterMode) {
            LibraryFilterMode.RSS -> viewModel.selectRssFeedFilter(null)
            LibraryFilterMode.COLLECTION -> viewModel.selectCollectionFilter(null)
            else -> viewModel.clearDomainFilter()
        }
    }
    // One handler: two would run in registration order, which is not the order they are needed in.
    BackHandler(enabled = selecting || isDrillDown) {
        if (selecting) selection.end() else clearCollectionFilter()
    }

    TidiloScreenScaffold(contentWindowInsets = screenSystemInsets(),
        modifier = modifier,
        headerScrollState = activeScrollState,
        headerScrollActive = { initializationFailure == null && activeListShown.value },
        bottomContentPadding = maxOf(if (selecting) panelHeight else 0.dp, HeaderDefaults.FloatingNavigationClearance),
        headerExtraHeight = headerExtraHeight,
        overlay = {
            LibraryPeekSheets(libraryPeek, viewModel, onSelect = selection::start)
            BookmarkSelectionOverlay(selection, libraryCount, HeaderDefaults.FloatingNavigationClearance, focus.count) { panelHeight = it }
            if (showCollectionEditorSheet) {
                CollectionEditorBottomSheet(
                    collectionId = editingCollectionId,
                    onDismiss = {
                        showCollectionEditorSheet = false
                        editingCollectionId = null
                    }
                )
            }
        },
        header = {
            TidiloHeaderRow(
                onTitleClick = {
                    headerScope.launch {
                        when (val state = activeScrollState) {
                            is LazyListState -> if (state.firstVisibleItemIndex != 0 || state.firstVisibleItemScrollOffset != 0) {
                                state.animateScrollToItem(0)
                            }
                            is LazyGridState -> if (state.firstVisibleItemIndex != 0 || state.firstVisibleItemScrollOffset != 0) {
                                state.animateScrollToItem(0)
                            }
                        }
                    }
                },
                title = {
                    val defaultTitle = stringResource(R.string.library_header_title)
                    val headerTitle = when {
                        showTabs -> defaultTitle
                        filterMode == LibraryFilterMode.COLLECTION -> selectedCollection?.title ?: stringResource(R.string.collection_title)
                        filterMode == LibraryFilterMode.RSS -> selectedFeed?.title ?: stringResource(R.string.rss_title)
                        filterMode == LibraryFilterMode.DOMAIN && selectedDomainFilter != null ->
                            DomainPolicyManager.getDisplayName(selectedDomainFilter)
                        else -> defaultTitle
                    }
                    val headerSubtitle = when {
                        isLoading || observedCount == null ->
                            stringResource(R.string.library_subtitle_loading)
                        filterMode == LibraryFilterMode.COLLECTION && selectedCollection != null ->
                            pluralStringResource(R.plurals.rss_subtitle_bookmarks, libraryCount, libraryCount)
                        filterMode == LibraryFilterMode.COLLECTION ->
                            pluralStringResource(R.plurals.collection_subtitle_count, collectionGroups.size, collectionGroups.size)
                        filterMode == LibraryFilterMode.RSS && selectedFeed != null ->
                            pluralStringResource(R.plurals.rss_subtitle_bookmarks, libraryCount, libraryCount)
                        filterMode == LibraryFilterMode.RSS ->
                            pluralStringResource(R.plurals.rss_subtitle_feeds, rssFeedGroups.size, rssFeedGroups.size)
                        filterMode == LibraryFilterMode.DOMAIN && selectedDomainFilter != null ->
                            stringResource(R.string.library_subtitle_domain_bookmarks, libraryCount)
                        filterMode == LibraryFilterMode.DOMAIN ->
                            stringResource(R.string.library_subtitle_domains, domainGroups.size)
                        includeRss ->
                            stringResource(R.string.library_subtitle_bookmarks_with_rss, libraryCount)
                        else ->
                            stringResource(R.string.library_subtitle_bookmarks, libraryCount)
                    }

                    val headerFadeSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
                    AnimatedContent(
                        targetState = headerTitle to isDrillDown,
                        transitionSpec = {
                            fadeIn(animationSpec = headerFadeSpec) togetherWith fadeOut(animationSpec = headerFadeSpec)
                        },
                        label = "header_title"
                    ) { (title, _) ->
                        Text(
                            text = title,
                            modifier = Modifier.basicMarquee(initialDelayMillis = 2000),
                            style = modernRaisedTextStyle(MaterialTheme.typography.headlineMedium),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Clip
                        )
                    }
                    AnimatedContent(
                        targetState = headerSubtitle,
                        transitionSpec = {
                            fadeIn(animationSpec = headerFadeSpec) togetherWith fadeOut(animationSpec = headerFadeSpec)
                        },
                        label = "header_subtitle"
                    ) { subtitle ->
                        Text(
                            text = subtitle,
                            modifier = Modifier.basicMarquee(initialDelayMillis = 2000),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Clip
                        )
                    }
                },
                navigationIcon = {
                    LibraryNavigationButton(
                        isDrillDown = isDrillDown,
                        backContentDescription = stringResource(when (filterMode) {
                            LibraryFilterMode.COLLECTION -> R.string.collection_back_to_collections
                            LibraryFilterMode.RSS -> R.string.rss_back_to_feeds
                            else -> R.string.library_back_to_domains
                        }),
                        onOpenNavigation = onOpenNavigation,
                        onNavigateUp = { clearCollectionFilter() },
                        enabled = !selecting
                    )
                },
                bottomContent = if (showTabs) {
                    { LibraryTabs(filterMode, viewModel::setFilterMode, enabled = !selecting) }
                } else null,
                actions = if (displayState == LibraryDisplayState.NewestFirst || isDrillDown) {
                    {
                        if (!selecting && activeListShown.value && initializationFailure == null) {
                            SelectButton(focus, "library_select") { selection.start() }
                        }
                        val toList = viewMode == LibraryViewMode.GRID
                        IconButton(
                            onClick = { viewModel.setViewMode(if (toList) LibraryViewMode.LIST else LibraryViewMode.GRID) },
                            modifier = Modifier.size(48.dp).testTag("library_view_toggle")
                        ) {
                            Icon(
                                imageVector = (if (toList) LibraryViewMode.LIST else LibraryViewMode.GRID).icon,
                                contentDescription = stringResource(if (toList) R.string.library_show_as_list else R.string.library_show_as_grid),
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                } else if (displayState == LibraryDisplayState.CollectionList && collectionRows.isNotEmpty() && initializationFailure == null) {
                    { CollectionSortMenu(collectionState.sort, AppConfig::setCollectionSort) }
                } else null
            )
        }
    ) { contentPadding ->
        if (initializationFailure != null) {
            Box(Modifier.fillMaxSize().padding(top = headerHeight), contentAlignment = Alignment.Center) {
                PagingFeedback(LoadState.Error(initializationFailure!!), viewModel::retryInitialization)
            }
        } else {
            key(isPrivateVisible) {
                val displayFadeSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
                AnimatedContent(
                    targetState = displayState,
                    transitionSpec = {
                        // Filter mode change, Domain Grid <-> DrillDown, or refresh: smooth Crossfade
                        fadeIn(animationSpec = displayFadeSpec) togetherWith
                                fadeOut(animationSpec = displayFadeSpec)
                    },
                    label = "library_display_state",
                    modifier = Modifier.fillMaxSize()
                ) { state ->
                    // Keep the selected window across details and release outgoing windows after exit.
                    // Each branch keeps the header clearance of its own state, so an exiting drill-down does not
                    // jump when the tabs come back (and an exiting root does not jump when they leave).
                    val stateTabsOffset = (if (state.isDrillDown) 0.dp else LibraryTabsHeight) - headerExtraHeight
                    val statePadding = remember(contentPadding, stateTabsOffset) { contentPadding.offsetTop(stateTabsOffset) }
                    val stateHeaderHeight = headerHeight + stateTabsOffset
                    val collectionGrid = state == LibraryDisplayState.DomainGrid || state == LibraryDisplayState.RssFeedGrid || state == LibraryDisplayState.CollectionList
                    val isNewestFirst = state == LibraryDisplayState.NewestFirst
                    // The view that is fading out shares its light with the one coming in, so it no longer changes it.
                    val leaving = state != displayState
                    val sessionIncludesRss = isNewestFirst && includeRss
                    val session = remember(state, sessionIncludesRss) {
                        if (collectionGrid) null
                        else viewModel.libraryPages(
                            when (state) {
                                is LibraryDisplayState.RssFeedDrillDown -> LibraryFilterMode.RSS
                                is LibraryDisplayState.CollectionDrillDown -> LibraryFilterMode.COLLECTION
                                LibraryDisplayState.NewestFirst -> LibraryFilterMode.NEWEST_FIRST
                                else -> LibraryFilterMode.DOMAIN
                            },
                            (state as? LibraryDisplayState.DomainDrillDown)?.domain,
                            (state as? LibraryDisplayState.RssFeedDrillDown)?.feed?.id,
                            isPrivateVisible,
                            (state as? LibraryDisplayState.CollectionDrillDown)?.collectionId,
                            sessionIncludesRss
                        )
                    }
                    val scopeRow: @Composable () -> Unit = {
                        NewestFirstScopeRow(includeRss, viewModel::setIncludeRssInNewestFirst, enabled = !selecting)
                    }
                    DisposableEffect(session) {
                        session?.let(viewModel::retainLibraryPages)
                        onDispose { session?.let(viewModel::releaseLibraryPages) }
                    }
                    val pages = session?.flow ?: remember { flowOf(PagingData.empty<BookmarkItem>()) }
                    val bookmarks = pages.collectAsLazyPagingItems()
                    val refreshState = bookmarkLoadState(bookmarks.loadState.refresh, collectionGrid)
                    val loading = !initialized || isBookmarkLoading(refreshState, bookmarks.itemCount) ||
                        (state == LibraryDisplayState.DomainGrid && domainGroupsLoading) ||
                        (state == LibraryDisplayState.RssFeedGrid && rssFeedGroupsLoading) ||
                        // The two RSS empty states differ by subscription count; wait for it (PR #335 R-003).
                        (state == LibraryDisplayState.RssFeedGrid && rssFeedGroups.isEmpty() && rssSubscriptionCount == null) ||
                        (state == LibraryDisplayState.CollectionList && collectionLoading)
                    val showsLazyLayout = !loading && !(state == LibraryDisplayState.CollectionList && collectionError != null) &&
                        refreshState !is LoadState.Error && when (state) {
                        is LibraryDisplayState.CollectionList -> collectionGroups.isNotEmpty()
                        is LibraryDisplayState.DomainGrid -> domainGroups.isNotEmpty()
                        is LibraryDisplayState.RssFeedGrid -> rssFeedGroups.isNotEmpty()
                        is LibraryDisplayState.DomainDrillDown,
                        is LibraryDisplayState.RssFeedDrillDown,
                        is LibraryDisplayState.CollectionDrillDown,
                        is LibraryDisplayState.NewestFirst -> bookmarks.itemCount > 0
                    }
                    SideEffect {
                        if (state == displayState) {
                            session?.let(viewModel::activateLibraryPages)
                            activeListShown.value = showsLazyLayout
                        }
                    }
                    val scopeStatePadding = newestFirstStatePadding(statePadding, LocalLayoutDirection.current)
                    val fade = rememberLoadingFade(loading)
                    if (fade.showsLoading) {
                        val shape = when {
                            state == LibraryDisplayState.CollectionList -> LibraryLoadingShape.COLLECTIONS
                            collectionGrid -> LibraryLoadingShape.DECKS
                            viewMode == LibraryViewMode.GRID -> LibraryLoadingShape.PLATES
                            else -> LibraryLoadingShape.ROWS
                        }
                        // The scope stays adjustable while a new scope loads.
                        LibraryLoading(shape, statePadding, fade, leadingContent = scopeRow.takeIf { isNewestFirst })
                    }
                    // In Newest first only what is below the scope row fades, so that its chip keeps its strength.
                    val belowScope = if (isNewestFirst) fade.contentLayer else Modifier
                    if (!loading) Box(Modifier.fillMaxSize().then(if (isNewestFirst) Modifier else fade.contentLayer)) {
                        if (state == LibraryDisplayState.CollectionList && collectionError != null) {
                            Box(Modifier.fillMaxSize().padding(top = stateHeaderHeight), contentAlignment = Alignment.Center) {
                                PagingFeedback(LoadState.Error(requireNotNull(collectionError)), viewModel::retryCollections)
                            }
                        } else if (refreshState is LoadState.Error && isNewestFirst) {
                            Column(Modifier.fillMaxSize().padding(scopeStatePadding)) {
                                scopeRow()
                                Box(Modifier.fillMaxWidth().weight(1f).then(belowScope), contentAlignment = Alignment.Center) {
                                    PagingFeedback(refreshState, bookmarks::retry)
                                }
                            }
                        } else if (refreshState is LoadState.Error) {
                            Box(Modifier.fillMaxSize().padding(top = stateHeaderHeight), contentAlignment = Alignment.Center) {
                                PagingFeedback(refreshState, bookmarks::retry)
                            }
                        } else when (state) {
                            is LibraryDisplayState.CollectionList -> if (collectionGroups.isEmpty()) {
                                CenteredCardLight(AmbientLightingState.LIBRARY_ROOT_OWNER, empty = { true }, isScrolling = { leaving },
                                    centerKey = { null }) { null }
                                LibraryEmptyState(LibraryEmpty.COLLECTION, contentPadding = statePadding, onAction = {
                                    editingCollectionId = null
                                    showCollectionEditorSheet = true
                                })
                            } else {
                                CenteredCardLight(AmbientLightingState.LIBRARY_ROOT_OWNER, empty = { false },
                                    isScrolling = { leaving || collectionListState.isScrollInProgress },
                                    centerKey = { collectionListState.centerCardKey { it != AddCollectionKey } }
                                ) { center -> collectionGroups.firstOrNull { it.id == center }?.accentColor }
                                val itemMotion = rememberItemMotion()
                                LazyColumn(
                                    state = collectionListState,
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = statePadding,
                                    verticalArrangement = Arrangement.spacedBy(LibraryGrid.CollectionGap)
                                ) {
                                    items(
                                        items = collectionRows,
                                        key = { it.collection.id },
                                        contentType = { "collection_card" }
                                    ) { row ->
                                        CollectionCard(
                                            item = row,
                                            onClick = { viewModel.selectCollectionFilter(row.collection.id) },
                                            modifier = itemMotion(itemMotion),
                                            onLongClick = {
                                                editingCollectionId = row.collection.id
                                                showCollectionEditorSheet = true
                                            }
                                        )
                                    }
                                    item(key = AddCollectionKey, contentType = "add_collection_dummy") {
                                        AddCollectionDummyCard(
                                            onClick = {
                                                editingCollectionId = null
                                                showCollectionEditorSheet = true
                                            },
                                            modifier = itemMotion(itemMotion)
                                        )
                                    }
                                }
                            }
                            is LibraryDisplayState.DomainGrid, is LibraryDisplayState.RssFeedGrid -> {
                                val rss = state is LibraryDisplayState.RssFeedGrid
                                val overviewGridState = if (rss) rssFeedGridState else domainGridState
                                CenteredCardLight(AmbientLightingState.LIBRARY_ROOT_OWNER,
                                    empty = { if (rss) rssFeedGroups.isEmpty() else domainGroups.isEmpty() },
                                    isScrolling = { leaving || overviewGridState.isScrollInProgress },
                                    centerKey = { overviewGridState.centerCardKey { true } }
                                ) { center ->
                                    if (rss) rssFeedGroups.firstOrNull { it.feed.id == center }?.let { rememberFeedVisual(it.feed, context, visualSource).value.color }
                                    else domainGroups.firstOrNull { it.domain == center }?.let { domainAccent(it.domain) }
                                }
                                if (if (rss) rssFeedGroups.isEmpty() else domainGroups.isEmpty()) {
                                    LibraryEmptyState(
                                        if (rss) rssEmpty(rssSubscriptionCount) else LibraryEmpty.DOMAIN,
                                        contentPadding = statePadding,
                                        onAction = if (rss) onOpenRssSettings else onOpenManualImport
                                    )
                                } else {
                                    LazyVerticalGrid(
                                        state = overviewGridState,
                                        columns = LibraryGrid.DeckColumns,
                                        modifier = Modifier.fillMaxSize(),
                                        contentPadding = statePadding,
                                        horizontalArrangement = Arrangement.spacedBy(LibraryGrid.DeckGap),
                                        verticalArrangement = Arrangement.spacedBy(LibraryGrid.DeckGap)
                                    ) {
                                        if (rss) {
                                            items(items = rssFeedGroups, key = { it.feed.id }, contentType = { "rss_feed_card" }) { group ->
                                                RssFeedCard(group, onClick = { viewModel.selectRssFeedFilter(group.feed) }, context = context)
                                            }
                                        } else items(
                                            items = domainGroups,
                                            key = { it.domain },
                                            contentType = { "domain_card" }
                                        ) { group ->
                                            DomainCard(
                                                item = group,
                                                onClick = {
                                                    viewModel.selectDomainFilter(group.domain)
                                                },
                                                context = context
                                            )
                                        }
                                    }
                                }
                            }
                            is LibraryDisplayState.DomainDrillDown, is LibraryDisplayState.RssFeedDrillDown, is LibraryDisplayState.CollectionDrillDown -> {
                                val collectionItem = (state as? LibraryDisplayState.CollectionDrillDown)?.collectionId?.let { id ->
                                    collectionGroups.firstOrNull { it.id == id }
                                }
                                val feed = (state as? LibraryDisplayState.RssFeedDrillDown)?.feed?.let { snapshot ->
                                    rssFeedGroups.firstOrNull { it.feed.id == snapshot.id }?.feed ?: snapshot
                                }
                                val feedIcon = if (feed != null) rememberFeedVisual(feed, context = context, source = visualSource).value else null
                                val currentDomain = (state as? LibraryDisplayState.DomainDrillDown)?.domain
                                    ?: feed?.let(visualSource::feedPublisherDomain).orEmpty()
                                val domainColor = collectionItem?.accentColor ?: feedIcon?.color ?: rememberDomainAccentColor(currentDomain)
                                    ?: visualSource.resolveInstantDomainAccentColor(currentDomain)

                                val domainBookmarks = bookmarks

                                CompositionLocalProvider(LocalCardAccentColor provides domainColor) {
                                    Box(
                                        modifier = Modifier.fillMaxSize()
                                    ) {
                                        if (domainBookmarks.itemCount == 0) {
                                            LibraryEmptyState(LibraryEmpty.NEWEST, onAction = onOpenManualImport, contentPadding = statePadding)
                                        } else {
                                            val listState = if (collectionItem != null) collectionDetailListState else if (feed != null) rssDetailListState else domainDetailListState
                                            val gridState = when (state) {
                                                is LibraryDisplayState.CollectionDrillDown -> collectionDetailGridState
                                                is LibraryDisplayState.RssFeedDrillDown -> rssDetailGridState
                                                else -> domainDetailGridState
                                            }
                                            LibraryPlates(viewMode, domainBookmarks, listState, gridState, statePadding,
                                                includeRss = feed != null, onOpen = onNavigateToDetail, onPeek = ::openPeek,
                                                active = state == displayState, selection = cardSelection, focus = focus)
                                        }
                                    }
                                }
                            }
                            is LibraryDisplayState.NewestFirst -> {
                                CenteredCardLight(AmbientLightingState.LIBRARY_ROOT_OWNER, empty = { bookmarks.isKnownEmpty() },
                                    isScrolling = { leaving || newestFirstListState.isScrollInProgress || newestFirstGridState.isScrollInProgress },
                                    centerKey = {
                                        if (viewMode == LibraryViewMode.LIST) newestFirstListState.centerCardKey { it != NewestFirstScopeKey }
                                        else newestFirstGridState.centerCardKey { it != NewestFirstScopeKey }
                                    }
                                ) { center ->
                                    bookmarks.itemSnapshotList.firstOrNull { it?.id == center }?.let { domainAccent(it.domain) }
                                }
                                if (bookmarks.itemCount == 0) {
                                    LibraryEmptyState(LibraryEmpty.NEWEST, onAction = onOpenManualImport,
                                        contentPadding = statePadding, leadingContent = scopeRow, bodyModifier = belowScope)
                                } else {
                                    LibraryPlates(viewMode, bookmarks, newestFirstListState, newestFirstGridState, statePadding,
                                        includeRss = includeRss, onOpen = onNavigateToDetail, onPeek = ::openPeek,
                                        active = state == displayState, selection = cardSelection, focus = focus, leadingContent = scopeRow,
                                        itemLayer = belowScope)
                                }
                            }
                        }
                    }
                    if (!collectionGrid) {
                        boundaryFeedback(bookmarks.loadState.prepend, bookmarks.loadState.append)?.let { feedback ->
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                                PagingFeedback(feedback, bookmarks::retry, Modifier.padding(bottom = if (selecting) contentPadding.calculateBottomPadding() else 110.dp))
                            }
                        }
                    }
                }
            }
        }


    }
}

private const val AddCollectionKey = "add_collection_dummy_card"

private val LibraryDisplayState.isDrillDown: Boolean
    get() = this is LibraryDisplayState.DomainDrillDown || this is LibraryDisplayState.RssFeedDrillDown ||
        this is LibraryDisplayState.CollectionDrillDown

/**
 * [this] with [extra] added to the top; the other sides are unchanged. [extra] is negative while a drill-down fades out
 * after the tabs came back, and [PaddingValues] cannot be created with a negative value.
 */
internal fun PaddingValues.offsetTop(extra: Dp): PaddingValues = when {
    extra > 0.dp -> this + PaddingValues(top = extra)
    extra < 0.dp -> this - PaddingValues(top = -extra)
    else -> this
}

/**
 * Runs [reset] when [value] changes from the last saved value (seeded with [initial] in `rememberSaveable`).
 * When [skipNull] is true, changing to `null` skips [reset] but still records `null` so reopening the same value resets.
 */
@Composable
private fun <T> ResetScrollOnChange(
    value: T,
    initial: T = value,
    skipNull: Boolean = false,
    reset: () -> Unit
) {
    var last by rememberSaveable { mutableStateOf(initial) }
    SideEffect(value) {
        if (value != last && (!skipNull || value != null)) reset()
        last = value
    }
}

/**
 * Library-layer bookmarks (§9): S plates in an adaptive grid or XS plate rows. The scroll position lives in
 * the saveable list/grid states.
 */
@Composable
private fun LibraryPlates(
    viewMode: LibraryViewMode,
    bookmarks: LazyPagingItems<BookmarkItem>,
    listState: LazyListState,
    gridState: LazyGridState,
    contentPadding: PaddingValues,
    includeRss: Boolean,
    onOpen: (String) -> Unit,
    onPeek: (BookmarkItem) -> Unit,
    active: Boolean,
    selection: CardSelection?,
    focus: SelectionFocus,
    leadingContent: (@Composable () -> Unit)? = null,
    /** Fades the bookmarks in, but not [leadingContent]. */
    itemLayer: Modifier = Modifier
) {
    // Resolved once above the lazy layouts, not per item.
    val plateTransition = rememberPlateTransition()
    val highlightSpec = rememberHighlightSpec()
    val itemMotion = rememberItemMotion(fadesIn = false)
    // A window resize (rotation) changes the column count; the restored pixel offset would skip the leading row.
    val window = LocalWindowInfo.current.containerSize.let { "${it.width}x${it.height}" }
    var lastWindow by rememberSaveable { mutableStateOf(window) }
    SideEffect(window) {
        if (window != lastWindow) {
            gridState.requestScrollToItem(gridState.firstVisibleItemIndex)
            lastWindow = window
        }
    }
    val viewModeFadeSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    AnimatedContent(
        targetState = viewMode,
        transitionSpec = {
            fadeIn(animationSpec = viewModeFadeSpec) togetherWith
                fadeOut(animationSpec = viewModeFadeSpec)
        },
        label = "library_plates_view_mode"
    ) { mode ->
        // Only the settled branch registers plate keys, so a crossfade never shows two plates with one key.
        val settled = active && mode == viewMode
        val branchTransition = plateTransition.takeIf { settled }
        val branchSelection = selection.takeIf { settled }
        fun originFocus(id: String) = if (settled && id == focus.origin) focus.target(focus.card) else Modifier
        if (mode == LibraryViewMode.GRID) {
            LazyVerticalGrid(
                columns = LibraryGrid.PlateColumns,
                state = gridState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = contentPadding,
                horizontalArrangement = Arrangement.spacedBy(LibraryGrid.PlateGap),
                verticalArrangement = Arrangement.spacedBy(LibraryGrid.PlateLineGap)
            ) {
                if (leadingContent != null) {
                    item(key = NewestFirstScopeKey, span = { GridItemSpan(maxLineSpan) }, contentType = NewestFirstScopeKey) {
                        leadingContent()
                    }
                }
                items(count = bookmarks.itemCount, key = bookmarks.itemKey { it.id }, contentType = bookmarks.itemContentType { "library_plate_card" }) { index ->
                    val item = bookmarks[index] ?: return@items LibraryPlatePlaceholder(grid = true, itemLayer)
                    LibraryPlateCard(item, includeRss && item.rssFeedId != null, onOpen, onPeek, itemMotion(itemMotion).then(itemLayer).then(originFocus(item.id)), branchTransition,
                        branchSelection, highlightSpec)
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(LibraryGrid.RowGap)
            ) {
                if (leadingContent != null) {
                    item(key = NewestFirstScopeKey, contentType = NewestFirstScopeKey) { leadingContent() }
                }
                items(count = bookmarks.itemCount, key = bookmarks.itemKey { it.id }, contentType = bookmarks.itemContentType { "library_plate_row" }) { index ->
                    val item = bookmarks[index] ?: return@items LibraryPlatePlaceholder(grid = false, itemLayer)
                    LibraryPlateRow(item, includeRss && item.rssFeedId != null, onOpen, onPeek, itemMotion(itemMotion).then(itemLayer).then(originFocus(item.id)), branchTransition,
                        branchSelection, highlightSpec)
                }
            }
        }
    }
}

@Composable
private fun rememberDomainAccentColor(domain: String?): Color? {
    val visual by rememberDomainVisual(domain = domain?.takeIf { it.isNotBlank() })
    return visual.accentColor.takeIf { it != Color.Unspecified }
}

/**
 * The color the selected collection's drill-down gives the moving background. While the collection rows (re)load, for example after
 * Detail covered Library long enough to stop their flow, the collection is not known yet: Unspecified keeps
 * the color already shown instead of dropping it. Once loaded, a missing collection clears it (null).
 */
internal fun collectionDrillDownLight(accent: Color?, loading: Boolean): Color? =
    accent ?: if (loading) Color.Unspecified else null
