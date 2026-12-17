package me.bubblespark.tidilo.data.backup

/**
 * [collections]: folders become collections. [reassign]: bookmarks already in the library also join them.
 * [fetchDetails]: added bookmarks wait for their page details in the background.
 */
data class BrowserBookmarkOptions(
    val collections: Boolean = true,
    val reassign: Boolean = false,
    val fetchDetails: Boolean = true
) : TransferOptions

/**
 * A checked browser bookmark file. [folders] counts the collections its folders would make; 0 hides the folder choice.
 * [reassignable] counts the bookmarks already in the library that [BrowserBookmarkOptions.reassign] would add to one.
 */
data class BrowserBookmarkPreview(
    override val bookmarks: Int,
    val folders: Int,
    val newBookmarks: Int,
    val existingBookmarks: Int,
    val reassignable: Int,
    val problems: Int
) : TransferPreview

/** [collections] were created or gained bookmarks. [fetchingDetails]: added bookmarks wait for their page details. */
data class BrowserBookmarkResult(
    val added: Int,
    val existing: Int,
    val collections: List<RestoredCollection>,
    val problems: List<RestoreProblem>,
    val fetchingDetails: Boolean
) : TransferResult {
    override val hasChanges: Boolean get() = added > 0 || collections.isNotEmpty()
}
