package me.bubblespark.tidilo.parser

import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class OpmlParserTest {
    private fun parse(xml: String) = OpmlParser.parse(ByteArrayInputStream(xml.toByteArray()))
    private fun parse(bytes: ByteArray) = OpmlParser.parse(ByteArrayInputStream(bytes))
    private fun fixture(name: String) = javaClass.getResourceAsStream("/opml/$name")!!.use { OpmlParser.parse(it) }
    private fun opml(body: String) = """<?xml version="1.0"?><opml version="2.0"><head/><body>$body</body></opml>"""

    private fun assertReason(reason: OpmlFormatException.Reason, block: () -> Unit) {
        try {
            block()
            fail("Expected $reason")
        } catch (e: OpmlFormatException) {
            assertEquals(reason, e.reason)
        }
    }

    @Test fun readerExports_areRead() {
        assertEquals(listOf("https://tech.example.com/feed", "https://dev.example.org/rss.xml", "https://news.example.net/atom.xml"),
            fixture("feedly.opml").map { it.url })
        assertEquals(listOf("https://blog.example.com/feed/", "https://podcast.example.com/feed.xml"),
            fixture("inoreader.opml").map { it.url })
        assertEquals(listOf("https://daily.example.com/feed.json", "https://notes.example.org/index.xml"),
            fixture("netnewswire.opml").map { it.url })
        val thunderbird = fixture("thunderbird.opml")
        assertEquals(listOf("https://project.example.com/rss", "https://weekly.example.net/feed"), thunderbird.map { it.url })
        assertEquals("Example Project", thunderbird.first().title)
    }

    @Test fun nestedFolders_areFlattened() {
        val feeds = parse(opml("""<outline text="A"><outline text="B"><outline text="C">
            <outline xmlUrl="https://example.com/1"/></outline></outline>
            <outline xmlUrl="https://example.com/2"/></outline><outline xmlUrl="https://example.com/3"/>"""))
        assertEquals(listOf("https://example.com/1", "https://example.com/2", "https://example.com/3"), feeds.map { it.url })
    }

    @Test fun outlineWithXmlUrlAndChildren_isFeedAndFolder() {
        val feeds = parse(opml("""<outline text="Parent" xmlUrl="https://example.com/parent">
            <outline text="Child" xmlUrl="https://example.com/child"/></outline>"""))
        assertEquals(listOf("https://example.com/parent", "https://example.com/child"), feeds.map { it.url })
    }

    @Test fun lowercaseXmlurl_isRead() {
        assertEquals(listOf("https://example.com/a"), parse(opml("""<outline xmlurl="https://example.com/a"/>""")).map { it.url })
    }

    @Test fun titleFallsBack() {
        val feeds = parse(opml("""<outline title="Title" text="Text" xmlUrl="https://example.com/1"/>
            <outline text="Only text" xmlUrl="https://example.com/2"/><outline xmlUrl="https://example.com/3"/>"""))
        assertEquals(listOf("Title", "Only text", "https://example.com/3"), feeds.map { it.title })
    }

    @Test fun utf8Bom_andDeclaredEncoding() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            opml("""<outline title="日本語" xmlUrl="https://example.com/a"/>""").toByteArray(Charsets.UTF_8)
        assertEquals("日本語", parse(bom).single().title)
        val latin1 = """<?xml version="1.0" encoding="ISO-8859-1"?><opml version="2.0"><head/><body>
            <outline title="Café" xmlUrl="https://example.com/a"/></body></opml>""".toByteArray(Charsets.ISO_8859_1)
        assertEquals("Café", parse(latin1).single().title)
    }

    @Test fun duplicateUrls_keepFirst() {
        val feeds = parse(opml("""<outline title="First" xmlUrl="https://example.com/a"/>
            <outline title="Second" xmlUrl="https://example.com/a#x"/><outline title="Third" xmlUrl="https://example.com/a"/>"""))
        assertEquals(1, feeds.size)
        assertEquals("First", feeds.single().title)
    }

    @Test fun invalidUrls_areKeptAsInvalid() {
        val feeds = parse(opml("""<outline xmlUrl="ftp://example.com/a"/><outline xmlUrl="https://user:pw@example.com/a"/>
            <outline xmlUrl="not a url"/><outline xmlUrl=""/><outline xmlUrl="https://example.com/ok"/>"""))
        assertEquals(5, feeds.size)
        feeds.take(4).forEach { assertNull(it.url) }
        assertEquals("https://example.com/ok", feeds.last().url)
    }

    @Test fun notOpml_throws() {
        assertReason(OpmlFormatException.Reason.NOT_OPML) { parse("""<rss><channel/></rss>""") }
        assertReason(OpmlFormatException.Reason.NOT_OPML) { parse("""<opml version="2.0"><head/></opml>""") }
        assertReason(OpmlFormatException.Reason.NOT_OPML) {
            parse("""<opml version="2.0"><head/><body><outline xmlUrl="https://example.com/a"/>""")
        }
    }

    @Test fun noXmlUrl_throws() {
        assertReason(OpmlFormatException.Reason.NO_FEEDS) {
            parse(opml("""<outline text="Folder"><outline text="Link" htmlUrl="https://example.com/"/></outline>"""))
        }
    }

    @Test fun doctypeWithExternalEntity_isRejectedUnresolved() {
        val xml = """<?xml version="1.0"?><!DOCTYPE opml [<!ENTITY x SYSTEM "file:///etc/hosts">]>
            <opml version="2.0"><head/><body><outline title="A &x; B" xmlUrl="https://example.com/a"/></body></opml>"""
        assertReason(OpmlFormatException.Reason.NOT_OPML) { parse(xml) }
    }

    @Test fun doctypeInUtf16WithoutBom_isRejectedWithoutOpeningEntities() {
        val missing = java.io.File(System.getProperty("java.io.tmpdir"), "opml-entity-${System.nanoTime()}.txt")
        val xml = """<?xml version="1.0" encoding="UTF-16"?><!DOCTYPE opml [<!ENTITY x SYSTEM "${missing.toURI()}">]>
            <opml version="2.0"><head><title>&x;</title></head><body><outline xmlUrl="https://example.com/a"/></body></opml>"""
        listOf(Charsets.UTF_16LE, Charsets.UTF_16BE).forEach { charset ->
            // Opening the missing target would surface as an IOException instead of NOT_OPML.
            assertReason(OpmlFormatException.Reason.NOT_OPML) { parse(xml.toByteArray(charset)) }
        }
    }

    @Test fun malformedXmlEndingWithOpml_isRejected() {
        assertReason(OpmlFormatException.Reason.NOT_OPML) {
            parse(opml("""<outline xmlUrl="https://example.com/a">"""))
        }
        assertReason(OpmlFormatException.Reason.NOT_OPML) {
            parse(opml("""<outline xmlUrl="https://example.com/a"></folder>"""))
        }
        assertReason(OpmlFormatException.Reason.NOT_OPML) {
            parse(opml("""<outline title="a < b" xmlUrl="https://example.com/a"/>"""))
        }
    }

    @Test fun utf16Bom_isRead() {
        val xml = """<?xml version="1.0" encoding="UTF-16"?><opml version="2.0"><head/><body>
            <outline title="日本語" xmlUrl="https://example.com/a"/></body></opml>"""
        listOf(Charsets.UTF_16LE to byteArrayOf(0xFF.toByte(), 0xFE.toByte()),
            Charsets.UTF_16BE to byteArrayOf(0xFE.toByte(), 0xFF.toByte())).forEach { (charset, bom) ->
            val feed = parse(bom + xml.toByteArray(charset)).single()
            assertEquals("https://example.com/a", feed.url)
            assertEquals("日本語", feed.title)
        }
    }

    @Test fun tooLarge_throws() {
        // A valid file of exactly the limit: padding inside the head title.
        val start = """<?xml version="1.0"?><opml version="2.0"><head><title>"""
        val end = """</title></head><body><outline xmlUrl="https://example.com/a"/></body></opml>"""
        val padding = MAX_OPML_BYTES - start.length - end.length
        val exact = (start + "a".repeat(padding) + end).toByteArray()
        assertEquals(MAX_OPML_BYTES, exact.size)
        assertEquals(1, parse(exact).size)
        val over = (start + "a".repeat(padding + 1) + end).toByteArray()
        assertReason(OpmlFormatException.Reason.TOO_LARGE) { parse(over) }
    }

    @Test fun tooMany_throws() {
        fun outlines(count: Int) = (1 until count).joinToString("") { """<outline xmlUrl="https://example.com/$it"/>""" } +
            """<outline xmlUrl="ftp://example.com/invalid"/>"""
        assertEquals(MAX_OPML_FEEDS, parse(opml(outlines(MAX_OPML_FEEDS))).size)
        assertReason(OpmlFormatException.Reason.TOO_MANY) { parse(opml(outlines(MAX_OPML_FEEDS + 1))) }
    }
}
