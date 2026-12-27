package com.btsoftware.bios.service

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.btsoftware.bios.BtBiosApplication
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/** Approximate watchdog; WorkManager may be deferred by Doze/OEM power settings. */
class WatchdogWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as BtBiosApplication
        return try {
            app.container.withExecution { onWatchdog() }
            Result.success()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            Log.w(TAG, "Watchdog could not run", error)
            Result.retry()
        }
    }

    companion object {
        const val NAME = "btbios_watchdog"
        private const val TAG = "BtBiosWatchdog"

        fun enqueue(context: Context) {
            val request = PeriodicWorkRequestBuilder<WatchdogWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request,
            )
        }
    }
}
