package me.bubblespark.tidilo.ui.screens.discover

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.TextButton
import me.bubblespark.tidilo.ui.screens.howto.HowToScene
import me.bubblespark.tidilo.ui.screens.howto.SaveSteps
import me.bubblespark.tidilo.ui.screens.howto.SceneProgress
import me.bubblespark.tidilo.ui.screens.howto.rememberSaveScene
import me.bubblespark.tidilo.ui.screens.howto.rememberSceneProgress
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Style
import androidx.compose.material3.Button
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.discover.DiscoverPick
import me.bubblespark.tidilo.data.discover.DiscoverReason
import me.bubblespark.tidilo.data.discover.DiscoverShelf
import me.bubblespark.tidilo.data.discover.MapBubble
import me.bubblespark.tidilo.data.discover.RisingGroup
import me.bubblespark.tidilo.ui.components.LocalCacheVisualSource
import me.bubblespark.tidilo.ui.components.PlateCarousel
import me.bubblespark.tidilo.ui.components.plateRowFit
import me.bubblespark.tidilo.ui.screens.library.rememberDetailHeroPalette

internal val ShelfMargin = 16.dp
private val HeroBottomShape = RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)
private val FeatureShape = RoundedCornerShape(20.dp)

/** Shelf title (`titleLarge`, accessibility heading) with the optional first-appearance caption (§4.6). */
@Composable
internal fun ShelfHeader(shelf: DiscoverShelf, showNewCaption: Boolean, modifier: Modifier = Modifier) {
    val title = stringResource(shelfTitleRes(shelf))
    Column(modifier.padding(horizontal = ShelfMargin).padding(bottom = 12.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading() })
        if (showNewCaption) {
            Text(stringResource(R.string.discover_new_shelf, title), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Today's pick as a matted cover (§4.2a): [masthead] on the top mat, the full-bleed plate dissolving into
 * mats made from its own edge colors, then the caption on the bottom mat. Nothing is written on the art.
 */
@Composable
internal fun HeroShelf(
    pick: DiscoverPick,
    actions: DiscoverActions,
    masthead: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    showNewCaption: Boolean = false,
    startInset: Dp = 0.dp,
    endInset: Dp = 0.dp,
    parallax: () -> Float = { 0f }
) {
    val item = pick.item
    val source = LocalCacheVisualSource.current
    val domain = remember(item.domain, item.url, source) { item.domain ?: source.extractDomain(item.url) }
    // One observer pair feeds both the mats' palette and the plate.
    val visuals = rememberPlateVisuals(item)
    val ogState = visuals.og
    val palette by rememberDetailHeroPalette(item.id, domain, item.ogImageFilename, ogState.bitmap, ogState.shouldShowFallback, visuals.domain)
    val fallback = MaterialTheme.colorScheme.surfaceContainer
    val topMat = palette.topEdgeColor.takeUnless { it == Color.Transparent } ?: fallback
    val bottomMat = palette.bottomEdgeColor.takeUnless { it == Color.Transparent } ?: fallback
    val reasonLabel = reasonText(pick.reason)
    Column(modifier.fillMaxWidth().testTag("discover_shelf_${DiscoverShelf.HERO.name}")) {
        Box(Modifier.fillMaxWidth().background(topMat)) { masthead() }
        Column(Modifier.fillMaxWidth().clip(HeroBottomShape).background(bottomMat).discoverCard(item, DiscoverShelf.HERO, reasonLabel, actions)) {
            // Parallax (§7.4): the plate trails the scroll and slides under the caption mat below it.
            Box(Modifier.fillMaxWidth().graphicsLayer { translationY = parallax() }) {
                // The feather is drawn inside the shared plate, so it stays on the plate while the plate
                // morphs to and from Detail in the shared-transition overlay.
                DiscoverPlateContent(item, ogState, visuals.domain, RectangleShape,
                    Modifier.fillMaxWidth().discoverPlate(item, DiscoverShelf.HERO, actions).plateFeather(topMat, bottomMat))
            }
            Column(Modifier.zIndex(1f).fillMaxWidth().background(bottomMat)
                .padding(start = 20.dp + startInset, end = 20.dp + endInset, top = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (showNewCaption) {
                    Text(stringResource(R.string.discover_new_shelf, stringResource(R.string.discover_shelf_hero)),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                reasonLabel?.let { ReasonChip(it) }
                Byline(item)
                Text(item.title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (item.description.isNotBlank()) {
                    Text(item.description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** The hero plate's edges dissolve into the mats (13% top, 6% bottom of the XL plate height). */
private fun Modifier.plateFeather(topMat: Color, bottomMat: Color): Modifier = drawWithCache {
    val topHeight = (PlateSize.XL.height * 0.13f).toPx()
    val bottomHeight = (PlateSize.XL.height * 0.06f).toPx()
    val top = Brush.verticalGradient(listOf(topMat, Color.Transparent), startY = 0f, endY = topHeight)
    val bottomStart = size.height - bottomHeight
    val bottom = Brush.verticalGradient(listOf(Color.Transparent, bottomMat), startY = bottomStart, endY = size.height)
    onDrawWithContent {
        drawContent()
        drawRect(top, size = Size(size.width, topHeight))
        drawRect(bottom, topLeft = Offset(0f, bottomStart), size = Size(size.width, bottomHeight))
    }
}

@Composable
internal fun OnThisDayShelf(picks: List<DiscoverPick>, actions: DiscoverActions, width: Dp, reducedMotion: Boolean) {
    val fit = plateRowFit(width, picks.size, ShelfMargin)
    PlateCarousel(picks, key = { it.item.id }, margin = ShelfMargin, fit = fit, reducedMotion = reducedMotion) { pick, modifier, openOrPage ->
        val period = (pick.reason as? DiscoverReason.OnThisDay)?.period
        DiscoverPlateCard(pick.item, pick.reason, DiscoverShelf.ON_THIS_DAY, fit.cardWidth, actions, modifier,
            overline = period?.let { stringResource(periodLabelRes(it)) }, openOrPage = openOrPage)
    }
}

@Composable
internal fun JustSavedShelf(entries: List<JustSavedEntry>, actions: DiscoverActions, width: Dp, reducedMotion: Boolean) {
    val fit = plateRowFit(width, entries.size, ShelfMargin)
    PlateCarousel(entries, key = { it.key }, margin = ShelfMargin, fit = fit, reducedMotion = reducedMotion,
        contentType = { it::class }) { entry, modifier, openOrPage ->
        when (entry) {
            is JustSavedEntry.InProgress -> SavingCard(entry.task, fit.cardWidth, modifier)
            is JustSavedEntry.Failed -> FailedSaveCard(entry.task, fit.cardWidth, actions, modifier)
            is JustSavedEntry.Saved -> DiscoverPlateCard(entry.item, null, DiscoverShelf.JUST_SAVED, fit.cardWidth, actions, modifier,
                openOrPage = openOrPage)
        }
    }
}

/**
 * Shuffle deck (§4.2a, §7.5): the top postcard over a preloaded second card (`-3°`) and a third
 * `PostcardBack` (`+3°`). Dragging or tapping Next lifts the peeking card into view and throws the
 * top card off; the final card reveals [EndOfDeckCard] of identical height. Explicit re-deals stack
 * blank paper surfaces bottom-to-top before revealing card content.
 */
@Composable
internal fun DeckShelf(deck: DeckState, actions: DiscoverActions, reducedMotion: Boolean) {
    val current = deck.current
    val upcoming = deck.upcoming
    if (current == null && !deck.exhausted) return

    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val springBack = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    val dealSpatialSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val dealEffectsSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val flickVelocity = with(LocalDensity.current) { FlickVelocity.toPx() }
    val currentReducedMotion by rememberUpdatedState(reducedMotion)
    val latestDeck by rememberUpdatedState(deck)
    val latestActions by rememberUpdatedState(actions)

    var cardWidthPx by remember { mutableFloatStateOf(0f) }
    val controller = remember { DeckThrowController() }
    var dealAnimJob by remember { mutableStateOf<Job?>(null) }
    // dealGeneration lives only in DiscoverViewModel and resets to 0 after process death;
    // plain remember avoids a stale saved counter suppressing stack-in after restoration,
    // while still preventing replays on scroll-off or Detail re-entry.
    var playedGeneration by remember { mutableIntStateOf(deck.dealGeneration) }
    val needsStackIn = deck.dealGeneration > playedGeneration && !reducedMotion
    val slotOffsets = remember(deck.dealGeneration) { Array(3) { Animatable(if (needsStackIn) 1f else 0f) } }
    val contentReveal = remember(deck.dealGeneration) { Animatable(if (needsStackIn) 0f else 1f) }

    fun settleDealAnimation() {
        dealAnimJob?.cancel()
        dealAnimJob = null
        if (slotOffsets.any { it.value != 0f } || contentReveal.value != 1f) {
            scope.launch {
                slotOffsets.forEach { it.snapTo(0f) }
                contentReveal.snapTo(1f)
            }
        }
    }

    LaunchedEffect(deck.dealGeneration) {
        if (deck.dealGeneration <= playedGeneration) return@LaunchedEffect
        playedGeneration = deck.dealGeneration
        if (currentReducedMotion) {
            slotOffsets.forEach { it.snapTo(0f) }
            contentReveal.snapTo(1f)
            return@LaunchedEffect
        }
        val visibleCount = deckDealCardCount(latestDeck.cards.size)
        if (visibleCount == 0) {
            slotOffsets.forEach { it.snapTo(0f) }
            contentReveal.snapTo(1f)
            return@LaunchedEffect
        }
        dealAnimJob?.cancel()
        val job = launch {
            coroutineScope {
                for (slot in 0 until visibleCount) {
                    launch {
                        val stagger = deckDealStaggerMs(slot, visibleCount)
                        if (stagger > 0L) delay(stagger)
                        slotOffsets[slot].animateTo(0f, dealSpatialSpec)
                    }
                }
            }
            contentReveal.animateTo(1f, dealEffectsSpec)
        }
        dealAnimJob = job
        job.join()
        if (dealAnimJob === job) dealAnimJob = null
    }

    val cardId = current?.id
    val drag = remember(cardId) { Animatable(0f) }
    val burst = remember(cardId) { Animatable(0f) }

    LaunchedEffect(deck.dealGeneration) {
        if (deck.dealGeneration > 0) {
            controller.cancelAll()
            if (drag.value != 0f) drag.snapTo(0f)
        }
    }

    fun startThrow(targetCardId: String) {
        controller.throwingCardId = targetCardId
        controller.committedSteps = 0
        controller.throwJob = scope.launch {
            dealAnimJob?.cancel()
            dealAnimJob = null
            slotOffsets.forEach { it.snapTo(0f) }
            contentReveal.snapTo(1f)
            val width = cardWidthPx
            if (width > 0f && !currentReducedMotion) {
                drag.animateTo(-width * 1.4f, tween(NEXT_THROW_DURATION_MS, easing = FastOutLinearInEasing))
            }
            controller.throwJob = null
            controller.committedSteps = 1
            latestActions.onNextCard(targetCardId)
        }
    }

    LaunchedEffect(cardId) {
        if (controller.throwingCardId != null && controller.throwingCardId != cardId) {
            controller.throwJob?.cancel()
            controller.throwJob = null
            controller.throwingCardId = null
            controller.committedSteps = 0
        }
        val pending = controller.pendingThrowForId
        controller.pendingThrowForId = null
        if (cardId != null && pending == cardId && !currentReducedMotion) {
            startThrow(cardId)
        }
    }

    fun triggerNextCard() {
        val activeId = cardId ?: return
        settleDealAnimation()
        if (currentReducedMotion || cardWidthPx <= 0f) {
            latestActions.onNextCard(activeId)
            return
        }
        if (controller.throwingCardId == activeId) {
            if (controller.committedSteps == 0) {
                controller.throwJob?.cancel()
                controller.throwJob = null
                controller.committedSteps = 1
                latestActions.onNextCard(activeId)
                controller.pendingThrowForId = latestDeck.upcoming?.id
            } else {
                val targetId = controller.pendingThrowForId
                if (targetId == null) {
                    // Throw already finished (committedSteps == 1) and no throw is queued yet:
                    // queue the promoted card's throw so this press produces exactly one card advance.
                    if (controller.committedSteps == 1) {
                        controller.pendingThrowForId = latestDeck.upcoming?.id
                    }
                    return
                }
                latestActions.onNextCard(targetId)
                controller.committedSteps++
                controller.pendingThrowForId = latestDeck.cards.getOrNull(latestDeck.index + controller.committedSteps)?.id
            }
            return
        }
        startThrow(activeId)
    }

    Column(
        Modifier.fillMaxWidth().padding(horizontal = ShelfMargin).testTag("discover_deck"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val liked = current != null && deck.isLiked(current)
        val position = if (current != null) stringResource(R.string.discover_deck_position, deck.index + 1, deck.cards.size) else ""
        val nextLabel = stringResource(R.string.discover_deck_next)
        val likeLabel = stringResource(if (liked) R.string.discover_deck_unlike else R.string.discover_deck_like)

        Box(
            Modifier
                .widthIn(max = PostcardWidth)
                .fillMaxWidth()
                .onSizeChanged { cardWidthPx = it.width.toFloat() }
                .pointerInput(deck.dealGeneration) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        settleDealAnimation()
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            // Invisible sizer guarantees identical height across 1-line/2-line titles, 2x fonts, and EndOfDeckCard.
            PostcardSizer()

            if (current != null && deck.index + 3 < deck.cards.size) {
                val fourthRestRotation = deckCardRestRotation(deck.index + 3)
                PostcardBack(
                    scrimAlpha = { width ->
                        deckIncomingBackTransform(deckLiftProgress(drag.value, width), fourthRestRotation).scrimAlpha
                    },
                    modifier = Modifier
                        .matchParentSize()
                        .graphicsLayer {
                            val t = deckIncomingBackTransform(deckLiftProgress(drag.value, size.width), fourthRestRotation)
                            rotationZ = t.rotationZ
                            scaleX = t.scale
                            scaleY = t.scale
                            alpha = t.alpha * contentReveal.value
                        }
                )
            }

            if (current != null && deck.index + 2 < deck.cards.size) {
                val thirdRestRotation = deckCardRestRotation(deck.index + 2)
                PostcardBack(
                    scrimAlpha = { width ->
                        deckThirdCardTransform(deckLiftProgress(drag.value, width), thirdRestRotation).scrimAlpha
                    },
                    modifier = Modifier
                        .matchParentSize()
                        .graphicsLayer {
                            val p = slotOffsets[2].value
                            val t = deckThirdCardTransform(deckLiftProgress(drag.value, size.width), thirdRestRotation)
                            translationX = p * DealSlideX.toPx()
                            translationY = p * DealSlideY.toPx()
                            rotationZ = t.rotationZ + p * DealExtraTiltDeg
                            scaleX = t.scale
                            scaleY = t.scale
                            alpha = (1f - p * 3f).coerceIn(0f, 1f)
                        }
                )
            }

            if (current != null && deck.index + 2 == deck.cards.size) {
                val endRestRotation = deckCardRestRotation(deck.cards.size)
                EndOfDeckCard(
                    isTop = false,
                    scrimAlpha = { width ->
                        val progress = deckLiftProgress(drag.value, width)
                        DECK_THIRD_CARD_REST_SCRIM + (DECK_SECOND_CARD_REST_SCRIM - DECK_THIRD_CARD_REST_SCRIM) * progress
                    },
                    contentAlpha = { contentReveal.value },
                    modifier = Modifier
                        .matchParentSize()
                        .graphicsLayer {
                            val progress = deckLiftProgress(drag.value, size.width)
                            val scale = DECK_FOURTH_CARD_REST_SCALE + (DECK_SECOND_CARD_REST_SCALE - DECK_FOURTH_CARD_REST_SCALE) * progress
                            rotationZ = endRestRotation
                            scaleX = scale
                            scaleY = scale
                            alpha = progress * contentReveal.value
                        }
                )
            }

            if ((current != null && upcoming == null) || (current == null && deck.exhausted)) {
                val endIsTop = current == null
                val endRestRotation = deckCardRestRotation(deck.cards.size)
                EndOfDeckCard(
                    isTop = endIsTop,
                    scrimAlpha = { width ->
                        if (endIsTop) 0f else deckPeekingTransform(deckLiftProgress(drag.value, width), endRestRotation).scrimAlpha
                    },
                    contentAlpha = { if (endIsTop) 1f else contentReveal.value },
                    modifier = Modifier
                        .matchParentSize()
                        .graphicsLayer {
                            if (endIsTop) return@graphicsLayer
                            val t = deckPeekingTransform(deckLiftProgress(drag.value, size.width), endRestRotation)
                            rotationZ = t.rotationZ
                            scaleX = t.scale
                            scaleY = t.scale
                            alpha = contentReveal.value
                        }
                )
            }

            val visibleCards = listOfNotNull(upcoming, current)
            for (card in visibleCards) {
                key(card.id) {
                    val isTop = card.id == cardId
                    val slot = if (isTop) 0 else 1
                    val secondRestRotation = deckCardRestRotation(deck.index + 1)
                    val likeCurrent: () -> Unit = {
                        if (!liked && !currentReducedMotion) {
                            scope.launch { burst.snapTo(1f); burst.animateTo(0f, tween(500)) }
                        }
                        latestActions.onToggleDeckLike(card)
                    }
                    val layerModifier = if (isTop) {
                        Modifier
                            .matchParentSize()
                            // Pointer input sits before the layer so positions stay in the unmoved parent space;
                            // otherwise the card follows the finger and the tracker measures no velocity.
                            .pointerInput(card.id) {
                                val tracker = VelocityTracker()
                                fun release() {
                                    if (controller.throwingCardId == card.id) return
                                    val velocity = tracker.calculateVelocity().x
                                    val flick = kotlin.math.abs(velocity) > flickVelocity || kotlin.math.abs(drag.value) > size.width * 0.4f
                                    scope.launch {
                                        if (!flick) {
                                            drag.animateTo(0f, springBack)
                                            return@launch
                                        }
                                        haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                                        val direction = if (kotlin.math.abs(velocity) > flickVelocity) kotlin.math.sign(velocity) else kotlin.math.sign(drag.value)
                                        // Reduced motion: the flick still works, without inertia.
                                        if (!currentReducedMotion) drag.animateTo(direction * size.width * 1.4f, tween(160))
                                        latestActions.onNextCard(card.id)
                                    }
                                }
                                detectHorizontalDragGestures(
                                    onDragStart = {
                                        // Once onNextCard has committed (committedSteps >= 1), this card has
                                        // already left the deck; ignore touches during the 1-frame window
                                        // before recomposition so we neither snap it back nor clear a queued throw.
                                        if (controller.throwingCardId == card.id && controller.committedSteps >= 1) {
                                            return@detectHorizontalDragGestures
                                        }
                                        settleDealAnimation()
                                        if (controller.throwingCardId == card.id) controller.cancelAll()
                                        tracker.resetTracking()
                                    },
                                    onDragEnd = ::release,
                                    onDragCancel = {
                                        if (controller.throwingCardId == card.id) return@detectHorizontalDragGestures
                                        scope.launch { drag.animateTo(0f, springBack) }
                                    },
                                    onHorizontalDrag = { change, amount ->
                                        if (controller.throwingCardId == card.id) return@detectHorizontalDragGestures
                                        change.consume()
                                        tracker.addPosition(change.uptimeMillis, change.position)
                                        scope.launch { drag.snapTo(drag.value + amount) }
                                    }
                                )
                            }
                            .graphicsLayer {
                                val p = slotOffsets[slot].value
                                translationX = drag.value + p * DealSlideX.toPx()
                                translationY = p * DealSlideY.toPx()
                                rotationZ = drag.value * DragRotationPerPx + p * DealExtraTiltDeg
                                alpha = (1f - p * 3f).coerceIn(0f, 1f)
                            }
                            .semantics {
                                stateDescription = position
                                customActions = listOf(
                                    CustomAccessibilityAction(nextLabel) {
                                        settleDealAnimation()
                                        latestActions.onNextCard(card.id)
                                        true
                                    },
                                    CustomAccessibilityAction(likeLabel) { latestActions.onToggleDeckLike(card); true }
                                )
                            }
                    } else {
                        Modifier
                            .matchParentSize()
                            .graphicsLayer {
                                val p = slotOffsets[slot].value
                                val t = deckPeekingTransform(deckLiftProgress(drag.value, size.width), secondRestRotation)
                                translationX = p * DealSlideX.toPx()
                                translationY = p * DealSlideY.toPx()
                                rotationZ = t.rotationZ + p * DealExtraTiltDeg
                                scaleX = t.scale
                                scaleY = t.scale
                                alpha = (1f - p * 3f).coerceIn(0f, 1f)
                            }
                    }
                    Postcard(
                        item = card,
                        actions = actions,
                        isTop = isTop,
                        onDoubleClick = likeCurrent,
                        contentAlpha = { contentReveal.value },
                        scrimAlpha = { width ->
                            if (isTop) 0f else deckPeekingTransform(deckLiftProgress(drag.value, width), secondRestRotation).scrimAlpha
                        },
                        modifier = layerModifier
                    )
                }
            }

            if (current != null) {
                Icon(
                    Icons.Filled.Favorite,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(72.dp).graphicsLayer {
                        alpha = burst.value
                        val scale = 1.4f - 0.4f * burst.value
                        scaleX = scale
                        scaleY = scale
                    }
                )
            }
        }

        Row(
            modifier = Modifier.heightIn(min = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (current != null) {
                FilledTonalButton(onClick = ::triggerNextCard, modifier = Modifier.testTag("discover_deck_next")) {
                    Text(nextLabel)
                }
                IconToggleButton(
                    checked = liked,
                    onCheckedChange = { actions.onToggleDeckLike(current) },
                    modifier = Modifier.size(48.dp).testTag("discover_deck_like")
                ) {
                    Icon(
                        if (liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = likeLabel,
                        tint = if (liked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                FilledTonalButton(onClick = actions.onDealAnother, modifier = Modifier.testTag("discover_deck_deal")) {
                    Text(stringResource(R.string.discover_deal_another))
                }
            }
        }
    }
}

private class DeckThrowController {
    var throwingCardId: String? = null
    var committedSteps: Int = 0
    var throwJob: Job? = null
    var pendingThrowForId: String? = null

    fun cancelAll() {
        throwJob?.cancel()
        throwJob = null
        throwingCardId = null
        committedSteps = 0
        pendingThrowForId = null
    }
}

private val PostcardWidth = 340.dp
private val FlickVelocity = 1_000.dp // per second
private const val DragRotationPerPx = 0.06f
private const val NEXT_THROW_DURATION_MS = 220
private val DealSlideX = 24.dp
private val DealSlideY = (-36).dp
private const val DealExtraTiltDeg = 8f
private val postmarkFormat = DateTimeFormatter.ofPattern("yyyy.MM")

@Composable
private fun postcardColor() =
    if (MaterialTheme.colorScheme.surface.luminanceIsLight()) MaterialTheme.colorScheme.surfaceContainerLowest
    else MaterialTheme.colorScheme.surfaceContainerHigh

/** Untrimmed lines keep [PostcardSizer] as tall as the real title, whose fallback font may be taller than Latin. */
@Composable
private fun postcardTitleStyle() = MaterialTheme.typography.titleMedium.copy(
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)
)

private fun Color.luminanceIsLight() = (0.2126f * red + 0.7152f * green + 0.0722f * blue) > 0.5f

private fun Modifier.deckScrim(scrimAlpha: (Float) -> Float): Modifier = drawWithContent {
    drawContent()
    val scrim = scrimAlpha(size.width)
    if (scrim > 0f) drawRect(Color.Black.copy(alpha = scrim))
}

@Composable
private fun PostcardBack(
    scrimAlpha: (Float) -> Float = { 0f },
    modifier: Modifier
) {
    Surface(
        color = postcardColor(),
        shape = MaterialTheme.shapes.large,
        shadowElevation = 2.dp,
        modifier = modifier.clearAndSetSemantics {}
    ) {
        Box(Modifier.fillMaxSize().deckScrim(scrimAlpha))
    }
}

@Composable
private fun PostcardFrame(
    plate: @Composable () -> Unit,
    title: @Composable () -> Unit,
    footer: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        plate()
        title()
        footer()
    }
}

@Composable
private fun PostcardSizer(modifier: Modifier = Modifier) {
    Surface(
        color = Color.Transparent,
        shape = MaterialTheme.shapes.large,
        modifier = modifier.fillMaxWidth().drawWithContent {}.clearAndSetSemantics {}
    ) {
        PostcardFrame(
            plate = { Box(Modifier.fillMaxWidth().aspectRatio(PLATE_RATIO)) },
            title = {
                Text(
                    text = "\n",
                    style = postcardTitleStyle(),
                    minLines = 2,
                    maxLines = 2,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            },
            footer = {
                Row(Modifier.padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(" ", style = MaterialTheme.typography.labelMedium, maxLines = 1, modifier = Modifier.weight(1f))
                    Text(
                        "2026.01",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier
                            .border(BorderStroke(1.dp, Color.Transparent), CircleShape)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        )
    }
}

@Composable
private fun EndOfDeckCard(
    isTop: Boolean,
    scrimAlpha: (Float) -> Float,
    contentAlpha: () -> Float,
    modifier: Modifier = Modifier
) {
    val semanticsModifier = if (isTop) Modifier else Modifier.clearAndSetSemantics {}
    Surface(
        color = postcardColor(),
        shape = MaterialTheme.shapes.large,
        shadowElevation = 2.dp,
        modifier = modifier.fillMaxWidth().then(semanticsModifier)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .deckScrim(scrimAlpha),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier.padding(24.dp).graphicsLayer { alpha = contentAlpha() },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Style,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp)
                )
                Text(
                    text = stringResource(R.string.discover_deck_exhausted_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun Postcard(
    item: me.bubblespark.tidilo.ui.screens.library.BookmarkItem,
    actions: DiscoverActions,
    isTop: Boolean,
    onDoubleClick: () -> Unit,
    contentAlpha: () -> Float,
    scrimAlpha: (Float) -> Float,
    modifier: Modifier
) {
    val postmark = remember(item.createdAt) {
        Instant.ofEpochMilli(item.createdAt).atZone(ZoneId.systemDefault()).format(postmarkFormat)
    }
    val cardInteraction = if (isTop) {
        Modifier.discoverCard(item, DiscoverShelf.DECK, null, actions, onDoubleClick)
    } else {
        Modifier.clearAndSetSemantics {}
    }
    val plateInteraction = if (isTop) {
        Modifier.fillMaxWidth().discoverPlate(item, DiscoverShelf.DECK, actions)
    } else {
        Modifier.fillMaxWidth()
    }
    Surface(
        color = postcardColor(),
        shape = MaterialTheme.shapes.large,
        shadowElevation = if (isTop) 3.dp else 2.dp,
        modifier = modifier.fillMaxWidth().then(cardInteraction)
    ) {
        Box(Modifier.deckScrim(scrimAlpha)) {
            PostcardFrame(
                modifier = Modifier.graphicsLayer { alpha = contentAlpha() },
                plate = { DiscoverPlate(item, MaterialTheme.shapes.medium, plateInteraction) },
                title = {
                    Text(
                        item.title,
                        style = postcardTitleStyle(),
                        minLines = 2,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                },
                footer = {
                    // The postmark sits on the paper, beside the byline, never on the art.
                    Row(Modifier.padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Byline(item, Modifier.weight(1f))
                        Text(
                            postmark,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), CircleShape)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            )
        }
    }
}

/** Editorial asymmetry (§4.2a): one feature (reason overline, L plate, title, pull quote) and up to four rows. */
@Composable
internal fun SleepingGemsShelf(picks: List<DiscoverPick>, actions: DiscoverActions) {
    val feature = picks.firstOrNull() ?: return
    Column(Modifier.padding(horizontal = ShelfMargin), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val reason = reasonText(feature.reason)
        Column(Modifier.fillMaxWidth().discoverCard(feature.item, DiscoverShelf.SLEEPING_GEMS, reason, actions),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            reason?.let { ReasonOverline(it) }
            DiscoverPlate(feature.item, FeatureShape, Modifier.fillMaxWidth().discoverPlate(feature.item, DiscoverShelf.SLEEPING_GEMS, actions))
            Text(feature.item.title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface,
                maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (feature.item.description.isNotBlank()) {
                Text(feature.item.description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        picks.drop(1).take(4).forEach { PlateRow(it.item, it.reason, DiscoverShelf.SLEEPING_GEMS, actions) }
    }
}

/** A tonal topic card per rising entity, then its carousel (§4.2a). */
@Composable
internal fun RisingShelf(groups: List<RisingGroup>, actions: DiscoverActions, width: Dp, reducedMotion: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        groups.forEach { group ->
            val count = (group.picks.firstOrNull()?.reason as? DiscoverReason.Rising)?.count
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = MaterialTheme.shapes.extraLarge,
                modifier = Modifier.padding(horizontal = ShelfMargin).fillMaxWidth().heightIn(min = 48.dp)
                    .clip(MaterialTheme.shapes.extraLarge)
                    .clickable(role = Role.Button) { actions.onEntity(group.entity) }
                    .testTag("discover_rising_${group.skeletonKey}")
            ) {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
                    Text(group.entity, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
                    count?.let { Text(resolve(reasonTextSpec(DiscoverReason.Rising(it))), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer) }
                }
            }
            val fit = plateRowFit(width, group.picks.size, ShelfMargin)
            PlateCarousel(group.picks, key = { "${group.skeletonKey}_${it.item.id}" }, margin = ShelfMargin, fit = fit,
                reducedMotion = reducedMotion) { pick, modifier, openOrPage ->
                DiscoverPlateCard(pick.item, pick.reason, DiscoverShelf.RISING, fit.cardWidth, actions, modifier, openOrPage = openOrPage)
            }
        }
    }
}

@Composable
internal fun FreshRssShelf(picks: List<DiscoverPick>, actions: DiscoverActions, reducedMotion: Boolean) {
    // Rows leave live (read, liked, hidden, expired), so each one animates out instead of vanishing.
    Column(Modifier.padding(horizontal = ShelfMargin)) {
        LeavingRows(picks, keyOf = { it.item.id }, animate = !reducedMotion) {
            PlateRow(it.item, it.reason, DiscoverShelf.FRESH_RSS, actions, reasonAsChip = true)
        }
    }
}

/** "Family tree" (§4.2a): the shared entity pill, two dashed connectors, and the pair two-up. */
@Composable
internal fun ConnectionsShelf(pair: ConnectionPair, actions: DiscoverActions) {
    val connector = MaterialTheme.colorScheme.outline
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = ShelfMargin)) {
        val cardWidth: Dp = minOf(PlateSize.S_PAIR.width, (maxWidth - 8.dp) / 2)
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            Surface(
                color = MaterialTheme.colorScheme.tertiaryContainer,
                shape = CircleShape,
                modifier = Modifier.heightIn(min = 48.dp).clip(CircleShape).clickable(role = Role.Button) { actions.onEntity(pair.entity) }
            ) {
                Text(pair.entity, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp))
            }
            Spacer(Modifier.fillMaxWidth().height(28.dp).drawWithCache {
                val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 8f))
                val start = Offset(size.width / 2, 0f)
                val left = Offset(cardWidth.toPx() / 2, size.height)
                val right = Offset(size.width - cardWidth.toPx() / 2, size.height)
                onDrawBehind {
                    drawLine(connector, start, left, strokeWidth = 2f, pathEffect = dash)
                    drawLine(connector, start, right, strokeWidth = 2f, pathEffect = dash)
                }
            })
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                DiscoverPlateCard(pair.first.item, pair.first.reason, DiscoverShelf.CONNECTIONS, cardWidth, actions)
                DiscoverPlateCard(pair.second.item, pair.second.reason, DiscoverShelf.CONNECTIONS, cardWidth, actions)
            }
        }
    }
}

/** "Your map" (§4.2a): entity bubbles sized by affinity; a tap searches the entity, a long-press mutes it (§6). */
@Composable
internal fun MapShelf(bubbles: List<MapBubble>, actions: DiscoverActions) {
    val haptic = LocalHapticFeedback.current
    val muteLabel = stringResource(R.string.discover_mute_topic)
    FlowRow(
        modifier = Modifier.padding(horizontal = ShelfMargin).fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        bubbles.forEach { bubble ->
            val weight = bubble.weight.coerceIn(0f, 1f)
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f + 0.55f * weight),
                shape = CircleShape,
                modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clip(CircleShape)
                    .combinedClickable(
                        role = Role.Button,
                        onLongClickLabel = muteLabel,
                        onLongClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            actions.onMute(bubble)
                        },
                        onClick = { actions.onEntity(bubble.entity) }
                    )
                    .testTag("discover_map_${bubble.skeletonKey}")
            ) {
                Box(Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).padding(horizontal = (12 + 8 * weight).dp), contentAlignment = Alignment.Center) {
                    Text(bubble.entity, color = MaterialTheme.colorScheme.onSecondaryContainer,
                        fontSize = (13 + 7 * weight).sp, fontWeight = if (weight > 0.6f) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Cold-start helper (§4.6, 1–49 items). */
@Composable
internal fun HowToSaveCard(actions: DiscoverActions, modifier: Modifier = Modifier) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.extraLarge,
        modifier = modifier.padding(horizontal = ShelfMargin).fillMaxWidth().testTag("discover_how_to_save")) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Lightbulb, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.discover_how_to_save_title), style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.semantics { heading() })
            }
            Text(stringResource(R.string.discover_how_to_save_body), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton(onClick = actions.onSaveUrl) { Text(stringResource(R.string.discover_save_url)) }
                TextButton(onClick = actions.onOpenHowTo) { Text(stringResource(R.string.how_to_open)) }
            }
        }
    }
}

internal const val TAGGING_CARD_KEY = "discover_tagging_session"

/** Offers a Tagging Session while AI is ready and enough bookmarks lack keywords (docs/ui_discover.md). */
@Composable
internal fun TaggingSessionCard(count: Int, actions: DiscoverActions, modifier: Modifier = Modifier) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.extraLarge,
        modifier = modifier.padding(horizontal = ShelfMargin).fillMaxWidth().testTag(TAGGING_CARD_KEY)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(pluralStringResource(R.plurals.discover_tagging_card_title, count, count),
                    style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.semantics { heading() })
            }
            Text(stringResource(R.string.discover_tagging_card_body), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            FilledTonalButton(onClick = actions.onStartTagging) { Text(stringResource(R.string.discover_tagging_card_action)) }
        }
    }
}

private val EmptyWallMaxWidth = 400.dp

/** From this width the picture stands next to the text, so that a landscape phone shows both. */
private val EmptyWallTwoPaneWidth = 600.dp

/** 0 items (§4.6): how to save, in a moving picture, and the ways to start. [rowWidth] is the width inside the insets. */
@Composable
internal fun EmptyWall(actions: DiscoverActions, rowWidth: Dp, modifier: Modifier = Modifier) {
    val scene = rememberSaveScene()
    val progress = rememberSceneProgress(scene)
    val picture = Modifier.clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.primaryContainer)
    val content = rowWidth - ShelfMargin * 2
    if (rowWidth >= EmptyWallTwoPaneWidth) {
        val gap = 24.dp
        val pictureWidth = ((content - gap) / 2).coerceAtMost(320.dp)
        Row(modifier.fillMaxWidth().testTag("discover_empty"), Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
            Alignment.CenterVertically) {
            HowToScene(scene, picture.width(pictureWidth), progress)
            val width = (content - gap - pictureWidth).coerceAtMost(EmptyWallMaxWidth)
            Column(Modifier.width(width), horizontalAlignment = Alignment.CenterHorizontally) {
                EmptyWallActions(actions, progress, width)
            }
        }
    } else {
        val width = content.coerceAtMost(EmptyWallMaxWidth)
        Column(modifier.fillMaxWidth().testTag("discover_empty"), horizontalAlignment = Alignment.CenterHorizontally) {
            HowToScene(scene, picture.width(width), progress)
            Column(Modifier.width(width).padding(top = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                EmptyWallActions(actions, progress, width)
            }
        }
    }
}

@Composable
private fun EmptyWallActions(actions: DiscoverActions, progress: SceneProgress, width: Dp) {
    Text(stringResource(R.string.discover_empty_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
    SaveSteps(progress, width, Modifier.padding(top = 16.dp, bottom = 20.dp))
    val save = stringResource(R.string.discover_save_url)
    val move = stringResource(R.string.how_to_browser_title)
    val style = MaterialTheme.typography.titleMedium
    val measurer = rememberTextMeasurer()
    // Apart, not a connected group: joined, a filled and a tonal button read as a switch.
    val gap = 8.dp
    val labelWidth = with(LocalDensity.current) { ((width - gap) / 2 - StartButtonPadding * 2).toPx() }
    if (listOf(save, move).any { measurer.measure(it, style, maxLines = 1).size.width > labelWidth }) {
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            StartButton(save, actions.onSaveUrl, Modifier.fillMaxWidth())
            StartButton(move, actions.onMoveFromBrowser, Modifier.fillMaxWidth(), tonal = true)
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
            StartButton(save, actions.onSaveUrl, Modifier.weight(1f))
            StartButton(move, actions.onMoveFromBrowser, Modifier.weight(1f), tonal = true)
        }
    }
    TextButton(onClick = actions.onOpenHowTo, modifier = Modifier.padding(top = 8.dp).heightIn(min = 56.dp)) {
        Text(stringResource(R.string.how_to_open), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

private val StartButtonPadding = 12.dp

@Composable
private fun StartButton(label: String, onClick: () -> Unit, modifier: Modifier, tonal: Boolean = false) {
    Button(onClick, modifier.heightIn(min = 56.dp),
        colors = if (tonal) ButtonDefaults.filledTonalButtonColors() else ButtonDefaults.buttonColors(),
        contentPadding = PaddingValues(horizontal = StartButtonPadding, vertical = 8.dp)) {
        Text(label, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }
}
