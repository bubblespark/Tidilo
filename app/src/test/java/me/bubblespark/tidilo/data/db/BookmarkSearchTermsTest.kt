package me.bubblespark.tidilo.data.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BookmarkSearchTermsTest {
    @Test fun reportsSummaryOnlyAndRecognizesJapaneseSubcategoryNames() {
        val bookmark = BookmarkEntity(
            id = "bookmark", title = "Android notes", url = "https://example.test/android",
            description = "Notes about typography", subcategory = "Tech", createdAt = 0, updatedAt = 0
        )

        assertEquals(setOf(BookmarkMatchField.SUMMARY),
            BookmarkSearchTerms.parse("typography").matchingFields(bookmark))
        assertEquals(setOf(BookmarkMatchField.CLASSIFICATION),
            BookmarkSearchTerms.parse("#技術").matchingFields(bookmark))
    }

    @Test fun reportsEveryMatchingFieldOnce() {
        val bookmark = BookmarkEntity(
            id = "bookmark", title = "Android notes", url = "https://example.test/android",
            description = "More about Android", category = "Article",
            entities = listOf("Kotlin Multiplatform"), createdAt = 0, updatedAt = 0
        )

        assertEquals(BookmarkMatchField.entries.toSet() - BookmarkMatchField.ALIAS,
            BookmarkSearchTerms.parse("Android　#記事 #Kotlin Android").matchingFields(bookmark))
        assertEquals(setOf(BookmarkMatchField.ENTITY_TAGS),
            BookmarkSearchTerms.parse("#kotlin").matchingFields(bookmark))
        assertEquals(emptySet<BookmarkMatchField>(), BookmarkSearchTerms.parse("#").matchingFields(bookmark))
    }

    @Test fun tagTermCarriesSkeletonKeyAndPlainTermDoesNot() {
        val terms = BookmarkSearchTerms.parse("#Jetpack-Compose コトリン")
        assertEquals(listOf("jetpackcompose"), terms.aliasKeys)
        assertEquals(listOf("jetpackcompose", null), terms.terms.map { it.skeletonKey })
    }

    @Test fun aliasTargetAddsAliasField() {
        val bookmark = BookmarkEntity(id = "b", title = "Docs", url = "https://example.test/k", description = "",
            entities = listOf("Kotlin"), createdAt = 0, updatedAt = 0)
        assertEquals(setOf(BookmarkMatchField.ALIAS), BookmarkSearchTerms.parse("#コトリ").matchingFields(bookmark, setOf("kotlin")))
        assertEquals(emptySet<BookmarkMatchField>(), BookmarkSearchTerms.parse("#コトリ").matchingFields(bookmark))
        assertEquals(emptySet<BookmarkMatchField>(), BookmarkSearchTerms.parse("コトリ").matchingFields(bookmark, setOf("kotlin")))
    }

    @Test fun tagTermsCompareEntitiesByKey() {
        fun matches(query: String, entity: String): Boolean {
            val bookmark = BookmarkEntity(id = "b", title = "", url = "https://example.test/", description = "",
                entities = listOf(entity), createdAt = 0, updatedAt = 0)
            return BookmarkSearchTerms.parse(query).matchingFields(bookmark) == setOf(BookmarkMatchField.ENTITY_TAGS)
        }

        assertTrue(matches("#Android_Studio", "Android Studio"))
        assertTrue(matches("#android", "Android Studio"))
        assertFalse(matches("#Android_Studio", "Android"))
        assertTrue(matches("#Raspberry_Pi_5", "Raspberry\u00A0Pi\u00A05"))
        for (query in listOf("#wi-fi", "#WiFi", "#wi_fi")) assertTrue(query, matches(query, "Wi-Fi"))
        for (name in listOf("C++", "C#", ".NET", "#C")) assertTrue(name, matches("#$name", name))
        assertFalse(matches("#C++", "C#"))
        for (query in listOf("#-", "#_")) assertFalse(query, matches(query, "Wi-Fi"))
    }
}
