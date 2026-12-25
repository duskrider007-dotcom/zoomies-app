package com.example.zoomies.data.coach

import com.example.zoomies.data.model.TripPoint
import com.example.zoomies.data.model.TripSession
import com.example.zoomies.data.model.VehicleProfile
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.pow

/**
 * Mergeable sums fitted from the car's own trips, in the shape of the offline fit (a3.py/a5.py).
 *
 * A trip is turned into 9-second windows cut from runs of consecutive points in one state
 * (a gear, neutral, or fuel cut). Window means feed the fuel-flow regression, the fill line,
 * idle flow, the rpm scale and the high-speed cost bins; the knock grid is counted per point.
 * Everything kept is a sum, so trips can be added one at a time on the phone and remembered
 * between runs without keeping the trips themselves. [toModel] only trusts a part of the fit
 * once it has enough windows and lands in a sane range; otherwise that part keeps the
 * [CoachModel] default fitted offline.
 *
 * Missing data stays missing: a point without fresh OBD data, rpm or fuel flow is never used,
 * and a window mean over no values is not a window at all.
 */
class CoachStats {

    // Fuel fit: XtX (4x4), Xty (4), yty, sum of y, window count.
    private val xtX = Array(4) { DoubleArray(4) }
    private val xtY = DoubleArray(4)
    private var ytY = 0.0
    private var ySum = 0.0
    private var fuelWindowCount = 0

    // Flow/(rpm/1000) regressed on fill.
    private var fillN = 0
    private var fillSumX = 0.0
    private var fillSumY = 0.0
    private var fillSumXX = 0.0
    private var fillSumXY = 0.0

    // Warm neutral idle flow.
    private var idleFlowSum = 0.0
    private var idleWindowCount = 0

    // Measured rpm over predicted rpm (predictor without the scale).
    private var rpmScaleSum = 0.0
    private var rpmScaleCount = 0

    // Knock grid: 10 rpm bands x 10 fill bins, samples and retarded samples.
    private val knockSamples = Array(10) { IntArray(10) }
    private val knockRetarded = Array(10) { IntArray(10) }

    // Top-gear cost by speed: 3 km/h bins from 78 to 111.
    private class SpeedBin {
        var costSum = 0.0
        var effortSum = 0.0
        var windowCount = 0
        var tripCount = 0
    }

    private val speedBins = Array(SPEED_BIN_COUNT) { SpeedBin() }

    var tripCount = 0
        private set
    var distanceKm = 0.0
        private set

    private data class Window(
        val state: Int,
        val speedKmh: Double,
        val flowLph: Double,
        val rpm: Double,
        val accelPercent: Double,
        val gradePercent: Double,
        val fill: Double,
        val firstIndex: Int,
        val lastIndex: Int
    )

    /**
     * Adds one trip's sums. Returns false, adding nothing, when the trip is unusable:
     * an old trip whose speed was never tire-corrected ([TripSession.tireLabel] null), or a
     * trip with fewer than [MIN_USABLE_POINTS] usable points.
     */
    fun addTrip(trip: TripSession, profile: VehicleProfile): Boolean {
        if (trip.tireLabel == null) return false
        val usable = trip.points.filter { !it.obdStale && it.engineRpm != null && it.fuelFlowLitersPerHour != null }
        if (usable.size < MIN_USABLE_POINTS) return false

        val tripCircumferenceKm = profile.stockTire.circumferenceMm / 1e6 * trip.tireCorrection
        if (!(tripCircumferenceKm > 0.0)) return false

        addKnockPoints(trip.points)
        val states = usable.map { stateOf(it, profile, tripCircumferenceKm) }
        val defaultModel = CoachModel()
        val tripsInBin = BooleanArray(SPEED_BIN_COUNT)

        for (window in windowsOf(usable, states)) {
            val gear = if (window.state in 1..profile.gearRatios.size) window.state else 0
            when {
                window.state == NEUTRAL -> {
                    idleFlowSum += window.flowLph
                    idleWindowCount++
                }
                gear in 1..profile.gearRatios.size -> {
                    addRpmScalePoints(usable, window, gear, profile, tripCircumferenceKm)
                    if (gear in 2..profile.gearRatios.size &&
                        abs(window.accelPercent) < 12.0 && window.speedKmh > 25.0
                    ) {
                        addFuelWindow(window, defaultModel)
                    }
                    if (gear == profile.gearRatios.size && window.speedKmh >= SPEED_BIN_FIRST) {
                        val bin = ((window.speedKmh - SPEED_BIN_FIRST) / SPEED_BIN_WIDTH).toInt()
                        if (bin in speedBins.indices) {
                            speedBins[bin].costSum += window.flowLph / window.speedKmh * 100.0
                            speedBins[bin].effortSum += window.accelPercent + window.gradePercent
                            speedBins[bin].windowCount++
                            tripsInBin[bin] = true
                        }
                    }
                }
            }
        }
        for (bin in speedBins.indices) if (tripsInBin[bin]) speedBins[bin].tripCount++

        tripCount++
        distanceKm += trip.distanceKm.toDouble()
        return true
    }

