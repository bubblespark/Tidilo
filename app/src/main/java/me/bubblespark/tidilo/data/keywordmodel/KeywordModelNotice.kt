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
