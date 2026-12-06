package me.bubblespark.tidilo.data.rss

import android.content.Intent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RssScheduleReceiverTest {
    @Test
    fun isClockChangeActionAcceptsOnlyManifestClockActions() {
        assertTrue(isClockChangeAction(Intent.ACTION_TIME_CHANGED))
        assertTrue(isClockChangeAction(Intent.ACTION_TIMEZONE_CHANGED))
        assertFalse(isClockChangeAction(null))
        assertFalse(isClockChangeAction(""))
        assertFalse(isClockChangeAction(Intent.ACTION_BOOT_COMPLETED))
        assertFalse(isClockChangeAction(Intent.ACTION_TIME_TICK))
    }
}
