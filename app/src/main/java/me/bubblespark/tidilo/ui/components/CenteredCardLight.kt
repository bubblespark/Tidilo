package me.bubblespark.tidilo.ui.components

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.config.BackgroundMotion
import me.bubblespark.tidilo.config.BackgroundPalette
import me.bubblespark.tidilo.ui.screens.discover.VisibleItem
import me.bubblespark.tidilo.ui.screens.discover.centerItemKey
import me.bubblespark.tidilo.ui.screens.discover.rememberReducedMotion

/** The key of the card nearest the viewport center, among the visible items whose key [isCard] accepts. */
internal fun LazyListState.centerCardKey(isCard: (Any) -> Boolean): Any? = layoutInfo.run {
    centerItemKey(viewportStartOffset, viewportEndOffset,
        visibleItemsInfo.mapNotNull { if (isCard(it.key)) VisibleItem(it.key, it.offset, it.size) else null })
}

/** The key of the card nearest the viewport center, among the visible items whose key [isCard] accepts. */
internal fun LazyGridState.centerCardKey(isCard: (Any) -> Boolean): Any? = layoutInfo.run {
    centerItemKey(viewportStartOffset, viewportEndOffset,
        visibleItemsInfo.mapNotNull { if (isCard(it.key)) VisibleItem(it.key, it.offset.y, it.size.height) else null })
}

/**
 * What a list lights the background with, given the [accent] of its centered card: nothing when the list is
 * [empty], and Unspecified (keep the light shown) while the card is not known yet.
 */
internal fun centeredCardLight(accent: Color?, empty: Boolean): Color =
    if (empty) Color.Transparent else accent ?: Color.Unspecified

/**
 * Publishes the color of the card at [centerKey] for [ownerId], for a moving background in card colors.
 * Otherwise it removes the owner's color: nothing else shows it, and with [reducedMotion] the
 * background does not follow cards, as on Discover. [empty] says that no card is shown.
 *
 * Neighboring cards rarely share a color, so following every card flickers. The light changes only once
 * [isScrolling] has been false for a moment, which also spans the pauses between flicks. [accentOf] is composed
 * for that card, so a color that loads late still arrives.
 */
@Composable
internal fun CenteredCardLight(
    ownerId: String,
    empty: () -> Boolean,
    isScrolling: () -> Boolean,
    centerKey: () -> Any?,
    reducedMotion: Boolean = rememberReducedMotion(),
    accentOf: @Composable (key: Any) -> Color?
) {
    val motion by AppConfig.backgroundMotion.collectAsStateWithLifecycle()
    val palette by AppConfig.backgroundPalette.collectAsStateWithLifecycle()
    val lighting = LocalAmbientLighting.current
    if (motion == BackgroundMotion.NONE || palette != BackgroundPalette.CARDS || reducedMotion) {
        SideEffect(lighting, ownerId) { lighting.removeAmbientColor(ownerId) }
        return
    }
    val currentCenter by rememberUpdatedState(centerKey)
    val currentScrolling by rememberUpdatedState(isScrolling)
    var restingKey by remember { mutableStateOf<Any?>(null) }
    LaunchedEffect(Unit) {
        snapshotFlow { if (currentScrolling()) null else currentCenter() }.collectLatest { center ->
            if (center == null) return@collectLatest
            if (restingKey != null) delay(SETTLE_MILLIS)
            restingKey = center
        }
    }
    val accent = restingKey?.let { resting -> key(resting) { accentOf(resting) } }
    val light = rememberUpdatedState(centeredCardLight(accent, empty()))
    LaunchedEffect(lighting, ownerId) {
        snapshotFlow { if (currentScrolling()) Color.Unspecified else light.value }.collect { color ->
            if (color != Color.Unspecified) lighting.setAmbientColor(ownerId, color)
        }
    }
}

private const val SETTLE_MILLIS = 300L

/** Whether these pages are known to hold no items. */
internal fun LazyPagingItems<*>.isKnownEmpty(): Boolean = itemCount == 0 && loadState.refresh is LoadState.NotLoading

/** The color of [domain]'s icon as its cards show it. The cards fetch the icon; this only follows. */
@Composable
internal fun domainAccent(domain: String?): Color? =
    rememberDomainVisual(domain, allowNetwork = false).value.accentColor.takeIf { it != Color.Unspecified }