    /** Gear 1-6, [NEUTRAL], or 20+gear for fuel cut; 0 when no gear fits this point. */
    private fun stateOf(point: TripPoint, profile: VehicleProfile, tripCircumferenceKm: Double): Int {
        val gear = gearOf(point, profile, tripCircumferenceKm)
        if (point.isDfcoActive) return FUEL_CUT_BASE + gear
        val rpm = point.engineRpm ?: return 0
        if (point.speedKmh > 8f && rpm in 500f..1000f && (point.engineLoad ?: Float.MAX_VALUE) <= 35f) {
            return NEUTRAL
        }
        return gear
    }

    private fun gearOf(point: TripPoint, profile: VehicleProfile, tripCircumferenceKm: Double): Int {
        if (point.speedKmh <= 8f) return 0
        val rpm = point.engineRpm ?: return 0
        var bestGear = 0
        var bestError = Double.MAX_VALUE
        for ((index, ratio) in profile.gearRatios.withIndex()) {
            val predicted = point.speedKmh * ratio * profile.finalDriveRatio * RPM_SCALE_GUESS /
                (tripCircumferenceKm * 60.0)
            if (predicted <= 0.0) continue
            val error = abs(rpm - predicted) / predicted
            if (error < bestError) {
                bestError = error
                bestGear = index + 1
            }
        }
        return if (bestError <= 0.05) bestGear else 0
    }

    /**
     * Windows as in a3.py: runs of one state with gaps under 3 s, the first point of each run
     * skipped, cut into non-overlapping windows targeted at 9 s and kept only at 7 s or longer.
     */
    private fun windowsOf(points: List<TripPoint>, states: List<Int>): List<Window> {
        val windows = mutableListOf<Window>()
        var runStart = 0
        while (runStart < points.size) {
            if (states[runStart] == 0) {
                runStart++
                continue
            }
            var runEnd = runStart
            while (runEnd + 1 < points.size &&
                states[runEnd + 1] == states[runStart] &&
                points[runEnd + 1].timestamp - points[runEnd].timestamp < RUN_GAP_MS
            ) {
                runEnd++
            }
            var start = runStart + 1
            while (start < runEnd) {
                var end = start
                while (end < runEnd && points[end].timestamp - points[start].timestamp < TARGET_WINDOW_MS) end++
                if (points[end].timestamp - points[start].timestamp < MIN_WINDOW_MS) break
                windowOf(points, states[start], start, end)?.let { windows += it }
                start = end
            }
            runStart = runEnd + 1
        }
        return windows
    }

