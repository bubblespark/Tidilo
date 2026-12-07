package me.bubblespark.tidilo.data.debug

import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import me.bubblespark.tidilo.data.discover.DiscoverReasonCode
import me.bubblespark.tidilo.data.discover.DiscoverShelf
import me.bubblespark.tidilo.data.discover.OnThisDayPeriod
import me.bubblespark.tidilo.data.discover.discoverDay
import me.bubblespark.tidilo.data.discover.engine.computeDailySnapshot
import me.bubblespark.tidilo.data.discover.engine.computeWeeklyMap
import me.bubblespark.tidilo.data.discover.engine.discoverSeed
import me.bubblespark.tidilo.data.engagement.EngagementType
import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VerificationLibraryParserTest {
    private val tokyo = ZoneId.of("Asia/Tokyo")
    private val newYork = ZoneId.of("America/New_York")

    private fun millis(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0, zone: ZoneId = tokyo): Long =
        LocalDateTime.of(year, month, day, hour, minute).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun resolvesRelativeOffsetsAndClampsToNow() {
        val now = millis(2026, 11, 23, 2, 30) // Before 04:00 Discover boundary -> anchor is 2026-11-22
        val json = """
            {
              "version": 1,
              "collections": [
                { "id": "c1", "title": "Core", "description": "Saved", "presetIconId": "code", "colorIndex": 1, "daysAgo": 10 }
              ],
              "bookmarks": [
                {
                  "id": "b1",
                  "title": "Recent",
                  "url": "https://kotlinlang.org/docs/home.html",
                  "description": "Kotlin docs",
                  "category": "Reference",
                  "subcategory": "Tech",
                  "entities": ["Kotlin", "  #Android  "],
                  "pageTags": ["kotlin", "multiplatform"],
                  "daysAgo": 0,
                  "minuteOfDay": 1380,
                  "collectionIds": ["c1"],
                  "events": [
                    { "type": "COLLECTION_ADD", "daysAgo": 0, "minuteOfDay": 1380 },
                    { "type": "NOTE_WRITTEN", "daysAgo": 0, "minuteOfDay": 1400 }
                  ]
                },
                {
                  "id": "b2",
                  "title": "One Year",
                  "url": "https://example.org/year",
                  "description": "Yearly",
                  "category": "Article",
                  "subcategory": "Tech",
                  "entities": ["Compose"],
                  "yearsAgo": 1,
                  "minuteOfDay": 600,
                  "isLiked": true,
                  "events": [
                    { "type": "DETAIL", "daysAgo": 5, "minuteOfDay": 720 },
                    { "type": "LIKE", "daysAgo": 2, "minuteOfDay": 800 },
                    { "type": "COLLECTION_ADD", "daysAgo": 1, "minuteOfDay": 900 }
                  ]
                }
              ]
            }
        """.trimIndent()

        val parsed = VerificationLibraryParser.parse(json, now, tokyo)
        assertEquals(1, parsed.collections.size)
        assertEquals(2, parsed.bookmarks.size)

        val b1 = parsed.bookmarks[0]
        // 2026-11-22 23:00 JST > now (2026-11-23 02:30 JST)? Wait: 2026-11-22 23:00 is 3.5h before now, so not clamped.
        assertEquals(millis(2026, 11, 22, 23, 0), b1.createdAt)
        // COLLECTION_ADD and NOTE_WRITTEN never update lastInteractedAt
        assertNull(b1.lastInteractedAt)
        assertEquals(listOf("Kotlin", "Android"), b1.entities)
        assertEquals(listOf("kotlin", "multiplatform"), parsed.pageTagsByBookmarkId["b1"])

        val b2 = parsed.bookmarks[1]
        assertEquals(millis(2025, 11, 22, 10, 0), b2.createdAt)
        // Latest among DETAIL/BROWSER_OPEN/PEEK/LIKE is LIKE at daysAgo=2 (2026-11-20 13:20)
        assertEquals(millis(2026, 11, 20, 13, 20), b2.lastInteractedAt)
        assertEquals(5, parsed.events.size)
        assertTrue(parsed.events.all { it.at <= now })
    }

    @Test
    fun calendarOffsetsAlignOnMonthEndLeapDayAndDst() {
        val monthEnd = millis(2026, 3, 31, 12, 0)
        val leapDay = millis(2024, 2, 29, 12, 0)
        val dstDay = millis(2026, 3, 8, 10, 0, newYork)

        val json = """
            {
              "version": 1,
              "collections": [],
              "bookmarks": [
                { "id": "y", "title": "Y", "url": "https://a.example/y", "description": "", "yearsAgo": 1, "minuteOfDay": 720 },
                { "id": "m6", "title": "M6", "url": "https://a.example/m6", "description": "", "monthsAgo": 6, "minuteOfDay": 720 },
                { "id": "m1", "title": "M1", "url": "https://a.example/m1", "description": "", "monthsAgo": 1, "minuteOfDay": 720 }
              ]
            }
        """.trimIndent()

        for ((now, zone) in listOf(monthEnd to tokyo, leapDay to tokyo, dstDay to newYork)) {
            val parsed = VerificationLibraryParser.parse(json, now, zone)
            val input = parsed.toDiscoverInput(now, zone)
            val anchor = java.time.LocalDate.ofEpochDay(discoverDay(now, zone))
            val byId = input.candidates.associateBy { it.id }
            fun localDate(at: Long) = java.time.Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
            assertEquals(anchor.minusYears(1), localDate(byId.getValue("y").createdAt))
            assertEquals(anchor.minusMonths(6), localDate(byId.getValue("m6").createdAt))
            assertEquals(anchor.minusMonths(1), localDate(byId.getValue("m1").createdAt))
        }
    }

    @Test(expected = JSONException::class)
    fun malformedJsonThrows() {
        VerificationLibraryParser.parse("{not-json", millis(2026, 11, 23, 12, 0), tokyo)
    }

    @Test(expected = IllegalArgumentException::class)
    fun unknownEventTypeThrows() {
        val json = """
            {
              "version": 1,
              "collections": [],
              "bookmarks": [
                {
                  "id": "b1",
                  "title": "T",
                  "url": "https://example.org/t",
                  "description": "",
                  "daysAgo": 1,
                  "events": [{ "type": "INVALID_EVENT", "daysAgo": 0 }]
                }
              ]
            }
        """.trimIndent()
        VerificationLibraryParser.parse(json, millis(2026, 11, 23, 12, 0), tokyo)
    }

    @Test
    fun verificationLibraryAssetMeetsCompositionAndQualifiesEveryShelfAcrossDates() {
        val assetFile = listOf(
            File("src/debug/assets/verification_library.json"),
            File("app/src/debug/assets/verification_library.json")
        ).first { it.isFile }
        val json = assetFile.readText()

        val initial = VerificationLibraryParser.parse(json, millis(2026, 11, 23, 12, 0), tokyo)
        assertTrue("Expected ~300 bookmarks, got ${initial.bookmarks.size}", initial.bookmarks.size in 290..310)
        assertEquals(initial.bookmarks.size, initial.bookmarks.map { it.id }.toSet().size)
        assertEquals(initial.bookmarks.size, initial.bookmarks.map { it.url }.toSet().size)
        assertTrue(initial.bookmarks.all { it.ogImageUrl == null })
        assertTrue(initial.collections.size >= 4)
        assertTrue(initial.events.size >= 100)

        val untagged = initial.bookmarks.filter { it.entities.isEmpty() }
        assertTrue("Expected ~40 untagged bookmarks, got ${untagged.size}", untagged.size >= 40)
        assertTrue(untagged.all { it.url.startsWith("https://") })
        assertTrue(initial.pageTagsByBookmarkId.size >= 100)

        val allEntities = initial.bookmarks.flatMap { it.entities }.toSet()
        val requiredEntities = listOf(
            "Compose", "Jetpack Compose",
            "マテリアル・デザイン", "マテリアルデザイン",
            "ぷろぐらみんぐ", "プログラミング",
            "Coroutine", "Coroutines",
            "Google", "Google LLC",
            "Kotlin", "コトリン",
            "Go", "Java", "JavaScript"
        )
        for (entity in requiredEntities) {
            assertTrue("Missing expected entity '$entity'", entity in allEntities)
        }

        val tagged = initial.bookmarks.filter { it.entities.isNotEmpty() }
        val taggedHostCounts = tagged.groupingBy { requireNotNull(it.domain) }.eachCount()
        assertTrue("Expected 20..40 distinct hosts, got ${taggedHostCounts.size}", taggedHostCounts.size in 20..40)
        assertTrue(taggedHostCounts.keys.all { it.endsWith(".example.org") || it.endsWith(".example.net") || it.endsWith(".example.com") })
        val maxHostCount = taggedHostCounts.values.max()
        assertTrue("Top host too skewed: $maxHostCount/${tagged.size}", maxHostCount * 5 < tagged.size)

        val domainSiteNames = initial.domains.associate { it.domain to it.siteName }
        for (host in taggedHostCounts.keys) {
            assertTrue("Missing siteName for $host", !domainSiteNames[host].isNullOrBlank())
        }

        val domainsByEntity = mutableMapOf<String, Set<String>>()
        for (bm in tagged) {
            val domain = requireNotNull(bm.domain)
            for (entity in bm.entities) {
                domainsByEntity[entity] = domainsByEntity[entity].orEmpty() + domain
            }
        }
        val pairsToVerify = listOf(
            "Compose" to "Jetpack Compose",
            "マテリアル・デザイン" to "マテリアルデザイン",
            "オープン・ソース" to "オープンソース",
            "ぷろぐらみんぐ" to "プログラミング",
            "Coroutine" to "Coroutines",
            "Container" to "Containers",
            "Google" to "Google LLC",
            "Kotlin" to "コトリン",
            "Go" to "Google",
            "Java" to "JavaScript"
        )
        for ((a, b) in pairsToVerify) {
            val da = domainsByEntity.getValue(a)
            val db = domainsByEntity.getValue(b)
            assertTrue("Expected shared domain for ($a, $b)", (da intersect db).isNotEmpty())
            assertTrue("Expected different domains for ($a, $b)", (da - db).isNotEmpty() || (db - da).isNotEmpty())
        }

        val testClocks = listOf(
            millis(2026, 1, 1, 12, 0, tokyo) to tokyo,
            millis(2026, 3, 31, 12, 0, tokyo) to tokyo,
            millis(2026, 6, 15, 2, 30, tokyo) to tokyo,
            millis(2026, 11, 23, 12, 0, tokyo) to tokyo,
            millis(2024, 2, 29, 12, 0, tokyo) to tokyo,
            millis(2026, 3, 8, 10, 0, newYork) to newYork
        )

        for ((now, zone) in testClocks) {
            val parsed = VerificationLibraryParser.parse(json, now, zone)
            val input = parsed.toDiscoverInput(now, zone)
            val day = discoverDay(now, zone)
            val seed = discoverSeed(day, 0)
            for (privateVisible in listOf(true, false)) {
                val snapshot = computeDailySnapshot(input, day, seed, privateVisible)
                val byShelf = snapshot.groupBy { it.shelf }
                assertEquals("HERO missing at $now ($zone, private=$privateVisible)", 1, byShelf[DiscoverShelf.HERO]?.size)
                val onThisDayPeriods = byShelf[DiscoverShelf.ON_THIS_DAY].orEmpty()
                    .filter { it.reasonCode == DiscoverReasonCode.ON_THIS_DAY }
                    .mapNotNull { it.reasonArg }
                    .toSet()
                assertEquals(
                    "ON_THIS_DAY periods incomplete at $now ($zone, private=$privateVisible)",
                    OnThisDayPeriod.entries.map { it.name }.toSet(),
                    onThisDayPeriods
                )
                assertEquals("SLEEPING_GEMS incomplete at $now", 5, byShelf[DiscoverShelf.SLEEPING_GEMS]?.size)
                assertTrue("RISING empty at $now", byShelf[DiscoverShelf.RISING].orEmpty().isNotEmpty())
                assertEquals("CONNECTIONS incomplete at $now", 2, byShelf[DiscoverShelf.CONNECTIONS]?.size)
                val map = computeWeeklyMap(input, privateVisible)
                assertTrue("MAP empty at $now", map.isNotEmpty())
            }
        }
    }
}
