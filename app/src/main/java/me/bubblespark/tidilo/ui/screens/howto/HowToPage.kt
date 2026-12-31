package me.bubblespark.tidilo.ui.screens.howto

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import me.bubblespark.tidilo.R

/** The screen the button of an explanation page opens. */
enum class HowToTarget { DISCOVER, SEARCH, LIBRARY, RSS, PRIVATE, BACKUP, KEYWORD_MODEL, AI }

/** A line under a picture. Without an [icon] it shows its number. */
internal class HowToRow(@StringRes val text: Int, @DrawableRes val icon: Int? = null)

/** A picture and its [rows], which share the loop of the [scene] equally. */
internal class HowToPart(val scene: Scene, val rows: List<HowToRow>, @StringRes val heading: Int? = null) {
    /** The row that the scene shows at progress [t]. */
    fun row(t: Float): Int = (t * rows.size).toInt().coerceIn(rows.indices)
}

private fun steps(scene: Scene, vararg texts: Int, heading: Int? = null) = HowToPart(scene, texts.map { HowToRow(it) }, heading)

/** The explanation pages of the guide (docs/how_to_guide.md). A route holds the name. */
enum class HowToPage(
    @StringRes internal val title: Int,
    @StringRes internal val hint: Int,
    @StringRes internal val button: Int,
    val target: HowToTarget,
    internal vararg val parts: HowToPart
) {
    MEET(
        R.string.how_to_meet_title, R.string.how_to_meet_hint, R.string.how_to_meet_open, HowToTarget.DISCOVER,
        steps(MeetPageScene, R.string.how_to_meet_step_like, R.string.how_to_meet_step_collect, R.string.how_to_meet_step_closer)
    ),
    LIBRARY(
        R.string.how_to_library_title, R.string.how_to_library_hint, R.string.how_to_library_open, HowToTarget.LIBRARY,
        HowToPart(LibraryTabsScene, listOf(
            HowToRow(R.string.how_to_library_newest, R.drawable.ic_schedule),
            HowToRow(R.string.how_to_library_domain, R.drawable.ic_language),
            HowToRow(R.string.how_to_library_rss, R.drawable.ic_rss_feed),
            HowToRow(R.string.how_to_library_collection, R.drawable.ic_folder)
        ), R.string.how_to_library_browse),
        steps(LibraryGroupScene, R.string.how_to_library_step_press, R.string.how_to_library_step_add,
            R.string.how_to_library_step_check, heading = R.string.how_to_library_group)
    ),
    FIND(
        R.string.how_to_find_title, R.string.how_to_find_hint, R.string.how_to_find_open, HowToTarget.SEARCH,
        steps(FindPageScene, R.string.how_to_find_step_open, R.string.how_to_find_step_words, R.string.how_to_find_step_tag)
    ),
    RSS(
        R.string.how_to_rss_title, R.string.how_to_rss_hint, R.string.how_to_rss_open, HowToTarget.RSS,
        steps(RssPageScene, R.string.how_to_rss_step_add, R.string.how_to_rss_step_url, R.string.how_to_rss_step_interval)
    ),
    HIDE(
        R.string.how_to_hide_title, R.string.how_to_hide_hint, R.string.how_to_hide_open, HowToTarget.PRIVATE,
        steps(HidePageScene, R.string.how_to_hide_step_check, R.string.how_to_hide_step_switch, R.string.how_to_hide_step_gone)
    ),
    BACKUP(
        R.string.how_to_backup_title, R.string.how_to_backup_hint, R.string.backup_open_backup_restore, HowToTarget.BACKUP,
        steps(BackupPageScene, R.string.how_to_backup_step_start, R.string.how_to_backup_step_place, R.string.how_to_backup_step_restore)
    ),
    BROWSER(
        R.string.how_to_browser_title, R.string.how_to_browser_hint, R.string.backup_open_backup_restore, HowToTarget.BACKUP,
        steps(BrowserPageScene, R.string.how_to_browser_step_export, R.string.how_to_browser_step_choose, R.string.how_to_browser_step_add)
    ),
    KEYWORDS(
        R.string.keyword_model_intro_title, R.string.how_to_keywords_hint, R.string.keyword_model_open, HowToTarget.KEYWORD_MODEL,
        steps(KeywordsPageScene, R.string.how_to_keywords_step_download, R.string.how_to_keywords_step_new, R.string.how_to_keywords_step_start)
    ),
    AI(
        R.string.how_to_ai_title, R.string.how_to_ai_hint, R.string.ai_analysis_open_settings, HowToTarget.AI,
        steps(AiPageScene, R.string.how_to_ai_step_choose, R.string.how_to_ai_step_run, R.string.how_to_ai_step_apply)
    )
}
