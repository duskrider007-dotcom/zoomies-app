package com.example.zoomies.data.fuel.receipts

import android.util.Log
import com.example.zoomies.data.fuel.FuelFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Result of one sync run, shown in the settings UI. */
data class ShellSyncStatus(
    val atMs: Long,
    val error: String?,
    val saved: Int,
    val merged: Int,
    val toReview: Int,
    val skipped: Int,
    val waiting: Int
)

/** Everything a sync needs to know about previous runs. */
data class ShellReceiptSnapshot(
    val lastEmailMs: Long,
    val handled: Map<String, ReceiptOutcome>,
    val waiting: List<ShellReceipt>,
    val pending: List<PendingShellReceipt>
)

/**
 * The receipt sync state: which messages were handled, which are waiting for more gauge data,
 * which need the owner's review, and how the last sync went.
 *
 * Persisted to `files/fuel/shell_receipts.json` in the same way as [com.example.zoomies.data.fuel.FillUpSuggestionStore]:
 * a mutex serialises every operation, writes go through a tmp file + rename, a missing or corrupt
 * file reads as empty, and a failed write is logged but never takes a sync down.
 *
 * [pending] is what the Trips screen shows; it is always newest pump time first.
 */
class ShellReceiptStore(private val filesDir: File) {

    private val file = File(FuelFiles.fuelDir(filesDir), FILE_NAME)
    private val mutex = Mutex()

    @Volatile private var loaded = false
    @Volatile private var state = State()

    private val _pending = MutableStateFlow<List<PendingShellReceipt>>(emptyList())
    val pending: StateFlow<List<PendingShellReceipt>> = _pending.asStateFlow()

    private val _status = MutableStateFlow<ShellSyncStatus?>(null)
    val status: StateFlow<ShellSyncStatus?> = _status.asStateFlow()

    private data class State(
        val lastEmailMs: Long = 0L,
        val handled: Map<String, ReceiptOutcome> = emptyMap(),
        val waiting: List<ShellReceipt> = emptyList(),
        val pending: List<PendingShellReceipt> = emptyList(),
        val status: ShellSyncStatus? = null
    )

    suspend fun ensureLoaded() = withContext(Dispatchers.IO) {
        if (loaded) return@withContext
        mutex.withLock {
            if (!loaded) {
                publish(readState())
                loaded = true
            }
        }
    }

    suspend fun snapshot(): ShellReceiptSnapshot = withContext(Dispatchers.IO) {
        ensureLoaded()
        mutex.withLock {
            val current = state
            ShellReceiptSnapshot(
                lastEmailMs = current.lastEmailMs,
                handled = current.handled,
                waiting = current.waiting,
                pending = current.pending
            )
        }
    }

    /**
     * After a sync: merges handled, replaces waiting, adds new pending (dedup by messageId; drop
     * any now handled), lastEmailMs = max.
     */
    suspend fun applySync(
        lastEmailMs: Long,
        handled: Map<String, ReceiptOutcome>,
        waiting: List<ShellReceipt>,
        newPending: List<PendingShellReceipt>,
        status: ShellSyncStatus
    ) = mutate { current ->
        val mergedHandled = LinkedHashMap(current.handled)
        mergedHandled.putAll(handled)

        // New decisions replace older pending entries for the same message.
        val byId = LinkedHashMap<String, PendingShellReceipt>()
        (newPending + current.pending).forEach { entry ->
            byId.putIfAbsent(entry.receipt.messageId, entry)
        }
        val nextPending = byId.values
            .filterNot { mergedHandled.containsKey(it.receipt.messageId) }
            .sortedByDescending { it.receipt.pumpTimeMs }

        current.copy(
            lastEmailMs = maxOf(current.lastEmailMs, lastEmailMs),
            handled = mergedHandled,
            waiting = waiting,
            pending = nextPending,
            status = status
        )
    }

