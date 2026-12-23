package me.bubblespark.tidilo.ui.screens.discover

import android.text.format.DateFormat
import me.bubblespark.tidilo.ui.navigation.rememberPlateTransition
import me.bubblespark.tidilo.ui.navigation.LocalNavAnimatedScope
import androidx.compose.animation.EnterExitState
import androidx.compose.ui.unit.IntOffset
import android.os.SystemClock
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import me.bubblespark.tidilo.ui.components.AmbientLightingState
import me.bubblespark.tidilo.ui.components.AmbientLightingEffect
import me.bubblespark.tidilo.ui.screens.library.CollectionEditorBottomSheet
import me.bubblespark.tidilo.ui.screens.library.CollectionMembershipBottomSheet
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.discover.DiscoverShelf
import me.bubblespark.tidilo.ui.components.HeaderDefaults
import me.bubblespark.tidilo.ui.components.ScreenBackdropScope
import me.bubblespark.tidilo.ui.components.StatusBarScrim
import me.bubblespark.tidilo.ui.components.TidiloHeaderRow
import me.bubblespark.tidilo.ui.components.isScrolledPast
import me.bubblespark.tidilo.ui.components.screenBackdropSource
import me.bubblespark.tidilo.ui.components.screenSystemInsets

internal fun millisUntilNextLocalDay(now: ZonedDateTime): Long {
    val nextDayStart = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
    return Duration.between(now, nextDayStart).toMillis().coerceAtLeast(1_000L)
}

internal fun createDiscoverDateFormatter(pattern: String, locale: Locale): DateTimeFormatter =
    DateTimeFormatter.ofPattern(pattern, locale)

