package com.example.zoomies.data.fuel.receipts

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import java.io.IOException

/**
 * Runs one Shell receipt sync. The status and any owner-readable error live in
 * [ShellReceiptStore]; the result only tells WorkManager whether to try again.
 *
 * A network failure is retried with the scheduler's exponential backoff, a few times, before
 * giving up until the next periodic run. Any other failure is not retried: repeating it would
 * just hit the same broken link or malformed feed.
 */
class ShellReceiptSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = try {
        ShellReceiptSync.run(applicationContext)
        Result.success()
    } catch (_: IOException) {
        if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.success()
    } catch (_: Exception) {
        Result.success()
    }

    companion object {
        private const val MAX_ATTEMPTS = 5
    }
}
