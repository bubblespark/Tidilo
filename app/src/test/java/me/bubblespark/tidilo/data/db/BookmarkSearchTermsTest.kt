package me.bubblespark.tidilo.data.db

import org.junit.Assert.assertEquals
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

    @Test fun tagTermCarriesAliasKeyAndPlainTermDoesNot() {
        val terms = BookmarkSearchTerms.parse("#Jetpack-Compose コトリン")
        assertEquals(listOf("jetpackcompose"), terms.aliasKeys)
        assertEquals(listOf("jetpackcompose", null), terms.terms.map { it.aliasKey })
    }

    @Test fun aliasTargetAddsAliasField() {
        val bookmark = BookmarkEntity(id = "b", title = "Docs", url = "https://example.test/k", description = "",
            entities = listOf("Kotlin"), createdAt = 0, updatedAt = 0)
        assertEquals(setOf(BookmarkMatchField.ALIAS), BookmarkSearchTerms.parse("#コトリ").matchingFields(bookmark, setOf("kotlin")))
        assertEquals(emptySet<BookmarkMatchField>(), BookmarkSearchTerms.parse("#コトリ").matchingFields(bookmark))
        assertEquals(emptySet<BookmarkMatchField>(), BookmarkSearchTerms.parse("コトリ").matchingFields(bookmark, setOf("kotlin")))
    }
}