/**
 * Discover home (§4): the matted Today's pick, then the shelves in fixed order. Empty shelves take no
 * space. Card taps, entity taps, saves, and likes go through the callbacks so the nav graph owns navigation.
 * Pull down re-deals the daily shelves; a long-press opens the Peek sheet (§6).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscoverScreen(
    onOpenNavigation: () -> Unit,
    onOpenBookmark: (id: String, shelf: DiscoverShelf) -> Unit,
    onOpenEntity: (value: String) -> Unit,
    onSaveUrl: () -> Unit,
    onRetryImport: (taskId: String) -> Unit,
    modifier: Modifier = Modifier,
    scrollToTopTrigger: Int = 0,
    onStartTagging: () -> Unit = {},
    onOpenHowTo: () -> Unit = {},
    onMoveFromBrowser: () -> Unit = {},
    viewModel: DiscoverViewModel = viewModel(),
    // The system animator scale by default; tests pass it so the device setting does not decide the outcome.
    reducedMotion: Boolean = rememberReducedMotion()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    // New RSS arrivals join "Unread from RSS" only when Discover starts, never while it is on screen.
    LifecycleStartEffect(viewModel) {
        viewModel.refreshLiveShelves()
        onStopOrDispose { }
    }
    // A row held for the return morph leaves once Discover is back and its page transition has settled.
    val navScope = LocalNavAnimatedScope.current
    LaunchedEffect(viewModel, navScope) {
        // Both states are snapshot state, so an exit reversed midway also counts once it turns back.
        snapshotFlow {
            navScope == null || navScope.transition.run {
                currentState == EnterExitState.Visible && targetState == EnterExitState.Visible
            }
        }.collect { settled -> if (settled) viewModel.releaseOpened() }
    }
    // Sheets survive rotation and process recreation; the peeked item is resolved from current state.
    var peekId by rememberSaveable { mutableStateOf<String?>(null) }
    var peekReason by rememberSaveable { mutableStateOf<String?>(null) }
    var focusId by rememberSaveable { mutableStateOf<String?>(null) }
    var collectionFor by rememberSaveable { mutableStateOf<String?>(null) }
    var creatorFor by rememberSaveable { mutableStateOf<String?>(null) }
    // Resolved once here; cards read it from the actions instead of a CompositionLocal per item.
    val plateTransition = rememberPlateTransition()
    val actions = remember(viewModel, onOpenBookmark, onOpenEntity, onSaveUrl, onRetryImport, onStartTagging, onOpenHowTo, onMoveFromBrowser,
        plateTransition) {
        DiscoverActions(
            onOpen = { id, shelf ->
                viewModel.holdOpened(id, shelf)
                onOpenBookmark(id, shelf)
            },
            onImpression = viewModel::onImpression,
            onEntity = onOpenEntity,
            onSaveUrl = onSaveUrl,
            onRetryImport = onRetryImport,
            onToggleDeckLike = viewModel::toggleDeckLike,
            onNextCard = viewModel::nextCard,
            onDealAnother = viewModel::dealAnother,
            onPeek = { item, reason ->
                peekId = item.id
                peekReason = reason
                focusId = item.id
                viewModel.onPeek(item.id)
            },
            onMute = viewModel::muteTopic,
            onStartTagging = onStartTagging,
            onOpenHowTo = onOpenHowTo,
            onMoveFromBrowser = onMoveFromBrowser,
            plateTransition = plateTransition
        )
    }
    val listState = rememberLazyListState()
    var lastScrollTop by rememberSaveable { mutableIntStateOf(scrollToTopTrigger) }
    LaunchedEffect(scrollToTopTrigger) {
        if (scrollToTopTrigger > lastScrollTop) {
            lastScrollTop = scrollToTopTrigger
            listState.animateScrollToItem(0)
        }
    }
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val systemPadding = screenSystemInsets().asPaddingValues()
    val startInset = systemPadding.calculateStartPadding(layoutDirection)
    val endInset = systemPadding.calculateEndPadding(layoutDirection)
    val scrimThresholdPx = with(density) { HeaderDefaults.ScrimThreshold.toPx() }
    val scrolled by remember(listState, scrimThresholdPx) {
        derivedStateOf { listState.isScrolledPast(scrimThresholdPx) }
    }
    val shelfPlacement = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>().takeUnless { reducedMotion }
    val shelfFadeOut = MaterialTheme.motionScheme.defaultEffectsSpec<Float>().takeUnless { reducedMotion }
    val dateText = rememberDiscoverDateText()
    val greeting = when (state.greeting) {
        Greeting.PICK -> stringResource(R.string.discover_greeting_pick)
        Greeting.GROWING -> stringResource(R.string.discover_greeting_growing)
        Greeting.NONE -> ""
    }
    val hero = state.hero
    val header: @Composable (Modifier) -> Unit = { headerModifier ->
        TidiloHeaderRow(
            title = {
                Text(
                    text = dateText,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                    modifier = Modifier.basicMarquee(initialDelayMillis = 2000)
                )
            },
            subtitle = if (greeting.isNotEmpty()) {
                {
                    Text(
                        text = greeting,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Clip,
                        modifier = Modifier.basicMarquee(initialDelayMillis = 2000)
                    )
                }
            } else null,
            navigationIcon = {
                IconButton(
                    onClick = onOpenNavigation,
                    modifier = Modifier
                        .padding(end = HeaderDefaults.NavigationTrailingGap)
                        .size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Menu,
                        contentDescription = stringResource(R.string.navigation_open),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            },
            actions = null,
            modifier = headerModifier
                .testTag("discover_header")
                .semantics { heading() }
        )
    }

    // Ambient bleed (§7.1): the shelf nearest the viewport center lights the background. The background
    // layer crossfades and reads the color in its draw phase; reduced motion turns the bleed off.
    // The request is kept while Detail covers Discover, so the light comes back with the page instead of
    // after Discover lays out again; Unspecified (list not laid out yet) keeps it until the real color is known.
    val ambient = remember { DiscoverAmbient() }
    val leadIds = rememberUpdatedState(remember(state) { state.leadIds() })
    val ambientOff = rememberUpdatedState(reducedMotion)
    val ambientColor = remember(listState, ambient) {
        derivedStateOf {
            if (ambientOff.value) return@derivedStateOf Color.Transparent
            val info = listState.layoutInfo
            val key = centerItemKey(info.viewportStartOffset, info.viewportEndOffset,
                info.visibleItemsInfo.map { VisibleItem(it.key, it.offset, it.size) })
                ?: return@derivedStateOf Color.Unspecified
            leadIds.value[key]?.let { ambient.colors[it] } ?: Color.Transparent
        }
    }
    AmbientLightingEffect(ambientColor, ownerId = AmbientLightingState.DISCOVER_OWNER, keepOnDispose = true)

    // Re-deal flip (§7.3): snapshot cards turn face-down while the re-deal runs, then deal in.
    val dealFlip = remember { DealFlipState() }
    LaunchedEffect(state.reDealing) {
        if (dealFlip.reDealing && !state.reDealing) dealFlip.dealtAt = SystemClock.uptimeMillis()
        dealFlip.reDealing = state.reDealing
    }
    val playEntrance = state.playEntrance && !reducedMotion
    LaunchedEffect(state.playEntrance) { if (state.playEntrance) viewModel.entranceShown() }
    val parallaxCap = with(density) { 200.dp.toPx() }
    val parallax: () -> Float = remember(listState, reducedMotion, parallaxCap) {
        if (reducedMotion) {
            { 0f }
        } else {
            { if (listState.firstVisibleItemIndex == 0) minOf(listState.firstVisibleItemScrollOffset * 0.32f, parallaxCap) else parallaxCap }
        }
    }

    // One snackbar at a time; it outlives the notice, which the ViewModel clears as soon as it is shown.
    val snackbar = remember { SnackbarHostState() }
    val snackbarScope = rememberCoroutineScope()
    val notice = state.notice
    val noticeText = notice?.let {
        when (it.kind) {
            DiscoverNotice.Kind.SNOOZED -> stringResource(R.string.discover_notice_snoozed)
            DiscoverNotice.Kind.HIDDEN -> stringResource(R.string.discover_notice_hidden)
            DiscoverNotice.Kind.MUTED -> stringResource(R.string.discover_notice_muted, it.label)
        }
    }
    val undoLabel = stringResource(R.string.discover_undo)
    LaunchedEffect(notice) {
        if (notice == null || noticeText == null) return@LaunchedEffect
        viewModel.noticeShown()
        snackbarScope.launch {
            if (snackbar.showSnackbar(noticeText, undoLabel, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) {
                viewModel.undo(notice)
            }
        }
    }

    // Focus goes back to the peeked card once every sheet it opened has closed (§10).
    val peekRequester = remember { FocusRequester() }
    val peekFocus = remember(focusId) { focusId?.let { PeekFocus(it, peekRequester) } }
    val sheetOpen = peekId != null || collectionFor != null || creatorFor != null
    LaunchedEffect(sheetOpen) {
        if (!sheetOpen && focusId != null) {
            val _ = runCatching { peekRequester.requestFocus() }
            focusId = null
        }
    }

    val haptic = LocalHapticFeedback.current
    val pullState = rememberPullToRefreshState()
    LaunchedEffect(pullState) {
        snapshotFlow { pullState.distanceFraction >= 1f }.drop(1).collect { crossed ->
            if (crossed) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
        }
    }
    val bottomClearance = HeaderDefaults.FloatingNavigationClearance + systemPadding.calculateBottomPadding()

    CompositionLocalProvider(LocalPeekFocus provides peekFocus, LocalDiscoverAmbient provides ambient) {
    ScreenBackdropScope { backdrop ->
        Box(modifier = modifier.fillMaxSize()) {
            PullToRefreshBox(
                isRefreshing = state.reDealing,
                onRefresh = viewModel::reDeal,
                state = pullState,
                modifier = Modifier.fillMaxSize(),
                indicator = {
                    PullToRefreshDefaults.Indicator(
                        state = pullState,
                        isRefreshing = state.reDealing,
                        modifier = Modifier.align(Alignment.TopCenter).padding(top = systemPadding.calculateTopPadding())
                    )
                }
            ) {
            // Measured once around the list: the rows are lazy items.
            BoxWithConstraints(Modifier.fillMaxSize()) {
            val rowWidth = maxWidth - startInset - endInset
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .screenBackdropSource(backdrop)
                    .testTag("discover_list"),
                contentPadding = PaddingValues(
                    top = 0.dp,
                    bottom = bottomClearance + 16.dp
                ),
                verticalArrangement = Arrangement.spacedBy(ShelfSpacing)
            ) {
                if (hero != null) {
                    item(key = HERO_KEY, contentType = "hero") {
                        ShelfMotion(if (reducedMotion) null else dealFlip, 0) {
                            HeroShelf(
                                hero, actions,
                                masthead = { header(Modifier) },
                                modifier = Modifier.entrance(playEntrance, 0),
                                showNewCaption = state.newShelfCaption == DiscoverShelf.HERO,
                                startInset = startInset,
                                endInset = endInset,
                                parallax = parallax
                            )
                        }
                    }
                } else {
                    val empty = !state.loading && state.libraryCount == 0 && state.justSaved.isEmpty()
                    item(key = "discover_header", contentType = "header") {
                        Column {
                            header(Modifier)
                            // Belongs to the header item, so no shelf spacing comes between them.
                            if (empty) EmptyWall(actions, rowWidth, Modifier.padding(start = startInset, end = endInset))
                        }
                    }
                }
                for ((order, shelf) in state.presentShelves.withIndex()) {
                    if (shelf == DiscoverShelf.HERO) continue
                    val key = "discover_shelf_${shelf.name}"
                    item(key = key, contentType = shelf.name) {
                        ShelfMotion(dealFlip.takeIf { !reducedMotion && shelf in FLIPPING_SHELVES }, order) {
                            Column(
                                Modifier
                                    // A shelf that empties fades out while the shelves below move up.
                                    .animateItem(fadeInSpec = null, placementSpec = shelfPlacement, fadeOutSpec = shelfFadeOut)
                                    .fillMaxWidth()
                                    .entrance(playEntrance, order)
                                    .padding(start = startInset, end = endInset)
                                    .testTag(key)
                            ) {
                                ShelfHeader(shelf, showNewCaption = state.newShelfCaption == shelf)
                                ShelfContent(shelf, state, actions, rowWidth, reducedMotion)
                            }
                        }
                    }
                    if (shelf == DiscoverShelf.DECK && state.showHowToSave) {
                        item(key = "discover_how_to_save", contentType = "how_to_save") {
                            HowToSaveCard(actions, Modifier.padding(start = startInset, end = endInset))
                        }
                    }
                    if (shelf == DiscoverShelf.DECK && showTaggingCard(state.taggingCount)) {
                        item(key = TAGGING_CARD_KEY, contentType = "tagging_session") {
                            TaggingSessionCard(state.taggingCount, actions, Modifier.padding(start = startInset, end = endInset))
                        }
                    }
                }
                if (state.showHowToSave && DiscoverShelf.DECK !in state.presentShelves) {
                    item(key = "discover_how_to_save", contentType = "how_to_save") {
                            HowToSaveCard(actions, Modifier.padding(start = startInset, end = endInset))
                        }
                }
                if (showTaggingCard(state.taggingCount) && DiscoverShelf.DECK !in state.presentShelves) {
                    item(key = TAGGING_CARD_KEY, contentType = "tagging_session") {
                        TaggingSessionCard(state.taggingCount, actions, Modifier.padding(start = startInset, end = endInset))
                    }
                }
            }
            }
            }

            StatusBarScrim(
                visible = scrolled || hero == null,
                modifier = Modifier.align(Alignment.TopCenter),
                scrimTestTag = "discover_status_bar_scrim"
            )
            SnackbarHost(
                snackbar,
                Modifier.align(Alignment.BottomCenter).padding(start = startInset, end = endInset, bottom = bottomClearance)
            )
        }
    }
    }

    val peekItem = peekId?.let(state::findItem)
    if (peekItem != null) {
        val target = PeekTarget(peekItem, peekReason)
        DiscoverPeekSheet(
            target = target,
            liked = state.deck.isLiked(target.item),
            onToggleLike = { viewModel.togglePeekLike(target.item) },
            onSnooze = { viewModel.snooze(target.item) },
            onNeverAgain = { viewModel.neverAgain(target.item) },
            onAddToCollection = { collectionFor = target.item.id },
            onDismiss = {
                peekId = null
                peekReason = null
            }
        )
    }
    collectionFor?.let { id ->
        CollectionMembershipBottomSheet(
            bookmarkId = id,
            onDismiss = { collectionFor = null },
            onNewCollection = {
                collectionFor = null
                creatorFor = id
            }
        )
    }
    creatorFor?.let { id ->
        CollectionEditorBottomSheet(collectionId = null, assignToBookmarkId = id, onDismiss = { creatorFor = null })
    }
}

private val ShelfSpacing = 40.dp
internal const val HERO_KEY = "discover_hero"

/** Shelves whose picks come from the daily snapshot, so a re-deal flips them (§7.3). */
private val FLIPPING_SHELVES = setOf(
    DiscoverShelf.HERO, DiscoverShelf.ON_THIS_DAY, DiscoverShelf.SLEEPING_GEMS, DiscoverShelf.RISING, DiscoverShelf.CONNECTIONS
)

