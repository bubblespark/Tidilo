package me.bubblespark.tidilo.data.rss

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import me.bubblespark.tidilo.data.backup.isOnPrivateDomain
import me.bubblespark.tidilo.data.db.RssFeedEntity
import me.bubblespark.tidilo.parser.OpmlParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class OpmlWriterTest {
    private fun feed(id: String, title: String, siteUrl: String? = null) =
        RssFeedEntity(id, "https://example.com/$id", title, siteUrl = siteUrl)

    private fun write(feeds: List<RssFeedEntity>) = ByteArrayOutputStream().also { OpmlWriter.write(feeds, it) }.toByteArray()

    private fun dom(bytes: ByteArray) =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(ByteArrayInputStream(bytes)).documentElement

    private fun outlines(root: Element) = root.getElementsByTagName("outline").let { list -> (0 until list.length).map { list.item(it) as Element } }

    @Test fun output_isWellFormedOpml2() {
        val root = dom(write(listOf(feed("a", "A"), feed("b", "B"))))
        assertEquals("opml", root.tagName)
        assertEquals("2.0", root.getAttribute("version"))
        assertEquals("Tidilo feeds", (root.getElementsByTagName("head").item(0) as Element)
            .getElementsByTagName("title").item(0).textContent)
        assertEquals(1, root.getElementsByTagName("body").length)
        assertEquals(2, outlines(root).size)
    }

    @Test fun outline_hasTypeTextTitleXmlUrlHtmlUrl() {
        val (withSite, withoutSite) = outlines(dom(write(listOf(feed("a", "A", "https://site.example.com/"), feed("b", "B")))))
        assertEquals("rss", withSite.getAttribute("type"))
        assertEquals("A", withSite.getAttribute("text"))
        assertEquals("A", withSite.getAttribute("title"))
        assertEquals("https://example.com/a", withSite.getAttribute("xmlUrl"))
        assertEquals("https://site.example.com/", withSite.getAttribute("htmlUrl"))
        assertFalse(withoutSite.hasAttribute("htmlUrl"))
    }

    @Test fun titles_roundTrip() {
        val titles = listOf("A & B", "<Tag>", "Say \"hi\"", "日本語のフィード")
        val feeds = titles.mapIndexed { index, title -> feed("f$index", title) }
        val parsed = OpmlParser.parse(ByteArrayInputStream(write(feeds)))
        assertEquals(titles, parsed.map { it.title })
        assertEquals(feeds.map { it.url }, parsed.map { it.url })
        assertEquals(titles, outlines(dom(write(feeds))).map { it.getAttribute("title") })
    }

    @Test fun isOnPrivateDomain_ignoresCase() {
        assertTrue(isOnPrivateDomain("HTTPS://WWW.Secret.example/feed", setOf("secret.example")))
        assertFalse(isOnPrivateDomain("https://public.example/feed", setOf("secret.example")))
        assertFalse(isOnPrivateDomain(null, setOf("secret.example")))
    }
}
