package me.bubblespark.tidilo.data.backup

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.data.ModelName
import me.bubblespark.tidilo.data.PublishedDate
import me.bubblespark.tidilo.data.PublishedSource
import me.bubblespark.tidilo.data.db.TaggingState
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BackupFileReaderTest {
    private val file = File.createTempFile("reader", ".json", InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
    private val bookmarks = mutableListOf<BackupBookmark>()

    @After fun tearDown() { file.delete() }

    private fun read(text: String): BackupContents {
        file.writeText(text)
        bookmarks.clear()
        return runBlocking { BackupFileReader(clock = { 900 }).read(file) { bookmarks += it } }
    }

    private fun failure(text: String): RestoreFailure? = try {
        read(text)
        null
    } catch (e: BackupFormatException) {
        e.reason
    }

    private fun backup(vararg sections: String, bookmarks: String = "", header: String = """"format": "tidilo-backup", "version": 1""") =
        "{" + (listOf(header, """"bookmarks": [$bookmarks]""") + sections).joinToString() + "}"

    @Test fun damagedFilesAreRefused() {
        val valid = backup(bookmarks = """{"url": "https://a.example", "title": "A", "isPrivate": false}""")
        assertNull(failure(valid))
        val damaged = listOf("", "plain text", "[]", "null", valid.take(valid.length / 2), valid.dropLast(1), "$valid x", valid + valid,
            backup(header = """"format": "other", "version": 1"""), backup(header = """"format": "tidilo-backup""""),
            backup(header = """"format": "tidilo-backup", "version": "1""""), backup(header = """"format": "tidilo-backup", "version": 0"""),
            """{"format": "tidilo-backup", "version": 1}""", """{"format": "tidilo-backup", "version": 1, "bookmarks": {}}""",
            backup(""""feeds": 3"""))
        for (text in damaged) assertEquals(text, RestoreFailure.DAMAGED, failure(text))
    }

    @Test fun newerVersionIsRecognizedBeforeItsItemsAreRead() {
        assertEquals(RestoreFailure.NEWER, failure("""{"bookmarks": 1, "format": "tidilo-backup", "version": 2}"""))
    }

    @Test fun sectionOrderUnknownKeysAndMissingOptionalValuesDoNotMatter() {
        val contents = read("""{
            "future": {"a": [1, {"b": 2}]},
            "topicMutes": [{"axis": 2, "key": "Tech"}, {"axis": 77, "key": "x"}],
            "dismissals": [{"firstKey": "b", "secondKey": "a"}],
            "domains": [{"domain": " A.example ", "isPrivate": true}],
            "feeds": [{"id": "f", "url": "https://a.example/rss", "future": 1}],
            "collections": [{"id": "c", "title": "C"}],
            "bookmarks": [{"url": "https://a.example/1", "title": "", "isPrivate": false, "future": [[]]}],
            "version": 1, "exportedAt": 500, "format": "tidilo-backup"}""")
        assertEquals(emptyList<RestoreProblem>(), contents.problems)
        assertEquals(500L, contents.exportedAt)
        with(bookmarks.single()) {
            assertTrue(entity.id.isNotBlank())
            assertEquals(listOf(500L, 500L), listOf(entity.createdAt, entity.updatedAt))
            assertEquals("", entity.note)
            assertNull(entity.category)
            assertNull(suppression)
            assertNull(taggingState)
            assertEquals(emptyList<ModelName>(), modelCandidates)
        }
        with(contents.feeds.single()) {
            assertEquals("https://a.example/rss", title)
            assertTrue(enabled && !deleted)
        }
        assertEquals("a.example", contents.domains.single().domain)
        assertEquals(listOf("a", "b", "USER"), contents.dismissals.single().let { listOf(it.firstKey, it.secondKey, it.reason) })
        assertEquals(listOf("Tech"), contents.mutes.map { it.key })
        with(contents.collections.single()) { assertEquals(listOf<Any?>(null, 0, 500L, null), listOf<Any?>(presetIconId, colorIndex, createdAt, pinnedAt)) }
    }

    @Test fun badOptionalValuesCostOnlyThemselves() {
        val contents = read(backup(
            """"collections": [{"id": "c", "title": "C", "presetIconId": "rocket", "colorIndex": 8, "createdAt": "x", "pinnedAt": "x"},
                {"id": "p", "title": "P", "pinnedAt": 7}]""",
            bookmarks = """{"id": 5, "url": "https://a.example/1", "title": "A", "isPrivate": false, "category": "Future", "subcategory": "None",
                "note": 3, "createdAt": 1.5, "entities": ["Kotlin", 4, null], "suppression": 3,
                "taggingState": "FUTURE",
                "modelCandidates": [{"value": "Ok", "percentage": 1}, {"value": "Zero", "percentage": 0}, {"value": "High", "percentage": 1.01},
                    {"value": "Neg", "percentage": -0.1}, {"value": "Inf", "percentage": 1e309}, {"value": "Str", "percentage": "0.8"},
                    {"value": "   ", "percentage": 0.8}, {"percentage": 0.8}, 42],
                "events": [{"type": 99, "surface": 1, "at": 1}, {"type": 2, "surface": 99, "at": 2}, {"type": 2}, 7]}"""))
        assertEquals(emptyList<RestoreProblem>(), contents.problems)
        with(bookmarks.single()) {
            assertNull(entity.category)
            assertEquals("None", entity.subcategory)
            assertEquals("", entity.note)
            assertEquals(900L, entity.createdAt)
            assertEquals(listOf("Kotlin"), entity.entities)
            assertNull(suppression)
            assertNull(taggingState)
            assertEquals(listOf(ModelName("Ok", 1.0), ModelName("Zero", 0.0)), modelCandidates)
            assertEquals(listOf(Triple(2, 0, 2L)), events.map { Triple(it.type, it.surface, it.at) })
        }
        with(contents.collections.first()) { assertEquals(listOf("folder", 0, 900L, null), listOf(presetIconId, colorIndex, createdAt, pinnedAt)) }
        assertEquals(7L, contents.collections.last().pinnedAt)
    }

    @Test fun taggingStateAndModelCandidatesAreRead() {
        val contents = read(backup(bookmarks = """
            {"url": "https://a.example/1", "title": "A", "isPrivate": false, "taggingState": "CHECKED",
             "modelCandidates": [{"value": "Acme", "percentage": 0.825}, {"value": "Beta", "percentage": 0.55}]},
            {"url": "https://a.example/2", "title": "B", "isPrivate": false, "taggingState": "WAITING", "modelCandidates": []},
            {"url": "https://a.example/3", "title": "C", "isPrivate": false, "taggingState": "LEFT_OVER"},
            {"url": "https://a.example/4", "title": "D", "isPrivate": false, "taggingState": null}"""))
        assertEquals(emptyList<RestoreProblem>(), contents.problems)
        assertEquals(listOf(TaggingState.CHECKED, TaggingState.LEFT_OVER, TaggingState.LEFT_OVER, null), bookmarks.map { it.taggingState })
        assertEquals(listOf(ModelName("Acme", 0.825), ModelName("Beta", 0.55)), bookmarks[0].modelCandidates)
        assertEquals(emptyList<ModelName>(), bookmarks[1].modelCandidates)
    }

    @Test fun publicationDatesAreReadAndOlderFilesKeepTheFeedDate() {
        for ((stored, expected) in listOf(
            """"published": {"at": 5, "dateOnly": true, "source": "PAGE"}""" to PublishedDate(5, true, PublishedSource.PAGE),
            """"published": {"at": 5, "dateOnly": false, "source": "FEED"}""" to PublishedDate(5, false, PublishedSource.FEED),
            """"published": {"at": 5, "source": "TEXT"}""" to PublishedDate(5, false, PublishedSource.TEXT),
            """"rssPublishedAt": 7""" to PublishedDate(7, false, PublishedSource.FEED),
            """"published": {"at": 5, "source": "FUTURE"}""" to null,
            """"published": 5""" to null,
            """"published": null""" to null
        )) {
            val contents = read(backup(bookmarks = """{"url": "https://a.example", "title": "A", "isPrivate": false, $stored}"""))
            assertEquals(stored, emptyList<RestoreProblem>(), contents.problems)
            assertEquals(stored, expected, bookmarks.single().entity.published)
        }
    }

    @Test fun unreadableItemsAreNamedAndExplained() {
        val deep = "[".repeat(10_000) + "]".repeat(10_000)
        val contents = read(backup(
            """"collections": [{"id": "c"}, {"title": "Named"}]""",
            """"feeds": [{"id": "f", "title": "Feed", "url": "ftp://x"}, {"url": "https://Site.example/rss"}]""",
            """"domains": [{"domain": "d.example"}, {"isPrivate": false}]""",
            """"aliases": [{"fromKey": "a", "fromValue": "A", "fromPrivateOnly": false, "toKey": "b", "toValue": "other"}, {"fromValue": "B"}]""",
            """"dismissals": [{"firstKey": "a"}]""", """"topicMutes": [{"key": "k"}]""",
            bookmarks = """{"title": "No address", "isPrivate": false}, {"url": "javascript:alert(1)", "isPrivate": true}, 42,
                {"url": "https://a.example/1", "title": $deep, "isPrivate": false}, {"url": "https://a.example/2", "title": "T", "isPrivate": "no"}"""))
        assertEquals(emptyList<BackupBookmark>(), bookmarks)
        assertEquals(listOf(
            "BOOKMARK 1 No address NO_URL false", "BOOKMARK 2 javascript:alert(1) INVALID_URL true", "BOOKMARK 3 null NO_URL true",
            "BOOKMARK 4 https://a.example/1 NO_TITLE false", "BOOKMARK 5 T NO_PRIVATE_STATE true",
            "COLLECTION 1 null NO_TITLE false", "COLLECTION 2 Named INCOMPLETE false",
            "FEED 1 Feed INVALID_URL true", "FEED 2 https://Site.example/rss INCOMPLETE false",
            "DOMAIN 1 d.example NO_PRIVATE_STATE true", "DOMAIN 2 null INCOMPLETE false",
            "ALIAS 1 A INCOMPLETE false", "ALIAS 2 B NO_PRIVATE_STATE true",
            "DISMISSAL 1 a INCOMPLETE true", "MUTE 1 k INCOMPLETE true"
        ), contents.problems.map { "${it.kind} ${it.position} ${it.name} ${it.reason} ${it.isPrivate}" })
        assertEquals(listOf("site.example"), contents.problems.first { it.name == "https://Site.example/rss" }.domains)
        assertEquals(null, contents.problems.first { it.kind == RestoreItemKind.BOOKMARK && it.position == 1 }.url)
        assertEquals("https://a.example/2", contents.problems.first { it.kind == RestoreItemKind.BOOKMARK && it.position == 5 }.url)
        assertEquals("ftp://x", contents.problems.first { it.kind == RestoreItemKind.FEED && it.position == 1 }.url)
    }

    @Test fun includesPrivateHeaderAndProblemUrlsFollowRules() {
        assertEquals(false, read(backup(header = """"format": "tidilo-backup", "version": 1, "includesPrivate": false""")).includesPrivate)
        assertEquals(true, read(backup(header = """"format": "tidilo-backup", "version": 1, "includesPrivate": true""")).includesPrivate)
        assertEquals(true, read(backup(header = """"format": "tidilo-backup", "version": 1""")).includesPrivate)
        assertEquals(true, read(backup(header = """"format": "tidilo-backup", "version": 1, "includesPrivate": "no"""")).includesPrivate)

        val longUrl = "https://a.example/" + "x".repeat(3000)
        val titlelessLongUrl = "https://a.example/" + "y".repeat(250)
        val problems = read(backup(bookmarks = """{"title": "Blank", "url": "   ", "isPrivate": false}, {"title": "Long", "url": "$longUrl"}, {"url": "$titlelessLongUrl", "isPrivate": false}""")).problems
        assertNull(problems[0].url)
        assertEquals(2048, problems[1].url?.length)
        assertEquals(titlelessLongUrl, problems[2].name)
        assertNull(problems[2].url)
    }

    @Test fun everyUrlTheAppCouldSaveIsAccepted() {
        fun item(url: String) = JSONObject(mapOf("url" to url, "title" to "T", "isPrivate" to false)).toString()
        val accepted = listOf("HTTPS://A.example", "http://a.example/x|y", "https://my_host.example/", "https://例え.jp/記事?q=a b", "http://localhost:80/#x", "https://user:pw@a.example:8443/x", "https://[::1]:80/x", "https://a.example/@b:c")
        read(backup(bookmarks = accepted.joinToString(transform = ::item)))
        assertEquals(accepted, bookmarks.map { it.entity.url })
        val contents = read(backup(bookmarks = listOf("https://", "https:///x", "https://:80/x", "https://user@/x", "https://user@:80", "ftp://a.example", "a.example", "content://x").joinToString(transform = ::item)))
        assertEquals(List(8) { RestoreProblemReason.INVALID_URL }, contents.problems.map { it.reason })
        val feeds = read(backup(""""feeds": [{"id": "f", "url": "https://:80/rss"}]""")).problems
        assertEquals(listOf(RestoreProblemReason.INVALID_URL), feeds.map { it.reason })
    }

    @Test fun exceptionsOfTheCallerAreNotMistakenForADamagedFile() {
        file.writeText(backup(bookmarks = """{"url": "https://a.example", "title": "A", "isPrivate": false}"""))
        try {
            runBlocking { BackupFileReader().read(file) { throw IllegalStateException("database") } }
            fail("Expected the exception of the caller")
        } catch (e: IllegalStateException) {
            assertEquals("database", e.message)
        }
    }
}
