package me.bubblespark.tidilo.data.browserimport

import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.Charset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BrowserBookmarkParserTest {

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun utf8Bom_isDetectedAndSkipped() {
        assertEquals(Charsets.UTF_8 to 3, detectBookmarkCharset(bytes(0xEF, 0xBB, 0xBF) + "<!DOCTYPE".toByteArray()))
    }

    @Test
    fun utf16Boms_areDetected() {
        assertEquals(Charsets.UTF_16LE to 2, detectBookmarkCharset(bytes(0xFF, 0xFE, 0x3C, 0x00)))
        assertEquals(Charsets.UTF_16BE to 2, detectBookmarkCharset(bytes(0xFE, 0xFF, 0x00, 0x3C)))
    }

    @Test
    fun metaCharset_isUsed() {
        val shiftJis = Charset.forName("Shift_JIS")
        val httpEquiv = """<META HTTP-EQUIV="Content-Type" CONTENT="text/html; charset=Shift_JIS">"""
        assertEquals(shiftJis to 0, detectBookmarkCharset(httpEquiv.toByteArray()))
        assertEquals(shiftJis to 0, detectBookmarkCharset("""<meta charset="shift_jis">""".toByteArray()))
    }

    @Test
    fun metaAfterFirst4Kb_isIgnored() {
        val head = " ".repeat(4096) + """<meta charset="Shift_JIS">"""
        assertEquals(Charsets.UTF_8 to 0, detectBookmarkCharset(head.toByteArray()))
    }

    @Test
    fun unknownCharsetName_fallsBackToUtf8() {
        assertEquals(Charsets.UTF_8 to 0, detectBookmarkCharset("""<meta charset="x-nonsense">""".toByteArray()))
    }

    @get:Rule
    val temp = TemporaryFolder()

    private fun fixture(name: String) = File(javaClass.getResource("/browser-bookmarks/$name")!!.toURI())

    private fun file(bytes: ByteArray) = temp.newFile().apply { writeBytes(bytes) }

    /** A bookmark file around [body], the content of the root list. */
    private fun bookmarkFile(body: String, charset: Charset = Charsets.UTF_8, prefix: ByteArray = ByteArray(0)) = file(
        prefix + """
            <!DOCTYPE NETSCAPE-Bookmark-file-1>
            <META HTTP-EQUIV="Content-Type" CONTENT="text/html; charset=${charset.name()}">
            <TITLE>Bookmarks</TITLE>
            <H1>Bookmarks</H1>
            <DL><p>
            $body
            </DL><p>
        """.trimIndent().toByteArray(charset)
    )

    private fun parse(file: File) = BrowserBookmarkParser.parse(file)

    private fun BrowserBookmarkFile.byTitle(title: String) = bookmarks.single { it.title == title }

    private fun assertRejected(reason: BrowserBookmarkFileException.Reason, file: File) {
        val error = assertThrows(BrowserBookmarkFileException::class.java) { parse(file) }
        assertEquals(reason, error.reason)
    }

    @Test
    fun chromeExport_readsCountsDatesAndPaths() {
        val result = parse(fixture("synthetic-chrome.html"))

        assertEquals(6, result.bookmarks.size)
        assertEquals(emptyList<UnreadableLink>(), result.unreadable)
        assertEquals(listOf(listOf("News")), result.byTitle("News link").folders)
        assertEquals(emptyList<List<String>>(), result.byTitle("Bar link").folders)
        assertEquals(emptyList<List<String>>(), result.byTitle("Mobile link").folders)
        assertEquals(1_700_000_001_000L, result.byTitle("Bar link").addDateMillis)
        assertEquals("https://example.com/bar", result.byTitle("Bar link").url)
    }

    @Test
    fun chromeExport_otherBookmarksFoldersBecomePaths() {
        val result = parse(fixture("synthetic-chrome.html"))

        assertEquals(emptyList<List<String>>(), result.byTitle("Other link").folders)
        assertEquals(listOf(listOf("Work")), result.byTitle("Work link").folders)
    }

    @Test
    fun nestedFolders_pathHoldsEveryLevel() {
        val result = parse(fixture("synthetic-chrome.html"))

        assertEquals(listOf(listOf("Work", "Projects", "Tidilo")), result.byTitle("Tidilo link").folders)
        // Projects holds only folders, so no bookmark names it as its own folder.
        assertTrue(result.bookmarks.none { bookmark -> bookmark.folders.any { it.last() == "Projects" } })
    }

    @Test
    fun chromeExport_isRead() {
        val result = parse(fixture("chrome.html"))

        assertEquals(emptyList<UnreadableLink>(), result.unreadable)
        assertEquals(
            listOf(emptyList(), emptyList(), listOf(listOf("test_folder")), listOf(listOf("test_folder", "test_folder_2"))),
            result.bookmarks.map { it.folders }
        )
        assertEquals(
            listOf(1_797_349_235_000L, 1_797_349_329_000L, 1_797_350_117_000L, 1_797_350_157_000L),
            result.bookmarks.map { it.addDateMillis }
        )
        assertEquals("Hello, world - Wikipedia", result.bookmarks.first().title)
    }

    @Test
    fun edgeExport_isRead() {
        val result = parse(fixture("edge.html"))

        assertEquals(listOf(emptyList<List<String>>(), emptyList()), result.bookmarks.map { it.folders })
        assertEquals(listOf(1_797_349_491_000L, 1_797_349_600_000L), result.bookmarks.map { it.addDateMillis })
    }

    @Test
    fun firefoxExport_isRead() {
        val result = parse(fixture("firefox.html"))

        assertEquals(emptyList<UnreadableLink>(), result.unreadable)
        val mozilla = listOf(listOf("Mozilla Firefox"))
        assertEquals(
            listOf(mozilla, mozilla, mozilla, mozilla, emptyList(), listOf(listOf("test_folder")),
                listOf(listOf("test_folder", "test_folder2"))),
            result.bookmarks.map { it.folders }
        )
        assertEquals(1_786_797_834_000L, result.bookmarks.first().addDateMillis)
        assertEquals(1_797_350_885_000L, result.bookmarks.last().addDateMillis)
        assertTrue(result.byTitle("Customize Firefox").url.contains("utm_source=firefox-browser&utm_medium="))
    }

    @Test
    fun browserFolderNames_doNotMatter() {
        val renamed = fixture("chrome.html").readText().replace("ブックマーク バー", "Bookmarks bar")

        assertEquals(parse(fixture("chrome.html")), parse(file(renamed.toByteArray())))
    }

    @Test
    fun firefoxExport_menuFoldersAndTags() {
        val result = parse(fixture("synthetic-firefox.html"))

        assertEquals(5, result.bookmarks.size)
        assertEquals(emptyList<List<String>>(), result.byTitle("Menu link").folders)
        assertEquals(listOf(listOf("Reading")), result.byTitle("Reading link").folders)
        assertEquals(listOf(listOf("Dev")), result.byTitle("Dev link").folders)
        assertEquals(emptyList<List<String>>(), result.byTitle("Toolbar link").folders)
        assertEquals(emptyList<List<String>>(), result.byTitle("Unfiled link").folders)
        assertEquals(listOf("a", "b"), result.byTitle("Menu link").tags)
        assertEquals("Menu note", result.byTitle("Menu link").note)
        assertEquals(
            listOf(UnreadableLink("Recently Bookmarked", "place:sort=8&maxResults=10", UnreadableLink.Reason.NOT_WEB)),
            result.unreadable
        )
    }

    @Test
    fun firefoxExport_folderDescriptionIsNoNote() {
        val result = parse(bookmarkFile("""
            <DT><H3 PERSONAL_TOOLBAR_FOLDER="true">T</H3>
            <DD>desc
            <DL><p>
                <DT><H3>Sub</H3>
                <DL><p>
                    <DT><A HREF="https://example.com/a">A</A>
                </DL><p>
            </DL><p>
        """.trimIndent()))

        assertEquals("", result.byTitle("A").note)
        assertEquals(listOf(listOf("Sub")), result.byTitle("A").folders)
    }

    @Test
    fun markedFolderInsideUserFolder_keepsItsName() {
        val result = parse(bookmarkFile("""
            <DT><H3>Work</H3>
            <DL><p>
                <DT><H3 PERSONAL_TOOLBAR_FOLDER="true">Bar</H3>
                <DL><p><DT><A HREF="https://example.com/a">A</A></DL><p>
            </DL><p>
        """.trimIndent()))

        assertEquals(listOf(listOf("Work", "Bar")), result.byTitle("A").folders)
    }

    @Test
    fun noteFromDd() {
        val result = parse(bookmarkFile("""
            <DT><A HREF="https://example.com/a">A</A>
            <DD>Line one
            <DT><A HREF="https://example.com/b">B</A>
        """.trimIndent()))

        assertEquals("Line one", result.byTitle("A").note)
        assertEquals("", result.byTitle("B").note)
    }

    @Test
    fun equalWholePaths_areOnePath() {
        val result = parse(bookmarkFile("""
            <DT><H3>Work</H3>
            <DL><p><DT><A HREF="https://example.com/a">A</A></DL><p>
            <DT><H3>Work</H3>
            <DL><p><DT><A HREF="https://example.com/b">B</A></DL><p>
        """.trimIndent()))

        assertEquals(listOf(listOf("Work")), result.byTitle("A").folders)
        assertEquals(listOf(listOf("Work")), result.byTitle("B").folders)
    }

    @Test
    fun sameUrlTwice_isOneBookmarkInBothFolders() {
        val result = parse(bookmarkFile("""
            <DT><H3>A</H3>
            <DL><p><DT><A HREF="https://example.com/x" ADD_DATE="1700000000">First</A></DL><p>
            <DT><H3>B</H3>
            <DL><p><DT><A HREF="https://example.com/x#top" ADD_DATE="1700000001">Second</A></DL><p>
        """.trimIndent()))

        val bookmark = result.bookmarks.single()
        assertEquals("First", bookmark.title)
        assertEquals(1_700_000_000_000L, bookmark.addDateMillis)
        assertEquals(listOf(listOf("A"), listOf("B")), bookmark.folders)
    }

    @Test
    fun lowercaseUnclosedTags_areRead() {
        val original = fixture("synthetic-chrome.html").readText()
        // <DT> and <DD> are never closed in an export; drop the <p> markers too.
        val loose = original.lowercase().replace("<p>", "")

        val result = parse(file(loose.toByteArray()))

        assertEquals(6, result.bookmarks.size)
        assertEquals(listOf(listOf("work", "projects", "tidilo")), result.byTitle("tidilo link").folders)
    }

    @Test
    fun shiftJisFile_isRead() {
        val shiftJis = Charset.forName("Shift_JIS")
        val result = parse(bookmarkFile("""<DT><A HREF="https://example.com/ja">日本語のタイトル</A>""", shiftJis))

        assertEquals("日本語のタイトル", result.bookmarks.single().title)
    }

    @Test
    fun utf8BomFile_isRead() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val result = parse(bookmarkFile("""<DT><A HREF="https://example.com/ja">日本語のタイトル</A>""", prefix = bom))

        assertEquals("日本語のタイトル", result.bookmarks.single().title)
    }

    @Test
    fun nonWebAndBrokenLinks_areUnreadable() {
        val result = parse(bookmarkFile("""
            <DT><A HREF="chrome://settings">Settings</A>
            <DT><A HREF="javascript:void(0)">Script</A>
            <DT><A HREF="file:///x">File</A>
            <DT><A HREF="place:sort=8">Place</A>
            <DT><A HREF="https://">Broken</A>
            <DT><A HREF=" HTTPS://Example.com/ok ">Ok</A>
        """.trimIndent()))

        assertEquals(listOf("Ok"), result.bookmarks.map { it.title })
        assertEquals(
            listOf(
                UnreadableLink("Settings", "chrome://settings", UnreadableLink.Reason.NOT_WEB),
                UnreadableLink("Script", "javascript:void(0)", UnreadableLink.Reason.NOT_WEB),
                UnreadableLink("File", "file:///x", UnreadableLink.Reason.NOT_WEB),
                UnreadableLink("Place", "place:sort=8", UnreadableLink.Reason.NOT_WEB),
                UnreadableLink("Broken", "https://", UnreadableLink.Reason.BROKEN)
            ),
            result.unreadable
        )
    }

    @Test
    fun blankTitle_usesUrl() {
        val result = parse(bookmarkFile("""<DT><A HREF="https://example.com/untitled">  </A>"""))

        assertEquals("https://example.com/untitled", result.bookmarks.single().title)
    }

    @Test
    fun notBookmarkFile_throws() {
        val reason = BrowserBookmarkFileException.Reason.NOT_BOOKMARK_FILE
        assertRejected(reason, file("<html><body><a href=\"https://example.com\">x</a></body></html>".toByteArray()))
        assertRejected(reason, file(ByteArray(0)))
        assertRejected(reason, bookmarkFile("<DT><H3>Empty</H3><DL><p></DL><p>"))
    }

    @Test
    fun onlyUnreadableLinks_isNoError() {
        val result = parse(bookmarkFile("""<DT><A HREF="chrome://settings">Settings</A>"""))

        assertEquals(emptyList<BrowserBookmark>(), result.bookmarks)
        assertEquals(1, result.unreadable.size)
    }

    @Test
    fun tooLargeFile_throws() {
        val large = temp.newFile()
        RandomAccessFile(large, "rw").use { it.setLength(MAX_BROWSER_BOOKMARK_FILE_BYTES + 1) }

        assertRejected(BrowserBookmarkFileException.Reason.TOO_LARGE, large)
    }

    @Test
    fun tenThousandBookmarksWithIcons_areRead() {
        val icon = "data:image/png;base64," + "A".repeat(1500)
        val body = (0 until 100).joinToString("\n") { folder ->
            "<DT><H3>Folder $folder</H3>\n<DL><p>\n" + (0 until 100).joinToString("\n") { item ->
                """<DT><A HREF="https://example.com/$folder/$item" ADD_DATE="1700000000" ICON="$icon">Item $item</A>"""
            } + "\n</DL><p>"
        }

        val result = parse(bookmarkFile(body))

        assertEquals(10_000, result.bookmarks.size)
        assertEquals(100, result.bookmarks.flatMap { it.folders }.distinct().size)
    }
}
