package me.bubblespark.tidilo.data

import me.bubblespark.tidilo.parser.PageTagSource
import me.bubblespark.tidilo.parser.WebArticleExtractor
import org.junit.Assert.assertEquals
import org.junit.Test

class PageTagsTest {
    private fun whole(value: String) = PageTagSource(value, delimited = false)
    private fun delimited(value: String) = PageTagSource(value, delimited = true)
    private fun tagsOf(head: String) = selectPageTags(
        WebArticleExtractor.extractHtml("https://example.com/post", "<html><head><title>T</title>$head</head><body><p>Body</p></body></html>")
            .pageTagSources
    )

    @Test fun delimitedSourcesSplitOnAllThreeDelimiters() {
        assertEquals(listOf("Kotlin", "Android", "Compose", "KMP"), selectPageTags(listOf(delimited("Kotlin, Android、Compose，KMP"))))
    }

    @Test fun wholeSourcesAreNeverSplit() {
        assertEquals(listOf("Hello, World", "A、B"), selectPageTags(listOf(whole("Hello, World"), whole("A、B"))))
    }

    @Test fun noiseIsDropped() {
        assertEquals(
            listOf("Software Engineering at Google"),
            selectPageTags(listOf(delimited("Apps, News, Tech, pagetype:stream, 2026, engineering, types, documentation, Software Engineering at Google")))
        )
    }

    @Test fun keepsFirstFiveAfterFilteringAndDedup() {
        assertEquals(
            listOf("Rust", "Go", "Zig", "Swift", "Kotlin"),
            selectPageTags(listOf(delimited("Rust, News, rust, Go, Zig"), whole("Swift"), whole("Kotlin"), whole("Java")))
        )
    }

    @Test fun aPageWithThousandsOfTagsKeepsTheFirstFiveNames() {
        val head = """<meta name="keywords" content="Switch 2,Nintendo Switch 2,${(1..5000).joinToString(",") { "Topic$it" }}">"""
        assertEquals(listOf("Nintendo Switch 2", "Topic1", "Topic2", "Topic3", "Topic4"), tagsOf(head))
    }

    @Test fun techCrunchStyleArticleTagsAndParselyTags() {
        val head = """<meta property="article:tag" content="Artificial Intelligence">
            <meta property="article:tag" content="OpenAI">
            <meta name="parsely-tags" content="AI,OpenAI,Startups">"""
        assertEquals(listOf("Artificial Intelligence", "OpenAI", "AI", "Startups"), tagsOf(head))
    }

    @Test fun qiitaStyleKeywords() {
        assertEquals(listOf("Kotlin", "Android", "Jetpack Compose"), tagsOf("""<meta name="keywords" content="Kotlin,Android,Jetpack Compose">"""))
    }

    @Test fun vergeStyleSectionLabelsAreAllNoise() {
        assertEquals(emptyList<String>(), tagsOf("""<meta name="parsely-tags" content="Apps,News,Tech,pagetype:stream">"""))
    }

    @Test fun jsonLdArrayElementsStayWholeAndStringKeywordsSplit() {
        val head = """<script type="application/ld+json">{"@context":"https://schema.org","@type":"NewsArticle","keywords":["Hello, World","Kotlin"]}</script>
            <script type="application/ld+json">{"@context":"https://schema.org","@type":"WebPage","keywords":"Rust, Go"}</script>"""
        assertEquals(listOf("Hello, World", "Kotlin", "Rust", "Go"), tagsOf(head))
    }

    @Test fun placeholderKeywordsGiveNoPageTag() {
        assertEquals(emptyList<String>(), tagsOf("""<meta name="keywords" content="None">"""))
    }

    @Test fun placeholderIsDroppedFromDelimitedKeywords() {
        assertEquals(listOf("Kotlin"), tagsOf("""<meta name="keywords" content="None, Kotlin">"""))
    }

    @Test fun placeholdersAreDroppedFromArticleTagAndJsonLd() {
        val head = """<meta property="article:tag" content="null">
            <script type="application/ld+json">{"@context":"https://schema.org","@type":"NewsArticle","keywords":["N/A","Kotlin"]}</script>
            <script type="application/ld+json">{"@context":"https://schema.org","@type":"WebPage","keywords":"undefined, Compose"}</script>"""
        assertEquals(listOf("Kotlin", "Compose"), tagsOf(head))
    }

    @Test fun pagesWithoutTagsGiveNothing() {
        assertEquals(emptyList<String>(), tagsOf("""<meta name="description" content="GIGAZINE-like page">"""))
    }
}
