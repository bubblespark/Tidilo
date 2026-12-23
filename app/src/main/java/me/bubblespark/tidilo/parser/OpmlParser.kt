package me.bubblespark.tidilo.parser

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import javax.xml.parsers.SAXParserFactory
import org.jsoup.Jsoup
import org.jsoup.nodes.DocumentType
import org.xml.sax.SAXException
import org.xml.sax.InputSource
import org.xml.sax.ext.DefaultHandler2
import org.jsoup.parser.Parser

/** [url] is the normalized feed URL, or null when the file's value is not credential-free HTTP(S). */
internal data class OpmlFeed(val url: String?, val rawUrl: String, val title: String)

internal class OpmlFormatException(val reason: Reason) : Exception(reason.name) {
    enum class Reason { NOT_OPML, NO_FEEDS, TOO_LARGE, TOO_MANY }
}

internal const val MAX_OPML_BYTES = 2 * 1024 * 1024
internal const val MAX_OPML_FEEDS = 500

/** Reads the feeds of an OPML subscription list. Jsoup's XML parser neither fetches nor expands DOCTYPE entities. */
internal object OpmlParser {
    /** Blocking; call on Dispatchers.IO. Reads at most [MAX_OPML_BYTES] + 1 bytes. */
    fun parse(input: InputStream): List<OpmlFeed> {
        val bytes = input.readNBytes(MAX_OPML_BYTES + 1)
        if (bytes.size > MAX_OPML_BYTES) throw OpmlFormatException(OpmlFormatException.Reason.TOO_LARGE)
        // A null charset lets Jsoup honor a BOM and the XML declaration's encoding.
        val document = Jsoup.parse(ByteArrayInputStream(bytes), null, "", Parser.xmlParser())
        // OPML has no DTD; refusing one means no parser below ever sees an entity declaration.
        if (document.childNodes().any { it is DocumentType }) throw OpmlFormatException(OpmlFormatException.Reason.NOT_OPML)
        if (!isWellFormed(bytes)) throw OpmlFormatException(OpmlFormatException.Reason.NOT_OPML)
        val root = document.children().firstOrNull()?.takeIf { it.tagName().substringAfterLast(':').equals("opml", true) }
        val body = root?.children()?.firstOrNull { it.tagName().equals("body", true) }
            ?: throw OpmlFormatException(OpmlFormatException.Reason.NOT_OPML)
        val feeds = LinkedHashMap<String, OpmlFeed>()
        for (outline in body.getElementsByTag("outline")) {
            // Element.attr matches attribute names ignoring case, so "xmlurl" is read too.
            if (!outline.hasAttr("xmlUrl")) continue
            val raw = outline.attr("xmlUrl").trim()
            val url = RssFeedParser.httpUrl(raw, raw)
            val title = outline.attr("title").trim().ifBlank { outline.attr("text").trim() }.ifBlank { raw }
            val key = url ?: raw
            if (key in feeds) continue
            if (feeds.size == MAX_OPML_FEEDS) throw OpmlFormatException(OpmlFormatException.Reason.TOO_MANY)
            feeds[key] = OpmlFeed(url, raw, title)
        }
        if (feeds.isEmpty()) throw OpmlFormatException(OpmlFormatException.Reason.NO_FEEDS)
        return feeds.values.toList()
    }

    /**
     * Jsoup repairs any markup, so a strict SAX pass decides whether the file is XML at all. It refuses a DTD itself,
     * since it can decode the bytes differently from Jsoup (UTF-16 without a BOM), and opens no entity.
     */
    private fun isWellFormed(bytes: ByteArray): Boolean = try {
        val handler = object : DefaultHandler2() {
            override fun startDTD(name: String?, publicId: String?, systemId: String?) = throw SAXException("DOCTYPE")
            override fun resolveEntity(name: String?, publicId: String?, baseURI: String?, systemId: String?): InputSource =
                throw SAXException("External entity")
        }
        val reader = SAXParserFactory.newInstance().newSAXParser().xmlReader
        // Where the platform reports DTDs, refusing at startDTD stops before any entity declaration is read.
        val _ = runCatching { reader.setProperty("http://xml.org/sax/properties/lexical-handler", handler) }
        reader.entityResolver = handler
        reader.contentHandler = handler
        reader.errorHandler = handler
        reader.parse(InputSource(ByteArrayInputStream(bytes)))
        true
    } catch (_: SAXException) {
        false
    } catch (_: IOException) {
        false
    }
}
