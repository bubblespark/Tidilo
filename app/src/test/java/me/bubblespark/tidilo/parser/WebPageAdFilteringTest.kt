package me.bubblespark.tidilo.parser

import me.bubblespark.tidilo.config.AppLanguage
import me.bubblespark.tidilo.service.buildTaggingPrompt
import org.junit.Assert.*
import org.junit.Test

class WebPageAdFilteringTest {
    private val editorial = "This device review explains battery life, controls, performance, and practical usage. ".repeat(7)

    @Test fun clearClassAndIdMarkersAreRemovedFromBothExtractorsAndPrompt() {
        val markers = listOf("ad", "ads", "ad-slot", "display_AD_banner", "ADVERTISEMENT", "advert", "advertising", "adsbygoogle", "content ads slot")
        for (attribute in listOf("class", "id")) {
            for (marker in markers) {
                val html = """
                    <title>Device review</title><article><p>$editorial</p>
                    <div $attribute="$marker"><p>UnrelatedPromotion costs 100 dollars. Buy now.</p></div></article>
                """.trimIndent()
                val url = "https://example.com/review"
                val page = WebPageInspector.inspectHtml(url, html)
                assertTrue(page.jsoupBodyText.contains("battery life"))
                assertTrue(requireNotNull(page.readabilityArticle).textContent.contains("battery life"))
                assertFalse("Jsoup: $attribute=$marker", page.jsoupBodyText.contains("UnrelatedPromotion"))
                assertFalse("Filtered body: $attribute=$marker", page.promptBodyText.contains("UnrelatedPromotion"))
                assertFalse("Prompt: $attribute=$marker", buildTaggingPrompt(emptyList(), WebArticleExtractor.extractHtml(url, html).article, structured = false, AppLanguage.ENGLISH).contains("UnrelatedPromotion"))
            }
        }
    }

    @Test fun unrelatedNamesAndProductMentionsRemainButAffiliateBoxesAreRemoved() {
        val page = WebPageInspector.inspectHtml("https://example.com/review", """
            <title>Device review</title><article><p>$editorial</p>
            <div class="download reading adventure shadow af_boxed" id="adapter"><p>Logicool G304 costs 100 dollars in this review.</p></div>
            <div class="af_box"><p>AffiliateWidget remains available for inspection.</p></div>
            </article>
        """.trimIndent())
        assertTrue(requireNotNull(page.readabilityArticle).textContent.contains("AffiliateWidget"))
        for (text in listOf(page.jsoupBodyText, page.promptBodyText)) {
            assertTrue(text.contains("Logicool G304"))
            assertTrue(text.contains("100 dollars"))
            assertFalse(text.contains("AffiliateWidget"))
        }
    }

    @Test fun nestedAdsDisappearWithoutLosingMetadataOrStructuralRoots() {
        val html = """
            <html class="ad"><head><title>Device review</title>
            <base href="https://cdn.example.com/assets/">
            <meta property="og:description" content="Original metadata">
            <meta property="og:image" content="cover.png">
            <link rel="icon" href="icon.png">
            <script type="application/ld+json">{"@type":"Article","headline":"Device review"}</script>
            </head><body id="ads"><main class="advertisement"><article class="ad">
            <p>$editorial</p><div class="ad-slot"><div class="ads"><p>NestedPromotion</p></div></div>
            <p>EditorialConclusion stays visible.</p></article></main></body></html>
        """.trimIndent()
        val page = WebPageInspector.inspectHtml("https://example.com/review", html)
        val extracted = WebArticleExtractor.extractHtml("https://example.com/review", html)
        assertEquals("Original metadata", page.ogpTags["og:description"])
        assertEquals("Article", page.jsonLdList.single().type)
        assertTrue(requireNotNull(extracted.iconCandidates).any { it.url == "https://cdn.example.com/assets/icon.png" })
        assertEquals("https://cdn.example.com/assets/cover.png", extracted.article.ogImageUrl)
        for (text in listOf(page.jsoupBodyText, page.promptBodyText)) {
            assertTrue(text.contains("EditorialConclusion"))
            assertFalse(text.contains("NestedPromotion"))
        }
    }

    @Test fun preparedSnippetAndPromptKeepTheExistingLimitAndFallback() {
        val url = "https://example.com/review"
        fun prepare(body: String) = preparedArticle(url, "Device review", emptyMap(), emptyMap(), emptyMap(), body, url, false)
        val page = prepare("A".repeat(799) + "\n" + "TruncatedTail")
        val expected = "A".repeat(799) + " "
        assertEquals(expected, page.bodySnippet)
        assertTrue(buildTaggingPrompt(emptyList(), page, structured = false, AppLanguage.ENGLISH).contains("Content: $expected\n\nWrite the summary"))
        assertFalse(buildTaggingPrompt(emptyList(), page, structured = false, AppLanguage.ENGLISH).contains("TruncatedTail"))
        assertTrue(buildTaggingPrompt(emptyList(), prepare("Fallback\nbody"), structured = false, AppLanguage.ENGLISH).contains("Content: Fallback body\n\nWrite the summary"))
    }

    @Test fun affiliateBoxesAreRemovedAcrossHostsBeforeSnippetTruncation() {
        for (host in listOf("publisher.example", "another.example")) {
            val html = """
                <title>Device review</title><article>
                <div class="af_box"><b>AffiliateWidget for sale</b></div>
                <p>${editorial.repeat(2)}</p></article>
            """.trimIndent()
            val page = WebPageInspector.inspectHtml("https://$host/review", html)
            val article = WebArticleExtractor.extractHtml("https://$host/review", html).article
            assertTrue(page.promptBodyText.length > 800)
            assertFalse(page.promptBodyText.contains("AffiliateWidget"))
            assertTrue(page.promptBodyText.startsWith("This device review"))
            assertEquals(page.promptBodyText.take(800).replace("\n", " "), article.bodySnippet)
            assertFalse(buildTaggingPrompt(emptyList(), article, structured = false, AppLanguage.ENGLISH).contains("AffiliateWidget"))
        }
    }

    @Test fun completelyFilteredBodyNeverFallsBackToUnfilteredAds() {
        val page = WebPageInspector.inspectHtml("https://example.com/promotion", "<title>Promotion</title><div class='af_box'><p>${editorial.repeat(2)}</p></div>")
        assertTrue(requireNotNull(page.readabilityArticle).textContent.isNotBlank())
        assertEquals("", page.promptBodyText)
        assertThrows(ArticleContentUnavailable::class.java) {
            WebArticleExtractor.extractHtml("https://example.com/promotion", "<title>Promotion</title><div class='af_box'><p>${editorial.repeat(2)}</p></div>")
        }
    }
}
