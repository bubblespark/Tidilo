package me.bubblespark.tidilo.data.browserimport

import java.io.File
import java.io.InputStreamReader
import java.nio.charset.Charset
import me.bubblespark.tidilo.parser.WebPageParser
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import org.jsoup.parser.StreamParser

/** Why a chosen file cannot be read as a browser bookmark export. Nothing was read from it. */
internal class BrowserBookmarkFileException(val reason: Reason) : Exception(reason.name) {
    enum class Reason { NOT_BOOKMARK_FILE, TOO_LARGE }
}

internal const val MAX_BROWSER_BOOKMARK_FILE_BYTES = 20L * 1024 * 1024
private const val HEAD_BYTES = 4096
private val CHARSET_REGEX = Regex("""charset\s*=\s*["']?([A-Za-z0-9_.:-]+)""", RegexOption.IGNORE_CASE)

/** Returns the charset of a bookmark file from its first bytes, and the number of BOM bytes to skip. */
internal fun detectBookmarkCharset(head: ByteArray): Pair<Charset, Int> {
    fun startsWith(vararg bom: Int) = head.size >= bom.size && bom.indices.all { head[it] == bom[it].toByte() }
    return when {
        startsWith(0xEF, 0xBB, 0xBF) -> Charsets.UTF_8 to 3
        startsWith(0xFF, 0xFE) -> Charsets.UTF_16LE to 2
        startsWith(0xFE, 0xFF) -> Charsets.UTF_16BE to 2
        else -> {
            val text = String(head, 0, minOf(head.size, HEAD_BYTES), Charsets.ISO_8859_1)
            val name = CHARSET_REGEX.find(text)?.groupValues?.get(1)
            val charset = name?.let { runCatching { Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8
            charset to 0
        }
    }
}

/** One link of the file, deduplicated by normalized URL; the first occurrence wins title, date, note and tags. */
internal data class BrowserBookmark(
    val url: String,
    /** The link text, or the URL when it is blank. */
    val title: String,
    /** `ADD_DATE` in milliseconds; null when missing or not a number. */
    val addDateMillis: Long?,
    /** Text of the `<DD>` after the link; empty when there is none. */
    val note: String,
    /** Firefox `TAGS`, split on commas. */
    val tags: List<String>,
    /** Distinct paths of the folders that become collections, in file order; empty for none. */
    val folders: List<List<String>>
)

internal data class UnreadableLink(val title: String, val href: String, val reason: Reason) {
    enum class Reason { NOT_WEB, BROKEN }
}

internal data class BrowserBookmarkFile(val bookmarks: List<BrowserBookmark>, val unreadable: List<UnreadableLink>)

/**
 * Reads the Netscape bookmark file that Chrome, Edge, Firefox, and Safari export. The file has no DTD and leaves `<DT>`,
 * `<DD>`, and `<p>` unclosed, so jsoup's HTML tree builder reads it. Elements are dropped once read, so a large file never
 * becomes a full DOM: only the open folders stay.
 */
internal object BrowserBookmarkParser {
    private const val DOCTYPE = "NETSCAPE-Bookmark-file-1"

    /** Root-level folders that browsers create; they name no collection. Chrome and Edge write Other bookmarks unnamed. */
    private val BROWSER_FOLDER_MARKERS = listOf("personal_toolbar_folder", "unfiled_bookmarks_folder")

    /** Blocking; call on Dispatchers.IO. */
    fun parse(file: File): BrowserBookmarkFile {
        if (file.length() > MAX_BROWSER_BOOKMARK_FILE_BYTES) {
            throw BrowserBookmarkFileException(BrowserBookmarkFileException.Reason.TOO_LARGE)
        }
        val head = file.inputStream().use { it.readNBytes(HEAD_BYTES) }
        val (charset, bomBytes) = detectBookmarkCharset(head)
        if (!String(head, bomBytes, head.size - bomBytes, charset).contains(DOCTYPE, ignoreCase = true)) {
            throw BrowserBookmarkFileException(BrowserBookmarkFileException.Reason.NOT_BOOKMARK_FILE)
        }

        val bookmarks = LinkedHashMap<String, Entry>()
        val unreadable = mutableListOf<UnreadableLink>()
        var sawLink = false
        var noteTarget: Entry? = null
        var lastRowWasLink = false
        file.inputStream().buffered().use { input ->
            repeat(bomBytes) { input.read() }
            StreamParser(Parser.htmlParser()).use { parser ->
                parser.parse(InputStreamReader(input, charset), "")
                for (element in parser.stream()) {
                    when (element.normalName()) {
                        "a" -> {
                            if (!element.hasAttr("href")) continue
                            sawLink = true
                            noteTarget = read(element, bookmarks, unreadable)
                            element.remove()
                        }
                        "dt" -> {
                            lastRowWasLink = element.children().none { it.normalName() == "h3" }
                            // A folder row stays: links read later need its heading.
                            if (lastRowWasLink) element.remove()
                        }
                        "dd" -> {
                            // A <DD> after a folder heading describes the folder and holds its list.
                            if (lastRowWasLink && element.selectFirst("dl") == null) {
                                noteTarget?.let { it.note = it.note.ifEmpty { element.text().trim() } }
                            }
                            noteTarget = null
                            element.remove()
                        }
                    }
                }
            }
        }
        if (!sawLink) throw BrowserBookmarkFileException(BrowserBookmarkFileException.Reason.NOT_BOOKMARK_FILE)
        return BrowserBookmarkFile(bookmarks.values.map { it.toBookmark() }, unreadable)
    }

    private class Entry(val url: String, val title: String, val addDateMillis: Long?, val tags: List<String>) {
        var note = ""
        val folders = mutableListOf<List<String>>()

        fun toBookmark() = BrowserBookmark(url, title, addDateMillis, note, tags, folders.toList())
    }

    /** Records [link]; returns the new bookmark it created, which a following `<DD>` may annotate. */
    private fun read(link: Element, bookmarks: MutableMap<String, Entry>, unreadable: MutableList<UnreadableLink>): Entry? {
        val href = link.attr("href").trim()
        val text = link.text().trim()
        val isWeb = href.startsWith("http://", ignoreCase = true) || href.startsWith("https://", ignoreCase = true)
        val url = if (isWeb) WebPageParser.normalizeUrl(href) else null
        if (url == null) {
            val reason = if (isWeb) UnreadableLink.Reason.BROKEN else UnreadableLink.Reason.NOT_WEB
            unreadable += UnreadableLink(text.ifEmpty { href }, href, reason)
            return null
        }
        val path = folderPath(link)
        val existing = bookmarks[url]
        val entry = existing ?: Entry(
            url = url,
            title = text.ifEmpty { url },
            addDateMillis = link.attr("add_date").trim().toLongOrNull()?.takeIf { it in Long.MIN_VALUE / 1000..Long.MAX_VALUE / 1000 }?.times(1000),
            tags = link.attr("tags").split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        ).also { bookmarks[url] = it }
        if (path.isNotEmpty() && path !in entry.folders) entry.folders += path
        return if (existing == null) entry else null
    }

    /** Names of the folders around [link], outermost first, without the root list and browser folders. */
    private fun folderPath(link: Element): List<String> {
        val lists = link.parents().filter { it.normalName() == "dl" }
        val root = lists.lastOrNull() ?: return emptyList()
        return lists.dropLast(1).mapNotNull { list ->
            val parent = list.parent() ?: return@mapNotNull null
            val row = if (parent.normalName() == "dd") parent.previousElementSibling() else parent
            val heading = row?.children()?.firstOrNull { it.normalName() == "h3" } ?: return@mapNotNull null
            val isBrowserFolder = row.parent() === root && BROWSER_FOLDER_MARKERS.any { heading.hasAttr(it) }
            if (isBrowserFolder) null else heading.text()
        }.reversed()
    }
}
