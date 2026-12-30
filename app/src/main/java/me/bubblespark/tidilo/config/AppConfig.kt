package me.bubblespark.tidilo.config

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import java.util.Locale
import me.bubblespark.tidilo.TidiloApplication
import me.bubblespark.tidilo.data.CollectionSort
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * App-wide configuration and feature flag management.
 */
object AppConfig {
    private const val PREFS_NAME = "tidilo_app_config_prefs"
    private const val KEY_LEGACY_LANGUAGE = "app_language"
    private const val KEY_APP_THEME = "app_theme"
    private const val KEY_BACKGROUND_MOTION = "background_motion"
    private const val KEY_BACKGROUND_PALETTE = "background_palette"
    private const val KEY_OVERLAY_BLUR_ENABLED = "overlay_blur_enabled"
    private const val KEY_SHARE_ANIMATION_ENABLED = "share_animation_enabled"
    private const val KEY_KEYWORD_TAGGING_ENABLED = "keyword_tagging_enabled"
    private const val KEY_KEYWORD_OFFER_CLOSED_AT = "keyword_offer_closed_at"
    private const val KEY_KEYWORD_INTRO_DISMISSED = "keyword_intro_dismissed"
    private const val KEY_DISMISSED_KEYWORD_MODEL_FAILURE = "dismissed_keyword_model_failure"
    private const val KEY_ANNOUNCED_KEYWORD_MODEL = "announced_keyword_model"
    private const val KEY_PRIVATE_CONTENT_VISIBLE = "private_content_visible"
    private const val KEY_LEGACY_NSFW_CONTENT_VISIBLE = "nsfw_content_visible"
    private const val KEY_PRIVATE_CONTENT_BOOKMARKABLE = "private_content_bookmarkable"
    private const val KEY_LEGACY_NSFW_CONTENT_BOOKMARKABLE = "nsfw_content_bookmarkable"
    private const val KEY_COLLECTION_SORT = "collection_sort"
    private const val KEY_AI_ANALYSIS_MODE = "ai_analysis_mode"

