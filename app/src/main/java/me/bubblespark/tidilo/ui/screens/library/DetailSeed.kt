package me.bubblespark.tidilo.ui.screens.library

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The bookmark a card showed when it opened Detail, so Detail draws its content from the first frame
 * instead of an empty loading page while Room loads the row. Display only: Room replaces it on its first
 * emission, and Detail neither edits nor records engagement for a seeded bookmark.
 *
 * One slot, written and read on the main thread. [take] hands the seed to one Detail and clears it, so a
 * later open of the same id (deep link, recreation) loads from Room as before.
 */
class DetailSeed {
    private var item: BookmarkItem? = null

    fun put(item: BookmarkItem) {
        this.item = item
    }

    /** The seed for [id], or null when the last opened item was another one. Clears the slot either way. */
    fun take(id: String): BookmarkItem? = item.also { item = null }?.takeIf { it.id == id }
}

/** The [DetailSeed] that card taps write before opening Detail; null where no Detail can open. */
internal val LocalDetailSeed = staticCompositionLocalOf<DetailSeed?> { null }
