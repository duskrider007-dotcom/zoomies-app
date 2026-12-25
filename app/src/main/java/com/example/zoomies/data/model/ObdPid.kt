package com.example.zoomies.data.model

enum class PidCategory(val title: String) {
    FUEL_ECONOMY("Fuel Economy"),
    ENGINE("Engine Performance"),
    INTAKE_AIR("Air & Induction"),
    TEMPERATURES("Temperatures"),
    ELECTRICAL("Electrical & Battery"),
    EMISSIONS("Emissions & Exhaust")
}

enum class PidPriority {
    HIGH,    // Polled every cycle (Speed, RPM, Load, MAP, MAF, Throttle, Lambda)
    MEDIUM,  // Polled every 2nd cycle (Fuel trims, fuel system status)
    LOW      // Polled every 8th cycle (Coolant, Ambient temp, Fuel level)
}

enum class ObdPid(
    val code: String,
    val pidName: String,
    val unitMetric: String,
    val unitImperial: String,
    val category: PidCategory,
    val priority: PidPriority,
    val minVal: Float,
    val maxVal: Float,
    val defaultEnabled: Boolean = true
) {
    FUEL_SYSTEM_STATUS("0103", "Fuel System Status", "", "", PidCategory.FUEL_ECONOMY, PidPriority.MEDIUM, 0f, 16f),
    VEHICLE_SPEED("010D", "Vehicle Speed", "km/h", "mph", PidCategory.FUEL_ECONOMY, PidPriority.HIGH, 0f, 220f),
    ENGINE_RPM("010C", "Engine Speed", "RPM", "RPM", PidCategory.ENGINE, PidPriority.HIGH, 0f, 7000f),
    MAF_FLOW_RATE("0110", "Mass Air Flow (MAF)", "g/s", "lb/min", PidCategory.FUEL_ECONOMY, PidPriority.HIGH, 0f, 300f),
    RELATIVE_THROTTLE_POS("0145", "Relative Throttle Position", "%", "%", PidCategory.ENGINE, PidPriority.HIGH, 0f, 100f),
    ENGINE_LOAD("0104", "Calculated Engine Load", "%", "%", PidCategory.ENGINE, PidPriority.HIGH, 0f, 100f),
    ABSOLUTE_LOAD("0143", "Absolute Load (Cylinder Fill)", "%", "%", PidCategory.ENGINE, PidPriority.HIGH, 0f, 150f),
    ACCEL_PEDAL_D("0149", "Accelerator Pedal Position D", "%", "%", PidCategory.ENGINE, PidPriority.HIGH, 0f, 100f),
    INTAKE_MAP("010B", "Intake Manifold Pressure", "kPa", "psi", PidCategory.INTAKE_AIR, PidPriority.HIGH, 0f, 255f),
    SHORT_TERM_FUEL_TRIM_1("0106", "Short Term Fuel Trim B1", "%", "%", PidCategory.FUEL_ECONOMY, PidPriority.MEDIUM, -100f, 100f),
    LONG_TERM_FUEL_TRIM_1("0107", "Long Term Fuel Trim B1", "%", "%", PidCategory.FUEL_ECONOMY, PidPriority.MEDIUM, -100f, 100f),
    TIMING_ADVANCE("010E", "Timing Advance", "°", "°", PidCategory.ENGINE, PidPriority.HIGH, -64f, 64f),
    COOLANT_TEMP("0105", "Coolant Temperature", "°C", "°F", PidCategory.TEMPERATURES, PidPriority.LOW, -40f, 130f),
    INTAKE_AIR_TEMP("010F", "Intake Air Temperature", "°C", "°F", PidCategory.TEMPERATURES, PidPriority.LOW, -40f, 100f),
    AMBIENT_AIR_TEMP("0146", "Ambient Air Temperature", "°C", "°F", PidCategory.TEMPERATURES, PidPriority.LOW, -40f, 60f),
    FUEL_TANK_LEVEL("012F", "Fuel Tank Level", "%", "%", PidCategory.FUEL_ECONOMY, PidPriority.LOW, 0f, 100f),
    CONTROL_MODULE_VOLTAGE("0142", "ECU / 12V Voltage", "V", "V", PidCategory.ELECTRICAL, PidPriority.LOW, 0f, 18f),
    BAROMETRIC_PRESSURE("0133", "Barometric Pressure", "kPa", "inHg", PidCategory.INTAKE_AIR, PidPriority.LOW, 0f, 150f),
    CATALYST_TEMP_B1S1("013C", "Catalyst Temp B1S1", "°C", "°F", PidCategory.EMISSIONS, PidPriority.LOW, 0f, 1000f),
    EVAP_PURGE("012E", "EVAP Commanded Purge", "%", "%", PidCategory.EMISSIONS, PidPriority.LOW, 0f, 100f),
    EVAP_VAPOR_PRESSURE("0132", "EVAP System Vapour Pressure", "Pa", "Pa", PidCategory.EMISSIONS, PidPriority.LOW, -8192f, 8191f),
    ENGINE_OIL_TEMP("015C", "Engine Oil Temp", "°C", "°F", PidCategory.TEMPERATURES, PidPriority.LOW, -40f, 150f, defaultEnabled = false),
    FUEL_RATE("015E", "Engine Fuel Rate", "L/h", "gal/h", PidCategory.FUEL_ECONOMY, PidPriority.HIGH, 0f, 50f),
    COMMANDED_LAMBDA("0144", "Commanded Equivalence Ratio", "λ", "λ", PidCategory.FUEL_ECONOMY, PidPriority.HIGH, 0.5f, 2.0f),
    MEASURED_LAMBDA("0124", "Wideband O2 Lambda (B1S1)", "λ", "λ", PidCategory.FUEL_ECONOMY, PidPriority.HIGH, 0.5f, 2.0f),
    MEASURED_LAMBDA_CURRENT("0134", "Wideband O2 Lambda (Current)", "λ", "λ", PidCategory.FUEL_ECONOMY, PidPriority.MEDIUM, 0.5f, 2.0f),
    FUEL_RAIL_PRESSURE_DIRECT("0123", "DI Fuel Rail Pressure (Actual)", "bar", "psi", PidCategory.FUEL_ECONOMY, PidPriority.HIGH, 0f, 300f),
    COMMANDED_FUEL_RAIL_PRESSURE("016D", "DI Fuel Rail Pressure (Commanded)", "bar", "psi", PidCategory.FUEL_ECONOMY, PidPriority.MEDIUM, 0f, 300f),
    KNOCK_RETARD("2203EC", "Knock Retard", "°", "°", PidCategory.ENGINE, PidPriority.HIGH, -15f, 5f),
    HYBRID_BATTERY_PACK("015B", "Hybrid Battery State", "%", "%", PidCategory.ELECTRICAL, PidPriority.LOW, 0f, 100f, defaultEnabled = false);

    fun parseResponse(bytes: List<Int>): Float? {
        if (bytes.isEmpty()) return null
        return try {
            when (this) {
                FUEL_SYSTEM_STATUS -> bytes[0].toFloat() // bank 1: 1=OL cold, 2=CL, 4=OL load/decel, 8=OL fault, 16=CL fault
                VEHICLE_SPEED -> bytes[0].toFloat()
                ENGINE_RPM -> if (bytes.size >= 2) ((bytes[0] * 256 + bytes[1]) / 4f) else null
                MAF_FLOW_RATE -> if (bytes.size >= 2) ((bytes[0] * 256 + bytes[1]) / 100f) else null
                RELATIVE_THROTTLE_POS -> (bytes[0] * 100f / 255f)
                ENGINE_LOAD -> (bytes[0] * 100f / 255f)
                ABSOLUTE_LOAD -> if (bytes.size >= 2) ((bytes[0] * 256 + bytes[1]) * 100f / 255f) else null
                ACCEL_PEDAL_D -> (bytes[0] * 100f / 255f)
                INTAKE_MAP -> bytes[0].toFloat()
                SHORT_TERM_FUEL_TRIM_1 -> ((bytes[0] - 128) * 100f / 128f)
                LONG_TERM_FUEL_TRIM_1 -> ((bytes[0] - 128) * 100f / 128f)
                TIMING_ADVANCE -> ((bytes[0] - 128) / 2f)
                COOLANT_TEMP -> (bytes[0] - 40f)
                INTAKE_AIR_TEMP -> (bytes[0] - 40f)
                AMBIENT_AIR_TEMP -> (bytes[0] - 40f)
                FUEL_TANK_LEVEL -> (bytes[0] * 100f / 255f)
                CONTROL_MODULE_VOLTAGE -> if (bytes.size >= 2) ((bytes[0] * 256 + bytes[1]) / 1000f) else null
                BAROMETRIC_PRESSURE -> bytes[0].toFloat()
                CATALYST_TEMP_B1S1 -> if (bytes.size >= 2) (((bytes[0] * 256 + bytes[1]) / 10f) - 40f) else null
                EVAP_PURGE -> (bytes[0] * 100f / 255f)
                EVAP_VAPOR_PRESSURE -> if (bytes.size >= 2) {
                    // Signed 16-bit, quarter-pascal resolution: (A·256+B)/4.
                    ((bytes[0] shl 8) or (bytes[1] and 0xFF)).toShort().toFloat() / 4f
                } else null
                ENGINE_OIL_TEMP -> (bytes[0] - 40f)
                FUEL_RATE -> if (bytes.size >= 2) ((bytes[0] * 256 + bytes[1]) / 20f) else null
                COMMANDED_LAMBDA -> if (bytes.size >= 2) ((bytes[0] * 256 + bytes[1]) / 32768f) else null
                MEASURED_LAMBDA -> if (bytes.size >= 2) ((bytes[0] * 256 + bytes[1]) / 32768f) else null
                MEASURED_LAMBDA_CURRENT -> if (bytes.size >= 2) ((bytes[0] * 256 + bytes[1]) / 32768f) else null
                FUEL_RAIL_PRESSURE_DIRECT -> if (bytes.size >= 2) (((bytes[0] * 256 + bytes[1]) * 10f) / 100f) else null
                COMMANDED_FUEL_RAIL_PRESSURE -> if (bytes.size >= 2) (((bytes[0] * 256 + bytes[1]) * 10f) / 100f) else null
                KNOCK_RETARD -> if (bytes.size >= 2) {
                    val raw16 = (bytes[0] shl 8) or (bytes[1] and 0xFF)
                    raw16.toShort().toFloat() / 512f
                } else null
                HYBRID_BATTERY_PACK -> (bytes[0] * 100f / 255f)
            }
        } catch (e: Exception) {
            null
        }
    }
}