    private val prefs by lazy {
        TidiloApplication.instance.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    /**
     * Versions up to 0.6.5 kept the chosen language in [preferences]. Passes it to [choose] once, because Android
     * keeps it now ([chooseAppLanguage]). Without a choice, [choose] is not called and Tidilo follows the device.
     */
    internal fun handOverLegacyLanguage(
        preferences: SharedPreferences = prefs,
        choose: (AppLanguage) -> Unit
    ) {
        if (!preferences.contains(KEY_LEGACY_LANGUAGE)) return
        val code = runCatching { preferences.getString(KEY_LEGACY_LANGUAGE, null) }.getOrNull()
        if (code != null) choose(AppLanguage.of(Locale.forLanguageTag(code)))
        // Written before returning: a key left behind by a killed process would undo a later choice of the user.
        preferences.edit(commit = true) { remove(KEY_LEGACY_LANGUAGE) }
    }

    // Theme setting (Default: DEFAULT)
    private val _currentTheme = MutableStateFlow(
        AppTheme.fromCode(
            // Safely initialize with fallback when Application context is not yet attached (e.g., unit tests)
            runCatching { prefs.getString(KEY_APP_THEME, AppTheme.DEFAULT.code) }
                .getOrNull() ?: AppTheme.DEFAULT.code
        )
    )
    val currentTheme: StateFlow<AppTheme> = _currentTheme.asStateFlow()

    fun setTheme(theme: AppTheme) {
        _currentTheme.value = theme
        val _ = runCatching {
            prefs.edit { putString(KEY_APP_THEME, theme.code) }
        }
    }

    // Moving background of Discover, Library, and Search (default: none, the theme's own background)
    private val _backgroundMotion = MutableStateFlow(
        BackgroundMotion.fromCode(runCatching { prefs.getString(KEY_BACKGROUND_MOTION, null) }.getOrNull())
    )
    val backgroundMotion: StateFlow<BackgroundMotion> = _backgroundMotion.asStateFlow()

    fun setBackgroundMotion(motion: BackgroundMotion) {
        _backgroundMotion.value = motion
        val _ = runCatching { prefs.edit { putString(KEY_BACKGROUND_MOTION, motion.code) } }
    }

    private val _backgroundPalette = MutableStateFlow(
        BackgroundPalette.fromCode(runCatching { prefs.getString(KEY_BACKGROUND_PALETTE, null) }.getOrNull())
    )
    val backgroundPalette: StateFlow<BackgroundPalette> = _backgroundPalette.asStateFlow()

    fun setBackgroundPalette(palette: BackgroundPalette) {
        _backgroundPalette.value = palette
        val _ = runCatching { prefs.edit { putString(KEY_BACKGROUND_PALETTE, palette.code) } }
    }

    private val _overlayBlurEnabled = MutableStateFlow(
        runCatching { readOverlayBlurPreference(prefs) }.getOrDefault(true)
    )
    val overlayBlurEnabled: StateFlow<Boolean> = _overlayBlurEnabled.asStateFlow()

    fun setOverlayBlurEnabled(enabled: Boolean) {
        _overlayBlurEnabled.value = enabled
        val _ = runCatching { prefs.edit { putBoolean(KEY_OVERLAY_BLUR_ENABLED, enabled) } }
    }

    internal fun readOverlayBlurPreference(preferences: SharedPreferences): Boolean =
        runCatching { preferences.getBoolean(KEY_OVERLAY_BLUR_ENABLED, true) }.getOrDefault(true)

    // The indicator and result card over the app a page is shared from (default: true)
    private val _shareAnimationEnabled = MutableStateFlow(
        runCatching { prefs.getBoolean(KEY_SHARE_ANIMATION_ENABLED, true) }.getOrDefault(true)
    )
    val shareAnimationEnabled: StateFlow<Boolean> = _shareAnimationEnabled.asStateFlow()

    fun setShareAnimationEnabled(enabled: Boolean) {
        _shareAnimationEnabled.value = enabled
        val _ = runCatching { prefs.edit { putBoolean(KEY_SHARE_ANIMATION_ENABLED, enabled) } }
    }

    // The switch alone (default: true). KeywordModelStore.taggingOn tells whether tagging is on.
    private val _keywordTaggingSwitch = MutableStateFlow(
        runCatching { prefs.getBoolean(KEY_KEYWORD_TAGGING_ENABLED, true) }.getOrDefault(true)
    )
    val keywordTaggingSwitch: StateFlow<Boolean> = _keywordTaggingSwitch.asStateFlow()

    fun setKeywordTaggingSwitch(on: Boolean) {
        _keywordTaggingSwitch.value = on
        val _ = runCatching { prefs.edit { putBoolean(KEY_KEYWORD_TAGGING_ENABLED, on) } }
    }

    // When the user closed the offer for existing bookmarks on Discover; 0 for never.
    private val _keywordOfferClosedAt = MutableStateFlow(
        runCatching { prefs.getLong(KEY_KEYWORD_OFFER_CLOSED_AT, 0) }.getOrDefault(0)
    )
    val keywordOfferClosedAt: StateFlow<Long> = _keywordOfferClosedAt.asStateFlow()

    fun closeKeywordOffer(at: Long) {
        _keywordOfferClosedAt.value = at
        val _ = runCatching { prefs.edit { putLong(KEY_KEYWORD_OFFER_CLOSED_AT, at) } }
    }

    // "Don't show again" on the Discover card that offers the keyword model
    private val _keywordIntroDismissed = MutableStateFlow(
        runCatching { prefs.getBoolean(KEY_KEYWORD_INTRO_DISMISSED, false) }.getOrDefault(false)
    )
    val keywordIntroDismissed: StateFlow<Boolean> = _keywordIntroDismissed.asStateFlow()

    fun dismissKeywordIntro() {
        _keywordIntroDismissed.value = true
        val _ = runCatching { prefs.edit { putBoolean(KEY_KEYWORD_INTRO_DISMISSED, true) } }
    }

    // The failed download that the user answered by deleting the files. WorkManager keeps reporting it for a day.
    private val _dismissedKeywordModelFailure = MutableStateFlow(
        runCatching { prefs.getString(KEY_DISMISSED_KEYWORD_MODEL_FAILURE, null) }.getOrNull()
    )
    val dismissedKeywordModelFailure: StateFlow<String?> = _dismissedKeywordModelFailure.asStateFlow()

    fun dismissKeywordModelFailure(id: String) {
        _dismissedKeywordModelFailure.value = id
        val _ = runCatching { prefs.edit { putString(KEY_DISMISSED_KEYWORD_MODEL_FAILURE, id) } }
    }

    /** Number of the keyword model that the Notification screen has announced last; 0 for none. */
    internal var announcedKeywordModel: Int
        get() = runCatching { prefs.getInt(KEY_ANNOUNCED_KEYWORD_MODEL, 0) }.getOrDefault(0)
        set(number) { val _ = runCatching { prefs.edit { putInt(KEY_ANNOUNCED_KEYWORD_MODEL, number) } } }

    internal fun readBooleanPreferenceWithLegacyFallback(
        preferences: SharedPreferences,
        key: String,
        legacyKey: String,
        defaultValue: Boolean = true
    ): Boolean = runCatching {
        when {
            preferences.contains(key) -> preferences.getBoolean(key, defaultValue)
            preferences.contains(legacyKey) -> {
                val migrated = preferences.getBoolean(legacyKey, defaultValue)
                preferences.edit { putBoolean(key, migrated); remove(legacyKey) }
                migrated
            }
            else -> defaultValue
        }
    }.getOrDefault(defaultValue)

    // Private content visibility flag (default: true).
    // Outer runCatching guards lazy `prefs` evaluation when TidiloApplication.instance is uninitialized in JVM tests.
    private val _isPrivateContentVisible = MutableStateFlow(
        runCatching {
            readBooleanPreferenceWithLegacyFallback(
                prefs,
                KEY_PRIVATE_CONTENT_VISIBLE,
                KEY_LEGACY_NSFW_CONTENT_VISIBLE,
                true
            )
        }.getOrDefault(true)
    )
    val isPrivateContentVisible: StateFlow<Boolean> = _isPrivateContentVisible.asStateFlow()

    fun setPrivateContentVisible(visible: Boolean) {
        _isPrivateContentVisible.value = visible
        val _ = runCatching {
            prefs.edit { putBoolean(KEY_PRIVATE_CONTENT_VISIBLE, visible) }
        }
    }

    // Private content bookmarking allowed flag (default: true).
    // Outer runCatching guards lazy `prefs` evaluation when TidiloApplication.instance is uninitialized in JVM tests.
    private val _isPrivateContentBookmarkable = MutableStateFlow(
        runCatching {
            readBooleanPreferenceWithLegacyFallback(
                prefs,
                KEY_PRIVATE_CONTENT_BOOKMARKABLE,
                KEY_LEGACY_NSFW_CONTENT_BOOKMARKABLE,
                true
            )
        }.getOrDefault(true)
    )
    val isPrivateContentBookmarkable: StateFlow<Boolean> = _isPrivateContentBookmarkable.asStateFlow()

    fun setPrivateContentBookmarkable(bookmarkable: Boolean) {
        _isPrivateContentBookmarkable.value = bookmarkable
        val _ = runCatching {
            prefs.edit { putBoolean(KEY_PRIVATE_CONTENT_BOOKMARKABLE, bookmarkable) }
        }
    }

    // Order of the Library's collections and of the sheets that assign them (default: newest first).
    private val _collectionSort = MutableStateFlow(
        runCatching { CollectionSort.valueOf(prefs.getString(KEY_COLLECTION_SORT, null).orEmpty()) }.getOrDefault(CollectionSort.NEWEST)
    )
    val collectionSort: StateFlow<CollectionSort> = _collectionSort.asStateFlow()

    fun setCollectionSort(sort: CollectionSort) {
        _collectionSort.value = sort
        val _ = runCatching { prefs.edit { putString(KEY_COLLECTION_SORT, sort.name) } }
    }

    private val aiAnalysisPreference = AiAnalysisPreference(
        runCatching { prefs.getString(KEY_AI_ANALYSIS_MODE, null) }.getOrNull()?.let(AiAnalysisMode::fromCode)
    ) { mode -> val _ = runCatching { prefs.edit { putString(KEY_AI_ANALYSIS_MODE, mode.code) } } }
    val aiAnalysisMode: StateFlow<AiAnalysisMode> = aiAnalysisPreference.mode

    fun setAiAnalysisMode(mode: AiAnalysisMode) {
        aiAnalysisPreference.setMode(mode)
    }

    internal suspend fun initializeAiAnalysisMode(isAiCoreAppInstalled: () -> Boolean) {
        aiAnalysisPreference.initializeAtLaunch(isAiCoreAppInstalled) { me.bubblespark.tidilo.data.AiCoreAvailability.check() }
    }

}
