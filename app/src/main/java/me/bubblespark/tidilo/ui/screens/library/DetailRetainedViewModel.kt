package me.bubblespark.tidilo.ui.screens.library

import androidx.lifecycle.ViewModel
import me.bubblespark.tidilo.data.RelatedBookmark

/**
 * What a Detail last showed, kept while its back stack entry lives. Returning to it draws this content until Room
 * emits, so the page keeps its height and the saved scroll positions still fit. Display only, like [DetailSeed].
 */
internal class DetailRetainedViewModel : ViewModel() {
    var bookmark: BookmarkItem? = null
    var related: List<RelatedBookmark> = emptyList()
}
