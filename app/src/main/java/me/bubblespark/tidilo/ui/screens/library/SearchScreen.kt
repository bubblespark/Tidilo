package me.bubblespark.tidilo.ui.screens.library

import me.bubblespark.tidilo.ui.theme.ThemeCorner
import me.bubblespark.tidilo.data.engagement.EngagementSurface
import me.bubblespark.tidilo.ui.theme.themeCorner
import me.bubblespark.tidilo.ui.theme.modernRaisedTextStyle
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import androidx.paging.LoadState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.layout.onPlaced
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LoadingIndicatorDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.db.BookmarkMatchField
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.ui.components.AmbientLightingState
import me.bubblespark.tidilo.ui.components.CenteredCardLight
import me.bubblespark.tidilo.ui.components.centerCardKey
import me.bubblespark.tidilo.ui.components.domainAccent
import me.bubblespark.tidilo.ui.components.isKnownEmpty
import me.bubblespark.tidilo.ui.components.itemMotion
import me.bubblespark.tidilo.ui.components.rememberItemMotion
import me.bubblespark.tidilo.ui.components.rememberLoadingFade
import me.bubblespark.tidilo.ui.components.HeaderDefaults
import me.bubblespark.tidilo.ui.components.TidiloHeaderRow
import me.bubblespark.tidilo.ui.components.screenSystemInsets
import me.bubblespark.tidilo.ui.components.TidiloScreenScaffold

private val SearchTrailingPadding = 24.dp
private val SearchInputVerticalPadding = 16.dp
private const val SearchInputKey = "search_input"
private const val ResultKeyPrefix = "bookmark:"

