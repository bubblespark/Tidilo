package me.bubblespark.tidilo.ui.screens.settings

import me.bubblespark.tidilo.config.AppLanguage
import org.junit.Assert.assertEquals
import org.junit.Test

private const val NEW_ISSUE = "https://github.com/bubblespark/Tidilo/issues/new"

class FeedbackLinkTest {
    @Test
    fun bugReportHoldsOnlyTheThreeValues() {
        val values = "&app_version=0.7.0&android_version=17&device=A%2BB+%26+C+%231"
        assertEquals("$NEW_ISSUE?template=bug_report.yml$values", bugReportUrl(AppLanguage.ENGLISH, "0.7.0", "17", "A+B & C #1"))
        assertEquals("$NEW_ISSUE?template=bug_report_ja.yml$values", bugReportUrl(AppLanguage.JAPANESE, "0.7.0", "17", "A+B & C #1"))
    }

    @Test
    fun featureRequestHoldsNoValues() {
        assertEquals("$NEW_ISSUE?template=feature_request.yml", featureRequestUrl(AppLanguage.ENGLISH))
        assertEquals("$NEW_ISSUE?template=feature_request_ja.yml", featureRequestUrl(AppLanguage.JAPANESE))
    }
}
