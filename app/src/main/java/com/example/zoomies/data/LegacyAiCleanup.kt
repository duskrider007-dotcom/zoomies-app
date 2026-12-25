package com.example.zoomies.data

import android.content.Context
import android.util.Log
import androidx.work.WorkManager

/**
 * Cancels AI trip-summary work queued by older builds.
 *
 * The AI feature was removed and its Worker classes deleted with it, so any leftover work in
 * WorkManager's database can never run successfully. This only touches WorkManager bookkeeping:
 * no user data files are deleted (the old summaries folder and prefs are left alone).
 *
 * Names/tags are the ones the removed scheduler used: per-trip jobs were tagged
 * `trip-summary-work` (and had unique names `trip-summary-<tripId>`, covered by that tag),
 * while the backfill jobs carried no tags and used the two fixed unique names below.
 */
object LegacyAiCleanup {

    private const val TAG = "LegacyAiCleanup"
    private const val TRIP_SUMMARY_WORK_TAG = "trip-summary-work"
    private const val BACKFILL_WORK = "trip-summary-backfill"
    private const val BACKFILL_FORCE_WORK = "trip-summary-regenerate-all"

    fun cancelLeftoverWork(context: Context) {
        val workManager = WorkManager.getInstance(context.applicationContext)
        runCatching { workManager.cancelAllWorkByTag(TRIP_SUMMARY_WORK_TAG) }
            .onFailure { Log.w(TAG, "Could not cancel leftover legacy summary work by tag", it) }
        runCatching { workManager.cancelUniqueWork(BACKFILL_WORK) }
            .onFailure { Log.w(TAG, "Could not cancel leftover legacy summary backfill work", it) }
        runCatching { workManager.cancelUniqueWork(BACKFILL_FORCE_WORK) }
            .onFailure { Log.w(TAG, "Could not cancel leftover legacy summary regenerate work", it) }
    }
}
