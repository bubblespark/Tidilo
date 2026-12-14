package me.bubblespark.tidilo.data.backup

import java.io.File
import me.bubblespark.tidilo.data.Category
import me.bubblespark.tidilo.data.CollectionPolicy
import me.bubblespark.tidilo.data.Subcategory
import me.bubblespark.tidilo.data.discover.TopicAxis
import me.bubblespark.tidilo.data.engagement.EngagementSurface
import me.bubblespark.tidilo.data.engagement.EngagementType
import me.bubblespark.tidilo.data.entitySkeletonKey
import me.bubblespark.tidilo.ui.screens.library.Tag
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Backups of format version 1 must stay restorable. When this test fails, a value saved in them changed its meaning:
 * raise the format version and convert older files on reading (`docs/backup_restore.md`). Never edit the sample file
 * or the values below to make it pass.
 */
class BackupSampleCompatibilityTest {
    private val sample = JSONObject(listOf(
        File("src/androidTest/assets/backup-v1.json"),
        File("app/src/androidTest/assets/backup-v1.json")
    ).first { it.isFile }.readText())

    private fun JSONArray.objects() = List(length()) { getJSONObject(it) }
    private fun JSONArray.strings() = List(length()) { getString(it) }
    private fun JSONObject.text(key: String) = if (isNull(key)) null else getString(key)
    private fun section(name: String) = sample.getJSONArray(name).objects()

    @Test fun version1ValuesAreStillValid() {
        val bookmarks = section("bookmarks")
        val categories = bookmarks.mapNotNull { it.text("category") }.toSet() - Tag.DEFAULT_TAG
        assertEquals(setOf("Article", "Media", "Tool", "Commerce", "Community", "Official", "Reference"), categories)
        for (id in categories) assertEquals(id, Category.fromId(id)?.id)
        val subcategories = bookmarks.mapNotNull { it.text("subcategory") }.toSet() - Tag.DEFAULT_TAG
        assertEquals(setOf("Tech", "Business", "Society", "Life", "Food", "Travel", "Game", "Entertainment", "Hobby", "Adult",
            "Education"), subcategories)
        for (id in subcategories) assertEquals(id, Subcategory.fromId(id)?.id)

        val events = bookmarks.flatMap { it.getJSONArray("events").objects() }
        val types = listOf("PEEK", "DETAIL", "BROWSER_OPEN", "NOTE_WRITTEN", "COLLECTION_ADD", "LIKE", "UNLIKE", "IMPRESSION",
            "DECK_FLICK", "SNOOZE", "NEVER_AGAIN").withIndex().associate { (index, name) -> index + 1 to name }
        assertEquals(types, events.map { it.getInt("type") }.associateWith { EngagementType.fromCode(it)?.name })
        val surfaces = listOf("UNKNOWN", "LIBRARY", "SEARCH", "DETAIL", "MIGRATED", "DISCOVER_HERO", "DISCOVER_ON_THIS_DAY",
            "DISCOVER_JUST_SAVED", "DISCOVER_DECK", "DISCOVER_SLEEPING_GEMS", "DISCOVER_RISING", "DISCOVER_FRESH_RSS",
            "DISCOVER_CONNECTIONS", "DISCOVER_PEEK").withIndex().associate { (index, name) -> index to name }
        assertEquals(surfaces, events.map { it.getInt("surface") }.associateWith { EngagementSurface.fromCode(it)?.name })

        val mutes = section("topicMutes")
        assertEquals(mapOf(1 to "ENTITY", 2 to "SUBCATEGORY", 3 to "DOMAIN"),
            mutes.map { it.getInt("axis") }.associateWith { TopicAxis.fromCode(it)?.name })
        val icons = section("collections").mapNotNull { it.text("presetIconId") }
        assertEquals(listOf("folder", "schedule", "star", "work", "code", "lightbulb", "palette", "favorite"), icons)
        assertTrue(CollectionPolicy.presetIds.containsAll(icons))

        val aliases = section("aliases")
        for (alias in aliases) for (side in listOf("from", "to")) {
            assertEquals(alias.getString("${side}Key"), entitySkeletonKey(alias.getString("${side}Value")))
        }
        val keywords = bookmarks.flatMap { it.getJSONArray("entities").strings() }.mapTo(HashSet(), ::entitySkeletonKey)
        val used = section("dismissals").flatMap { listOf(it.getString("firstKey"), it.getString("secondKey")) } +
            mutes.filter { it.getInt("axis") == 1 }.map { it.getString("key") } + aliases.map { it.getString("toKey") }
        assertEquals(emptyList<String>(), used.filter { it !in keywords })
    }
}
