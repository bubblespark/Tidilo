package me.bubblespark.tidilo.data.rss

import java.io.OutputStream
import me.bubblespark.tidilo.data.db.RssFeedEntity
import org.jsoup.nodes.Document
import org.jsoup.nodes.Entities
import org.jsoup.nodes.XmlDeclaration
import org.jsoup.parser.Parser

/** Writes subscriptions as one flat OPML 2.0 list; Jsoup's XML output does the escaping. */
internal object OpmlWriter {
    /** Writes [feeds] in the given order; [feeds] must not be empty. */
    fun write(feeds: List<RssFeedEntity>, out: OutputStream) {
        require(feeds.isNotEmpty()) { "OPML 2.0 needs at least one outline" }
        val document = Document("").parser(Parser.xmlParser())
        document.outputSettings()
            .syntax(Document.OutputSettings.Syntax.xml)
            .escapeMode(Entities.EscapeMode.xhtml)
            .charset(Charsets.UTF_8)
        document.appendChild(XmlDeclaration("xml", false).attr("version", "1.0").attr("encoding", "UTF-8"))
        val opml = document.appendElement("opml").attr("version", "2.0")
        opml.appendElement("head").appendElement("title").text("Tidilo feeds")
        val body = opml.appendElement("body")
        for (feed in feeds) {
            val outline = body.appendElement("outline")
                .attr("type", "rss").attr("text", feed.title).attr("title", feed.title).attr("xmlUrl", feed.url)
            feed.siteUrl?.let { outline.attr("htmlUrl", it) }
        }
        out.write(document.outerHtml().toByteArray(Charsets.UTF_8))
    }
}
