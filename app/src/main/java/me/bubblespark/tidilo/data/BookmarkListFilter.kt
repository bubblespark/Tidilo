package me.bubblespark.tidilo.data

/** Which bookmarks a Library list or Search shows; equal filters mean the same list. */
data class BookmarkListFilter(
    val showPrivate: Boolean,
    val source: BookmarkSource = BookmarkSource.ALL,
    val query: String = "",
    val domain: String? = null,
    val rssFeedId: String? = null,
    val collectionId: String? = null
)
