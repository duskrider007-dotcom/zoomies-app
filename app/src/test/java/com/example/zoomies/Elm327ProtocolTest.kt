package com.example.zoomies

import com.example.zoomies.data.model.ObdPid
import com.example.zoomies.data.obd.Elm327Protocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Elm327ProtocolTest {

    @Test
    fun testParseMode01SpeedResponse() {
        val raw = "41 0D 3C\r\n>"
        val bytes = Elm327Protocol.parseMode01Response(raw, "010D")
        assertNotNull(bytes)
        assertEquals(1, bytes!!.size)
        assertEquals(0x3C, bytes[0])

        val speed = ObdPid.VEHICLE_SPEED.parseResponse(bytes)
        assertEquals(60.0f, speed)
    }

    @Test
    fun testParseMode01RpmResponse() {
        // 0x1A 0xF8 = 6904 / 4 = 1726 RPM
        val raw = "41 0C 1A F8\r\n>"
        val bytes = Elm327Protocol.parseMode01Response(raw, "010C")
        assertNotNull(bytes)
        assertEquals(2, bytes!!.size)

        val rpm = ObdPid.ENGINE_RPM.parseResponse(bytes)
        assertEquals(1726.0f, rpm!!, 0.5f)
    }

    @Test
    fun testParseDtcResponse() {
        // Mode 03 response with P0171 and P0420
        val raw = "43 01 71 04 20 00 00\r\n>"
        val dtcs = Elm327Protocol.parseDtcResponse(raw)
        assertEquals(2, dtcs.size)
        assertTrue("Must parse P0171", dtcs.contains("P0171"))
        assertTrue("Must parse P0420", dtcs.contains("P0420"))
    }

    @Test
    fun testParseMode22KnockRetardNegativePull() {
        // 0xFF 0x00 = -256 in signed 16-bit. -256 / 512.0 = -0.5 deg retard
        val raw = "62 03 EC FF 00\r\n>"
        val bytes = Elm327Protocol.parsePidResponse(raw, "2203EC")
        assertNotNull(bytes)
        assertEquals(2, bytes!!.size)
        assertEquals(0xFF, bytes[0])
        assertEquals(0x00, bytes[1])

        val kr = ObdPid.KNOCK_RETARD.parseResponse(bytes)
        assertNotNull(kr)
        assertEquals(-0.5f, kr!!, 0.001f)
    }

    @Test
    fun testParseMode22KnockRetardWithCanHeader() {
        // 0xFD 0x06 = -762 in signed 16-bit. -762 / 512.0 = -1.488 deg retard
        val raw = "7E8 05 62 03 EC FD 06\r\n>"
        val bytes = Elm327Protocol.parsePidResponse(raw, "2203EC")
        assertNotNull(bytes)
        assertEquals(2, bytes!!.size)

        val kr = ObdPid.KNOCK_RETARD.parseResponse(bytes)
        assertNotNull(kr)
        assertEquals(-1.488f, kr!!, 0.01f)
    }

    @Test
    fun testParseMode22KnockRetardZero() {
        // 0x00 0x00 = 0.0 deg (nominal base timing)
        val raw = "62 03 EC 00 00\r\n>"
        val bytes = Elm327Protocol.parsePidResponse(raw, "2203EC")
        assertNotNull(bytes)

        val kr = ObdPid.KNOCK_RETARD.parseResponse(bytes!!)
        assertNotNull(kr)
        assertEquals(0.0f, kr!!, 0.001f)
    }

    @Test
    fun testParseMode22KnockRetardLearnedAdvance() {
        // 0x00 0x21 = +33 in signed 16-bit. +33 / 512.0 = +0.0645 deg learned advance
        val raw = "62 03 EC 00 21\r\n>"
        val bytes = Elm327Protocol.parsePidResponse(raw, "2203EC")
        assertNotNull(bytes)

        val kr = ObdPid.KNOCK_RETARD.parseResponse(bytes!!)
        assertNotNull(kr)
        assertEquals(0.06445f, kr!!, 0.001f)
    }
}