/**
 * Secondary Search screen
 * - Edge-to-Edge full screen layout matching Library & Queue
 * - Shared header with scrolling body search input & TagSelection shortcut
 * - Returns to Library through the shared Back action; retained focus events reveal the body input
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SearchScreen(
    viewModel: LibraryViewModel,
    modifier: Modifier = Modifier,
    onNavigateToTagSelection: () -> Unit = {},
    onNavigateToDetail: (String) -> Unit = {},
    onNavigateBack: () -> Unit = {},
    bottomContentPadding: Dp = SearchTrailingPadding
) {
    val context = LocalContext.current
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val searchHistory by viewModel.searchHistory.collectAsStateWithLifecycle()
    val initializationFailure by viewModel.initializationFailure.collectAsStateWithLifecycle()
    val searchCount by viewModel.searchCount.collectAsStateWithLifecycle()
    val searchGeneration by viewModel.searchGeneration.collectAsStateWithLifecycle()
    val filteredBookmarks = searchGeneration.flow.collectAsLazyPagingItems()
    val historyState = rememberLazyListState()
    val feedbackState = rememberLazyListState()
    val resultListState = rememberLazyListState()
    CenteredCardLight(AmbientLightingState.SEARCH_OWNER,
        // A blank query shows the history instead of its results.
        empty = { searchQuery.isBlank() || filteredBookmarks.isKnownEmpty() },
        isScrolling = { resultListState.isScrollInProgress },
        centerKey = { resultListState.centerCardKey { it is String && it.startsWith(ResultKeyPrefix) } }
    ) { center ->
        filteredBookmarks.itemSnapshotList.firstOrNull { it != null && ResultKeyPrefix + it.bookmark.id == center }
            ?.let { domainAccent(it.bookmark.domain) }
    }
    var lastScrollQuery by rememberSaveable { mutableStateOf(searchQuery) }
    val peek = rememberLibraryPeekState()
    val selection = viewModel.searchSelection
    val cardSelection = rememberCardSelection(selection)
    val selecting = cardSelection != null
    val highlightSpec = rememberHighlightSpec()
    val focus = rememberSelectionFocus(selection, selecting)
    var panelHeight by remember { mutableStateOf(0.dp) }
    BackHandler(enabled = selecting) { selection.end() }
    SideEffect(searchQuery) {
        if (lastScrollQuery != searchQuery) {
            feedbackState.requestScrollToItem(0)
            resultListState.requestScrollToItem(0)
            lastScrollQuery = searchQuery
            peek.peekId = null
        }
    }

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }
    var hadFocus by remember { mutableStateOf(false) }

    var inputAttachment by remember { mutableStateOf<Any?>(null) }

    // Pre-parse and memoize search tokens once per screen to eliminate scroll overhead
    val (wordKeywords, tagKeywords) = remember(searchQuery) {
        if (searchQuery.isBlank()) {
            emptyList<String>() to emptyList<String>()
        } else {
            val tokens = searchQuery.replace("　", " ").split(" ").filter { it.isNotBlank() }
            val words = tokens.filter { !it.startsWith("#") }
            val tags = tokens.filter { it.startsWith("#") && it.length > 1 }
                .map { it.removePrefix("#").trim() }
            words to tags
        }
    }

    val matchFieldNames = searchMatchFieldNames()
    val matchFieldSeparator = stringResource(R.string.search_match_separator)

    val isPrivateVisible by AppConfig.isPrivateContentVisible.collectAsStateWithLifecycle()
    val activeQueryKey = remember(searchQuery, isPrivateVisible) {
        buildSearchQueryKey(searchQuery, isPrivateVisible)
    }
    val isQueryChanging = isSearchQueryChanging(searchQuery, activeQueryKey, searchGeneration.key)

    val inputTextStyle = MaterialTheme.typography.bodyLarge
    val inputPlaceholder = stringResource(R.string.search_placeholder)
    val inputMeasurer = rememberTextMeasurer()
    val inputDensity = LocalDensity.current
    val searchInputHeight = remember(inputMeasurer, inputDensity, inputTextStyle, inputPlaceholder) {
        val lineHeight = maxOf(
            inputMeasurer.measure("Agあ", inputTextStyle, maxLines = 1).size.height,
            inputMeasurer.measure(inputPlaceholder, inputTextStyle, maxLines = 1).size.height
        )
        with(inputDensity) {
            // The unlabeled Material field uses 16 dp above and below its single text line.
            maxOf(SEARCH_INPUT_HEIGHT, (lineHeight + 2 * SearchInputVerticalPadding.roundToPx()).toDp())
        }
    }
    val searchInput: @Composable () -> Unit = {
        val attachment = remember { Any() }
        DisposableEffect(attachment) {
            onDispose { if (inputAttachment === attachment) inputAttachment = null }
        }
        OutlinedTextField(
            value = searchQuery,
            textStyle = inputTextStyle,
            onValueChange = { viewModel.onSearchQueryChanged(it) },
            modifier = Modifier
                .fillMaxWidth()
                .height(searchInputHeight)
                .onPlaced {
                    inputAttachment = attachment
                }
                .focusRequester(focusRequester)
                .onFocusChanged { focusState ->
                    if (hadFocus && !focusState.isFocused) {
                        if (searchQuery.isNotBlank()) {
                            viewModel.addSearchHistory(searchQuery)
                        }
                    }
                    hadFocus = focusState.isFocused
                },
            placeholder = {
                Text(
                    text = inputPlaceholder,
                    style = inputTextStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = ImageVector.vectorResource(R.drawable.ic_search),
                    contentDescription = stringResource(R.string.search_content_desc),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = {
                            if (searchQuery.isNotBlank()) {
                                viewModel.addSearchHistory(searchQuery)
                            }
                            viewModel.clearSearchQuery()
                        }) {
                            Icon(
                                imageVector = ImageVector.vectorResource(R.drawable.ic_close),
                                contentDescription = stringResource(R.string.common_clear),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    IconButton(onClick = {
                        if (searchQuery.isNotBlank()) {
                            viewModel.addSearchHistory(searchQuery)
                        }
                        onNavigateToTagSelection()
                    }) {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.ic_tag),
                            contentDescription = stringResource(R.string.search_tag_selection_content_desc),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(
                onSearch = {
                    if (searchQuery.isNotBlank()) {
                        viewModel.addSearchHistory(searchQuery)
                    }
                    focusManager.clearFocus()
                }
            ),
            shape = themeCorner(ThemeCorner.PROMINENT_CARD),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f),
                unfocusedBorderColor = Color.Transparent,
                focusedBorderColor = MaterialTheme.colorScheme.primary
            ),
            singleLine = true
        )
    }
    val loadingResults = isBookmarkLoading(filteredBookmarks.loadState.refresh, filteredBookmarks.itemCount, isQueryChanging)
    val centerFeedback = initializationFailure != null || loadingResults || filteredBookmarks.loadState.refresh is LoadState.Error
    val showingHistory = searchQuery.isBlank()
    val loadingFade = rememberLoadingFade(loadingResults && initializationFailure == null && !showingHistory)
    val feedback: (@Composable () -> Unit)? = when {
        initializationFailure != null -> ({ PagingFeedback(LoadState.Error(requireNotNull(initializationFailure)), viewModel::retryInitialization) })
        // Keeps the place; the indicator is drawn over the list, where it can fade out.
        loadingResults -> ({ Spacer(Modifier.size(LoadingIndicatorDefaults.ContainerHeight)) })
        filteredBookmarks.loadState.refresh is LoadState.Error -> ({ PagingFeedback(filteredBookmarks.loadState.refresh, filteredBookmarks::retry) })
        filteredBookmarks.itemCount == 0 -> ({ EmptySearchResult(query = searchQuery) })
        else -> null
    }
    val currentQuery by rememberUpdatedState(searchQuery)
    val currentFeedback by rememberUpdatedState(feedback)
    // Lazy input may be detached: bring its item back before requesting keyboard focus.
    LaunchedEffect(viewModel) {
        viewModel.searchFocusTrigger
            .filter { it > 0L }
            .collect { token ->
                peek.peekId = null
                when {
                    currentQuery.isBlank() -> historyState.scrollToItem(0)
                    currentFeedback != null -> feedbackState.scrollToItem(0)
                    else -> resultListState.scrollToItem(0)
                }
                snapshotFlow { inputAttachment }.first { it != null }
                withFrameNanos { }
                focusRequester.requestFocus()
                keyboardController?.show()
                viewModel.consumeSearchFocus(token)
            }
    }
    val peekOpen = peek.isOpen
    val backgroundSemantics = if (peekOpen) Modifier.clearAndSetSemantics {} else Modifier
    // On the body, not the screen: clickable merges the texts below it, and a screen reader must find the selection panel's.
    val bodyModifier = if (peekOpen) backgroundSemantics else Modifier.clickable(
        interactionSource = remember { MutableInteractionSource() }, indication = null
    ) { focusManager.clearFocus() }
    val activeSearchState = when {
        searchQuery.isBlank() -> historyState
        feedback != null -> feedbackState
        else -> resultListState
    }
    TidiloScreenScaffold(contentWindowInsets = screenSystemInsets(), avoidIme = true,
        modifier = modifier,
        bodyModifier = bodyModifier,
        headerScrollState = activeSearchState,
        headerVisible = !peekOpen,
        bottomContentPadding = maxOf(if (selecting) panelHeight else 0.dp, bottomContentPadding),
        header = { TidiloHeaderRow(modifier = backgroundSemantics, navigationIcon = {
            IconButton(onClick = onNavigateBack, enabled = !selecting,
                modifier = Modifier.padding(end = HeaderDefaults.NavigationTrailingGap).size(48.dp)) {
                Icon(ImageVector.vectorResource(R.drawable.ic_arrow_back), stringResource(R.string.common_back),
                    tint = MaterialTheme.colorScheme.onBackground.copy(alpha = if (selecting) 0.38f else 1f))
            }
        }, actions = {
            // Just after typing, the cards still belong to the last query, but a selection would belong to the new one.
            if (!selecting && searchQuery.isNotBlank() && feedback == null && !isQueryChanging) {
                SelectButton(focus, "search_select") {
                    focusManager.clearFocus()
                    keyboardController?.hide()
                    selection.start()
                }
            }
        }, title = {
            Text(
                text = stringResource(R.string.search_header_title),
                modifier = Modifier.basicMarquee(initialDelayMillis = 2000),
                style = modernRaisedTextStyle(MaterialTheme.typography.headlineMedium),
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Clip
            )
            Text(
                text = if (searchQuery.isBlank()) {
                    stringResource(R.string.search_header_subtitle_keywords)
                } else {
                    stringResource(R.string.search_header_subtitle_results, searchCount)
                },
                modifier = Modifier.basicMarquee(initialDelayMillis = 2000),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Clip
            )
        }) },
        overlay = {
            LibraryPeekSheets(peek, viewModel, EngagementSurface.SEARCH, onSelect = selection::start)
            BookmarkSelectionOverlay(selection, searchCount, bottomContentPadding, focus.count) { panelHeight = it }
        }
    ) { contentPadding ->
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val itemSpacing = if (showingHistory) 4.dp else 16.dp
            // Only for the history: the results change with each letter.
            val historyMotion = rememberItemMotion()
            // One lazy parent keeps the input node focused across blank/nonblank queries.
            // Separate states retain history, feedback, and result scroll windows independently.
            // Results always use list cards, whatever the Library view mode, so match captions stay visible.
            LazyColumn(
                state = when {
                    showingHistory -> historyState
                    feedback != null -> feedbackState
                    else -> resultListState
                },
                modifier = Modifier.fillMaxSize(),
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(itemSpacing)
            ) {
                item(key = SearchInputKey, contentType = "search_input") { searchInput() }
                if (showingHistory) {
                    item(key = "search_history_header", contentType = "history_header") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.search_recent_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onBackground
                            )

                            if (searchHistory.isNotEmpty()) {
                                TextButton(
                                    onClick = { viewModel.clearSearchHistory() },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.common_clear),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }

                    if (searchHistory.isEmpty()) {
                        item(key = "search_history_empty", contentType = "history_empty") {
                            Box(
                                modifier = itemMotion(historyMotion)
                                    .fillMaxWidth()
                                    .padding(top = 40.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = stringResource(R.string.search_no_recent),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else {
                        items(
                            items = searchHistory.take(10),
                            key = { "history:$it" },
                            contentType = { "history_item" }
                        ) { historyItem ->
                            Row(
                                modifier = itemMotion(historyMotion)
                                    .fillMaxWidth()
                                    .clip(themeCorner(ThemeCorner.FIELD))
                                    .clickable {
                                        viewModel.onSearchQueryChanged(historyItem)
                                        viewModel.addSearchHistory(historyItem)
                                        focusManager.clearFocus()
                                    }
                                    .padding(vertical = 10.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = ImageVector.vectorResource(R.drawable.ic_history),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(24.dp)
                                )

                                Spacer(modifier = Modifier.width(16.dp))

                                Text(
                                    text = historyItem,
                                    style = MaterialTheme.typography.bodyMedium,
                                    minLines = 2,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )

                                Spacer(modifier = Modifier.width(8.dp))

                                IconButton(
                                    onClick = { viewModel.removeSearchHistoryItem(historyItem) },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = ImageVector.vectorResource(R.drawable.ic_close),
                                        contentDescription = stringResource(R.string.common_remove),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                } else if (feedback != null) {
                    item(key = "search_feedback", contentType = "search_feedback") {
                        if (centerFeedback) {
                            SearchResultFeedback(maxHeight, contentPadding, loadingFade.contentLayer, searchInputHeight, itemSpacing) { feedback() }
                        } else {
                            Box(loadingFade.contentLayer) { feedback() }
                        }
                    }
                } else {
                    items(count = filteredBookmarks.itemCount,
                        key = filteredBookmarks.itemKey { ResultKeyPrefix + it.bookmark.id },
                        contentType = { "bookmark_card" }
                    ) { index ->
                        val result = filteredBookmarks[index] ?: return@items
                        val item = result.bookmark
                        Column(loadingFade.contentLayer, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            SearchMatchCaption(result.matchedFields, matchFieldNames, matchFieldSeparator)
                            BookmarkItemCard(
                                bookmark = item,
                                modifier = if (item.id == focus.origin) focus.target(focus.card) else Modifier,
                                wordKeywords = wordKeywords,
                                tagKeywords = tagKeywords,
                                context = context,
                                onToggleLike = { viewModel.toggleLike(item.id, EngagementSurface.SEARCH) },
                                onClick = {
                                    viewModel.addSearchHistory(searchQuery)
                                    focusManager.clearFocus()
                                    keyboardController?.hide()
                                    viewModel.detailSeed.put(item)
                                    onNavigateToDetail(item.id)
                                },
                                onLongClick = {
                                    focusManager.clearFocus()
                                    keyboardController?.hide()
                                    peek.peekId = item.id
                                    viewModel.recordSummaryPeek(item.id, EngagementSurface.SEARCH)
                                },
                                selection = cardSelection,
                                highlightSpec = highlightSpec
                            )
                        }
                    }
                }
            }
            if (loadingFade.showsLoading && !showingHistory) {
                // Scrolls with the list: on a low screen, such as a landscape phone with the keyboard, its place starts below the edge.
                val inputSpace = searchInputHeight + itemSpacing
                SearchResultFeedback(maxHeight, contentPadding,
                    Modifier.offset {
                        val item = if (feedbackState.firstVisibleItemIndex == 0) 0 else inputSpace.roundToPx()
                        IntOffset(0, -item - feedbackState.firstVisibleItemScrollOffset)
                    }.wrapContentHeight(Alignment.Top, unbounded = true)
                        .padding(contentPadding + PaddingValues(top = inputSpace)).then(loadingFade.loadingLayer),
                    searchInputHeight, itemSpacing) { LoadingIndicator() }
            }
            boundaryFeedback(filteredBookmarks.loadState.prepend, filteredBookmarks.loadState.append)?.let { state ->
                PagingFeedback(state, filteredBookmarks::retry,
                    Modifier.align(Alignment.BottomCenter).padding(bottom = contentPadding.calculateBottomPadding()))
            }
        }
    }
}

@Composable
private fun searchMatchFieldNames(): Map<BookmarkMatchField, String> {
    val title = stringResource(R.string.search_match_title)
    val summary = stringResource(R.string.detail_section_summary)
    val url = stringResource(R.string.search_match_url)
    val classification = stringResource(R.string.search_match_classification)
    val entityTags = stringResource(R.string.search_match_entity_tags)
    val alias = stringResource(R.string.search_match_alias)
    return remember(title, summary, url, classification, entityTags, alias) {
        mapOf(
            BookmarkMatchField.TITLE to title,
            BookmarkMatchField.SUMMARY to summary,
            BookmarkMatchField.URL to url,
            BookmarkMatchField.CLASSIFICATION to classification,
            BookmarkMatchField.ENTITY_TAGS to entityTags,
            BookmarkMatchField.ALIAS to alias
        )
    }
}

@Composable
private fun SearchMatchCaption(
    fields: Set<BookmarkMatchField>,
    fieldNames: Map<BookmarkMatchField, String>,
    separator: String,
    modifier: Modifier = Modifier
) {
    if (fields.isEmpty()) return
    val names = remember(fields, fieldNames, separator) {
        fieldNames.filterKeys { it in fields }.values.joinToString(separator)
    }
    Text(
        text = names,
        modifier = modifier.padding(horizontal = 8.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

/**
 * Canonical height for the single-line search input field in [SearchScreen], matching
 * the Material 3 [androidx.compose.material3.OutlinedTextField] standard minimum height (56.dp).
 * Using this constant avoids layout measurement phase-backwards writes into composition.
 */