    private fun windowOf(points: List<TripPoint>, state: Int, first: Int, last: Int): Window? {
        val altitudeStart = points[first].altitudeMeters ?: return null
        val altitudeEnd = points[last].altitudeMeters ?: return null
        var distanceKm = 0.0
        var durationHours = 0.0
        var flowHours = 0.0
        var rpmHours = 0.0
        for (i in first until last) {
            val a = points[i]
            val b = points[i + 1]
            val dtHours = (b.timestamp - a.timestamp) / 3_600_000.0
            if (dtHours < 0.0) return null
            distanceKm += (a.speedKmh + b.speedKmh) / 2.0 * dtHours
            durationHours += dtHours
            flowHours += ((a.fuelFlowLitersPerHour ?: return null) + (b.fuelFlowLitersPerHour ?: return null)) / 2.0 * dtHours
            rpmHours += ((a.engineRpm ?: return null) + (b.engineRpm ?: return null)) / 2.0 * dtHours
        }
        if (distanceKm <= 0.0 || durationHours <= 0.0) return null
        val fillMean = meanOf(points, first, last) { it.fill?.toDouble() }
        val coolantMean = meanOf(points, first, last) { it.coolantTempC?.toDouble() }
        val speedKmh = distanceKm / durationHours
        val v0 = points[first].speedKmh / 3.6
        val v1 = points[last].speedKmh / 3.6
        val distanceM = distanceKm * 1000.0
        val accelPercent = (v1 * v1 - v0 * v0) / (2.0 * 9.81 * distanceM) * 100.0
        val gradePercent = (altitudeEnd - altitudeStart) / distanceM * 100.0
        val flow = flowHours / durationHours
        val rpm = rpmHours / durationHours
        val means = listOf(speedKmh, flow, rpm, accelPercent, gradePercent, fillMean, coolantMean)
        if (means.any { !it.isFinite() }) return null
        if (coolantMean <= 78.0 || abs(gradePercent) >= 8.0) return null
        return Window(state, speedKmh, flow, rpm, accelPercent, gradePercent, fillMean, first, last)
    }

    private fun meanOf(points: List<TripPoint>, first: Int, last: Int, value: (TripPoint) -> Double?): Double {
        var sum = 0.0
        var count = 0
        for (i in first..last) {
            val v = value(points[i])
            if (v != null && v.isFinite()) {
                sum += v
                count++
            }
        }
        return if (count == 0) Double.NaN else sum / count
    }

    private fun addFuelWindow(window: Window, defaultModel: CoachModel) {
        val predicted = defaultModel.flowLph(
            speedKmh = window.speedKmh.toFloat(),
            rpm = window.rpm.toFloat(),
            effortPercent = (window.accelPercent + window.gradePercent).toFloat()
        ).toDouble()
        if (abs(window.flowLph - predicted) > OUTLIER_GATE_LPH) return
        val v = window.speedKmh / 100.0
        val x = doubleArrayOf(window.rpm / 1000.0, v, v.pow(3), v * (window.accelPercent + window.gradePercent))
        val y = window.flowLph
        for (row in 0..3) {
            xtY[row] += x[row] * y
            for (col in 0..3) xtX[row][col] += x[row] * x[col]
        }
        ytY += y * y
        ySum += y
        fuelWindowCount++

        if (window.rpm > 0.0) {
            val fillY = window.flowLph / (window.rpm / 1000.0)
            fillN++
            fillSumX += window.fill
            fillSumY += fillY
            fillSumXX += window.fill * window.fill
            fillSumXY += window.fill * fillY
        }
    }

    private fun addRpmScalePoints(
        points: List<TripPoint>,
        window: Window,
        gear: Int,
        profile: VehicleProfile,
        tripCircumferenceKm: Double
    ) {
        val ratio = profile.gearRatios.getOrNull(gear - 1)?.toDouble() ?: return
        for (i in window.firstIndex..window.lastIndex) {
            val point = points[i]
            val rpm = point.engineRpm ?: continue
            val predicted = point.speedKmh * ratio * profile.finalDriveRatio / (tripCircumferenceKm * 60.0)
            if (predicted > 0.0) {
                val scale = rpm / predicted
                if (scale.isFinite()) {
                    rpmScaleSum += scale
                    rpmScaleCount++
                }
            }
        }
    }