    /** Keeps the last counts but records the failure, so the settings line can explain it. */
    suspend fun recordError(message: String, atMs: Long) = mutate { current ->
        val last = current.status
        current.copy(
            status = last?.copy(atMs = atMs, error = message)
                ?: ShellSyncStatus(atMs, message, 0, 0, 0, 0, 0)
        )
    }

    /** User acted on a review row (ADDED or SKIPPED_BY_USER): removes it from pending, marks handled. */
    suspend fun resolvePending(messageId: String, outcome: ReceiptOutcome) = mutate { current ->
        val handled = LinkedHashMap(current.handled)
        handled[messageId] = outcome
        current.copy(
            handled = handled,
            pending = current.pending.filterNot { it.receipt.messageId == messageId }
        )
    }

    suspend fun resolveAllPending(outcome: ReceiptOutcome) = mutate { current ->
        val handled = LinkedHashMap(current.handled)
        current.pending.forEach { handled[it.receipt.messageId] = outcome }
        current.copy(handled = handled, pending = emptyList())
    }

    /** "Clear all app data": forget the whole receipt history. */
    suspend fun clearAll() = mutate { State() }

    // -------------------------------------------------------------------------------------
    // Internals
    // -------------------------------------------------------------------------------------

    private suspend fun mutate(block: (State) -> State) = withContext(Dispatchers.IO) {
        if (!loaded) {
            mutex.withLock {
                if (!loaded) {
                    publish(readState())
                    loaded = true
                }
            }
        }
        mutex.withLock {
            val next = block(state)
            publish(next)
            write(next)
        }
    }

    /** Updates the in-memory state and the flows; does not touch the disk. */
    private fun publish(next: State) {
        state = next
        _pending.value = next.pending
        _status.value = next.status
    }

    // -------------------------------------------------------------------------------------
    // JSON (tolerant in, best-effort out)
    // -------------------------------------------------------------------------------------

    private fun readState(): State {
        if (!file.isFile) return State()
        return try {
            val root = JSONObject(file.readText())

            val handled = LinkedHashMap<String, ReceiptOutcome>()
            val handledObj = root.optJSONObject("handled") ?: JSONObject()
            handledObj.keys().forEach { messageId ->
                val outcome = outcomeByName(handledObj.optString(messageId, "")) ?: return@forEach
                handled[messageId] = outcome
            }

            val waiting = mutableListOf<ShellReceipt>()
            val waitingArray = root.optJSONArray("waiting") ?: JSONArray()
            for (i in 0 until waitingArray.length()) {
                val obj = waitingArray.optJSONObject(i) ?: continue
                decodeReceipt(obj)?.let { waiting += it }
            }

            val pending = mutableListOf<PendingShellReceipt>()
            val pendingArray = root.optJSONArray("pending") ?: JSONArray()
            for (i in 0 until pendingArray.length()) {
                val obj = pendingArray.optJSONObject(i) ?: continue
                val receipt = obj.optJSONObject("receipt")?.let { decodeReceipt(it) } ?: continue
                val reason = reasonByName(obj.optString("reason", "")) ?: continue
                pending += PendingShellReceipt(
                    receipt = receipt,
                    reason = reason,
                    gaugeRiseLitres = if (obj.isNull("gaugeRiseLitres")) {
                        null
                    } else {
                        obj.optDouble("gaugeRiseLitres", Double.NaN).takeIf { it.isFinite() }
                    },
                    filledToFull = obj.optBoolean("filledToFull", true)
                )
            }

            State(
                lastEmailMs = root.optLong("lastEmailMs", 0L),
                handled = handled,
                waiting = waiting,
                pending = pending.sortedByDescending { it.receipt.pumpTimeMs },
                status = root.optJSONObject("status")?.let { decodeStatus(it) }
            )
        } catch (_: Exception) {
            State()
        }
    }

