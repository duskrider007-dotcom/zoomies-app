package com.example.zoomies.car

import com.example.zoomies.data.coach.CoachCue
import com.example.zoomies.data.coach.CoachDanger
import com.example.zoomies.data.coach.CoachReason
import com.example.zoomies.data.coach.CoachState
import com.example.zoomies.data.coach.SpeedZone
import com.example.zoomies.data.hypermiling.HypermilingMetrics
import com.example.zoomies.data.model.ObdPid
import com.example.zoomies.data.model.SensorReading
import com.example.zoomies.data.model.UnitSystem
import com.example.zoomies.data.obd.ConnectionState
import com.example.zoomies.data.roads.RoadLimit
import kotlin.math.sin

/**
 * One scripted demo moment: a coach state plus the readings that go with it, so the cue,
 * the speed bar and the cells all tell the same story when the screen is reviewed without
 * a car. A null speed/rpm means no fresh reading for that PID in this scenario.
 */
data class DemoCoachScenario(
    val name: String,
    val coach: CoachState,
    val speedKmh: Float?,
    val rpm: Float?,
    val coolantC: Float,
    val instantLPer100Km: Float,
    val fuelFlowLitersPerHour: Float,
    val fuelFlowKnown: Boolean,
    val isDfcoActive: Boolean
)

/** Engine rpm at [speedKmh] in [gear], close enough to the real car for the numbers to agree. */
private fun demoRpm(speedKmh: Float, gear: Int): Float =
    speedKmh / 0.12522f * floatArrayOf(14.9f, 8.26f, 5.52f, 4.12f, 3.375f, 2.74f)[gear - 1]

/** A moving scene in [gear]; null is neutral, with the engine idling. */
private fun driving(
    name: String, speedKmh: Float, gear: Int?, coach: CoachState, economy: Float,
    rpm: Float = gear?.let { demoRpm(speedKmh, it) } ?: 780f
) = DemoCoachScenario(
    name, coach.copy(currentGear = gear), speedKmh = speedKmh, rpm = rpm, coolantC = 91f,
    instantLPer100Km = economy, fuelFlowLitersPerHour = economy * speedKmh / 100f,
    fuelFlowKnown = true, isDfcoActive = false
)

private fun posted(kmh: Int) = RoadLimit(kmh, posted = true)

/**
 * Every signal, every danger and every shape the speed bar takes, in display order. Templates carry
 * no timestamp; [demoCarGaugeInput] stamps the active one with `nowMs` so it reads as fresh.
 */
val demoCoachScenarios: List<DemoCoachScenario> = listOf(
    DemoCoachScenario(
        "no-data",
        CoachState(cue = CoachCue.NO_DATA),
        speedKmh = null, rpm = null, coolantC = 90f,
        instantLPer100Km = 0f, fuelFlowLitersPerHour = 0f, fuelFlowKnown = false, isDfcoActive = false
    ),
    DemoCoachScenario(
        "stopped",
        CoachState(cue = CoachCue.STOPPED, road = posted(50), best = SpeedZone(40f, 50f)),
        speedKmh = 0f, rpm = 780f, coolantC = 85f,
        instantLPer100Km = Float.POSITIVE_INFINITY, fuelFlowLitersPerHour = 0.8f,
        fuelFlowKnown = true, isDfcoActive = false
    ),
    driving(
        "good-town", 47f, 4,
        CoachState(cue = CoachCue.GOOD, road = posted(50), best = SpeedZone(41f, 50f)), economy = 5.1f
    ),
    driving(
        "good-highway", 91f, 6,
        CoachState(cue = CoachCue.GOOD, road = posted(100), best = SpeedZone(85f, 95f)), economy = 4.9f
    ),
    driving(
        "coasting", 62f, null,
        CoachState(cue = CoachCue.GLIDING, glideInNeutral = true, road = posted(70), best = SpeedZone(62f, 70f)),
        economy = 1.3f
    ),
    driving(
        "shift-up", 52f, 3,
        CoachState(cue = CoachCue.SHIFT_UP, gear = 5, road = posted(60), best = SpeedZone(50f, 60f)), economy = 6.8f
    ),
    driving(
        "shift-down", 71f, 6,
        CoachState(cue = CoachCue.SHIFT_DOWN, gear = 5, road = posted(80), best = SpeedZone(70f, 80f)), economy = 7.4f
    ),
    driving(
        "danger-knock", 78f, 5,
        CoachState(
            cue = CoachCue.EASE_OFF, reason = CoachReason.KNOCK, knockRetardDeg = 3.4f, danger = CoachDanger.KNOCK,
            road = posted(80), best = SpeedZone(70f, 80f)
        ),
        economy = 9.6f
    ),
    driving(
        "danger-lugging", 45f, 5,
        CoachState(
            cue = CoachCue.SHIFT_DOWN, reason = CoachReason.LUGGING, gear = 3, danger = CoachDanger.LUGGING,
            road = posted(60), best = SpeedZone(51f, 60f)
        ),
        economy = 9.1f
    ),
    driving(
        "danger-lugging-2nd", 16f, 2,
        CoachState(
            cue = CoachCue.EASE_OFF, reason = CoachReason.LUGGING, danger = CoachDanger.LUGGING,
            road = posted(50), best = SpeedZone(40f, 50f)
        ),
        economy = 14.2f
    ),
    driving(
        "danger-stall", 8f, 2,
        CoachState(cue = CoachCue.EASE_OFF, danger = CoachDanger.STALL, road = posted(50)), economy = 11f
    ),
    driving(
        "below-window", 62f, 4,
        CoachState(cue = CoachCue.DRIVE, road = posted(100), best = SpeedZone(85f, 95f)), economy = 8.8f
    ),
    driving(
        "above-window", 104f, 6,
        CoachState(cue = CoachCue.SLOW_DOWN, targetSpeedKmh = 95f, road = posted(80), best = SpeedZone(70f, 80f)),
        economy = 6.1f
    ),
    driving(
        "limit-guessed", 48f, 4,
        CoachState(cue = CoachCue.DRIVE, road = RoadLimit(50, posted = false), best = SpeedZone(41f, 50f)),
        economy = 5.4f
    ),
    driving(
        "school-zone", 27f, 2,
        CoachState(cue = CoachCue.DRIVE, road = posted(30), best = SpeedZone(20f, 30f)), economy = 7.9f
    ),
    driving("no-road", 56f, 5, CoachState(cue = CoachCue.DRIVE), economy = 5.2f)
)

