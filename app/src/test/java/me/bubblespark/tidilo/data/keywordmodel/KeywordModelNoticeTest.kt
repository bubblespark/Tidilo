package me.bubblespark.tidilo.data.keywordmodel

import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.data.ImportNotificationMessages
import me.bubblespark.tidilo.data.db.ImportNotificationEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class KeywordModelNoticeTest {
    @get:Rule val folder = TemporaryFolder()

    private val rows = mutableListOf<ImportNotificationEntity>()
    private var announced = 0

    private fun start(wanted: Int, previous: Int? = null, insert: suspend (ImportNotificationEntity) -> Unit = { rows += it }) = runBlocking {
        val store = KeywordModelStore(folder.root, testKeywordModel(wanted), previous?.let { testKeywordModel(it) }) { 1.0 }
        store.cleanUp()
        announceKeywordModelUpdate(store, announced, insert) { announced = it }
    }

    private fun put(name: String) = assertEquals(true, File(folder.root, name).mkdirs())

    @Test fun nothingIsToldWithoutAnotherModelOnThePhone() {
        start(wanted = 1)
        put("download-2")
        start(wanted = 2)
        put("2")
        start(wanted = 2)
        assertEquals(emptyList<ImportNotificationEntity>(), rows)
    }

    @Test fun eachWantedModelIsToldOnce() {
        put("1")
        start(wanted = 2, previous = 1)
        start(wanted = 2, previous = 1)

        assertEquals(listOf(ImportNotificationMessages.KEYWORD_MODEL_UPDATE), rows.map { it.message })
        assertFalse(rows.single().isRead)

        start(wanted = 3, previous = 2)
        start(wanted = 3, previous = 2)
        assertEquals(2, rows.size)
    }

    private fun endOfCheck(confidence: Double, isScreenOpen: Boolean) = runBlocking {
        put("download-1")
        val store = KeywordModelStore(folder.root, testKeywordModel(1), null) { confidence }
        assertEquals(true, store.install())
        announceKeywordModelDecision(store, isScreenOpen) { rows += it }
        store.delete()
    }

    @Test fun aDecisionIsToldOnlyWhileTheScreenIsClosed() {
        endOfCheck(confidence = 0.9, isScreenOpen = false)
        endOfCheck(confidence = 0.5, isScreenOpen = true)
        assertEquals(emptyList<ImportNotificationEntity>(), rows)

        endOfCheck(confidence = 0.5, isScreenOpen = false)

        val row = rows.single()
        assertEquals(ImportNotificationMessages.KEYWORD_MODEL_DECISION, row.message)
        assertEquals("", row.url)
        assertFalse(row.isRead)
    }

    @Test fun aNoticeThatWasNotStoredIsToldAtTheNextStart() {
        put("1")
        assertThrows(IOException::class.java) { start(wanted = 2, previous = 1) { throw IOException() } }

        start(wanted = 2, previous = 1)

        assertEquals(1, rows.size)
    }
}
