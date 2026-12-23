package me.bubblespark.tidilo.data.changelog

import android.content.Context
import androidx.compose.runtime.Immutable
import java.io.IOException
import java.time.LocalDate
import java.time.format.DateTimeParseException
import me.bubblespark.tidilo.config.AppLanguage

/** One released version. Section titles are as written, in the language of the file. */
@Immutable
data class ChangelogRelease(val version: String, val date: LocalDate, val sections: List<ChangelogSection>)

@Immutable
data class ChangelogSection(val title: String, val entries: List<ChangelogEntry>)

@Immutable
data class ChangelogEntry(val title: String, val description: String)

private val RELEASE_HEADING = Regex("""## \[(.+)] - (\d{4}-\d{2}-\d{2})""")
private val ENTRY = Regex("""- \*\*(.+?)\*\*: (.+)""")

/** The text of the bundled changelog in [language]. */
@Throws(IOException::class)
internal fun readChangelog(context: Context, language: AppLanguage): String {
    val name = if (language.isJapanese) "CHANGELOG.ja.md" else "CHANGELOG.md"
    return context.assets.open(name).bufferedReader().use { it.readText() }
}

/** Released versions in file order, newest first. Leaves out Unreleased and lines of any other form. */
internal fun parseChangelog(text: String): List<ChangelogRelease> {
    val releases = mutableListOf<ChangelogRelease>()
    var sections: MutableList<ChangelogSection>? = null
    var entries: MutableList<ChangelogEntry>? = null
    for (line in text.lineSequence().map(String::trimEnd)) {
        when {
            line.startsWith("## ") -> {
                entries = null
                sections = RELEASE_HEADING.matchEntire(line)?.let { heading ->
                    val (version, dateText) = heading.destructured
                    val date = parseDate(dateText) ?: return@let null
                    mutableListOf<ChangelogSection>().also { releases += ChangelogRelease(version, date, it) }
                }
            }
            line.startsWith("### ") -> entries = sections?.let { current ->
                mutableListOf<ChangelogEntry>().also { current += ChangelogSection(line.removePrefix("### "), it) }
            }
            else -> ENTRY.matchEntire(line)?.let { entries?.add(ChangelogEntry(it.groupValues[1], it.groupValues[2])) }
        }
    }
    return releases
}

private fun parseDate(text: String): LocalDate? = try {
    LocalDate.parse(text)
} catch (_: DateTimeParseException) {
    null
}
