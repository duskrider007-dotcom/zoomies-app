package com.example.zoomies.data.model

data class SensorReading(
    val pid: ObdPid,
    val rawValue: Float,
    val timestamp: Long = System.currentTimeMillis(),
    val minValue: Float = rawValue,
    val maxValue: Float = rawValue,
    val history: List<Float> = emptyList()
) {
    fun formatValue(unitSystem: UnitSystem): String {
        return formatDisplayValue(unitSystem)
    }

    /**
     * Display formatting. Unlike a raw numeric dump, PID 0103 (fuel system status) is a
     * code byte, so it is shown as its text label. [formatValue] is only used by UI
     * screens (CSV/export paths use [rawValue] directly), so this is safe there.
     */
    fun formatDisplayValue(unitSystem: UnitSystem): String {
        if (pid == ObdPid.FUEL_SYSTEM_STATUS) {
            return fuelSystemStatusLabel(rawValue) ?: rawValue.toInt().toString()
        }
        return when (unitSystem) {
            UnitSystem.IMPERIAL -> formatImperial()
            UnitSystem.METRIC -> formatMetric()
        }
    }

    private fun formatImperial(): String {
        return when (pid) {
            ObdPid.VEHICLE_SPEED -> "%.0f".format(rawValue * 0.621371f)
            ObdPid.ENGINE_RPM -> "%.0f".format(rawValue)
            ObdPid.MAF_FLOW_RATE -> "%.2f".format(rawValue * 0.132277f) // g/s to lb/min
            ObdPid.COOLANT_TEMP, ObdPid.INTAKE_AIR_TEMP, ObdPid.AMBIENT_AIR_TEMP, ObdPid.ENGINE_OIL_TEMP -> "%.0f".format(rawValue * 9f / 5f + 32f)
            ObdPid.INTAKE_MAP -> "%.1f".format(rawValue * 0.145038f) // kPa to psi
            ObdPid.BAROMETRIC_PRESSURE -> "%.1f".format(rawValue * 0.2953f) // inHg
            ObdPid.FUEL_RATE -> "%.2f".format(rawValue * 0.264172f) // L/h to gal/h
            else -> "%.1f".format(rawValue)
        }
    }

    private fun formatMetric(): String {
        return when (pid) {
            ObdPid.VEHICLE_SPEED -> "%.0f".format(rawValue)
            ObdPid.ENGINE_RPM -> "%.0f".format(rawValue)
            ObdPid.MAF_FLOW_RATE -> "%.1f".format(rawValue)
            ObdPid.COOLANT_TEMP, ObdPid.INTAKE_AIR_TEMP, ObdPid.AMBIENT_AIR_TEMP, ObdPid.ENGINE_OIL_TEMP -> "%.0f".format(rawValue)
            ObdPid.INTAKE_MAP, ObdPid.BAROMETRIC_PRESSURE -> "%.0f".format(rawValue)
            ObdPid.FUEL_RATE -> "%.2f".format(rawValue)
            else -> "%.1f".format(rawValue)
        }
    }

    fun getUnit(unitSystem: UnitSystem): String {
        return when (unitSystem) {
            UnitSystem.IMPERIAL -> pid.unitImperial
            UnitSystem.METRIC -> pid.unitMetric
        }
    }
}

