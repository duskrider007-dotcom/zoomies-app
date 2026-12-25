package com.example.zoomies.ui.screens.dashboard

import com.example.zoomies.data.hypermiling.EconomyFormat

enum class DialTone { NORMAL, OK, COLD, CAUTION, ALERT, MUTED }

data class DialReading(
    val needleValue: Float?,
    val readout: String,
    val unit: String,
    val tone: DialTone,
    val caption: String?
)

data class DialScale(
    val min: Float,
    val max: Float,
    val majorTicks: List<Float>,
    val minorPerMajor: Int
)

data class DialZone(val from: Float, val to: Float, val tone: DialTone)

object ClusterDialRules {
    const val START_DEG = 150f
    const val SWEEP_DEG = 240f

    val FILL_SCALE = DialScale(0f, 100f, listOf(0f, 25f, 50f, 75f, 100f), 1)
    val ECONOMY_SCALE = DialScale(0f, 20f, listOf(0f, 5f, 10f, 15f, 20f), 1)
    val COOLANT_SCALE = DialScale(40f, 120f, listOf(40f, 60f, 80f, 100f, 120f), 1)

    val COOLANT_ZONES = listOf(
        DialZone(EngineHealthRules.COOLANT_CAUTION_C, EngineHealthRules.COOLANT_ALERT_C, DialTone.CAUTION),
        DialZone(EngineHealthRules.COOLANT_ALERT_C, 120f, DialTone.ALERT)
    )

    fun fraction(value: Float?, min: Float, max: Float): Float? = when {
        value == null || value.isNaN() -> null
        value == Float.POSITIVE_INFINITY -> 1f
        value == Float.NEGATIVE_INFINITY -> 0f
        else -> ((value - min) / (max - min)).coerceIn(0f, 1f)
    }

    fun angleDeg(fraction: Float): Float = START_DEG + SWEEP_DEG * fraction

    fun economy(isDfco: Boolean, fuelFlowKnown: Boolean, instantLPer100Km: Float): DialReading = when {
        isDfco -> DialReading(0f, "DFCO", "fuel cut", DialTone.OK, null)
        !fuelFlowKnown -> DialReading(null, EngineHealthRules.NO_VALUE, "", DialTone.MUTED, "no fuel data")
        instantLPer100Km == Float.POSITIVE_INFINITY -> DialReading(
            Float.POSITIVE_INFINITY, EconomyFormat.lPer100(instantLPer100Km), "L/100 km", DialTone.NORMAL, "idling"
        )
        else -> DialReading(
            instantLPer100Km, EconomyFormat.lPer100(instantLPer100Km), "L/100 km", DialTone.NORMAL, null
        )
    }

    fun fill(fill: Float?, mapKpa: Float?): DialReading =
        if (fill == null) {
            DialReading(null, EngineHealthRules.NO_VALUE, "", DialTone.MUTED, "no load source")
        } else {
            DialReading(
                needleValue = fill * 100f,
                readout = "%.0f".format(fill * 100f),
                unit = "%",
                tone = DialTone.NORMAL,
                caption = mapKpa?.let { "MAP %.0f kPa".format(it) }
            )
        }

    fun coolant(celsius: Float?): DialReading =
        if (celsius == null) {
            DialReading(null, EngineHealthRules.NO_VALUE, "", DialTone.MUTED, "no coolant data")
        } else {
            val state = EngineHealthRules.coolantState(celsius)
            val tone = when (state) {
                EngineHealthRules.CoolantState.WARMING_UP -> DialTone.COLD
                EngineHealthRules.CoolantState.NORMAL -> DialTone.NORMAL
                EngineHealthRules.CoolantState.CAUTION -> DialTone.CAUTION
                EngineHealthRules.CoolantState.ALERT -> DialTone.ALERT
            }
            DialReading(celsius, "%.0f".format(celsius), "°C", tone, state.label)
        }

    /** Minor tick values between each consecutive pair of majors. */
    fun minorTicks(scale: DialScale): List<Float> {
        if (scale.minorPerMajor <= 0) return emptyList()
        val out = mutableListOf<Float>()
        for (i in 0 until scale.majorTicks.size - 1) {
            val a = scale.majorTicks[i]
            val b = scale.majorTicks[i + 1]
            for (m in 1..scale.minorPerMajor) {
                out.add(a + (b - a) * m / (scale.minorPerMajor + 1))
            }
        }
        return out
    }
}
