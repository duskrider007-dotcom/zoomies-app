package com.example.zoomies.coach

import com.example.zoomies.data.model.TripPoint
import com.example.zoomies.data.model.TripSession
import com.example.zoomies.data.model.VehicleProfile
import kotlin.math.pow

/** Coefficients a synthetic trip's fuel flow is generated from. */
data class SyntheticCoeffs(
    val perRpm: Double = 0.82,
    val perSpeed: Double = 1.15,
    val perSpeedCubed: Double = 1.80,
    val perEffort: Double = 1.00,
    val flowAtZeroFill: Double = -0.05,
    val flowPerFill: Double = 3.00,
    val rpmScale: Double = 1.05,
    val idleLph: Float = 0.85f
)

/**
 * Builds trips whose points come from known coefficients, so a fit can be checked against the
 * truth. Each segment holds one speed, gear and grade for 16 points at 1.3 s spacing, which
 * the window builder turns into two 9-second windows; speed is constant inside a segment, so
 * the segment's grade is the window's whole effort term.
 */
object SyntheticTrips {

    private val profile = VehicleProfile()

    fun fittedTrip(
        id: String,
        coeffs: SyntheticCoeffs = SyntheticCoeffs(),
        gearSegments: Int = 100,
        neutralSegments: Int = 10,
        startMs: Long = 1_000_000L
    ): TripSession {
        val points = mutableListOf<TripPoint>()
        var now = startMs
        var altitude = 100.0
        var distanceKm = 0.0
        val circumferenceKm = profile.stockTire.circumferenceMm / 1e6
        val speeds = listOf(35f, 45f, 55f, 65f, 75f, 85f, 95f, 105f)
        val grades = listOf(-2.0, 0.0, 1.5)

        fun gearFor(speed: Float, segment: Int, previousGear: Int): Int {
            // Vary the gear at a given speed, as real driving does; a gear chosen by speed
            // alone would make rpm a function of speed and the fit could not separate them.
            // Consecutive segments also change gear, so no window straddles a speed change.
            val candidates = (2..6).filter { gear ->
                val rpm = speed * profile.gearRatios[gear - 1] * profile.finalDriveRatio *
                    coeffs.rpmScale.toFloat() / (circumferenceKm.toFloat() * 60f)
                rpm in 1300f..3200f && gear != previousGear
            }
            return candidates.getOrElse(segment % candidates.size) { candidates.last() }
        }

        fun addSegment(speed: Float, gear: Int, gradePercent: Double, flow: (Float, Float) -> Float, fill: (Float, Float) -> Float, rpm: Float, load: Float) {
            repeat(16) {
                val rpmNow = if (gear == 0) rpm else speed * profile.gearRatios[gear - 1] * profile.finalDriveRatio *
                    coeffs.rpmScale.toFloat() / (circumferenceKm.toFloat() * 60f)
                distanceKm += speed * 1300.0 / 3_600_000.0
                altitude += gradePercent / 100.0 * speed * 1300.0 / 3600.0
                points += TripPoint(
                    timestamp = now,
                    altitudeMeters = altitude,
                    speedKmh = speed,
                    fuelFlowLitersPerHour = flow(speed, rpmNow),
                    engineRpm = rpmNow,
                    engineLoad = load,
                    isDfcoActive = false,
                    coolantTempC = 90f,
                    knockRetard = 0f,
                    fill = fill(speed, rpmNow)
                )
                now += 1300L
            }
        }

        var previousGear = 0
        for (segment in 0 until gearSegments) {
            val speed = speeds[segment % speeds.size]
            val grade = grades[segment % grades.size]
            val gear = gearFor(speed, segment, previousGear)
            previousGear = gear
            addSegment(
                speed = speed,
                gear = gear,
                gradePercent = grade,
                flow = { v, rpm ->
                    val vn = v / 100.0
                    (coeffs.perRpm * rpm / 1000.0 + coeffs.perSpeed * vn +
                        coeffs.perSpeedCubed * vn.pow(3) + coeffs.perEffort * vn * grade).toFloat()
                },
                fill = { v, rpm ->
                    val vn = v / 100.0
                    val flow = coeffs.perRpm * rpm / 1000.0 + coeffs.perSpeed * vn +
                        coeffs.perSpeedCubed * vn.pow(3) + coeffs.perEffort * vn * grade
                    ((flow / (rpm / 1000.0) - coeffs.flowAtZeroFill) / coeffs.flowPerFill).toFloat()
                },
                rpm = 0f,
                load = 60f
            )
        }
        repeat(neutralSegments) {
            addSegment(
                speed = 50f,
                gear = 0,
                gradePercent = 0.0,
                flow = { _, _ -> coeffs.idleLph },
                fill = { _, _ -> 0.6f },
                rpm = 800f,
                load = 20f
            )
        }

        return TripSession(
            id = id,
            distanceKm = distanceKm.toFloat(),
            points = points,
            tireCorrection = 1f,
            tireLabel = "205/55R16"
        )
    }

    /** A short usable trip: [pointCount] warm in-gear points at one speed. */
    fun simpleTrip(id: String, pointCount: Int = 70, startMs: Long = 1_000_000L): TripSession {
        val circumferenceKm = profile.stockTire.circumferenceMm / 1e6
        val speed = 60f
        val rpm = speed * profile.gearRatios[3] * profile.finalDriveRatio * VehicleProfile.MEASURED_RPM_SCALE /
            (circumferenceKm.toFloat() * 60f)
        val points = (0 until pointCount).map { i ->
            TripPoint(
                timestamp = startMs + i * 1300L,
                altitudeMeters = 100.0 + i * 0.01,
                speedKmh = speed,
                fuelFlowLitersPerHour = 2.5f,
                engineRpm = rpm,
                engineLoad = 60f,
                isDfcoActive = false,
                coolantTempC = 90f,
                knockRetard = 0f,
                fill = 0.6f
            )
        }
        return TripSession(
            id = id,
            distanceKm = pointCount * speed * 1300f / 3_600_000f,
            points = points,
            tireCorrection = 1f,
            tireLabel = "205/55R16"
        )
    }
}
