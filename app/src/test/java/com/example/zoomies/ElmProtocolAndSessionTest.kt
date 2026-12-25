package com.example.zoomies

import com.example.zoomies.data.model.ObdPid
import com.example.zoomies.data.obd.Elm327Protocol
import com.example.zoomies.data.obd.Elm327Session
import com.example.zoomies.data.obd.Elm327Transport
import com.example.zoomies.data.obd.ElmReplyKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** Scripted ELM327 stand-in. Replies are looked up by command; unknown commands answer "?". */
private class FakeElm(
    private val replies: Map<String, String>,
    private val delayMs: Long = 0L
) : Elm327Transport {
    override val transportName = "fake"
    override var isConnected = true
    val sent = mutableListOf<String>()
    val inFlight = AtomicInteger(0)
    var maxInFlight = 0

    override fun connect() = true
    override fun disconnect() { isConnected = false }

    override fun sendAndReceive(command: String, timeoutMs: Long): String {
        val now = inFlight.incrementAndGet()
        synchronized(this) { maxInFlight = maxOf(maxInFlight, now); sent.add(command) }
        if (delayMs > 0) Thread.sleep(delayMs)
        inFlight.decrementAndGet()
        if (!isConnected) return Elm327Protocol.LINK_DOWN
        return replies[command] ?: "?\r\r>"
    }
}

private val healthyAdapter = mapOf(
    "ATZ" to "\r\rELM327 v1.5\r\r>",
    "ATE0" to "ATE0\rOK\r\r>",
    "ATL0" to "OK\r\r>",
    "ATS0" to "OK\r\r>",
    "ATH0" to "OK\r\r>",
    "ATCAF1" to "OK\r\r>",
    "ATAT1" to "OK\r\r>",
    "ATST32" to "OK\r\r>",
    "ATSP6" to "OK\r\r>",
    "ATSP0" to "OK\r\r>",
    "ATSH7E0" to "OK\r\r>",
    "ATDPN" to "A6\r\r>",
    "ATDP" to "ISO 15765-4 (CAN 11/500)\r\r>",
    "ATRV" to "12.6V\r\r>",
    "0100" to "4100BE3FA813\r\r>",
    "010C" to "410C1AF8\r\r>"
)

class ElmProtocolAndSessionTest {

    // ---------- reply classification ----------

    @Test
    fun classifiesAdapterReplies() {
        assertEquals(ElmReplyKind.DATA, Elm327Protocol.classify("410D3C\r\r>"))
        assertEquals(ElmReplyKind.NO_DATA, Elm327Protocol.classify("NO DATA\r\r>"))
        assertEquals(ElmReplyKind.STOPPED, Elm327Protocol.classify("STOPPED\r\r>"))
        assertEquals(ElmReplyKind.BUS_UNAVAILABLE, Elm327Protocol.classify("SEARCHING...\rUNABLE TO CONNECT\r\r>"))
        assertEquals(ElmReplyKind.BUS_ERROR, Elm327Protocol.classify("CAN ERROR\r\r>"))
        assertEquals(ElmReplyKind.BUS_ERROR, Elm327Protocol.classify("BUFFER FULL\r\r>"))
        assertEquals(ElmReplyKind.UNKNOWN_COMMAND, Elm327Protocol.classify("?\r\r>"))
        assertEquals(ElmReplyKind.NEGATIVE, Elm327Protocol.classify("7F2231\r\r>"))
        assertEquals(ElmReplyKind.TIMEOUT, Elm327Protocol.classify(""))
        assertEquals(ElmReplyKind.LINK_DOWN, Elm327Protocol.classify(Elm327Protocol.LINK_DOWN))
        // 7F inside data bytes is not a negative response
        assertEquals(ElmReplyKind.DATA, Elm327Protocol.classify("410C7F20\r\r>"))
        assertTrue(Elm327Protocol.isPermanentNegativeResponse("7F2231\r\r>"))
        assertFalse(Elm327Protocol.isPermanentNegativeResponse("7F2278\r\r>")) // 0x78 = response pending
    }

    // ---------- DTC parsing ----------

    @Test
    fun parsesCanSingleFrameDtcWithCountByte() {
        // CAN: 43 <count=2> 01 33 04 20
        val dtcs = Elm327Protocol.parseDtcResponse("430201330420\r\r>")
        assertEquals(listOf("P0133", "P0420"), dtcs)
    }

    @Test
    fun parsesCanMultiFrameDtc() {
        // 4 DTCs = 1 + 8 bytes after 43 -> multi-frame with byte count 0x00A (10 bytes incl. 43)
        val raw = "00A\r0:43040171042001\r1:33030000000000\r\r>"
        val dtcs = Elm327Protocol.parseDtcResponse(raw)
        assertEquals(listOf("P0171", "P0420", "P0133", "P0300"), dtcs)
    }

