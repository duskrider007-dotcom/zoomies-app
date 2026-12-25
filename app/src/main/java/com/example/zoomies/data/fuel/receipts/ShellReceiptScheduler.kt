package com.example.zoomies.data.fuel.receipts

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * Schedules the Shell receipt sync.
 *
 * A unique 6-hour periodic job keeps the feed in step while the app is closed; one-time jobs
 * cover "Sync now" and the nudge after a trip finishes. All work needs a network connection and
 * backs off exponentially from a minute. Nothing is enqueued while no link is saved.
 */
object ShellReceiptScheduler {

    private const val PERIODIC_WORK = "shell-receipts-periodic"
    private const val SYNC_WORK = "shell-receipts-sync"
    private const val PERIOD_HOURS = 6L
    private const val STARTUP_SYNC_DELAY_MS = 0L
    private const val TRIP_FINISHED_DELAY_MS = 60_000L
    private const val STALE_AFTER_MS = 60 * 60_000L

    /** App start: keep the periodic job and sync at once when the last run is over an hour old. */
    suspend fun ensureScheduled(context: Context) {
        val appContext = context.applicationContext
        if (ShellReceiptServices.settings(appContext).load() == null) return

        val manager = WorkManager.getInstance(appContext)
        val periodic = PeriodicWorkRequestBuilder<ShellReceiptSyncWorker>(PERIOD_HOURS, TimeUnit.HOURS)
            .setConstraints(networkConstraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        manager.enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.KEEP, periodic)

        val store = ShellReceiptServices.store(appContext)
        store.ensureLoaded()
        val lastSyncMs = store.status.value?.atMs ?: 0L
        if (lastSyncMs == 0L || System.currentTimeMillis() - lastSyncMs > STALE_AFTER_MS) {
            syncNow(appContext)
        }
    }

    /** Fetch as soon as WorkManager allows (the Settings "Sync now" button). */
    fun syncNow(context: Context) = enqueueOneTime(context, STARTUP_SYNC_DELAY_MS)

    /** A brief delay after a trip finishes, so the trip file is complete before reading it. */
    fun syncSoon(context: Context) = enqueueOneTime(context, TRIP_FINISHED_DELAY_MS)

    /** Called when the link is removed. */
    fun cancelAll(context: Context) {
        val manager = WorkManager.getInstance(context.applicationContext)
        manager.cancelUniqueWork(PERIODIC_WORK)
        manager.cancelUniqueWork(SYNC_WORK)
    }

    private fun enqueueOneTime(context: Context, initialDelayMs: Long) {
        val request = OneTimeWorkRequestBuilder<ShellReceiptSyncWorker>()
            .setInitialDelay(initialDelayMs, TimeUnit.MILLISECONDS)
            .setConstraints(networkConstraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(SYNC_WORK, ExistingWorkPolicy.REPLACE, request)
    }

    private fun networkConstraints(): Constraints =
        Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
}
