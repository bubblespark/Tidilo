package me.bubblespark.tidilo.ui.screens.library

import kotlinx.coroutines.flow.Flow
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.data.BookmarkListFilter
import me.bubblespark.tidilo.data.BookmarkRepository
import me.bubblespark.tidilo.data.CollectionDraft
import me.bubblespark.tidilo.data.CollectionRepository
import me.bubblespark.tidilo.data.LikeChange
import me.bubblespark.tidilo.data.MembershipChange
import me.bubblespark.tidilo.data.db.CollectionWithCount
import me.bubblespark.tidilo.data.db.SelectedRow
import me.bubblespark.tidilo.data.engagement.EngagementSurface

/** The reads and writes of a selection; every event is recorded as [EngagementSurface.LIBRARY_SELECTION]. */
internal interface SelectionStore {
    suspend fun listIds(filter: BookmarkListFilter): List<String>
    fun observeSelected(filter: BookmarkListFilter, ids: Set<String>): Flow<List<SelectedRow>>
    suspend fun setLiked(ids: Set<String>, liked: Boolean): LikeChange
    suspend fun undoLiked(change: LikeChange)
    suspend fun setPrivate(ids: Collection<String>, isPrivate: Boolean): List<String>
    suspend fun moveAllToTrash(ids: Set<String>)
    suspend fun deletePermanently(ids: Set<String>)
    fun observeCollections(): Flow<List<CollectionWithCount>>
    fun observeMemberships(ids: Set<String>): Flow<Map<String, Boolean>>
    suspend fun setMembership(ids: Set<String>, collectionId: String, member: Boolean): MembershipChange?
    suspend fun createAndAssign(id: String, draft: CollectionDraft, ids: Set<String>): MembershipChange?
    suspend fun undoMemberships(change: MembershipChange)
}

internal class RepositorySelectionStore(
    private val bookmarks: BookmarkRepository,
    private val collections: CollectionRepository
) : SelectionStore {
    private val surface = EngagementSurface.LIBRARY_SELECTION

    override suspend fun listIds(filter: BookmarkListFilter) = bookmarks.listIds(filter)
    override fun observeSelected(filter: BookmarkListFilter, ids: Set<String>) = bookmarks.observeSelected(filter, ids)
    override suspend fun setLiked(ids: Set<String>, liked: Boolean) = bookmarks.setLiked(ids, liked, surface)
    override suspend fun undoLiked(change: LikeChange) = bookmarks.undoLiked(change)
    override suspend fun setPrivate(ids: Collection<String>, isPrivate: Boolean) = bookmarks.setPrivate(ids, isPrivate)
    override suspend fun moveAllToTrash(ids: Set<String>) = bookmarks.moveAllToTrash(ids)
    override suspend fun deletePermanently(ids: Set<String>) = bookmarks.deletePermanently(ids)
    override fun observeCollections() = collections.observeCollections(AppConfig.isPrivateContentVisible.value)
    override fun observeMemberships(ids: Set<String>) = collections.observeMemberships(ids)
    override suspend fun setMembership(ids: Set<String>, collectionId: String, member: Boolean) =
        collections.setMembership(ids, collectionId, member, surface)
    override suspend fun createAndAssign(id: String, draft: CollectionDraft, ids: Set<String>) =
        collections.createAndAssign(id, draft, ids, System.currentTimeMillis(), surface)
    override suspend fun undoMemberships(change: MembershipChange) = collections.undoMemberships(change)
}
