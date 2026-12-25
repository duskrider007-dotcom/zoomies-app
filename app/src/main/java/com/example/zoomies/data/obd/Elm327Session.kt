package com.example.zoomies.data.obd

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

data class ElmReply(
    val raw: String,
    val kind: ElmReplyKind,
    val latencyMs: Long
) {
    val isData: Boolean get() = kind == ElmReplyKind.DATA
}

data class ElmInitResult(
    val success: Boolean,
    val vehicleResponding: Boolean = false,
    val elmVersion: String = "Unknown",
    val protocol: String = "Unknown",
    val voltage: String = "--.-V",
    val error: String? = null
)

/**
 * One ELM327 conversation over an already-open [Elm327Transport].
 *
 * - Every command goes through [commandMutex], so polling, diagnostics and header changes
 *   can never interleave bytes on the socket (which makes the ELM327 answer "STOPPED"/"?").
 * - [initialize] validates each reply instead of assuming success.
 * - [recordHealth] counts only replies that indicate a sick link (timeouts, bus errors).
 *   A clean "NO DATA" or "UNABLE TO CONNECT" proves the adapter is alive.
 *
 * Pure Kotlin (no Bluetooth APIs) so it can be unit tested with a fake transport.
 */
class Elm327Session(
    private val transport: Elm327Transport,
    private val ioContext: CoroutineContext = Dispatchers.IO
) {
    private val commandMutex = Mutex()

    @Volatile private var consecutiveLinkFailures = 0
    @Volatile var headerConfigured = false
        private set
    @Volatile var currentHeader: String? = null
        private set

    suspend fun execute(command: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS): ElmReply =
        commandMutex.withLock {
            withContext(ioContext) {
                val start = System.currentTimeMillis()
                val raw = try {
                    transport.sendAndReceive(command, timeoutMs)
                } catch (e: Exception) {
                    Log.w(TAG, "Transport threw on '$command'", e)
                    ""
                }
                ElmReply(raw, Elm327Protocol.classify(raw), System.currentTimeMillis() - start)
            }
        }

    /**
     * Updates link-health accounting for a reply. Returns true when the link should be
     * considered dead and torn down.
     */
    fun recordHealth(reply: ElmReply): Boolean {
        return when (reply.kind) {
            ElmReplyKind.LINK_DOWN -> true
            ElmReplyKind.TIMEOUT, ElmReplyKind.BUS_ERROR -> {
                consecutiveLinkFailures++
                consecutiveLinkFailures >= LINK_FAILURE_LIMIT
            }
            else -> {
                consecutiveLinkFailures = 0
                false
            }
        }
    }

    val linkFailureCount: Int get() = consecutiveLinkFailures

    /** Sends an AT command and requires "OK" in the reply, retrying once. */
    private suspend fun expectOk(command: String, timeoutMs: Long = 1000L): Boolean {
        repeat(2) {
            val reply = execute(command, timeoutMs)
            if (reply.kind == ElmReplyKind.LINK_DOWN) return false
            if (reply.raw.uppercase().contains("OK")) return true
        }
        return false
    }

    suspend fun initialize(): ElmInitResult {
        // 1. Reset and identify. ATZ can take ~1s on clones; allow for it.
        var ident = execute("ATZ", 3000L)
        if (ident.kind == ElmReplyKind.LINK_DOWN) return ElmInitResult(false, error = "Bluetooth link dropped during adapter reset")
        if (!ident.raw.uppercase().contains("ELM")) {
            ident = execute("ATI", 1500L)
        }
        if (!ident.raw.uppercase().contains("ELM")) {
            return ElmInitResult(false, error = "Adapter did not identify as an ELM327 (reply: '${Elm327Protocol.cleanResponse(ident.raw).take(40)}')")
        }
        val elmVersion = Elm327Protocol.cleanResponse(ident.raw)
            .substringAfter("ATZ").substringAfter("ATI").trim()
            .let { v -> Regex("ELM327\\s*v?[0-9.]+[a-zA-Z]?").find(v)?.value ?: v }
            .ifBlank { "ELM327" }

        // 2. Formatting and timing. Each must be acknowledged.
        val setup = listOf(
            "ATE0",     // echo off
            "ATL0",     // linefeeds off
            "ATS0",     // spaces off
            "ATH0",     // headers off
            "ATCAF1",   // CAN auto formatting on
            "ATAT1",    // adaptive timing, normal (ATAT2 drops replies on many clones)
            "ATST32"    // 0x32 * 4 ms = 200 ms max wait per request
        )
        for (cmd in setup) {
            if (!expectOk(cmd)) {
                return ElmInitResult(false, elmVersion = elmVersion, error = "Adapter rejected '$cmd' during setup")
            }
        }

        // 3. Protocol. The 2012 Mazda 3 uses ISO 15765-4 CAN 11-bit 500 kbps (protocol 6).
        //    Try it directly (fast, no search), then fall back to automatic search.
        var responding = false
        if (expectOk("ATSP6")) {
            responding = execute("0100", 5000L).let { it.isData && it.raw.replace(" ", "").contains("4100") }
        }
        if (!responding) {
            expectOk("ATSP0")
            responding = execute("0100", 8000L).let { it.isData && it.raw.replace(" ", "").contains("4100") }
        }

        if (responding) configureHeaderIfCan()

        val protocol = Elm327Protocol.cleanResponse(execute("ATDP", 1000L).raw).ifBlank { "Unknown" }
        val voltage = Elm327Protocol.cleanResponse(execute("ATRV", 1000L).raw)
            .takeIf { it.matches(Regex("[0-9]+(\\.[0-9]+)?V?")) } ?: "--.-V"

        consecutiveLinkFailures = 0
        return ElmInitResult(
            success = true,
            vehicleResponding = responding,
            elmVersion = elmVersion,
            protocol = protocol,
            voltage = voltage
        )
    }

    /**
     * Probes whether the vehicle bus answers (ignition on). Uses a long timeout so an
     * automatic protocol search can complete instead of being counted as a timeout.
     */
    suspend fun probeVehicle(): Boolean {
        val reply = execute("0100", 8000L)
        val ok = reply.isData && reply.raw.replace(" ", "").contains("4100")
        if (ok && !headerConfigured) configureHeaderIfCan()
        return ok
    }

    /**
     * Sets the physical PCM header 7E0 when the negotiated protocol is CAN 11-bit.
     * Needed for Mazda Mode 22 requests; harmless for Mode 01.
     */
    suspend fun configureHeaderIfCan() {
        val dpn = Elm327Protocol.cleanResponse(execute("ATDPN", 1000L).raw).uppercase().removePrefix("A")
        if (dpn == "6" || dpn == "8") {
            if (expectOk("ATSH7E0")) {
                headerConfigured = true
                currentHeader = "7E0"
            }
        }
    }

    suspend fun setHeader(header: String): Boolean {
        if (currentHeader == header) return true
        val ok = expectOk("ATSH$header")
        if (ok) currentHeader = header
        return ok
    }

    companion object {
        private const val TAG = "Elm327Session"
        const val DEFAULT_TIMEOUT_MS = 1500L
        const val LINK_FAILURE_LIMIT = 5
    }
}
