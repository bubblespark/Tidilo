package me.bubblespark.tidilo.data

import android.net.Uri
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import java.io.File
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.parser.OpmlParser
import org.junit.Assert.assertEquals
import org.junit.Test

/** Moving the subscriptions from and to another feed reader. */
class RssOpmlCardTest : RssSettingsTestBase() {
    private val urls = listOf("a", "b", "c").map { "https://rss-opml.example/$it" }

    @Test fun opmlFeedsAreAddedFromAFileAndSavedToOne() {
        val source = File.createTempFile("feeds", ".opml", context.cacheDir)
        val target = File.createTempFile("saved", ".opml", context.cacheDir)
        try {
            source.writeText(urls.joinToString("", "<opml version=\"2.0\"><head/><body>", "</body></opml>") {
                "<outline text=\"${title(it)}\" xmlUrl=\"$it\"/>"
            })
            show()
            // An empty library offers the same button twice: next to Add feed, and in the OPML card.
            val add = button(string(R.string.rss_opml_add))
            // A cancelled picker must not block the next one.
            find(add and hasAnySibling(hasText(string(R.string.rss_add_feed)))).performClick()
            waitFor("the file picker") { pickersOpened.get() == 1 }
            pickedFile = Uri.fromFile(source)
            find(add and hasAnySibling(hasText(string(R.string.rss_opml_save)))).performClick()
            await(inDialog(title(urls[2]))).performScrollTo().performClick()
            await(inDialog(plural(R.plurals.rss_opml_add_count, 2))).performClick()
            awaitSubscribed(urls[0], urls[1])
            await(inDialog(string(R.string.rss_later))).performClick()
            find(button(string(R.string.common_close))).performClick()

            pickedFile = Uri.fromFile(target)
            find(button(string(R.string.rss_opml_save))).performClick()
            await(inDialog(string(R.string.rss_save))).performClick()
            await(hasText(plural(R.plurals.rss_opml_saved_unnamed, 2)))
            assertEquals(urls.take(2), target.inputStream().use(OpmlParser::parse).map { it.url })
        } finally {
            source.delete()
            target.delete()
        }
    }
}
