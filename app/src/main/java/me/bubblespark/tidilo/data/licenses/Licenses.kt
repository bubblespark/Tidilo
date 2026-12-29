package me.bubblespark.tidilo.data.licenses

import android.content.Context

/** [files] are assets, shown one after the other. [termsUrls] are the terms of software that is not open source. */
internal class LicenseEntry(
    val name: String,
    val license: String,
    val files: List<String>,
    val termsUrls: List<String> = emptyList()
)

private const val APACHE = "Apache License 2.0"
private const val APACHE_TEXT = "licenses/apache-2.0.txt"
private const val GOOGLE_NOTICES = "licenses/google-notices.txt"
private const val ANDROID_SDK_TERMS = "https://developer.android.com/studio/terms"

internal val TIDILO_LICENSE = LicenseEntry("Tidilo", "MIT", listOf("LICENSE"))

/** The texts of the release of the model. The notice covers every model that can be in use. */
internal val KEYWORD_MODEL_LICENSE = LicenseEntry(
    "Keyword model", "CC BY-SA 4.0", listOf("licenses/keyword-model-NOTICE.md", "licenses/keyword-model-LICENSE.txt")
)

/** What the release app contains, by project. See `docs/tech_stack.md` before adding or updating a library. */
internal val LIBRARY_LICENSES = listOf(
    LicenseEntry("AndroidX", APACHE, listOf(APACHE_TEXT)),
    LicenseEntry("Compose Multiplatform", APACHE, listOf(APACHE_TEXT)),
    LicenseEntry("Firebase", APACHE, listOf(APACHE_TEXT)),
    LicenseEntry("Google ML Kit", "ML Kit Terms of Service", listOf(GOOGLE_NOTICES),
        listOf("https://developers.google.com/ml-kit/terms", ANDROID_SDK_TERMS)),
    LicenseEntry("Google Play services", "Android SDK License", listOf(GOOGLE_NOTICES), listOf(ANDROID_SDK_TERMS)),
    LicenseEntry("Guava", APACHE, listOf(APACHE_TEXT)),
    LicenseEntry("Haze", APACHE, listOf(APACHE_TEXT)),
    LicenseEntry("javax.inject", APACHE, listOf(APACHE_TEXT)),
    LicenseEntry("jsoup", "MIT", listOf("licenses/jsoup.txt")),
    LicenseEntry("Kotlin", APACHE, listOf("licenses/kotlin-notices.txt", APACHE_TEXT)),
    LicenseEntry("Material Symbols", APACHE, listOf(APACHE_TEXT)),
    LicenseEntry("ONNX Runtime", "MIT", listOf("licenses/onnxruntime.txt", "licenses/onnxruntime-notices.txt", APACHE_TEXT)),
    LicenseEntry("Readability4J", APACHE, listOf(APACHE_TEXT)),
    LicenseEntry("SLF4J", "MIT", listOf("licenses/slf4j.txt"))
)

/** The paragraphs of each file of [entry]. */
internal fun readLicense(context: Context, entry: LicenseEntry): List<List<String>> = entry.files.map { file ->
    licenseParagraphs(context.assets.open(file).bufferedReader().use { it.readText() })
}

private const val WRAPPED_LENGTH = 55
private val NEW_POINT = Regex("""(?:Copyright|\(c\)|\d+\.|\(?[a-z]\)).*""", RegexOption.IGNORE_CASE)

/**
 * Splits [text] at blank lines and joins lines that were wrapped at a fixed width, which would break in odd places on a
 * phone. The words stay as they are.
 */
// shortcut: guesses wrapped lines from their length, so a few keep their break; mark the lines in the files if that disturbs.
internal fun licenseParagraphs(text: String): List<String> {
    val paragraphs = mutableListOf<StringBuilder>()
    var previous = ""
    for (line in text.lineSequence().map(String::trim)) {
        when {
            line.isEmpty() -> Unit
            previous.isEmpty() -> paragraphs += StringBuilder(line)
            previous.length >= WRAPPED_LENGTH && (line[0].isLetterOrDigit() || line[0] in "\"'(") && !NEW_POINT.matches(line) ->
                paragraphs.last().append(' ').append(line)
            else -> paragraphs.last().append('\n').append(line)
        }
        previous = line
    }
    return paragraphs.map(StringBuilder::toString)
}
