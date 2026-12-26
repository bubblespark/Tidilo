package me.bubblespark.tidilo.ui.screens.tagging

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import java.io.IOException
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.InMemoryLibrary
import me.bubblespark.tidilo.data.TaggingSessionRepository
import me.bubblespark.tidilo.data.TaggingSkipStore
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.touchNode
import me.bubblespark.tidilo.parser.PageTagSource
import me.bubblespark.tidilo.parser.PreparedArticle
import me.bubblespark.tidilo.parser.StandardClassification
import me.bubblespark.tidilo.parser.WebArticle
import me.bubblespark.tidilo.service.InferenceOutcome
import me.bubblespark.tidilo.service.SessionModel
import me.bubblespark.tidilo.service.TaggingFeatures
import me.bubblespark.tidilo.service.TaggingPrompt
import me.bubblespark.tidilo.service.TaggingProposal
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** A Tagging Session over a Library in memory. Only the page and the AI model are fakes. */
class TaggingSessionScreenTest {
    @get:Rule val composeRule = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun press(label: String) =
        composeRule.touchNode((hasText(label) or hasContentDescription(label)) and hasClickAction() and isEnabled())

    private fun press(label: Int) = press(context.getString(label))

    @Test fun sessionStoresOnlyWhatWasAccepted(): Unit = InMemoryLibrary(context).use { library ->
        val before = listOf("unreadable", "accepted", "skipped").mapIndexed { index, id ->
            BookmarkEntity(id, "Title $id", "https://site.invalid/$id", "Summary", createdAt = index + 1L, updatedAt = 1)
        }
        val dao = library.db.bookmarkDao()
        runBlocking {
            library.awaitReady()
            dao.insertAll(before)
        }
        val repository = TaggingSessionRepository(library.db.taggingSessionDao(), TaggingSkipStore(emptyMap(), null), library.repository,
            library.db.entityMergeDao()::allAliases)
        val model = TaggingSessionViewModel(Source(repository))
        var left = false
        composeRule.setContent {
            TidiloTheme(dynamicColor = false, blurEnabled = false) {
                TaggingSessionScreen(onNavigateBack = { left = true }, viewModel = model)
            }
        }

        press(R.string.tagging_next)

        press("Declined")
        press(context.getString(R.string.tagging_axis_change, context.getString(R.string.category_tool), context.getString(R.string.tagging_axis_not_set)))
        press("PageTag, ${context.getString(R.string.tagging_from_page)}")
        press(R.string.tagging_accept)

        press(R.string.tagging_skip)

        press(R.string.tagging_done)
        composeRule.runOnIdle { assertEquals(true, left) }
        runBlocking {
            val (unreadable, accepted, skipped) = before.map { requireNotNull(dao.getBookmarkById(it.id)) }
            assertEquals(listOf("Suggested", "PageTag"), accepted.entities)
            assertEquals(before[1].category to "Tech", accepted.category to accepted.subcategory)
            assertEquals(listOf(before[0], before[2]), listOf(unreadable, skipped))
            assertEquals(listOf("unreadable"), repository.queue(showPrivate = true).map { it.id })
        }
    }

    private class Source(private val repository: TaggingSessionRepository) : TaggingSessionSource {
        private val model = object : SessionModel {
            override val features = TaggingFeatures(structuredOutput = false, prefixCaching = false)
            override suspend fun propose(prompt: TaggingPrompt) =
                InferenceOutcome.Proposed(TaggingProposal(listOf("Suggested", "Declined"), "Tool", "Tech"), parsed = true)
            override fun close() = Unit
        }

        override suspend fun start() = SessionStart(model, repository.queue(showPrivate = true), repository.vocabulary(showPrivate = true))

        override suspend fun fetch(url: String): WebArticle {
            if (url.endsWith("unreadable")) throw IOException("offline")
            return WebArticle(PreparedArticle(url, "Page", "Site", "About Suggested and Declined", "", null, false),
                StandardClassification(), listOf(PageTagSource("PageTag", delimited = false)), null, null, null)
        }

        override suspend fun accept(id: String, entities: List<String>, category: String?, subcategory: String?) =
            repository.accept(id, entities, category, subcategory)

        override fun skip(id: String) = repository.skip(id)
    }
}