/** Gives a snapshot shelf's cards the re-deal flip. */
@Composable
private fun ShelfMotion(flip: DealFlipState?, order: Int, content: @Composable () -> Unit) {
    val dealFlip = remember(flip, order) { flip?.let { DealFlip(it, order) } }
    CompositionLocalProvider(LocalDealFlip provides dealFlip, content = content)
}

/** The first card of each shelf, keyed like the list items; its plate's color lights the shelf (§7.1). */
internal fun DiscoverUiState.leadIds(): Map<Any, String> = buildMap {
    hero?.let { put(HERO_KEY, it.item.id) }
    fun lead(shelf: DiscoverShelf, id: String?) { if (id != null) put("discover_shelf_${shelf.name}", id) }
    lead(DiscoverShelf.ON_THIS_DAY, onThisDay.firstOrNull()?.item?.id)
    lead(DiscoverShelf.JUST_SAVED, justSaved.firstNotNullOfOrNull { (it as? JustSavedEntry.Saved)?.item?.id })
    lead(DiscoverShelf.DECK, deck.current?.id)
    lead(DiscoverShelf.SLEEPING_GEMS, sleepingGems.firstOrNull()?.item?.id)
    lead(DiscoverShelf.RISING, rising.firstOrNull()?.picks?.firstOrNull()?.item?.id)
    lead(DiscoverShelf.FRESH_RSS, freshRss.firstOrNull()?.item?.id)
    lead(DiscoverShelf.CONNECTIONS, connection?.first?.item?.id)
}

