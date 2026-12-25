package com.example.zoomies

import com.example.zoomies.data.fuel.FuelFiles
import com.example.zoomies.data.fuel.receipts.PendingShellReceipt
import com.example.zoomies.data.fuel.receipts.ReceiptOutcome
import com.example.zoomies.data.fuel.receipts.ReviewReason
import com.example.zoomies.data.fuel.receipts.ShellReceipt
import com.example.zoomies.data.fuel.receipts.ShellReceiptStore
import com.example.zoomies.data.fuel.receipts.ShellSyncStatus
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Persistence and bookkeeping of [ShellReceiptStore]. */
class ShellReceiptStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun receipt(id: String, pumpTime: Long = 1_000L) = ShellReceipt(
        messageId = id,
        emailMs = pumpTime + 100L,
        pumpTimeMs = pumpTime,
        gradeText = "Bronze",
        litres = 30.0,
        pricePerLitre = 1.799,
        totalFuel = 53.97,
        station = "100 HWY 5"
    )

    private fun pending(id: String, pumpTime: Long = 1_000L, reason: ReviewReason = ReviewReason.NO_GAUGE_DATA) =
        PendingShellReceipt(receipt(id, pumpTime), reason, null, filledToFull = true)

    private fun status(atMs: Long = 1L, error: String? = null, saved: Int = 0, toReview: Int = 0) =
        ShellSyncStatus(atMs, error, saved = saved, merged = 0, toReview = toReview, skipped = 0, waiting = 0)

    private fun file(filesDir: File) = File(FuelFiles.fuelDir(filesDir), ShellReceiptStore.FILE_NAME)

    @Test
    fun roundTripsThroughTheFile() = runTest {
        val dir = tmp.newFolder()
        val store = ShellReceiptStore(dir)
        store.ensureLoaded()
        store.applySync(
            lastEmailMs = 2_000L,
            handled = mapOf("done" to ReceiptOutcome.AUTO_SAVED),
            waiting = listOf(receipt("waiting", 1_500L)),
            newPending = listOf(pending("review", 1_800L, ReviewReason.GAUGE_MISMATCH)),
            status = status(atMs = 9, saved = 1, toReview = 1)
        )

        val reopened = ShellReceiptStore(dir)
        reopened.ensureLoaded()
        val snapshot = reopened.snapshot()

        assertEquals(2_000L, snapshot.lastEmailMs)
        assertEquals(mapOf("done" to ReceiptOutcome.AUTO_SAVED), snapshot.handled)
        assertEquals(listOf("waiting"), snapshot.waiting.map { it.messageId })
        assertEquals(listOf("review"), snapshot.pending.map { it.receipt.messageId })
        val review = snapshot.pending.single()
        assertEquals(ReviewReason.GAUGE_MISMATCH, review.reason)
        assertEquals(30.0, review.receipt.litres, 1e-9)
        assertEquals("100 HWY 5", review.receipt.station)
        assertEquals(9L, reopened.status.value!!.atMs)
    }

    @Test
    fun corruptFileReadsAsEmpty() = runTest {
        val dir = tmp.newFolder()
        File(FuelFiles.fuelDir(dir), ShellReceiptStore.FILE_NAME).apply {
            parentFile?.mkdirs()
            writeText("{ this is not json")
        }

        val store = ShellReceiptStore(dir)
        store.ensureLoaded()

        assertTrue(store.pending.value.isEmpty())
        assertNull(store.status.value)
        assertEquals(0L, store.snapshot().lastEmailMs)
    }

    @Test
    fun applySyncDedupsPendingAndDropsHandledOnes() = runTest {
        val store = ShellReceiptStore(tmp.newFolder())
        store.ensureLoaded()
        store.applySync(10L, emptyMap(), emptyList(), listOf(pending("x", 100L), pending("y", 200L)), status())

        store.applySync(
            lastEmailMs = 20L,
            handled = mapOf("x" to ReceiptOutcome.AUTO_SAVED),
            waiting = emptyList(),
            newPending = listOf(pending("x", 100L), pending("z", 300L)),
            status = status()
        )

        // x is now handled and gone; y survives; z is new. Newest pump time first.
        assertEquals(listOf("z", "y"), store.pending.value.map { it.receipt.messageId })
        assertEquals(ReceiptOutcome.AUTO_SAVED, store.snapshot().handled["x"])
    }

    @Test
    fun lastEmailMsOnlyGrows() = runTest {
        val store = ShellReceiptStore(tmp.newFolder())
        store.ensureLoaded()
        store.applySync(500L, emptyMap(), emptyList(), emptyList(), status())
        store.applySync(300L, emptyMap(), emptyList(), emptyList(), status())

        assertEquals(500L, store.snapshot().lastEmailMs)
    }

    @Test
    fun resolvePendingArchivesTheRow() = runTest {
        val store = ShellReceiptStore(tmp.newFolder())
        store.ensureLoaded()
        store.applySync(1L, emptyMap(), emptyList(), listOf(pending("x"), pending("y", 2_000L)), status())

        store.resolvePending("x", ReceiptOutcome.SKIPPED_BY_USER)

        val snapshot = store.snapshot()
        assertEquals(listOf("y"), snapshot.pending.map { it.receipt.messageId })
        assertEquals(ReceiptOutcome.SKIPPED_BY_USER, snapshot.handled["x"])
    }

    @Test
    fun resolveAllPendingArchivesEveryRow() = runTest {
        val store = ShellReceiptStore(tmp.newFolder())
        store.ensureLoaded()
        store.applySync(1L, emptyMap(), emptyList(), listOf(pending("x"), pending("y", 2_000L)), status())

        store.resolveAllPending(ReceiptOutcome.ADDED)

        val snapshot = store.snapshot()
        assertTrue(snapshot.pending.isEmpty())
        assertEquals(ReceiptOutcome.ADDED, snapshot.handled["x"])
        assertEquals(ReceiptOutcome.ADDED, snapshot.handled["y"])
    }

    @Test
    fun recordErrorKeepsTheLastCounts() = runTest {
        val store = ShellReceiptStore(tmp.newFolder())
        store.ensureLoaded()
        store.applySync(1L, emptyMap(), emptyList(), emptyList(), status(atMs = 5, saved = 3, toReview = 2))

        store.recordError("HTTP 500", atMs = 99)

        val status = store.status.value!!
        assertEquals(99L, status.atMs)
        assertEquals("HTTP 500", status.error)
        assertEquals(3, status.saved)
        assertEquals(2, status.toReview)
    }

    @Test
    fun clearAllEmptiesEverything() = runTest {
        val dir = tmp.newFolder()
        val store = ShellReceiptStore(dir)
        store.ensureLoaded()
        store.applySync(50L, mapOf("x" to ReceiptOutcome.ADDED), listOf(receipt("w")), listOf(pending("p")), status())

        store.clearAll()

        val snapshot = store.snapshot()
        assertEquals(0L, snapshot.lastEmailMs)
        assertTrue(snapshot.handled.isEmpty())
        assertTrue(snapshot.waiting.isEmpty())
        assertTrue(snapshot.pending.isEmpty())
        assertNull(store.status.value)

        val reopened = ShellReceiptStore(dir)
        reopened.ensureLoaded()
        assertTrue(reopened.snapshot().handled.isEmpty())
    }

    @Test
    fun unknownEnumNamesOnDiskAreSkipped() = runTest {
        val dir = tmp.newFolder()
        file(dir).apply {
            parentFile?.mkdirs()
            writeText(
                """{"version":1,"lastEmailMs":10,
                   "handled":{"bad":"NOT_A_REAL_OUTCOME","good":"AUTO_SAVED"},
                   "waiting":[],
                   "pending":[{"receipt":{"messageId":"q","emailMs":1,"pumpTimeMs":2,"gradeText":"Bronze","litres":5},
                               "reason":"NOT_A_REASON","filledToFull":true}]}"""
            )
        }

        val store = ShellReceiptStore(dir)
        store.ensureLoaded()

        val snapshot = store.snapshot()
        assertEquals(setOf("good"), snapshot.handled.keys)
        assertEquals(ReceiptOutcome.AUTO_SAVED, snapshot.handled["good"])
        assertTrue(snapshot.pending.isEmpty())
    }
}