    private fun addKnockPoints(points: List<TripPoint>) {
        for (point in points) {
            if (point.obdStale || point.isDfcoActive || point.speedKmh <= 8f) continue
            val rpm = point.engineRpm ?: continue
            if (rpm < 1000f) continue
            val coolant = point.coolantTempC ?: continue
            if (coolant < 75f) continue
            val fill = point.fill ?: continue
            if (fill < KNOCK_FILL_FIRST) continue
            val knockRetard = point.knockRetard ?: continue
            val rpmBand = ((rpm - 1000f) / 200f).toInt().coerceIn(0, 9)
            val fillBin = ((fill.toDouble() - KNOCK_FILL_FIRST.toDouble()) / 0.05).toInt().coerceIn(0, 9)
            knockSamples[rpmBand][fillBin]++
            if (knockRetard < -0.1f) knockRetarded[rpmBand][fillBin]++
        }
    }

    /** Fits what has earned it; everything else keeps the offline [CoachModel] defaults. */
    fun toModel(): CoachModel {
        val defaults = CoachModel()
        var fitted = defaults

        val fuel = fitFuel()
        if (fuel != null) {
            fitted = fitted.copy(
                perRpm = fuel[0].toFloat(),
                perSpeed = fuel[1].toFloat(),
                perSpeedCubed = fuel[2].toFloat(),
                perEffort = fuel[3].toFloat()
            )
        }

        val fillLine = fitFillLine()
        if (fillLine != null) {
            fitted = fitted.copy(flowAtZeroFill = fillLine.first.toFloat(), flowPerFill = fillLine.second.toFloat())
        }

        if (idleWindowCount >= 100) {
            val idle = idleFlowSum / idleWindowCount
            if (idle in 0.4..1.5) fitted = fitted.copy(idleLph = idle.toFloat())
        }
        if (rpmScaleCount >= 2000) {
            val scale = rpmScaleSum / rpmScaleCount
            if (scale in 0.9..1.1) fitted = fitted.copy(rpmScale = scale.toFloat())
        }

        fitted = fitted.copy(
            fillLimits = fitFillLimits(defaults),
            cruiseCeilingKmh = fitCeiling(fitted.perEffort.toDouble(), defaults)
        )
        if (tripCount > 0) {
            fitted = fitted.copy(tripCount = tripCount, distanceKm = distanceKm.toFloat())
        }
        return fitted
    }

    private fun fitFuel(): DoubleArray? {
        if (fuelWindowCount < 1500) return null
        val solution = solve4(xtX, xtY) ?: return null
        if (solution.any { !it.isFinite() }) return null
        if (solution[0] !in 0.4..1.3 || solution[1] !in 0.2..2.5 ||
            solution[2] !in 0.5..3.5 || solution[3] !in 0.6..1.4
        ) {
            return null
        }
        return solution
    }

    private fun fitFillLine(): Pair<Double, Double>? {
        if (fillN < 1500) return null
        val denominator = fillN * fillSumXX - fillSumX * fillSumX
        if (denominator == 0.0 || !denominator.isFinite()) return null
        val slope = (fillN * fillSumXY - fillSumX * fillSumY) / denominator
        val intercept = (fillSumY - slope * fillSumX) / fillN
        if (!slope.isFinite() || !intercept.isFinite()) return null
        if (slope !in 2.0..5.0 || intercept !in -1.0..0.6) return null
        return intercept to slope
    }

    private fun fitFillLimits(defaults: CoachModel): List<Float> {
        val limits = mutableListOf<Float>()
        for (band in 0..9) {
            val samplesAt60Plus = (2..9).sumOf { knockSamples[band][it] }
            var limit = 0.90f
            if (samplesAt60Plus >= 150) {
                for (bin in 0..9) {
                    val rate = (knockRetarded[band][bin] + 0.5) / (knockSamples[band][bin] + 25.0)
                    if (rate > 0.05) {
                        limit = (KNOCK_FILL_FIRST + bin * 0.05f).coerceIn(0.60f, 0.90f)
                        break
                    }
                }
            } else {
                limit = defaults.fillLimits[band]
            }
            // Non-increasing: no band may allow more fill than the band below it.
            if (limits.isNotEmpty()) limit = minOf(limit, limits.last())
            limits += limit
        }
        return limits
    }

