package me.bubblespark.tidilo.ui.util

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration
import java.util.Locale
import me.bubblespark.tidilo.config.AppLanguage
import me.bubblespark.tidilo.config.translatedLocale

/** The locale of the text on this screen, for formatting dates. */
@Composable
@ReadOnlyComposable
internal fun currentAppLocale(): Locale = translatedLocale(LocalConfiguration.current.locales[0])

/** The language of the text on this screen, for content that Tidilo has or creates in each language. */
@Composable
@ReadOnlyComposable
internal fun currentAppLanguage(): AppLanguage = AppLanguage.of(currentAppLocale())
