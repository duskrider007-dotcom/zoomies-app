package com.example.zoomies

import com.example.zoomies.data.hypermiling.FillSource
import com.example.zoomies.data.hypermiling.HypermilingCalculator
import com.example.zoomies.data.hypermiling.LuggingState
import com.example.zoomies.data.model.VehicleProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Test

/**
 * Replays the two 2026-09-26 drives (logged by the round-2 build, which already applied the
 * tire correction and logged absolute load, baro and pedal) through the current calculator.
 *
 * What these logs showed with the round-2 rules:
 * - 3 knock episodes flagged, all at manifold 90-95 kPa (hard pulls) because absolute load
 *   read only ~45-70% there. Now: 0 flagged.
 * - DFCO caught on only 13 of 98 fuel-cut samples because relative throttle read 2-10%
 *   during fuel cut. Now: detected from the pedal rest position.
 */
class Sep26DrivesReplayTest {

    private data class Row(val c: Map<String, String>) {
        fun f(k: String): Float? = c[k]?.toFloatOrNull()
    }

    private fun load(name: String): List<Row>? {
        val stream = javaClass.classLoader?.getResourceAsStream(name) ?: return null
        val lines = stream.bufferedReader().readLines().filter { it.isNotBlank() }
        val header = lines.first().split(",")
        return lines.drop(1).map { line ->
            val parts = line.split(",")
            Row(header.indices.associate { header[it] to (parts.getOrNull(it) ?: "") })
        }.filter { it.c["OBD_Stale"] == "0" }
    }

    private class Result(val knockEpisodes: Int, val lugging: Int, val fuelCutRows: Int, val dfcoOnFuelCut: Int, val falseDfco: Int, val mapBaroRows: Int, val rows: Int)

    private fun replay(rows: List<Row>): Result {
        val calc = HypermilingCalculator()
        val profile = VehicleProfile()
        var knock = 0; var prevKnock = false
        var lug = 0; var prevLug = false
        var fuelCut = 0; var caught = 0; var falseDfco = 0; var mapBaro = 0
        for (r in rows) {
            val t = r.c["Timestamp"]!!.toLong()
            val speed = r.f("Speed_kmh")!! // already tire-corrected by the app
            val m = calc.calculate(
                speedKmh = speed,
                engineRpm = r.f("RPM")!!,
                mafGPerSec = r.f("MAF_gps"),
                throttlePosition = r.f("Relative_Throttle_pct")!!,
                engineLoad = r.f("Engine_Load")!!,
                coolantTempC = r.f("Coolant_Temp_C")!!,
                mapKpa = r.f("MAP_kpa"),
                intakeTempC = r.f("IAT_C"),
                profile = profile,
                commandedLambda = r.f("Commanded_Lambda"),
                measuredLambda = r.f("Measured_Lambda"),
                knockRetard = r.f("Knock_Retard_deg"),
                absoluteLoadPercent = r.f("Absolute_Load_pct"),
                baroKpa = r.f("Baro_kpa"),
                pedalPercent = r.f("Pedal_pct"),
                timestampMs = t
            )
            if (m.fillSource == FillSource.MAP_BARO) mapBaro++
            if (m.knock.flagged && !prevKnock) knock++
            prevKnock = m.knock.flagged
            val isLug = m.luggingState == LuggingState.LUGGING
            if (isLug && !prevLug) lug++
            prevLug = isLug

            // Ground truth for fuel cut: sensor pegged lean, foot off the pedal, low airflow, in gear and rolling.
            val trueCut = r.f("Measured_Lambda")!! >= 1.6f && r.f("Pedal_pct")!! <= 16f &&
                r.f("MAF_gps")!! <= 8f && speed > 10f && r.f("RPM")!! >= 1000f
            if (trueCut) { fuelCut++; if (m.isDfcoActive) caught++ }
            if (m.isDfcoActive && r.f("Measured_Lambda")!! < 1.2f) falseDfco++
        }
        return Result(knock, lug, fuelCut, caught, falseDfco, mapBaro, rows.size)
    }

    private fun check(name: String) {
        val rows = load(name)
        assumeNotNull(rows)
        val r = replay(rows!!)
        println("$name: rows=${r.rows} knockFlagged=${r.knockEpisodes} lugging=${r.lugging} " +
            "fuelCut=${r.fuelCutRows} dfcoCaught=${r.dfcoOnFuelCut} falseDfco=${r.falseDfco} mapBaro=${r.mapBaroRows}")
        assertEquals("Fill comes from MAP/baro when both are logged", r.rows, r.mapBaroRows)
        assertEquals("All knock in these drives was ≤1.5° during hard pulls", 0, r.knockEpisodes)
        assertEquals(0, r.lugging)
        assertTrue("Most fuel-cut samples detected (${r.dfcoOnFuelCut}/${r.fuelCutRows})", r.dfcoOnFuelCut >= r.fuelCutRows * 0.95)
        assertEquals("No DFCO while the engine is fuelled", 0, r.falseDfco)
    }

    @Test
    fun drive1() = check("zoomies_trip_2026-09-26a.csv")

    @Test
    fun drive2() = check("zoomies_trip_2026-09-26b.csv")
}
