package com.example.zoomies

import com.example.zoomies.ui.screens.dashboard.ClusterDialRules
import com.example.zoomies.ui.screens.dashboard.DialTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClusterDialRulesTest {

    // fraction

    @Test fun fractionNullAndNaN() {
        assertNull(ClusterDialRules.fraction(null, 0f, 100f))
        assertNull(ClusterDialRules.fraction(Float.NaN, 0f, 100f))
    }

    @Test fun fractionInfinities() {
        assertEquals(1f, ClusterDialRules.fraction(Float.POSITIVE_INFINITY, 0f, 20f)!!, 0.001f)
        assertEquals(0f, ClusterDialRules.fraction(Float.NEGATIVE_INFINITY, 0f, 20f)!!, 0.001f)
    }

    @Test fun fractionClampsAndMidpoint() {
        assertEquals(0f, ClusterDialRules.fraction(-5f, 0f, 100f)!!, 0.001f)
        assertEquals(1f, ClusterDialRules.fraction(250f, 0f, 100f)!!, 0.001f)
        assertEquals(0.5f, ClusterDialRules.fraction(50f, 0f, 100f)!!, 0.001f)
        assertEquals(0.5f, ClusterDialRules.fraction(80f, 40f, 120f)!!, 0.001f)
    }

    @Test fun angleDeg() {
        assertEquals(150f, ClusterDialRules.angleDeg(0f), 0.001f)
        assertEquals(270f, ClusterDialRules.angleDeg(0.5f), 0.001f)
        assertEquals(390f, ClusterDialRules.angleDeg(1f), 0.001f)
    }

    // economy

    @Test fun economyDfco() {
        val r = ClusterDialRules.economy(true, true, 7f)
        assertEquals(0f, r.needleValue!!, 0.001f)
        assertEquals("DFCO", r.readout)
        assertEquals("fuel cut", r.unit)
        assertEquals(DialTone.OK, r.tone)
        assertNull(r.caption)
        // DFCO wins even if fuel unknown
        assertEquals("DFCO", ClusterDialRules.economy(true, false, 0f).readout)
    }

    @Test fun economyUnknown() {
        val r = ClusterDialRules.economy(false, false, 5f)
        assertNull(r.needleValue)
        assertEquals("—", r.readout)
        assertEquals("", r.unit)
        assertEquals(DialTone.MUTED, r.tone)
        assertEquals("no fuel data", r.caption)
    }

    @Test fun economyInfinite() {
        val r = ClusterDialRules.economy(false, true, Float.POSITIVE_INFINITY)
        assertEquals(Float.POSITIVE_INFINITY, r.needleValue!!)
        assertEquals("∞", r.readout)
        assertEquals("L/100 km", r.unit)
        assertEquals(DialTone.NORMAL, r.tone)
        assertEquals("idling", r.caption)
        assertEquals(1f, ClusterDialRules.fraction(r.needleValue, 0f, 20f)!!, 0.001f)
    }

    @Test fun economyValues() {
        val r = ClusterDialRules.economy(false, true, 5.4f)
        assertEquals(5.4f, r.needleValue!!, 0.001f)
        assertEquals("5.4", r.readout)
        assertEquals("L/100 km", r.unit)
        assertNull(r.caption)

        val clamped = ClusterDialRules.economy(false, true, 25f)
        assertEquals("25.0", clamped.readout)
        assertEquals(1f, ClusterDialRules.fraction(clamped.needleValue, 0f, 20f)!!, 0.001f)
    }

    // coolant

    @Test fun coolantNull() {
        val r = ClusterDialRules.coolant(null)
        assertNull(r.needleValue)
        assertEquals("—", r.readout)
        assertEquals(DialTone.MUTED, r.tone)
        assertEquals("no coolant data", r.caption)
    }

    @Test fun coolantStates() {
        val cold = ClusterDialRules.coolant(60f)
        assertEquals(DialTone.COLD, cold.tone)
        assertEquals("warming up", cold.caption)
        assertEquals("60", cold.readout)
        assertEquals("°C", cold.unit)

        val normal = ClusterDialRules.coolant(90f)
        assertEquals(DialTone.NORMAL, normal.tone)
        assertEquals("normal", normal.caption)

        val caution = ClusterDialRules.coolant(102f)
        assertEquals(DialTone.CAUTION, caution.tone)
        assertEquals("running hot", caution.caption)

        val alert = ClusterDialRules.coolant(110f)
        assertEquals(DialTone.ALERT, alert.tone)
        assertEquals("overheating", alert.caption)
    }

    // fill

    @Test fun fillNull() {
        val r = ClusterDialRules.fill(null, 95f)
        assertNull(r.needleValue)
        assertEquals("—", r.readout)
        assertEquals("", r.unit)
        assertEquals(DialTone.MUTED, r.tone)
        assertEquals("no load source", r.caption)
    }

    @Test fun fillValues() {
        val r = ClusterDialRules.fill(0.62f, 95f)
        assertEquals(62f, r.needleValue!!, 0.001f)
        assertEquals("62", r.readout)
        assertEquals("%", r.unit)
        assertEquals(DialTone.NORMAL, r.tone)
        assertEquals("MAP 95 kPa", r.caption)

        val noMap = ClusterDialRules.fill(0.62f, null)
        assertNull(noMap.caption)
        assertTrue(noMap.readout == "62")
    }

    @Test fun scalesAndZones() {
        assertEquals(150f, ClusterDialRules.START_DEG, 0.001f)
        assertEquals(240f, ClusterDialRules.SWEEP_DEG, 0.001f)
        assertEquals(listOf(0f, 25f, 50f, 75f, 100f), ClusterDialRules.FILL_SCALE.majorTicks)
        assertEquals(2, ClusterDialRules.COOLANT_ZONES.size)
        assertEquals(DialTone.CAUTION, ClusterDialRules.COOLANT_ZONES[0].tone)
        assertEquals(DialTone.ALERT, ClusterDialRules.COOLANT_ZONES[1].tone)
    }
}
