package com.example.zoomies

import com.example.zoomies.data.model.ObdPid
import com.example.zoomies.data.model.SensorReading
import com.example.zoomies.data.model.UnitSystem
import org.junit.Assert.assertEquals
import org.junit.Test

class SensorReadingTest {

    private fun fuelStatus(code: Float) =
        SensorReading(ObdPid.FUEL_SYSTEM_STATUS, code).formatDisplayValue(UnitSystem.METRIC)

    @Test
    fun fuelSystemStatusShowsTextLabel() {
        assertEquals("Off", fuelStatus(0f))
        assertEquals("Open · cold", fuelStatus(1f))
        assertEquals("Closed loop", fuelStatus(2f))
        assertEquals("Open · decel", fuelStatus(4f))
        assertEquals("Open · fault", fuelStatus(8f))
        assertEquals("Closed · fault", fuelStatus(16f))
        assertEquals("7", fuelStatus(7f))
    }
}
