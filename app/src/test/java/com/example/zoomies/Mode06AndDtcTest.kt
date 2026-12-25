package com.example.zoomies

import com.example.zoomies.data.diagnostics.DtcDatabase
import com.example.zoomies.data.diagnostics.MisfireSupportProbe
import com.example.zoomies.data.diagnostics.Mode06Manager
import com.example.zoomies.data.diagnostics.Mode06TestResult
import com.example.zoomies.data.model.DtcCode
import com.example.zoomies.data.model.DtcSeverity
import com.example.zoomies.data.obd.Elm327Protocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Mode06AndDtcTest {

    @Test
    fun testParseCanSingleFrameDtcWithZeroPadding() {
        // CAN single-frame DTC response with count byte 01 (1 DTC), P0300 (03 00), and 00 00 00 padding.
        // Before the fix, this was misparsed as P0103.
        val raw = "43 01 03 00 00 00 00\r\n>"
        val dtcs = Elm327Protocol.parseDtcResponse(raw)
        assertEquals(listOf("P0300"), dtcs)
    }

    @Test
    fun testParseCanMode0APermanentDtc() {
        // Mode 0A response with count byte 01, P0302 (03 02), and padding.
        val raw = "4A 01 03 02 00 00 00\r\n>"
        val dtcs = Elm327Protocol.parseDtcResponse(raw)
        assertEquals(listOf("P0302"), dtcs)
    }

    @Test
    fun testDtcListComposeKeysAreUnique() {
        // Reproduce the scenario that crashed Zoomies:
        // A vehicle with P0300 confirmed (Mode 03) and also in permanent memory (Mode 0A).
        val stored = listOf(
            DtcCode(code = "P0300", title = "Random/Multiple Cylinder Misfire Detected", system = "Powertrain", description = "", isPending = false, isPermanent = false)
        )
        val permanent = listOf(
            DtcCode(code = "P0300", title = "Random/Multiple Cylinder Misfire Detected", system = "Powertrain", description = "", isPending = false, isPermanent = true)
        )
        val pending = listOf(
            DtcCode(code = "P0301", title = "Cylinder 1 Misfire Detected", system = "Powertrain", description = "", isPending = true, isPermanent = false)
        )

        val allCodes = stored + pending + permanent

        // In Compose LazyColumn itemsIndexed:
        val keys = allCodes.mapIndexed { index, dtc ->
            val kind = when {
                dtc.isPermanent -> "perm"
                dtc.isPending -> "pend"
                else -> "conf"
            }
            "${kind}_${dtc.code}_$index"
        }

        // All keys must be strictly unique
        assertEquals(3, keys.size)
        assertEquals(3, keys.toSet().size)
        assertTrue(keys.contains("conf_P0300_0"))
        assertTrue(keys.contains("pend_P0301_1"))
        assertTrue(keys.contains("perm_P0300_2"))
    }

    @Test
    fun testDtcDatabaseContainsMazdaMisfireCodes() {
        val p300 = DtcDatabase.lookup("P0300")
        assertNotNull(p300)
        assertEquals("Random/Multiple Cylinder Misfire Detected", p300.title)
        assertEquals(DtcSeverity.CRITICAL, p300.severity)

        val p301 = DtcDatabase.lookup("P0301")
        assertNotNull(p301)
        assertTrue(p301.title.contains("Cylinder 1"))

        val p302 = DtcDatabase.lookup("P0302")
        assertNotNull(p302)
        assertTrue(p302.title.contains("Cylinder 2"))

        val p303 = DtcDatabase.lookup("P0303")
        assertNotNull(p303)
        assertTrue(p303.title.contains("Cylinder 3"))

        val p304 = DtcDatabase.lookup("P0304")
        assertNotNull(p304)
        assertTrue(p304.title.contains("Cylinder 4"))
    }

    /**
     * J1979 layout: $A1 is the general (all-cylinder) monitor, $A2–$A5 are cylinders 1–4,
     * TID $0C is the current drive cycle and TID $0B the ten-drive-cycle EWMA.
     */
    @Test
    fun testParseMode06MazdaMisfireCounters() {
        val manager = Mode06Manager()
        val results = mutableListOf<Mode06TestResult>()

        // General monitor (MID $A1): EWMA 5, current cycle 30.
        val generalHex = "46 A1 0B 01 0005 0000 0064 A1 0C 01 001E 0000 0064\r\n>"
        manager.parseMode06Hex(generalHex, results)

        // Cylinder 1 ($A2) - clean.
        val cyl1Hex = "46 A2 0B 01 0000 0000 0064 A2 0C 01 0000 0000 0064\r\n>"
        manager.parseMode06Hex(cyl1Hex, results)

        // Cylinder 2 ($A3) - active misfires: 30 current (max 25 -> failed) and 112 EWMA.
        val cyl2Hex = "46 A3 0B 01 0070 0000 0064 A3 0C 01 001E 0000 0019\r\n>"
        manager.parseMode06Hex(cyl2Hex, results)

        // Cylinder 3 ($A4) and 4 ($A5) - clean.
        val cyl3Hex = "46 A4 0B 01 0000 0000 0064 A4 0C 01 0000 0000 0064\r\n>"
        manager.parseMode06Hex(cyl3Hex, results)
        val cyl4Hex = "46 A5 0B 01 0000 0000 0064 A5 0C 01 0000 0000 0064\r\n>"
        manager.parseMode06Hex(cyl4Hex, results)

        assertEquals(10, results.size)

        val general = manager.extractMisfireGeneral(results)!!
        assertEquals("Current cycle comes from TID 0C", 30, general.currentCycleCount)
        assertEquals("History is the ten-cycle EWMA from TID 0B", 5, general.tenCycleAverage)

        val summaries = manager.extractMisfireSummaries(results)
        assertEquals(4, summaries.size)

        val c1 = summaries.find { it.cylinder == 1 }!!
        assertEquals(0, c1.currentCycleCount)
        assertEquals(0, c1.historyCount)
        assertTrue(c1.passed)

        val c2 = summaries.find { it.cylinder == 2 }!!
        assertEquals("TID 0C is the current drive-cycle count", 30, c2.currentCycleCount)
        assertEquals("TID 0B is the ten-cycle EWMA", 112, c2.historyCount)
        assertFalse(c2.passed) // 30 > 25 and 112 > 100

        val c3 = summaries.find { it.cylinder == 3 }!!
        assertEquals(0, c3.currentCycleCount)
        assertEquals(0, c3.historyCount)
        assertTrue(c3.passed)

        val c4 = summaries.find { it.cylinder == 4 }!!
        assertEquals(0, c4.currentCycleCount)
        assertEquals(0, c4.historyCount)
        assertTrue(c4.passed)
    }

    @Test
    fun testMode06ValueContaining0x46DoesNotCreateExtraRecords() {
        val manager = Mode06Manager()
        val results = mutableListOf<Mode06TestResult>()

        // The first record's value is 0x0046. The old parser re-scanned from "pos + 2" and
        // found that 0x46 byte, fabricating records out of the middle of the payload.
        val hex = "46 A3 0B 01 0046 0000 0064 A3 0C 01 0002 0000 0064\r\n>"
        manager.parseMode06Hex(hex, results)

        assertEquals(2, results.size)
        assertEquals(0x46, results[0].value.toInt())
        assertEquals(2, results[1].value.toInt())
        assertTrue(results.none { it.mid == "\$00" })
    }

    @Test
    fun testMode06NoDataAndNegativeResponsesAreIgnored() {
        val manager = Mode06Manager()
        val results = mutableListOf<Mode06TestResult>()

        manager.parseMode06Hex("NO DATA\r\n>", results)
        manager.parseMode06Hex("7F 06 31\r\n>", results)
        manager.parseMode06Hex("?", results)

        assertTrue(results.isEmpty())
    }

    @Test
    fun testMode06SupportedMidsBitmap() {
        val manager = Mode06Manager()

        // $A0 bitmap: bit 7 of byte 0 is $A1, bit 6 $A2, ... so F8 = $A1–$A5 supported.
        assertEquals(
            MisfireSupportProbe.Supported(setOf(0xA1, 0xA2, 0xA3, 0xA4, 0xA5)),
            manager.probeMisfireSupport("46 A0 F8 00 00 00\r\n>")
        )
        assertEquals(MisfireSupportProbe.Unsupported, manager.probeMisfireSupport("46 A0 00 00 00 00\r\n>"))
        assertEquals(MisfireSupportProbe.Unsupported, manager.probeMisfireSupport("NO DATA\r\n>"))
    }

    @Test
    fun transientSupportProbesDoNotDisableAndALaterGoodReplyWorks() {
        val manager = Mode06Manager()

        // A timeout (transport returns "") and a dropped link are not "unsupported".
        assertEquals(MisfireSupportProbe.Transient, manager.probeMisfireSupport(""))
        assertEquals(MisfireSupportProbe.Transient, manager.probeMisfireSupport(Elm327Protocol.LINK_DOWN))
        assertEquals(MisfireSupportProbe.Transient, manager.probeMisfireSupport("STOPPED\r\n>"))
        assertEquals(MisfireSupportProbe.Transient, manager.probeMisfireSupport("CAN ERROR\r\n>"))
        assertEquals(MisfireSupportProbe.Transient, manager.probeMisfireSupport("?"))

        assertFalse(manager.applySupportProbe(MisfireSupportProbe.Transient))
        assertNull("A transient probe must not claim anything", manager.misfireSupported.value)
        assertFalse("A transient probe must not disable the connection", manager.isMisfireUnsupportedForConnection)

        // A later good reply still enables the read on the same connection.
        assertTrue(manager.applySupportProbe(manager.probeMisfireSupport("46 A0 F8 00 00 00\r\n>")))
        assertEquals(true, manager.misfireSupported.value)
        assertFalse(manager.isMisfireUnsupportedForConnection)
    }

    @Test
    fun negativeResponseDisablesMisfireReadsForTheConnection() = kotlinx.coroutines.runBlocking {
        val manager = Mode06Manager()

        assertEquals(MisfireSupportProbe.Unsupported, manager.probeMisfireSupport("7F 06 12\r\n>"))
        assertFalse(manager.applySupportProbe(manager.probeMisfireSupport("7F 06 12\r\n>")))
        assertEquals(false, manager.misfireSupported.value)
        assertTrue(manager.isMisfireUnsupportedForConnection)

        // No adapter at all: the quiet read returns null and does not claim anything.
        assertNull(Mode06Manager().readMisfireCounters())
    }
}