    private fun fitCeiling(perEffort: Double, defaults: CoachModel): Float {
        fun correctedCost(bin: SpeedBin): Double {
            if (bin.windowCount == 0) return Double.NaN
            return bin.costSum / bin.windowCount - perEffort * (bin.effortSum / bin.windowCount)
        }

        // Bins covering 81..87 are those starting at 81 and 84.
        val referenceBins = listOf(1, 2)
        val referenceWindows = referenceBins.sumOf { speedBins[it].windowCount }
        if (referenceWindows < 100) return defaults.cruiseCeilingKmh
        var referenceSum = 0.0
        for (index in referenceBins) {
            referenceSum += correctedCost(speedBins[index]) * speedBins[index].windowCount
        }
        val reference = referenceSum / referenceWindows
        if (!reference.isFinite()) return defaults.cruiseCeilingKmh

        for (binIndex in speedBins.indices) {
            val lowerEdge = SPEED_BIN_FIRST + binIndex * SPEED_BIN_WIDTH
            if (lowerEdge < 90.0) continue
            val bin = speedBins[binIndex]
            if (bin.windowCount < 30 || bin.tripCount < 5) continue
            if (correctedCost(bin) > 1.08 * reference) return (lowerEdge - 1.0).toFloat()
        }
        return defaults.cruiseCeilingKmh
    }

    /** Gaussian elimination with partial pivoting on a copy; null when the system is singular. */
    private fun solve4(a: Array<DoubleArray>, b: DoubleArray): DoubleArray? {
        val n = 4
        val m = Array(n) { row -> DoubleArray(n + 1) { col -> if (col < n) a[row][col] else b[row] } }
        for (col in 0 until n) {
            var pivot = col
            for (row in col + 1 until n) {
                if (abs(m[row][col]) > abs(m[pivot][col])) pivot = row
            }
            if (abs(m[pivot][col]) < 1e-12) return null
            if (pivot != col) {
                val tmp = m[col]
                m[col] = m[pivot]
                m[pivot] = tmp
            }
            for (row in col + 1 until n) {
                val factor = m[row][col] / m[col][col]
                if (factor == 0.0) continue
                for (k in col..n) m[row][k] -= factor * m[col][k]
            }
        }
        val x = DoubleArray(n)
        for (row in n - 1 downTo 0) {
            var sum = m[row][n]
            for (k in row + 1 until n) sum -= m[row][k] * x[k]
            x[row] = sum / m[row][row]
        }
        return x
    }

    fun toJson(): JSONObject {
        val root = JSONObject()
        root.put("version", VERSION)
        root.put(
            "xtX", JSONArray().apply {
                for (row in xtX) put(JSONArray(row.toList()))
            }
        )
        root.put("xtY", JSONArray(xtY.toList()))
        root.put("ytY", ytY)
        root.put("ySum", ySum)
        root.put("fuelWindowCount", fuelWindowCount)
        root.put(
            "fillLine", JSONArray().apply {
                put(fillN); put(fillSumX); put(fillSumY); put(fillSumXX); put(fillSumXY)
            }
        )
        root.put("idleFlowSum", idleFlowSum)
        root.put("idleWindowCount", idleWindowCount)
        root.put("rpmScaleSum", rpmScaleSum)
        root.put("rpmScaleCount", rpmScaleCount)
        root.put("knockSamples", intGrid(knockSamples))
        root.put("knockRetarded", intGrid(knockRetarded))
        root.put(
            "speedBins", JSONArray().apply {
                for (bin in speedBins) {
                    put(
                        JSONObject().apply {
                            put("costSum", bin.costSum)
                            put("effortSum", bin.effortSum)
                            put("windowCount", bin.windowCount)
                            put("tripCount", bin.tripCount)
                        }
                    )
                }
            }
        )
        root.put("tripCount", tripCount)
        root.put("distanceKm", distanceKm)
        return root
    }

    private fun intGrid(grid: Array<IntArray>): JSONArray = JSONArray().apply {
        for (row in grid) put(JSONArray(row.toList()))
    }

