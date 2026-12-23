package me.bubblespark.tidilo.config

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/** This context with resources in the language chosen in the app, which can differ from the device language. */
internal fun Context.withAppLanguage(): Context {
    val preferences = getSharedPreferences("tidilo_app_config_prefs", Context.MODE_PRIVATE)
    val locale = Locale.forLanguageTag(preferences.getString("app_language", null) ?: AppLanguage.ENGLISH.code)
    return createConfigurationContext(Configuration(resources.configuration).apply {
        setLocale(locale)
        setLayoutDirection(locale)
    })
}
