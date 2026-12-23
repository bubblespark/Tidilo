package me.bubblespark.tidilo.data.changelog

import java.io.File
import java.time.LocalDate
import me.bubblespark.tidilo.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The repository's changelogs, which the app shows as they are. */
class ChangelogFilesTest {
    private val headings = mapOf(
        "CHANGELOG.md" to listOf("New features", "Bug fixes", "Other changes"),
        "CHANGELOG.ja.md" to listOf("新機能", "修正", "その他の変更")
    )
    private val version = Regex("""## \[\d+\.\d+\.\d+] - (\d{4}-\d{2}-\d{2})""")
    private val entry = Regex("""- \*\*[^*]+\*\*: [^*\s][^*]*""")
    /** Links, images, and code spans; the app shows entries as plain text. */
    private val markup = Regex("""]\(|://|`""")

    private fun read(name: String) = listOf(File("../$name"), File(name)).first(File::exists).readText()

    /** Numbered lines from the first version heading on. */
    private fun body(name: String) = read(name).lines().withIndex()
        .dropWhile { !it.value.startsWith("## ") }.filter { it.value.isNotBlank() }

    @Test fun everyLineFollowsTheFormat() {
        for ((name, sections) in headings) {
            for ((index, line) in body(name)) {
                val valid = line == "## [Unreleased]" || line.removePrefix("### ") in sections && line.startsWith("### ") ||
                    entry.matches(line) && !markup.containsMatchIn(line) || version.matchEntire(line)?.let { LocalDate.parse(it.groupValues[1]) } != null
                assertTrue("$name:${index + 1}: $line", valid)
            }
        }
    }

    @Test fun languagesHaveTheSameStructure() {
        val (english, japanese) = headings.map { (name, sections) ->
            body(name).map { (_, line) ->
                when {
                    line.startsWith("### ") -> "section ${sections.indexOf(line.removePrefix("### "))}"
                    line.startsWith("## ") -> line
                    else -> "entry"
                }
            }
        }
        assertEquals(english, japanese)
    }

    @Test fun currentVersionHasASection() {
        val current = BuildConfig.VERSION_NAME
        for (name in headings.keys) {
            val release = parseChangelog(read(name)).find { it.version == current }
            assertTrue(
                "$name: move the Unreleased entries under [$current] in both changelogs",
                release != null && release.sections.any { it.entries.isNotEmpty() }
            )
        }
    }
}
