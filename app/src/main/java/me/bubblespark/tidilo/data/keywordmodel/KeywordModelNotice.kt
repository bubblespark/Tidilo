package me.bubblespark.tidilo.data.keywordmodel

import me.bubblespark.tidilo.data.ImportNotificationMessages
import me.bubblespark.tidilo.data.db.ImportNotificationEntity
import me.bubblespark.tidilo.data.db.NotificationType

/**
 * Tells once per wanted model that the one on the phone is another. Needs no network, because the wanted model comes
 * with the app. An end of the app before [remember] repeats the notice instead of losing it.
 */
internal suspend fun announceKeywordModelUpdate(
    store: KeywordModelStore,
    announced: Int,
    insert: suspend (ImportNotificationEntity) -> Unit,
    remember: (Int) -> Unit
) {
    val wanted = store.wanted.number
    val number = store.files().number
    if (number == null || number == wanted || announced == wanted) return
    insert(ImportNotificationEntity(type = NotificationType.INFO.name, domain = "", url = "",
        message = ImportNotificationMessages.KEYWORD_MODEL_UPDATE))
    remember(wanted)
}

/**
 * Tells that a downloaded model waits for the user's decision, unless its card is on the screen. Call it when the check
 * has ended.
 */
internal suspend fun announceKeywordModelDecision(
    store: KeywordModelStore,
    isScreenOpen: Boolean,
    insert: suspend (ImportNotificationEntity) -> Unit
) {
    if (isScreenOpen || store.status.value?.undecided == null) return
    insert(ImportNotificationEntity(type = NotificationType.INFO.name, domain = "", url = "",
        message = ImportNotificationMessages.KEYWORD_MODEL_DECISION))
}
