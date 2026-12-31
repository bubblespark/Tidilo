package me.bubblespark.tidilo.data

import android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED
import android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** `LostJobTest` checks that the job of real work is found. */
class LostJobPolicyTest {
    @Test fun aJobIsLostOnlyInACachedProcessWithoutIt() {
        assertEquals(listOf(true, false, false, false), listOf(IMPORTANCE_CACHED to false, IMPORTANCE_CACHED to true,
            IMPORTANCE_SERVICE to false, IMPORTANCE_SERVICE to true).map { (importance, hasJob) -> isJobLost(importance) { hasJob } })
    }

    @Test fun workGoesOnWhenTheJobsCannotBeRead() {
        assertFalse(isJobLost(IMPORTANCE_CACHED) { throw NullPointerException("no answer") })
    }
}