    companion object {
        /** 2: gears are matched with Mazda's own ratios, so sums made with the old ones are dropped. */
        const val VERSION = 2
        private const val MIN_USABLE_POINTS = 60
        private const val NEUTRAL = 10
        private const val FUEL_CUT_BASE = 20
        private const val RPM_SCALE_GUESS = VehicleProfile.MEASURED_RPM_SCALE
        private const val RUN_GAP_MS = 3000L
        private const val TARGET_WINDOW_MS = 9000L
        private const val MIN_WINDOW_MS = 7000L
        private const val OUTLIER_GATE_LPH = 1.5
        private const val KNOCK_FILL_FIRST = 0.50f
        private const val SPEED_BIN_FIRST = 78.0
        private const val SPEED_BIN_WIDTH = 3.0
        private const val SPEED_BIN_COUNT = 11

        /** Null on a version mismatch or malformed data. */
        fun fromJson(json: JSONObject): CoachStats? = try {
            if (json.optInt("version", -1) != VERSION) {
                null
            } else {
                val stats = CoachStats()
                val matrix = json.getJSONArray("xtX")
                require(matrix.length() == 4)
                for (row in 0..3) {
                    val rowArray = matrix.getJSONArray(row)
                    require(rowArray.length() == 4)
                    for (col in 0..3) stats.xtX[row][col] = rowArray.getDouble(col)
                }
                val vector = json.getJSONArray("xtY")
                require(vector.length() == 4)
                for (i in 0..3) stats.xtY[i] = vector.getDouble(i)
                stats.ytY = json.getDouble("ytY")
                stats.ySum = json.getDouble("ySum")
                stats.fuelWindowCount = json.getInt("fuelWindowCount")
                val fill = json.getJSONArray("fillLine")
                require(fill.length() == 5)
                stats.fillN = fill.getInt(0)
                stats.fillSumX = fill.getDouble(1)
                stats.fillSumY = fill.getDouble(2)
                stats.fillSumXX = fill.getDouble(3)
                stats.fillSumXY = fill.getDouble(4)
                stats.idleFlowSum = json.getDouble("idleFlowSum")
                stats.idleWindowCount = json.getInt("idleWindowCount")
                stats.rpmScaleSum = json.getDouble("rpmScaleSum")
                stats.rpmScaleCount = json.getInt("rpmScaleCount")
                readGrid(json.getJSONArray("knockSamples"), stats.knockSamples)
                readGrid(json.getJSONArray("knockRetarded"), stats.knockRetarded)
                val bins = json.getJSONArray("speedBins")
                require(bins.length() == SPEED_BIN_COUNT)
                for (i in 0 until bins.length()) {
                    val bin = bins.getJSONObject(i)
                    stats.speedBins[i].costSum = bin.getDouble("costSum")
                    stats.speedBins[i].effortSum = bin.getDouble("effortSum")
                    stats.speedBins[i].windowCount = bin.getInt("windowCount")
                    stats.speedBins[i].tripCount = bin.getInt("tripCount")
                }
                stats.tripCount = json.getInt("tripCount")
                stats.distanceKm = json.getDouble("distanceKm")
                if (listOf(stats.ytY, stats.ySum, stats.fillSumX, stats.fillSumY, stats.fillSumXX, stats.fillSumXY,
                        stats.idleFlowSum, stats.rpmScaleSum, stats.distanceKm).any { !it.isFinite() } ||
                    stats.xtX.any { row -> row.any { !it.isFinite() } } ||
                    stats.xtY.any { !it.isFinite() }
                ) {
                    null
                } else {
                    stats
                }
            }
        } catch (_: Exception) {
            null
        }

        private fun readGrid(array: JSONArray, grid: Array<IntArray>) {
            require(array.length() == 10)
            for (row in 0..9) {
                val rowArray = array.getJSONArray(row)
                require(rowArray.length() == 10)
                for (col in 0..9) grid[row][col] = rowArray.getInt(col)
            }
        }
    }
}