    @Test
    fun parsesNoCodesOnCan() {
        assertTrue(Elm327Protocol.parseDtcResponse("4300\r\r>").isEmpty())
    }

    @Test
    fun legacyDtcFormatStillParses() {
        val dtcs = Elm327Protocol.parseDtcResponse("43 01 71 04 20 00 00\r\n>")
        assertEquals(listOf("P0171", "P0420"), dtcs)
    }

    @Test
    fun parsesSupportedPidBitmap() {
        // BE 1F A8 13: standard example -> includes 0x01,0x03,0x04,0x05,0x06,0x07,0x0C,0x0D,0x0E,0x0F,0x10,0x11,0x13,0x15,0x1C,0x1F,0x20
        val set = Elm327Protocol.parseSupportedPids("4100BE1FA813\r\r>", "00")
        assertTrue(set.containsAll(listOf(0x01, 0x04, 0x05, 0x0C, 0x0D, 0x0F, 0x10, 0x11, 0x20)))
        assertFalse(set.contains(0x0B)) // MAP not supported in this bitmap
    }

    @Test
    fun joinsMultiFrameVin() {
        val raw = "014\r0:490201314D38\r1:47483558464636\r2:31303030303031\r\r>"
        val hex = Elm327Protocol.joinMultiFrame(raw)
        assertTrue(hex.startsWith("490201314D38474835"))
    }

    // ---------- session ----------

    @Test
    fun initSucceedsOnHealthyAdapterAndUsesCanProtocol6() = runBlocking {
        val fake = FakeElm(healthyAdapter)
        val result = Elm327Session(fake, Dispatchers.Unconfined).initialize()
        assertTrue(result.success)
        assertTrue(result.vehicleResponding)
        assertEquals("ELM327 v1.5", result.elmVersion)
        assertEquals("12.6V", result.voltage)
        assertTrue("Should try protocol 6 directly", fake.sent.contains("ATSP6"))
        assertFalse("No auto search needed when protocol 6 answers", fake.sent.contains("ATSP0"))
        assertTrue("PCM header set on CAN", fake.sent.contains("ATSH7E0"))
    }

    @Test
    fun initFailsWhenAdapterIsSilent() = runBlocking {
        val fake = FakeElm(emptyMap())
        val silent = object : Elm327Transport by fake {
            override fun sendAndReceive(command: String, timeoutMs: Long) = ""
        }
        val result = Elm327Session(silent, Dispatchers.Unconfined).initialize()
        assertFalse("Blank replies must not be accepted as a working adapter", result.success)
    }

    @Test
    fun ignitionOffGivesConnectedWithoutVehicle() = runBlocking {
        val replies = healthyAdapter + ("0100" to "SEARCHING...\rUNABLE TO CONNECT\r\r>")
        val result = Elm327Session(FakeElm(replies), Dispatchers.Unconfined).initialize()
        assertTrue(result.success)
        assertFalse(result.vehicleResponding)
    }

    @Test
    fun linkHealthCountsOnlyRealFailures() = runBlocking {
        val session = Elm327Session(FakeElm(healthyAdapter), Dispatchers.Unconfined)
        val timeout = com.example.zoomies.data.obd.ElmReply("", ElmReplyKind.TIMEOUT, 1500)
        val noData = com.example.zoomies.data.obd.ElmReply("NO DATA\r>", ElmReplyKind.NO_DATA, 30)
        repeat(4) { assertFalse(session.recordHealth(timeout)) }
        assertFalse("A clean NO DATA proves the adapter is alive and resets the count", session.recordHealth(noData))
        repeat(4) { assertFalse(session.recordHealth(timeout)) }
        assertTrue("5 consecutive timeouts means the link is dead", session.recordHealth(timeout))
        val linkDown = com.example.zoomies.data.obd.ElmReply(Elm327Protocol.LINK_DOWN, ElmReplyKind.LINK_DOWN, 0)
        assertTrue(Elm327Session(FakeElm(healthyAdapter)).recordHealth(linkDown))
    }

    @Test
    fun concurrentCommandsNeverInterleaveOnTheSocket() = runBlocking {
        val fake = FakeElm(healthyAdapter, delayMs = 5)
        val session = Elm327Session(fake, Dispatchers.IO)
        (1..40).map { i ->
            async(Dispatchers.IO) { session.execute(if (i % 2 == 0) "010C" else "0100") }
        }.awaitAll()
        assertEquals("Only one command may be on the wire at a time", 1, fake.maxInFlight)
        assertEquals(40, fake.sent.size)
    }

    @Test
    fun parsedRpmFromSessionReply() = runBlocking {
        val reply = Elm327Session(FakeElm(healthyAdapter), Dispatchers.Unconfined).execute("010C")
        val bytes = Elm327Protocol.parsePidResponse(reply.raw, "010C")!!
        assertEquals(1726f, ObdPid.ENGINE_RPM.parseResponse(bytes)!!, 0.5f)
    }
}
