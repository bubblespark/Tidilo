package me.bubblespark.tidilo.data.changelog

import androidx.compose.runtime.Immutable

/** One released version. Section titles are as written, in the language of the file. */
@Immutable
data class ChangelogRelease(val version: String, val sections: List<ChangelogSection>)

@Immutable
data class ChangelogSection(val title: String, val entries: List<ChangelogEntry>)

@Immutable
data class ChangelogEntry(val title: String, val description: String)

private val RELEASE_HEADING = Regex("""## \[(.+)] - .+""")
private val ENTRY = Regex("""- \*\*(.+?)\*\*: (.+)""")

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
                    mutableListOf<ChangelogSection>().also { releases += ChangelogRelease(heading.groupValues[1], it) }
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
