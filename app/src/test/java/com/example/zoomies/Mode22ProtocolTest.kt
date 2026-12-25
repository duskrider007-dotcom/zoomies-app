package com.example.zoomies

import com.example.zoomies.data.mode22.DidStatus
import com.example.zoomies.data.mode22.ExplorerResult
import com.example.zoomies.data.mode22.Mode22Csv
import com.example.zoomies.data.mode22.Mode22Preconditions
import com.example.zoomies.data.mode22.Mode22Preset
import com.example.zoomies.data.mode22.Mode22Protocol
import com.example.zoomies.data.mode22.Mode22ScanDocument
import com.example.zoomies.data.mode22.Mode22ScanStore
import com.example.zoomies.data.model.ObdPid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class Mode22ProtocolTest {

    // ------------------------------------------------------------------------------------
    // Reply classification
    // ------------------------------------------------------------------------------------

    @Test
    fun positiveSingleFrameCarriesRawData() {
        val reply = Mode22Protocol.parseReply(0x03EC, "62 03 EC FF 00\r\n>")

        assertEquals(DidStatus.POSITIVE, reply.status)
        assertEquals("FF00", reply.dataHex)
        assertEquals(2, ExplorerResult(0x03EC, DidStatus.POSITIVE, reply.dataHex).byteCount)
    }

    @Test
    fun positiveMultiFrameIsJoinedByIsoTp() {
        // 0x00A = 10 bytes: 62 13 10 + seven data bytes split over two frames.
        val raw = "00A\r0: 62 13 10 41 42 43 44\r1: 45 46 47\r>"

        val reply = Mode22Protocol.parseReply(0x1310, raw)

        assertEquals(DidStatus.POSITIVE, reply.status)
        assertEquals("41424344454647", reply.dataHex)
        assertEquals(7, ExplorerResult(0x1310, DidStatus.POSITIVE, reply.dataHex).byteCount)
    }

    @Test
    fun positiveBytesContaining7f22AreNotMistakenForANegative() {
        // Data bytes 7F 22 31 appear inside a valid positive reply.
        val reply = Mode22Protocol.parseReply(0x1234, "62 12 34 7F 22 31\r>")

        assertEquals(DidStatus.POSITIVE, reply.status)
        assertEquals("7F2231", reply.dataHex)
    }

    @Test
    fun negativeResponsesCarryTheirNrc() {
        assertEquals(0x31, Mode22Protocol.parseReply(0x1000, "7F 22 31\r>").nrc)
        assertEquals(0x12, Mode22Protocol.parseReply(0x1000, "7F 22 12\r>").nrc)
        assertEquals(0x22, Mode22Protocol.parseReply(0x1000, "7F 22 22\r>").nrc)

        val outOfRange = Mode22Protocol.parseReply(0x1000, "7F 22 31\r>")
        assertEquals(DidStatus.NEGATIVE, outOfRange.status)
        assertNull(outOfRange.dataHex)
    }

    @Test
    fun responsePendingIsNotAFinalAnswer() {
        val reply = Mode22Protocol.parseReply(0x1310, "7F 22 78\r>")

        assertEquals(DidStatus.PENDING, reply.status)
        assertEquals(0x78, reply.nrc)
        assertFalse(DidStatus.PENDING.isTerminal)
    }

    @Test
    fun noDataIsDefinitiveButTimeoutAndErrorsAreRetryable() {
        assertEquals(DidStatus.NO_DATA, Mode22Protocol.parseReply(0x1000, "NO DATA\r>").status)
        assertTrue(DidStatus.NO_DATA.isTerminal)

        assertEquals(DidStatus.TIMEOUT, Mode22Protocol.parseReply(0x1000, "").status)
        assertEquals(DidStatus.TIMEOUT, Mode22Protocol.parseReply(0x1000, ">").status)
        assertEquals(DidStatus.ERROR, Mode22Protocol.parseReply(0x1000, "?").status)
        assertEquals(DidStatus.ERROR, Mode22Protocol.parseReply(0x1000, "CAN ERROR\r>").status)
        assertEquals(DidStatus.ERROR, Mode22Protocol.parseReply(0x1000, "STOPPED\r>").status)
        assertEquals(DidStatus.ERROR, Mode22Protocol.parseReply(0x1000, "!LINK_DOWN\r\n>").status)
    }

    @Test
    fun requestIsAlwaysService22() {
        assertEquals("2203EC", Mode22Protocol.request(0x03EC))
        assertEquals("221310", Mode22Protocol.request(0x1310))
        assertEquals("22F40C", Mode22Protocol.request(0xF40C))
    }

    // ------------------------------------------------------------------------------------
    // Known DIDs
    // ------------------------------------------------------------------------------------

    @Test
    fun oilTemperatureDidDecodesAsByteMinusForty() {
        // 0x5F = 95 -> 55 °C
        assertEquals("≈ 55 °C", Mode22Protocol.knownValueText(0x1310, "5F"))
        assertEquals("Engine oil temp?", Mode22Protocol.knownLabel(0x1310))
    }

    @Test
    fun knockRetardUsesSigned128thResolution() {
        assertEquals("-0.50° retard", Mode22Protocol.knownValueText(0x03EC, "FF00"))
        assertEquals("0.00° retard", Mode22Protocol.knownValueText(0x03EC, "0000"))
    }

    @Test
    fun f40cMirrorsMode01RpmEncoding() {
        // 0x1AF8 = 6904 / 4 = 1726 rpm
        assertEquals(1726f, Mode22Protocol.mirrorRpm("1AF8")!!, 0.01f)
        assertEquals("≈ 1726 rpm", Mode22Protocol.knownValueText(0xF40C, "1AF8"))
    }

    // ------------------------------------------------------------------------------------
    // Ranges and resume
    // ------------------------------------------------------------------------------------

    @Test
    fun quickPresetCoversTheExpectedRanges() {
        assertEquals(
            listOf(0x0000 to 0x1FFF, 0xDD00 to 0xDDFF, 0xF400 to 0xF4FF),
            Mode22Protocol.ranges(Mode22Preset.QUICK).map { it.first to it.last }
        )
        assertEquals(8704, Mode22Protocol.count(Mode22Preset.QUICK))

        val dids = Mode22Protocol.dids(Mode22Preset.QUICK).toList()
        assertEquals(0x0000, dids.first())
        assertTrue(dids.contains(0x1FFF))
        assertTrue(dids.contains(0xDD00))
        assertTrue(dids.contains(0xDDFF))
        assertTrue(dids.contains(0xF400))
        assertTrue(dids.contains(0xF4FF))
        assertFalse(dids.contains(0x2000))
        assertFalse(dids.contains(0xDCFF))
        assertFalse(dids.contains(0xF500))
    }

    @Test
    fun extendedPresetAddsMidAndHighRanges() {
        assertEquals(20_992, Mode22Protocol.count(Mode22Preset.EXTENDED))
        val dids = Mode22Protocol.dids(Mode22Preset.EXTENDED).toList()
        assertTrue(dids.contains(0x2000))
        assertTrue(dids.contains(0x3FFF))
        assertTrue(dids.contains(0xE000))
        assertTrue(dids.contains(0xEFFF))
        assertTrue(dids.contains(0x1310))
    }

    @Test
    fun resumeSkipsOnlyDefinitiveAnswers() {
        val statuses = mapOf(
            0x0000 to DidStatus.POSITIVE,
            0x0001 to DidStatus.NEGATIVE,
            0x0002 to DidStatus.NO_DATA,
            0x0003 to DidStatus.TIMEOUT,
            0x0004 to DidStatus.ERROR
        )

        val pending = Mode22Protocol.pendingDids(Mode22Preset.QUICK, statuses)

        assertEquals(Mode22Protocol.count(Mode22Preset.QUICK) - 3, pending.size)
        assertFalse(pending.contains(0x0000))
        assertFalse(pending.contains(0x0001))
        assertFalse(pending.contains(0x0002))
        assertTrue(pending.contains(0x0003))
        assertTrue(pending.contains(0x0004))
    }

    // ------------------------------------------------------------------------------------
    // CSV
    // ------------------------------------------------------------------------------------

    @Test
    fun watchCsvRowIsTimestampDidData() {
        assertEquals("1700000000000,1310,5F", Mode22Csv.watchRow(1_700_000_000_000L, 0x1310, "5F"))
    }

    @Test
    fun pidsCsvHeaderListsEveryCorrelationField() {
        assertEquals(
            "timestamp_ms,rpm,speed_kph,map_kpa,maf_gps,coolant_c,intake_c,timing_adv," +
                "knock_retard,stft_pct,ltft_pct,rail_bar,voltage_v,pedal_pct,fuel_level_pct," +
                "fuel_system,evap_purge_pct",
            Mode22Csv.PIDS_HEADER
        )
        assertEquals(Mode22Csv.PIDS_HEADER.split(',').size, Mode22Csv.PID_COLUMNS.size + 1)
    }

    @Test
    fun pidsCsvRowFormatsNumbersAndBlanksMissingReadings() {
        val row = Mode22Csv.pidsRow(
            1_700_000_000_000L,
            mapOf(
                ObdPid.ENGINE_RPM to 1726f,
                ObdPid.VEHICLE_SPEED to 0f
            )
        )
        val cells = row.split(',')

        assertEquals(Mode22Csv.PID_COLUMNS.size + 1, cells.size)
        assertEquals("1700000000000", cells[0])
        assertEquals("1726", cells[1]) // rpm
        assertEquals("0", cells[2]) // speed_kph
        assertEquals("", cells[3]) // no MAP reading
    }

    @Test
    fun csvNumbersAreLocaleIndependentAndCompact() {
        assertEquals("1726", Mode22Csv.number(1726f))
        assertEquals("14.32", Mode22Csv.number(14.32f))
        assertEquals("-0.50", Mode22Csv.number(-0.5f))
        assertEquals("", Mode22Csv.number(null))
        assertEquals("", Mode22Csv.number(Float.NaN))
    }

    // ------------------------------------------------------------------------------------
    // Preconditions
    // ------------------------------------------------------------------------------------

    @Test
    fun preconditionsPassWithConnectedWarmIdle() {
        val pre = Mode22Preconditions.evaluate(
            adapterConnected = true,
            rpmValue = 750f,
            rpmTimestampMs = 1_000L,
            speedValue = 0f,
            speedTimestampMs = 1_000L,
            nowMs = 2_000L
        )

        assertTrue(pre.ready)
        assertNull(pre.message)
        assertEquals(750f, pre.rpm!!, 0.01f)
    }

    @Test
    fun preconditionsRejectStaleReadingsAndMovingCar() {
        val staleRpm = Mode22Preconditions.evaluate(
            adapterConnected = true,
            rpmValue = 750f,
            rpmTimestampMs = 1_000L,
            speedValue = 0f,
            speedTimestampMs = 1_000L,
            nowMs = 10_000L
        )
        assertFalse(staleRpm.ready)
        assertFalse(staleRpm.engineRunning)
        assertNotNull(staleRpm.message)

        val moving = Mode22Preconditions.evaluate(
            adapterConnected = true,
            rpmValue = 750f,
            rpmTimestampMs = 1_000L,
            speedValue = 12f,
            speedTimestampMs = 1_000L,
            nowMs = 2_000L
        )
        assertFalse(moving.ready)
        assertFalse(moving.parked)
        assertTrue(moving.message!!.contains("full stop"))
    }

    @Test
    fun preconditionsRejectDisconnectedAdapterAndStoppedEngine() {
        val disconnected = Mode22Preconditions.evaluate(
            adapterConnected = false,
            rpmValue = 750f,
            rpmTimestampMs = 1_000L,
            speedValue = 0f,
            speedTimestampMs = 1_000L,
            nowMs = 2_000L
        )
        assertFalse(disconnected.ready)
        assertTrue(disconnected.message!!.contains("Connect"))

        val stopped = Mode22Preconditions.evaluate(
            adapterConnected = true,
            rpmValue = 0f,
            rpmTimestampMs = 1_000L,
            speedValue = 0f,
            speedTimestampMs = 1_000L,
            nowMs = 2_000L
        )
        assertFalse(stopped.ready)
        assertFalse(stopped.engineRunning)
        assertTrue(stopped.message!!.contains("engine"))
    }

    // ------------------------------------------------------------------------------------
    // Persistence (atomic scan JSON, watch CSV, export ZIP)
    // ------------------------------------------------------------------------------------

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun scanDocumentRoundTripsThroughAtomicJson() {
        val store = Mode22ScanStore(temp.root)
        val file = store.newScanFile(1_700_000_000_000L)
        val document = Mode22ScanDocument(
            createdAtMs = 1_700_000_000_000L,
            updatedAtMs = 1_700_000_123_000L,
            preset = Mode22Preset.QUICK,
            results = listOf(
                ExplorerResult(0x1310, DidStatus.POSITIVE, "5F", attempts = 1, updatedAtMs = 42L),
                ExplorerResult(0x03EC, DidStatus.NEGATIVE, nrc = 0x31, attempts = 2, updatedAtMs = 43L),
                ExplorerResult(0x1000, DidStatus.NO_DATA, attempts = 1, updatedAtMs = 44L)
            )
        )

        store.saveScan(file, document)
        val loaded = store.loadScan(file)

        assertNotNull(loaded)
        assertEquals(Mode22Preset.QUICK, loaded!!.preset)
        assertEquals(3, loaded.results.size)
        assertEquals("5F", loaded.results.first { it.did == 0x1310 }.dataHex)
        assertEquals(0x31, loaded.results.first { it.did == 0x03EC }.nrc)
        assertEquals(DidStatus.NO_DATA, loaded.results.first { it.did == 0x1000 }.status)
        assertFalse(file.parentFile!!.listFiles()!!.any { it.name.endsWith(".tmp") })
    }

    @Test
    fun scanFileNamesDoNotCollideWithinTheSameSecond() {
        val store = Mode22ScanStore(temp.root)
        val first = store.newScanFile(1_700_000_000_000L)
        first.writeText("{}")
        val second = store.newScanFile(1_700_000_000_000L)

        assertNotEquals(first.name, second.name)
        assertTrue(first.name.startsWith("scan-"))
        assertTrue(first.name.endsWith(".json"))
    }

    @Test
    fun latestScanThrowsAwayCorruptJsonAndPicksNewest() {
        val store = Mode22ScanStore(temp.root)
        val older = store.newScanFile(1_700_000_000_000L).apply { writeText("{broken") }
        val newer = store.newScanFile(1_700_000_060_000L).apply { writeText("{}") }
        older.setLastModified(1_000_000L)
        newer.setLastModified(2_000_000L)

        assertEquals(newer, store.latestScanFile())
        assertNull(store.loadScan(older))
    }

    @Test
    fun watchFilesGetHeadersAndAcceptAppendedRows() {
        val store = Mode22ScanStore(temp.root)
        val files = store.createWatchFiles(1_700_000_000_000L)

        assertTrue(files.samples.name.startsWith("watch-"))
        assertTrue(files.samples.name.endsWith(".csv"))
        assertTrue(files.pids.name.endsWith("-pids.csv"))
        assertEquals(Mode22Csv.WATCH_HEADER, files.samples.readText().trim())
        assertEquals(Mode22Csv.PIDS_HEADER, files.pids.readText().trim())

        store.appendRows(files.samples, listOf(Mode22Csv.watchRow(1L, 0x1310, "5F")))
        assertTrue(files.samples.readText().contains("1,1310,5F"))
    }

    @Test
    fun exportZipContainsTheGivenFiles() {
        val store = Mode22ScanStore(temp.root)
        val scan = store.newScanFile(1_700_000_000_000L).apply { writeText("{}") }
        val watch = store.createWatchFiles(1_700_000_000_000L)

        val zip = store.createZip(temp.newFolder("cache"), listOf(scan, watch.samples), "mode22.zip")

        assertTrue(zip.isFile)
        java.util.zip.ZipFile(zip).use { archive ->
            assertEquals(2, archive.size())
            assertNotNull(archive.getEntry(scan.name))
            assertNotNull(archive.getEntry(watch.samples.name))
        }
    }
}
