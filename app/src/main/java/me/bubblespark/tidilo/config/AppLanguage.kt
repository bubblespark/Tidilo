package me.bubblespark.tidilo.config

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import java.util.Locale

/**
 * The languages Tidilo is translated into. The default resources are English.
 * A new language also goes into `localeFilters` in app/build.gradle.kts.
 */
enum class AppLanguage(val code: String, val displayName: String) {
    ENGLISH("en", "English"),
    JAPANESE("ja", "日本語");

    val isJapanese: Boolean
        get() = this == JAPANESE

    companion object {
        /** The language Tidilo shows for [locale]: English when it has no translation. */
        fun of(locale: Locale): AppLanguage = entries.firstOrNull { it.code == locale.language } ?: ENGLISH
    }
}

/** [locale] with its region, or English when Tidilo has no translation, so that dates match the text around them. */
internal fun translatedLocale(locale: Locale?): Locale =
    locale?.takeIf { candidate -> AppLanguage.entries.any { it.code == candidate.language } } ?: Locale.ENGLISH

/** The language chosen for Tidilo here or in Android's settings, or null while it follows the device. */
internal fun Context.chosenAppLanguage(): AppLanguage? =
    getSystemService(LocaleManager::class.java).applicationLocales.takeIf { !it.isEmpty }?.let { AppLanguage.of(it[0]) }

/**
 * This context in the chosen language, for text outside a screen. Android delivers a new language to the process later,
 * and to a cached process only when it is used again, so the resources can still have the language before it.
 */
internal fun Context.inChosenLanguage(): Context {
    val chosen = chosenAppLanguage() ?: return this
    if (AppLanguage.of(resources.configuration.locales[0]) == chosen) return this
    return createConfigurationContext(Configuration().apply { setLocale(Locale.forLanguageTag(chosen.code)) })
}

/** Android stores the choice, applies it to the whole process, and recreates the Activity. Null follows the device. */
internal fun Context.chooseAppLanguage(language: AppLanguage?) {
    getSystemService(LocaleManager::class.java).applicationLocales =
        language?.let { LocaleList.forLanguageTags(it.code) } ?: LocaleList.getEmptyLocaleList()
}
