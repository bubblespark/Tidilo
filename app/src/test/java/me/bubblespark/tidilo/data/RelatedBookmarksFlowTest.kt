package me.bubblespark.tidilo.data

import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.EntityKeyFrequency
import me.bubblespark.tidilo.data.db.RelatedBookmarkDao
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RelatedBookmarksFlowTest {
    private fun row(id: String) = BookmarkEntity(id, id, "https://site.example/$id", "", entities = listOf("Kotlin"), createdAt = 1, updatedAt = 1)

    @Test fun aFailedLoadGivesNoneAndTheNextChangeLoadsAgain() = runTest {
        val changes = MutableSharedFlow<Int>(replay = 1)
        var failing = true
        val related = object : RelatedBookmarkDao {
            override fun observeChanges() = changes
            override suspend fun keyFrequencies(keys: List<String>) = keys.map { EntityKeyFrequency(it, 1) }
            override suspend fun ranked(query: SupportSQLiteQuery): List<BookmarkEntity> = error("no key can score")
            override suspend fun sameDomain(domain: String, excludeId: String, showPrivate: Boolean, limit: Int) =
                if (failing) throw IllegalStateException("database is locked") else listOf(row("b"))
        }
        val bookmarks = object : StubBookmarkDao() {
            override suspend fun getBookmarkById(id: String) = row(id)
        }
        val repositoryScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val repository = BookmarkRepository(fakeAppDatabase(bookmarks, relatedBookmarkDao = related),
                transactionRunner = directTransactionRunner(), repositoryScope = repositoryScope)
            changes.emit(0)
            val seen = mutableListOf<List<String>>()
            backgroundScope.launch(StandardTestDispatcher(testScheduler)) {
                repository.observeRelated("a", showPrivate = true).collect { rows -> seen += rows.map { it.item.id } }
            }
            runCurrent()
            assertEquals(listOf(emptyList<String>()), seen)
            failing = false
            changes.emit(0)
            advanceTimeBy(301)
            assertEquals(listOf(emptyList(), listOf("b")), seen)
        } finally {
            repositoryScope.cancel()
        }
    }

    @Test fun firstRelatedLoadIsImmediateAndABurstLoadsOnce() = runTest {
        val changes = MutableSharedFlow<Int>(replay = 1)
        var siteRows = listOf(row("b"))
        var loads = 0
        var frequencyReads = 0
        val related = object : RelatedBookmarkDao {
            override fun observeChanges() = changes
            override suspend fun keyFrequencies(keys: List<String>) = keys.map { EntityKeyFrequency(it, 1) }.also { frequencyReads++ }
            override suspend fun ranked(query: SupportSQLiteQuery): List<BookmarkEntity> = error("no key can score")
            override suspend fun sameDomain(domain: String, excludeId: String, showPrivate: Boolean, limit: Int) = siteRows.also { loads++ }
        }
        val bookmarks = object : StubBookmarkDao() {
            override suspend fun getBookmarkById(id: String) = row(id)
        }
        val repositoryScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val repository = BookmarkRepository(fakeAppDatabase(bookmarks, relatedBookmarkDao = related),
                transactionRunner = directTransactionRunner(), repositoryScope = repositoryScope)
            changes.emit(0)
            val seen = mutableListOf<List<String>>()
            backgroundScope.launch(StandardTestDispatcher(testScheduler)) {
                repository.observeRelated("a", showPrivate = true).collect { rows -> seen += rows.map { it.item.id } }
            }
            runCurrent()
            assertEquals("no wait for the first load", listOf(listOf("b")), seen)

            siteRows = listOf(row("c"), row("b"))
            repeat(3) { changes.emit(0); advanceTimeBy(100) }
            assertEquals(1, loads)
            advanceTimeBy(301)
            assertEquals(2, loads)
            assertEquals("frequencies wait for the burst too", 2, frequencyReads)
            assertEquals(listOf(listOf("b"), listOf("c", "b")), seen)

            changes.emit(0)
            advanceTimeBy(301)
            assertEquals("an unchanged result is not emitted again", 2, seen.size)
        } finally {
            repositoryScope.cancel()
        }
    }
}
