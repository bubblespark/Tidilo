package me.bubblespark.tidilo.data.changelog

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class ChangelogParserTest {
    private val text = """
        # Changelog

        About this file. - **Not an entry**: before the first version.

        ## [Unreleased]

        ### New features

        - **Coming**: Not released yet.

        ## [1.1.0] - 2026-02-03

        ### New features

        - **First**: One sentence. Another one.
        - **Second**: Done: really.

        ### Bug fixes

        - **Third**: Fixed.

        ## [1.0.0] - 2026-01-02

        ### Other changes

        - **Fourth**: Changed.
    """.trimIndent()

    private val expected = listOf(
        ChangelogRelease("1.1.0", LocalDate.of(2026, 2, 3), listOf(
            ChangelogSection("New features", listOf(
                ChangelogEntry("First", "One sentence. Another one."),
                ChangelogEntry("Second", "Done: really.")
            )),
            ChangelogSection("Bug fixes", listOf(ChangelogEntry("Third", "Fixed.")))
        )),
        ChangelogRelease("1.0.0", LocalDate.of(2026, 1, 2), listOf(
            ChangelogSection("Other changes", listOf(ChangelogEntry("Fourth", "Changed.")))
        ))
    )

    @Test fun readsReleasedVersionsInOrderWithoutUnreleased() = assertEquals(expected, parseChangelog(text))

    @Test fun readsCrlfFiles() = assertEquals(expected, parseChangelog(text.replace("\n", "\r\n")))

    /** Neither the version nor its entries may appear, not even under the version above it. */
    @Test fun leavesOutVersionsWithoutARealDate() {
        for (heading in listOf("## [1.0.5]", "## [1.0.5] - soon", "## [1.0.5] - 2026-02-30")) {
            val undated = "$heading\n\n### New features\n\n- **Undated**: Left out.\n\n"
            assertEquals(heading, expected, parseChangelog(text.replace("## [1.0.0]", "$undated## [1.0.0]")))
        }
    }

    @Test fun emptyTextHasNoReleases() = assertEquals(emptyList<ChangelogRelease>(), parseChangelog(""))
}
