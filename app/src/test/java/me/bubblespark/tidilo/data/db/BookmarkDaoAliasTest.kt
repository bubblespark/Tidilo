package me.bubblespark.tidilo.data.db

import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.data.StubBookmarkDao
import org.junit.Assert.assertEquals
import org.junit.Test

class BookmarkDaoAliasTest {

    private class AliasDao : StubBookmarkDao() {
        val spellings = mutableMapOf<String, String>()
        val aliases = mutableMapOf<String, EntityAliasEntity>()
        val aliasValueUpdates = mutableListOf<Pair<String, String>>()

        override suspend fun canonicalEntityValue(skeletonKey: String): String? = spellings[skeletonKey]
        override suspend fun findSpellingsForKeys(keys: List<String>): List<BookmarkEntitySpelling> =
            keys.mapNotNull { key -> spellings[key]?.let { BookmarkEntitySpelling(key, it) } }
        override suspend fun aliasFor(key: String): EntityAliasEntity? = aliases[key]
        override suspend fun aliasesFor(keys: List<String>): List<EntityAliasEntity> = keys.mapNotNull { aliases[it] }
        override suspend fun updateAliasTargetValue(key: String, value: String) {
            aliasValueUpdates += key to value
        }
    }

    private fun alias(fromKey: String, fromValue: String, toKey: String, toValue: String) =
        EntityAliasEntity(fromKey, fromValue, fromPrivateOnly = false, toKey = toKey, toValue = toValue, createdAt = 1)

    private val dao = AliasDao().apply { aliases["コトリン"] = alias("コトリン", "コトリン", "kotlin", "Kotlin (stored)") }

    @Test
    fun aliasedValueResolvesToLiveTargetSpelling() = runBlocking {
        dao.spellings["kotlin"] = "Kotlin"
        assertEquals(listOf("Kotlin"), dao.canonicalizeEntities(listOf("コトリン")))
    }

    @Test
    fun aliasedValueFallsBackToToValueWhenNoHolder() = runBlocking {
        assertEquals(listOf("Kotlin (stored)"), dao.canonicalizeEntities(listOf("コトリン")))
    }

    @Test
    fun sourceAndTargetInOneListDeduplicate() = runBlocking {
        dao.spellings["kotlin"] = "Kotlin"
        assertEquals(listOf("Kotlin", "Android"), dao.canonicalizeEntities(listOf("コトリン", "kotlin", "Android")))
    }

    @Test
    fun findCanonicalEntitySpellingsMapsAliasedKeys() = runBlocking {
        dao.spellings["kotlin"] = "Kotlin"
        dao.spellings["android"] = "Android"
        assertEquals(
            mapOf("コトリン" to "Kotlin", "android" to "Android"),
            dao.findCanonicalEntitySpellings(listOf("コトリン", "android", "missing"))
        )
    }

    @Test
    fun resolveAliasSpellingsLeavesOtherValuesUnchanged() = runBlocking {
        dao.spellings["kotlin"] = "Kotlin"
        assertEquals(listOf("Kotlin", "jetpack"), dao.resolveAliasSpellings(listOf("コトリン", "jetpack")))
    }

    @Test
    fun replaceEntitySpellingsUpdatesAliasToValue() = runBlocking {
        dao.replaceEntitySpellings(mapOf("kotlin" to "KOTLIN"), updatedAt = 5)
        assertEquals(listOf("kotlin" to "KOTLIN"), dao.aliasValueUpdates)
    }
}
