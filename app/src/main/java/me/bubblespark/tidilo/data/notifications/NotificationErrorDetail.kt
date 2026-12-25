package me.bubblespark.tidilo.data.notifications

/** The diagnostic stored for a failed article; [failureText] turns it into the text a notification shows. */
fun notificationErrorDetail(error: Throwable): String = error.message?.trim()?.take(500).orEmpty()
