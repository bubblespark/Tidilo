package me.bubblespark.tidilo.ui.screens.settings

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.net.toUri
import java.net.URLEncoder
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.config.AppLanguage

// The file names and field ids of .github/ISSUE_TEMPLATE. Released versions depend on them.
internal fun bugReportUrl(language: AppLanguage, appVersion: String, androidVersion: String, device: String): String =
    formUrl("bug_report", language) +
        "&app_version=${encode(appVersion)}&android_version=${encode(androidVersion)}&device=${encode(device)}"

internal fun featureRequestUrl(language: AppLanguage): String = formUrl("feature_request", language)

private fun formUrl(form: String, language: AppLanguage): String =
    "https://github.com/bubblespark/Tidilo/issues/new?template=$form${if (language.isJapanese) "_ja" else ""}.yml"

private fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8)

internal fun openFeedbackForm(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).apply {
            // Only a browser matches: the GitHub app would take the link, and can lose the values in it.
            selector = Intent(Intent.ACTION_VIEW, "https:".toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        })
    }.onFailure {
        Toast.makeText(context, context.getString(R.string.bookmark_could_not_open_browser), Toast.LENGTH_SHORT).show()
    }
}
