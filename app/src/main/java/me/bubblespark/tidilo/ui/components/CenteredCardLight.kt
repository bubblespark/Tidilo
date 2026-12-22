package me.bubblespark.tidilo.ui.components

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
 * What a list of [count] cards lights the background with, given the [accent] of its centered card: nothing when
 * the list is known to be empty, and Unspecified (keep the light shown) while the card is not known yet.
 */
internal fun centeredCardLight(accent: Color?, count: Int, loaded: Boolean): Color =
    if (count == 0 && loaded) Color.Transparent else accent ?: Color.Unspecified

/**
 * Publishes the domain color of the card at [centerKey] for [ownerId], for a moving background in card colors.
 * Does nothing otherwise: these lists have no light of their own. Reduced motion turns it off, as on Discover.
 *
 * Neighboring rows rarely share a color, so following every card flickers. The light changes only once
 * [isScrolling] has been false for a moment, which also spans the pauses between flicks.
 */
@Composable
internal fun <T : Any> CenteredCardLight(
    ownerId: String,
    items: LazyPagingItems<T>,
    isScrolling: () -> Boolean,
    centerKey: () -> Any?,
    keyOf: (T) -> Any,
    domainOf: (T) -> String?
) {
    val motion by AppConfig.backgroundMotion.collectAsStateWithLifecycle()
    val palette by AppConfig.backgroundPalette.collectAsStateWithLifecycle()
    if (motion == BackgroundMotion.NONE || palette != BackgroundPalette.CARDS || rememberReducedMotion()) return
    val source = LocalCacheVisualSource.current
    val currentCenter by rememberUpdatedState(centerKey)
    val currentScrolling by rememberUpdatedState(isScrolling)
    val lighting = LocalAmbientLighting.current
    val light = remember(source, items) {
        val centered = derivedStateOf { currentCenter() }
        derivedStateOf {
            val item = centered.value?.let { key -> items.itemSnapshotList.firstOrNull { it != null && keyOf(it) == key } }
            centeredCardLight(
                accent = item?.let(domainOf)?.let(source::resolveInstantDomainAccentColor),
                count = items.itemCount,
                loaded = items.loadState.refresh is LoadState.NotLoading
            )
        }
    }
    LaunchedEffect(lighting, ownerId, light) {
        snapshotFlow { if (currentScrolling()) Color.Unspecified else light.value }.collectLatest { color ->
            if (color == Color.Unspecified) return@collectLatest
            if (lighting.colorOf(ownerId) != null) delay(SETTLE_MILLIS)
            lighting.setAmbientColor(ownerId, color)
        }
    }
}

private const val SETTLE_MILLIS = 300L
