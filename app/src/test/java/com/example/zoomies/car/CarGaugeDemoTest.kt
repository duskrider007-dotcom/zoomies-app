package com.example.zoomies.car

import com.example.zoomies.data.coach.CoachDanger
import com.example.zoomies.data.coach.DriveSignal
import com.example.zoomies.data.coach.signal
import com.example.zoomies.data.model.UnitSystem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The demo sweep stays inside its scales, and the scripted coach covers every signal and danger. */
class CarGaugeDemoTest {

    @Test
    fun demoValuesStayInsideScalesOverFullSweep() {
        for (unitSystem in UnitSystem.entries) {
            var t = 0L
            while (t < demoCoachScenarios.size * 5_000L) {
                val dash = CarGaugeModel.build(demoCarGaugeInput(t, unitSystem))
                val gauges = listOf(dash.speed) + dash.strips
                for (gauge in gauges) {
                    val needle = gauge.reading.needleValue
                    // Idling costs infinitely much per km standing still, and next to nothing while coasting.
                    val offScale = gauge.id == CarGaugeId.ECONOMY && dash.speed.reading.needleValue == 0f ||
                        gauge.id == CarGaugeId.ECONOMY && demoCoachScenarios[(t / 5_000L).toInt()].name == "coasting"
                    if (needle != null && !offScale) {
                        assertTrue(
                            "${gauge.id} needle $needle outside ${gauge.scale.min}..${gauge.scale.max} at t=$t ($unitSystem)",
                            needle >= gauge.scale.min && needle <= gauge.scale.max
                        )
                    }
                }
                t += 250L
            }
        }
    }

    @Test
    fun demoCoachStatesCoverEverySignalAndDanger() {
        assertEquals(DriveSignal.entries.toSet(), demoCoachStates.map { it.signal }.toSet())
        assertEquals(CoachDanger.entries.toSet(), demoCoachStates.mapNotNull { it.danger }.toSet())
        assertEquals(demoCoachStates.size, demoCoachScenarioNames.size)
    }

    @Test
    fun demoInputStepsCoachEveryFiveSeconds() {
        val first = demoCarGaugeInput(0L, UnitSystem.METRIC).coach
        val stillFirst = demoCarGaugeInput(4_999L, UnitSystem.METRIC).coach
        val second = demoCarGaugeInput(5_000L, UnitSystem.METRIC).coach
        assertEquals(first.cue, stillFirst.cue)
        assertEquals(demoCoachStates[1].cue, second.cue)
        assertEquals(5_000L, second.timestampMs)
    }
}