@Composable
private fun ShelfContent(shelf: DiscoverShelf, state: DiscoverUiState, actions: DiscoverActions, width: Dp, reducedMotion: Boolean) {
    when (shelf) {
        DiscoverShelf.HERO -> Unit
        DiscoverShelf.ON_THIS_DAY -> OnThisDayShelf(state.onThisDay, actions, width, reducedMotion)
        DiscoverShelf.JUST_SAVED -> JustSavedShelf(state.justSaved, actions, width, reducedMotion)
        DiscoverShelf.DECK -> DeckShelf(state.deck, actions, reducedMotion)
        DiscoverShelf.SLEEPING_GEMS -> SleepingGemsShelf(state.sleepingGems, actions)
        DiscoverShelf.RISING -> RisingShelf(state.rising, actions, width, reducedMotion)
        DiscoverShelf.FRESH_RSS -> FreshRssShelf(state.freshRss, actions, reducedMotion)
        DiscoverShelf.CONNECTIONS -> state.connection?.let { ConnectionsShelf(it, actions) }
        DiscoverShelf.MAP -> MapShelf(state.map, actions)
    }
}

/** "Sunday, November 23" in the user's locale; refreshed at local midnight and on resume. */
@Composable
private fun rememberDiscoverDateText(): String {
    val configuration = LocalConfiguration.current
    val locale = remember(configuration) {
        configuration.locales.takeIf { !it.isEmpty }?.get(0) ?: Locale.getDefault()
    }
    val dateFormatter = remember(locale) {
        val pattern = DateFormat.getBestDateTimePattern(locale, "EEEEMMMMd")
        createDiscoverDateFormatter(pattern, locale)
    }
    var currentDate by remember { mutableStateOf(LocalDate.now()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                currentDate = LocalDate.now()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(Unit) {
        while (true) {
            val now = ZonedDateTime.now()
            currentDate = now.toLocalDate()
            delay(millisUntilNextLocalDay(now))
        }
    }
    return currentDate.format(dateFormatter)
}
