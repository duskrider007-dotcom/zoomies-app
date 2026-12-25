package com.example.zoomies.data.fuel.receipts

import android.content.Context
import com.example.zoomies.data.TelemetryRepository
import com.example.zoomies.data.fuel.FuelFillUp
import com.example.zoomies.data.model.TripPoint
import com.example.zoomies.data.model.TripSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * One Shell receipt sync: fetch the feed, parse the new receipts, compare each with the fuel
 * gauge and either import the fill-up or put it in the review list.
 *
 * A process-wide [Mutex] serialises runs: the periodic worker, the "Sync now" button and the
 * trip-finished trigger can all ask at once, and two overlapping runs would fetch and import the
 * same receipts twice.
 *
 * The fuel gauge is read from the points of the trip before and the trip after the pump time
 * (concatenated), because a pay-at-pump stop is usually inside one trip. The trip still being
 * recorded is never loaded: its points are not final, so the receipt waits for a later sync.
 */
object ShellReceiptSync {

    private val mutex = Mutex()

    /** Returns null when no link is saved. Throws [IOException] so the worker can retry. */
    suspend fun run(context: Context): ShellSyncStatus? = mutex.withLock {
        withContext(Dispatchers.IO) { runLocked(context.applicationContext) }
    }

    private suspend fun runLocked(context: Context): ShellSyncStatus? {
        val settings = ShellReceiptServices.settings(context)
        val link = settings.load() ?: return null
        val store = ShellReceiptServices.store(context)
        val snapshot = store.snapshot()
        val nowMs = System.currentTimeMillis()

        val feed = try {
            ShellReceiptClient().fetch(link, snapshot.lastEmailMs)
        } catch (e: ShellFeedException) {
            store.recordError(e.message ?: "The link didn't return receipts.", nowMs)
            return store.status.value
        } catch (e: IOException) {
            store.recordError("Couldn't reach the link: ${e.message ?: "network error"}", nowMs)
            throw e
        }

        val repo = TelemetryRepository.getInstance(context)
        repo.tripRecorder.awaitReady()
        repo.fuelStore.ensureLoaded()

        val handled = LinkedHashMap(snapshot.handled)
        // Receipts already handled, waiting, or waiting for the owner's review are not re-decided.
        val alreadySeen = buildSet {
            addAll(snapshot.handled.keys)
            addAll(snapshot.pending.map { it.receipt.messageId })
            addAll(snapshot.waiting.map { it.messageId })
        }
        val parsedNew = mutableListOf<ShellReceipt>()

        feed.receipts
            .filter { it.id !in alreadySeen }
            .forEach { raw ->
                when (val parsed = ShellReceiptParser.parse(raw)) {
                    is ShellParseResult.Parsed -> parsedNew += parsed.receipt
                    ShellParseResult.NotFuel -> handled[raw.id] = ReceiptOutcome.NOT_FUEL
                    is ShellParseResult.Unreadable -> handled[raw.id] = ReceiptOutcome.UNREADABLE
                }
            }

        // Waiting receipts are tried again first: their missing "after" gauge reading may exist now.
        val toEvaluate = (parsedNew + snapshot.waiting).sortedBy { it.pumpTimeMs }

        val currentTrip = repo.tripRecorder.currentTrip.value
        val trips = repo.tripRecorder.tripHistory.value + listOfNotNull(currentTrip)
        val recordingTripId = currentTrip?.id
        val pointsById = mutableMapOf<String, List<TripPoint>>()

        suspend fun pointsOf(trip: TripSession): List<TripPoint> =
            pointsById.getOrPut(trip.id) {
                repo.tripRecorder.loadFullTrip(trip.id)?.points.orEmpty()
            }

        val newPending = mutableListOf<PendingShellReceipt>()
        val waiting = mutableListOf<ShellReceipt>()
        val autoSaved = mutableListOf<FuelFillUp>()
        var saved = 0
        var merged = 0
        var skipped = 0

        for (receipt in toEvaluate) {
            val prev = trips.filter { it.startTime <= receipt.pumpTimeMs }
                .maxByOrNull { it.startTime }
            val next = trips.filter { it.startTime > receipt.pumpTimeMs }
                .minByOrNull { it.startTime }

            // The recording trip's points are not final; leave the decision for a later sync.
            val moreGaugeDataExpected = next == null ||
                prev?.id == recordingTripId || next.id == recordingTripId
            val points = buildList {
                if (prev != null && prev.id != recordingTripId) addAll(pointsOf(prev))
                if (next != null && next.id != recordingTripId) addAll(pointsOf(next))
            }

            val gauge = ReceiptGauge.around(points, receipt.pumpTimeMs)
            val decision = ShellReceiptMatcher.decide(
                receipt = receipt,
                gauge = gauge,
                moreGaugeDataExpected = moreGaugeDataExpected,
                existing = repo.fuelStore.fillUps.value,
                nowMs = nowMs
            )
            when (decision) {
                is ReceiptDecision.AutoSave -> {
                    repo.importReceiptFillUp(decision.fillUp)
                    repo.dismissFillUpSuggestionCovering(receipt.pumpTimeMs)
                    handled[receipt.messageId] = ReceiptOutcome.AUTO_SAVED
                    autoSaved += decision.fillUp
                    saved++
                }

                is ReceiptDecision.Merge -> {
                    repo.importReceiptFillUp(decision.fillUp)
                    repo.dismissFillUpSuggestionCovering(receipt.pumpTimeMs)
                    handled[receipt.messageId] = ReceiptOutcome.MERGED
                    autoSaved += decision.fillUp
                    merged++
                }

                is ReceiptDecision.Review -> newPending += decision.pending

                is ReceiptDecision.Skip -> {
                    handled[receipt.messageId] = decision.outcome
                    skipped++
                }

                ReceiptDecision.Wait -> waiting += receipt
            }
        }

        val maxEmailMs = maxOf(
            snapshot.lastEmailMs,
            feed.receipts.maxOfOrNull { it.emailMs } ?: 0L
        )
        val pendingTotal = (newPending + snapshot.pending)
            .filterNot { handled.containsKey(it.receipt.messageId) }
            .distinctBy { it.receipt.messageId }
            .size
        val status = ShellSyncStatus(
            atMs = nowMs,
            error = null,
            saved = saved,
            merged = merged,
            toReview = pendingTotal,
            skipped = skipped,
            waiting = waiting.size
        )
        store.applySync(
            lastEmailMs = maxEmailMs,
            handled = handled,
            waiting = waiting,
            newPending = newPending,
            status = status
        )

        ShellReceiptNotifier.notifySaved(context, autoSaved, nowMs)
        ShellReceiptNotifier.notifyReview(context, newPending, nowMs)
        return status
    }
}