internal val SEARCH_INPUT_HEIGHT: Dp = 56.dp

/**
 * Calculates the remaining viewport height available for centering feedback content
 * below the search input field.
 */
internal fun calculateRemainingFeedbackHeight(
    viewportHeight: Dp,
    contentPadding: PaddingValues,
    searchInputHeight: Dp = SEARCH_INPUT_HEIGHT,
    itemSpacing: Dp
): Dp {
    return (viewportHeight - contentPadding.calculateTopPadding() -
        contentPadding.calculateBottomPadding() - searchInputHeight - itemSpacing).coerceAtLeast(0.dp)
}

/** Search loading/retry feedback occupies the remaining body viewport. */
@Composable
internal fun SearchResultFeedback(
    viewportHeight: Dp,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    searchInputHeight: Dp = SEARCH_INPUT_HEIGHT,
    itemSpacing: Dp,
    content: @Composable () -> Unit
) {
    val remainingHeight = calculateRemainingFeedbackHeight(
        viewportHeight = viewportHeight,
        contentPadding = contentPadding,
        searchInputHeight = searchInputHeight,
        itemSpacing = itemSpacing
    )
    Box(modifier.fillMaxWidth().heightIn(min = remainingHeight), contentAlignment = Alignment.Center) {
        content()
    }
}