/** The scripted coach states, one per scenario, for tests that want the states alone. */
val demoCoachStates: List<CoachState> = demoCoachScenarios.map { it.coach }

/** Scenario names parallel to [demoCoachStates], for rendering one file per scenario. */
val demoCoachScenarioNames: List<String> = demoCoachScenarios.map { it.name }

/**
 * Plausible values for checking the car screen without a car. The readings sweep slowly
 * inside their scales, while the coach steps through [demoCoachScenarios] every 5 s with
 * its advances: during a scenario the speed and rpm are that scenario's, so the cue, the
 * speed bar and the cells agree. Only used in debuggable builds with verbose logging for
 * "ZoomiesCarDemo" (see ZoomiesSession); off by default.
 */
fun demoCarGaugeInput(nowMs: Long, unitSystem: UnitSystem): CarGaugeInput {
    val t = nowMs.coerceAtLeast(0L)
    val scenario = demoCoachScenarios[(t / DEMO_SCENARIO_MS % demoCoachScenarios.size).toInt()]

    val phase = t % SWEEP_PERIOD_MS.toDouble() / SWEEP_PERIOD_MS.toDouble() * (2.0 * Math.PI)
    fun sweep(centre: Double, amplitude: Double, offset: Double): Float =
        (centre + amplitude * sin(phase + offset)).toFloat()

    val readings = mutableMapOf<ObdPid, SensorReading>()
    scenario.speedKmh?.let { readings[ObdPid.VEHICLE_SPEED] = SensorReading(ObdPid.VEHICLE_SPEED, it, nowMs) }
    scenario.rpm?.let { readings[ObdPid.ENGINE_RPM] = SensorReading(ObdPid.ENGINE_RPM, it, nowMs) }
    readings[ObdPid.COOLANT_TEMP] = SensorReading(
        ObdPid.COOLANT_TEMP,
        sweep(86.0, 26.0, 2.6).coerceIn(60f, 112f).let { scenarioCoolant(scenario, it) },
        nowMs
    )
    return CarGaugeInput(
        readings = readings,
        metrics = HypermilingMetrics(
            instantLPer100Km = scenario.instantLPer100Km,
            fuelFlowLitersPerHour = scenario.fuelFlowLitersPerHour,
            fuelFlowKnown = scenario.fuelFlowKnown,
            isDfcoActive = scenario.isDfcoActive
        ),
        unitSystem = unitSystem,
        connectionState = ConnectionState.CONNECTED,
        hasSavedAdapter = true,
        nowMs = nowMs,
        coach = scenario.coach.copy(timestampMs = nowMs)
    )
}

/** The no-data scenario pins the coolant; the rest ride the sweep. */
private fun scenarioCoolant(scenario: DemoCoachScenario, swept: Float): Float =
    if (scenario.coach.cue == CoachCue.NO_DATA) {
        scenario.coolantC
    } else {
        swept
    }

private const val SWEEP_PERIOD_MS = 60_000L
private const val DEMO_SCENARIO_MS = 5_000L
