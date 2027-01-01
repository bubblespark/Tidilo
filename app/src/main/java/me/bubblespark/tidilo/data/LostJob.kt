package me.bubblespark.tidilo.data

import android.app.ActivityManager
import android.app.ActivityManager.RunningAppProcessInfo
import android.app.job.JobScheduler
import android.content.Context
import java.util.UUID
import kotlinx.coroutines.delay

/**
 * Whether the running worker [workId] has lost its job. When Android starts the process for a job, WorkManager 2.12.0 can
 * schedule the same work again at that moment. Android then takes the job for finished while the worker runs on, and
 * freezes the process about 10 s later. The importance alone does not tell: WorkManager begins delayed work of a living
 * process before its job, and that job is still to come.
 */
internal fun hasLostJob(context: Context, workId: UUID): Boolean =
    isJobLost(importance()) { hasJob(context, workId) }

/** Not lost while the jobs cannot be read, which WorkManager also expects of some devices, so that the work goes on. */
internal fun isJobLost(importance: Int, hasJob: () -> Boolean): Boolean =
    importance >= RunningAppProcessInfo.IMPORTANCE_CACHED && try {
        !hasJob()
    } catch (_: Exception) {
        false
    }

/**
 * Whether a waiting or running job names [workId]. WorkManager puts the ID of the work into the extras of its job, among
 * values of other types, for which `getString` would log a warning.
 */
@Suppress("DEPRECATION") // The typed calls need to know the type of the value.
internal fun hasJob(context: Context, workId: UUID): Boolean =
    context.getSystemService(JobScheduler::class.java).pendingJobsInAllNamespaces.values.flatten()
        .any { job -> job.extras.keySet().any { job.extras.get(it) == workId.toString() } }

/** For a worker that retries after a lost job. A bound, should the check ever be wrong on a phone. */
internal const val MAX_LOST_JOB_RETRIES = 3

/** For a worker that asks once, before it begins. Waits until a loss would show, but not while the app is on screen. */
internal suspend fun losesJobAtStart(context: Context, workId: UUID): Boolean {
    if (importance() <= RunningAppProcessInfo.IMPORTANCE_VISIBLE) return false
    delay(1_000)
    return hasLostJob(context, workId)
}

private fun importance() = RunningAppProcessInfo().also(ActivityManager::getMyMemoryState).importance
