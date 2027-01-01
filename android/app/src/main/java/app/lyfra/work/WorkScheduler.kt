package app.lyfra.work

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.workDataOf
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

object WorkScheduler {
    const val HOURLY = "hourly"

    /** One periodic job every 30 min: collectors (incl. Health Connect), rules, and Claude's copy. */
    fun ensureScheduled(context: Context) {
        val req = PeriodicWorkRequestBuilder<HourlyWorker>(30, TimeUnit.MINUTES, 10, TimeUnit.MINUTES).build()
        // UPDATE: an existing install picks up the new interval without losing its place.
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(HOURLY, ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    /** "Sync now": runs every collector immediately, including Health Connect. */
    fun syncNow(context: Context) {
        val req = OneTimeWorkRequestBuilder<HourlyWorker>().setInputData(workDataOf(KEY_FORCE to true)).build()
        WorkManager.getInstance(context).enqueueUniqueWork("sync_now", ExistingWorkPolicy.KEEP, req) // never cancel a running backfill
    }
}