    private fun write(current: State) {
        try {
            val dir = FuelFiles.fuelDir(filesDir)
            if (!dir.exists()) dir.mkdirs()

            val root = JSONObject().apply {
                put("version", VERSION)
                put("lastEmailMs", current.lastEmailMs)

                val handled = JSONObject()
                current.handled.forEach { (messageId, outcome) -> handled.put(messageId, outcome.name) }
                put("handled", handled)

                put("waiting", JSONArray().apply { current.waiting.forEach { put(encodeReceipt(it)) } })

                put("pending", JSONArray().apply {
                    current.pending.forEach { entry ->
                        put(JSONObject().apply {
                            put("receipt", encodeReceipt(entry.receipt))
                            put("reason", entry.reason.name)
                            entry.gaugeRiseLitres?.let { put("gaugeRiseLitres", it) }
                            put("filledToFull", entry.filledToFull)
                        })
                    }
                })

                current.status?.let { put("status", encodeStatus(it)) }
            }

            val tmp = File(dir, "$FILE_NAME.tmp")
            tmp.writeText(root.toString())
            if (!tmp.renameTo(file)) {
                file.delete()
                if (!tmp.renameTo(file)) throw java.io.IOException("rename failed for $FILE_NAME")
            }
        } catch (e: Exception) {
            // Losing sync bookkeeping is harmless: the next sync re-reads the feed and dedupes.
            Log.w(TAG, "Could not write Shell receipts", e)
        }
    }

    private fun encodeReceipt(receipt: ShellReceipt): JSONObject = JSONObject().apply {
        put("messageId", receipt.messageId)
        put("emailMs", receipt.emailMs)
        put("pumpTimeMs", receipt.pumpTimeMs)
        put("gradeText", receipt.gradeText)
        put("litres", receipt.litres)
        receipt.pricePerLitre?.let { put("pricePerLitre", it) }
        receipt.totalFuel?.let { put("totalFuel", it) }
        receipt.station?.let { put("station", it) }
    }

    private fun decodeReceipt(obj: JSONObject): ShellReceipt? {
        val messageId = obj.optString("messageId", "")
        if (messageId.isBlank()) return null
        val litres = obj.optDouble("litres", Double.NaN).takeIf { it.isFinite() } ?: return null
        return ShellReceipt(
            messageId = messageId,
            emailMs = obj.optLong("emailMs", 0L),
            pumpTimeMs = obj.optLong("pumpTimeMs", 0L),
            gradeText = obj.optString("gradeText", ""),
            litres = litres,
            pricePerLitre = obj.optDouble("pricePerLitre", Double.NaN).takeIf { it.isFinite() },
            totalFuel = obj.optDouble("totalFuel", Double.NaN).takeIf { it.isFinite() },
            station = if (!obj.has("station") || obj.isNull("station")) {
                null
            } else {
                obj.optString("station", "").ifBlank { null }
            }
        )
    }

    private fun encodeStatus(status: ShellSyncStatus): JSONObject = JSONObject().apply {
        put("atMs", status.atMs)
        status.error?.let { put("error", it) }
        put("saved", status.saved)
        put("merged", status.merged)
        put("toReview", status.toReview)
        put("skipped", status.skipped)
        put("waiting", status.waiting)
    }

    private fun decodeStatus(obj: JSONObject): ShellSyncStatus = ShellSyncStatus(
        atMs = obj.optLong("atMs", 0L),
        error = if (!obj.has("error") || obj.isNull("error")) {
            null
        } else {
            obj.optString("error", "").ifBlank { null }
        },
        saved = obj.optInt("saved", 0),
        merged = obj.optInt("merged", 0),
        toReview = obj.optInt("toReview", 0),
        skipped = obj.optInt("skipped", 0),
        waiting = obj.optInt("waiting", 0)
    )

    private fun outcomeByName(name: String): ReceiptOutcome? =
        ReceiptOutcome.entries.firstOrNull { it.name == name }

    private fun reasonByName(name: String): ReviewReason? =
        ReviewReason.entries.firstOrNull { it.name == name }

    companion object {
        const val FILE_NAME = "shell_receipts.json"
        private const val VERSION = 1
        private const val TAG = "ShellReceiptStore"
    }
}
