package com.example.zoomies.ui.alive

import com.example.zoomies.data.model.TripPoint
import java.io.DataInputStream
import java.io.DataOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * A drive as it looked through the windscreen: the speed the car really had at each moment and the
 * angle the road really turned, from the trip's own log.
 *
 * Turns, braking and pulling away play close to real pace. Only steady cruising and standing still
 * are shortened, by leaving out distance: the road never rolls faster than the car drove.
 */
class DriveFilm(
    /** Speed every [STEP_S] seconds of film, m/s. */
    private val speedMs: FloatArray,
    /** Seconds into the drive at the same moments. */
    private val driveS: FloatArray,
    /** Direction of the road every [GRID_M] metres of film, radians clockwise. Only differences mean anything. */
    private val headingRad: FloatArray
) {
    private val metres = FloatArray(speedMs.size).also {
        for (i in 1 until it.size) it[i] = it[i - 1] + (speedMs[i - 1] + speedMs[i]) / 2f * STEP_S
    }

    val seconds: Float get() = (speedMs.size - 1) * STEP_S
    val lengthM: Float get() = metres.last()

    fun speedKmhAt(s: Float): Float = lerp(speedMs, s / STEP_S) * 3.6f

    /** Seconds since the start of the drive that this moment of the film shows. */
    fun driveSecondsAt(s: Float): Float = lerp(driveS, s / STEP_S)

    /** Metres of film road covered by [s]; the exact integral of [speedKmhAt], so the two always agree. */
    fun metresAt(s: Float): Float {
        val p = (s / STEP_S).coerceIn(0f, (speedMs.size - 1).toFloat())
        val i = p.toInt().coerceAtMost(speedMs.size - 2)
        val f = p - i
        return metres[i] + (speedMs[i] * f + (speedMs[i + 1] - speedMs[i]) * f * f / 2f) * STEP_S
    }

    /** The moment the film has covered [distance] metres; the reverse of [metresAt]. */
    fun secondsAtMetres(distance: Float): Float {
        var low = 0f
        var high = seconds
        repeat(24) {
            val mid = (low + high) / 2f
            if (metresAt(mid) < distance) low = mid else high = mid
        }
        return high
    }

    fun headingAt(metres: Float): Float = lerp(headingRad, metres / GRID_M)

    /** True when the whole visible road ahead of [metres] is straight, so it looks like any other. */
    fun isStraightFrom(metres: Float): Boolean {
        val now = headingAt(metres)
        var ahead = 0f
        while (ahead <= RoadView.FAR_M) {
            if (abs(headingAt(metres + ahead) - now) > 0.004f) return false
            ahead += GRID_M
        }
        return true
    }

    fun write(out: DataOutputStream) {
        out.writeInt(VERSION)
        for (values in listOf(speedMs, driveS, headingRad)) {
            out.writeInt(values.size)
            values.forEach(out::writeFloat)
        }
    }

    companion object {
        private const val VERSION = 1
        const val STEP_S = 0.2f
        const val GRID_M = 2f
        private const val MAX_VALUES = 200_000

        /** Pace of turns and speed changes against real time, of steady cruising, and of red lights. */
        private const val EVENT_PACE = 1.5f
        private const val CRUISE_PACE = 12f
        private const val STOP_PACE = 30f
        /** The film never swings, brakes or pulls away harder than this, whatever the log says. */
        const val MAX_TURN_RAD_S = 0.35f
        private const val MAX_SIDEWAYS_MS2 = 2.5f
        const val MAX_PULL_MS2 = 2.2f
        private const val SLOWEST_PACE = 0.5f
        /** No car turns in a tighter circle than this. */
        private const val TIGHTEST_M = 5f

        private const val CLOCK_S = 0.25f
        private const val MOVING_MS = 0.5f

        fun read(input: DataInputStream): DriveFilm? {
            if (input.readInt() != VERSION) return null
            val parts = List(3) {
                val n = input.readInt()
                if (n !in 2..MAX_VALUES) return null
                FloatArray(n) { input.readFloat() }
            }
            return if (parts[0].size == parts[1].size) DriveFilm(parts[0], parts[1], parts[2]) else null
        }

        /** Film of the drive that [art] is the picture of; null when the car hardly moved. */
        fun of(points: List<TripPoint>, art: RouteArt): DriveFilm? {
            val shown = if (art.isRoute) points.filter { it.latitude != null && it.longitude != null } else points.filter { !it.obdStale }
            val start = shown.firstOrNull()?.timestamp ?: return null
            val clock = ((shown.last().timestamp - start) / 1000f / CLOCK_S).toInt() + 1
            if (clock < 20) return null

            val speed = speeds(points, start, clock) ?: return null
            val first = speed.indexOfFirst { it > MOVING_MS }
            val last = speed.indexOfLast { it > MOVING_MS }
            if (first < 0 || (last - first) * CLOCK_S < 5f) return null
            val heading = (if (art.isRoute) headings(shown, start, speed) else null) ?: FloatArray(clock)
            val pace = paces(speed, heading)

            // Lay the drive out again on the film's own clock, a second of rest at either end.
            val from = max(0, first - (1f / CLOCK_S).toInt())
            val to = min(clock - 1, last + (1f / CLOCK_S).toInt())
            val filmS = FloatArray(to - from + 1)
            for (i in 1 until filmS.size) filmS[i] = filmS[i - 1] + CLOCK_S / pace[from + i]
            val n = (filmS.last() / STEP_S).toInt() + 2
            if (n > MAX_VALUES) return null
            val at = FloatArray(n)
            var j = 0
            for (k in 0 until n) {
                val s = k * STEP_S
                while (j < filmS.size - 2 && filmS[j + 1] < s) j++
                at[k] = from + j + ((s - filmS[j]) / (filmS[j + 1] - filmS[j])).coerceIn(0f, 1f)
            }
            // A log that starts or ends on the move still pulls away from rest and stops in the film.
            val before = (speed[from] / MAX_PULL_MS2 / STEP_S).toInt()
            val after = (speed[to] / MAX_PULL_MS2 / STEP_S).toInt()
            val moment = FloatArray(before + n + after) { at[(it - before).coerceIn(0, n - 1)] }
            val filmSpeed = FloatArray(moment.size) { lerp(speed, moment[it]) }
            limitPull(filmSpeed)
            val turned = FloatArray(moment.size) { lerp(heading, moment[it]) }
            return DriveFilm(filmSpeed, FloatArray(moment.size) { moment[it] * CLOCK_S }, byDistance(filmSpeed, turned))
        }

        /** The car's own speed on an even clock, m/s, with the steps of whole km/h smoothed out. */
        private fun speeds(points: List<TripPoint>, start: Long, clock: Int): FloatArray? {
            val t = FloatArray(points.size)
            val v = FloatArray(points.size)
            var n = 0
            // Rows without the car's own reading carry the GPS speed: only for longer gaps.
            val nextOwn = LongArray(points.size)
            var next = Long.MAX_VALUE
            for (i in points.indices.reversed()) { if (!points[i].obdStale) next = points[i].timestamp; nextOwn[i] = next }
            var lastOwn = Long.MIN_VALUE / 2
            for ((i, p) in points.withIndex()) {
                if (!p.obdStale) lastOwn = p.timestamp
                else if (p.timestamp - lastOwn < 4_000L || nextOwn[i] - p.timestamp < 4_000L) continue
                val age = if (p.obdStale) p.gpsAgeMs else p.obdAgeMs
                val s = (p.timestamp - (age ?: 0L).coerceIn(0L, 5_000L) - start) / 1000f
                if (n > 0 && s <= t[n - 1]) continue
                t[n] = s; v[n] = p.speedKmh / 3.6f; n++
            }
            if (n < 8) return null
            val even = smooth(resample(t, v, n, clock) { it * CLOCK_S }, 1f / CLOCK_S)
            for (i in even.indices) if (even[i] < 0.15f) even[i] = 0f
            return even
        }

        /** Which way the car pointed on the same clock, radians clockwise; null without a usable route. */
        private fun headings(fixes: List<TripPoint>, start: Long, speed: FloatArray): FloatArray? {
            val lat0 = fixes[0].latitude!!
            val lon0 = fixes[0].longitude!!
            val eastM = 111_320.0 * cos(Math.toRadians(lat0))
            val t = FloatArray(fixes.size)
            val x = FloatArray(fixes.size)
            val y = FloatArray(fixes.size)
            val along = FloatArray(fixes.size)
            var n = 0
            for (fix in fixes) {
                val s = (fix.timestamp - (fix.gpsAgeMs ?: 0L).coerceIn(0L, 5_000L) - start) / 1000f
                val east = ((fix.longitude!! - lon0) * eastM).toFloat()
                val north = ((fix.latitude!! - lat0) * 111_320.0).toFloat()
                if (n > 0) {
                    val moved = hypot(east - x[n - 1], north - y[n - 1])
                    // Standing still, a fix wanders; and none of these cars does 250 km/h.
                    if (s <= t[n - 1] || moved < 5f || moved / (s - t[n - 1]) > 70f) continue
                    along[n] = along[n - 1] + moved
                }
                t[n] = s; x[n] = east; y[n] = north; n++
            }
            if (n < 6) return null

            // The path every 2 m, smoothed by about a car length: a corner must stay a corner.
            val cells = (along[n - 1] / GRID_M).toInt() + 1
            if (cells < 20) return null
            val px = smooth(resample(along, x, n, cells) { it * GRID_M }, 2.5f)
            val py = smooth(resample(along, y, n, cells) { it * GRID_M }, 2.5f)
            val travelled = resample(t, along, n, speed.size) { it * CLOCK_S }
            val direction = directions(px, py, reversals(px, py, travelled, speed))
            return smooth(FloatArray(speed.size) { lerp(direction, travelled[it] / GRID_M) }, 0.6f / CLOCK_S)
        }

        /**
         * Where the car stopped and drove back over its own track: backing out of a parking spot, not
         * a U-turn, which comes back a road's width to the side or drives on for longer than anyone
         * goes in reverse.
         */
        private fun reversals(px: FloatArray, py: FloatArray, travelled: FloatArray, speed: FloatArray): List<Int> {
            val found = ArrayList<Int>()
            val reach = 6
            for (i in 1 until speed.size) {
                if (speed[i] >= 0.4f || speed[i - 1] < 0.4f) continue
                val stop = (travelled[i] / GRID_M).toInt()
                val tip = (stop - 8..stop + 8).filter { it - reach >= 0 && it + reach < px.size }
                    .minByOrNull { hypot(px[it + reach] - px[it - reach], py[it + reach] - py[it - reach]) } ?: continue
                val apart = hypot(px[tip + reach] - px[tip - reach], py[tip + reach] - py[tip - reach])
                if (apart < 7f && (found.isEmpty() || tip - found.last() > 2 * reach)) found += tip
            }
            return found.filterIndexed { i, tip ->
                val since = tip - (found.getOrNull(i - 1) ?: 0)
                val until = (found.getOrNull(i + 1) ?: (px.size - 1)) - tip
                min(since, until) * GRID_M < 40f
            }
        }

        /** Direction along the path, unwound so it never jumps a full turn. Backing up keeps the nose where it was. */
        private fun directions(px: FloatArray, py: FloatArray, reversals: List<Int>): FloatArray {
            val n = px.size
            val out = FloatArray(n)
            val known = BooleanArray(n) { i -> reversals.none { abs(it - i) <= 2 } }
            var backwards = false
            var next = 0
            var last = Float.NaN
            for (i in 0 until n) {
                if (next < reversals.size && i >= reversals[next]) { backwards = !backwards; next++ }
                if (!known[i]) continue
                val a = max(0, i - 1)
                val b = min(n - 1, i + 1)
                var d = atan2(px[b] - px[a], py[b] - py[a]) + if (backwards) PI.toFloat() else 0f
                if (!last.isNaN()) d += TURN * Math.round((last - d) / TURN)
                out[i] = d
                last = d
            }
            // Across the tip of a reversal the track says nothing about the nose: go straight from side to side.
            var i = 0
            while (i < n) {
                if (known[i]) { i++; continue }
                var end = i
                while (end < n && !known[end]) end++
                val before = if (i > 0) out[i - 1] else if (end < n) out[end] else 0f
                val after = if (end < n) out[end] else before
                for (k in i until end) out[k] = before + (after - before) * (k - i + 1) / (end - i + 1)
                i = end
            }
            return smooth(out, 1.5f)
        }

        /** How many real seconds each film second covers, at every moment of the drive. */
        private fun paces(speed: FloatArray, heading: FloatArray): FloatArray {
            val n = speed.size
            val limit = FloatArray(n)
            val log = FloatArray(n) { i ->
                val a = max(0, i - 1)
                val b = min(n - 1, i + 1)
                val pull = abs(speed[b] - speed[a]) / ((b - a) * CLOCK_S)
                val turn = abs(heading[b] - heading[a]) / ((b - a) * CLOCK_S)
                val busy = max(pull / 0.45f, turn / 0.052f)
                val calm = if (speed[i] <= 0f) STOP_PACE else CRUISE_PACE
                val turnLimit = min(MAX_TURN_RAD_S, MAX_SIDEWAYS_MS2 / max(speed[i], 1f))
                limit[i] = min(MAX_PULL_MS2 / max(pull, 1e-3f), turnLimit / max(turn, 1e-4f)).coerceAtLeast(SLOWEST_PACE)
                ln(min(EVENT_PACE + (calm - EVENT_PACE) * exp(-busy * busy), limit[i]))
            }
            val even = smooth(log, 1f / CLOCK_S)
            return FloatArray(n) { min(exp(even[it]), limit[it]) }
        }

        /** From rest to rest, and never harder in between than a brisk driver. */
        private fun limitPull(speed: FloatArray) {
            val most = MAX_PULL_MS2 * 1.15f * STEP_S
            speed[0] = 0f
            for (i in 1 until speed.size) speed[i] = min(speed[i], speed[i - 1] + most)
            speed[speed.size - 1] = 0f
            for (i in speed.size - 2 downTo 0) speed[i] = min(speed[i], speed[i + 1] + most)
        }

        /** The road's direction by metres of film, so the car only ever turns by driving along it. */
        private fun byDistance(speed: FloatArray, turned: FloatArray): FloatArray {
            val metres = FloatArray(speed.size)
            for (i in 1 until metres.size) metres[i] = metres[i - 1] + (speed[i - 1] + speed[i]) / 2f * STEP_S
            val cells = max(2, (metres.last() / GRID_M).toInt() + 2)
            val angle = resample(metres, turned, metres.size, cells) { it * GRID_M }
            val pace = resample(metres, speed, metres.size, cells) { it * GRID_M }
            spreadTurns(angle, pace)
            return smooth(angle, 1.5f)
        }

        /**
         * Where the log turns the car faster than it could, or than is comfortable to watch, the turn
         * takes a little more road. Its angle stays the same.
         */
        private fun spreadTurns(angle: FloatArray, speed: FloatArray) {
            val n = angle.size - 1
            val turn = FloatArray(n) { angle[it + 1] - angle[it] }
            val most = FloatArray(n) { i ->
                // The view looks a little ahead, so what counts is how fast the car still is before the bend.
                val v = max(max(speed[i], speed[max(0, i - 1)]), max(speed[max(0, i - 2)], 0.5f))
                min(min(MAX_TURN_RAD_S, MAX_SIDEWAYS_MS2 / v) / v, 1f / TIGHTEST_M) * GRID_M
            }
            for (pass in 0 until 500) {
                var settled = true
                for (i in 0 until n) {
                    val over = turn[i] - turn[i].coerceIn(-most[i], most[i])
                    if (abs(over) < 1e-4f) continue
                    settled = false
                    turn[i] -= over
                    if (i == 0 || i == n - 1) turn[if (i == 0) min(1, n - 1) else i - 1] += over
                    else { turn[i - 1] += over / 2f; turn[i + 1] += over / 2f }
                }
                if (settled) break
            }
            for (i in 0 until n) angle[i + 1] = angle[i] + turn[i]
        }

        private const val TURN = (2 * PI).toFloat()

        /** Values of ([at], [v]) read off at [cells] rising places; the ends hold. */
        private inline fun resample(at: FloatArray, v: FloatArray, n: Int, cells: Int, place: (Int) -> Float): FloatArray {
            var j = 0
            return FloatArray(cells) { k ->
                val want = place(k)
                while (j < n - 2 && at[j + 1] < want) j++
                val span = at[j + 1] - at[j]
                val f = if (span <= 0f) 1f else ((want - at[j]) / span).coerceIn(0f, 1f)
                v[j] + (v[j + 1] - v[j]) * f
            }
        }

        /** Gaussian blur, [sigma] in cells; the ends hold. */
        private fun smooth(v: FloatArray, sigma: Float): FloatArray {
            val reach = (sigma * 3f).toInt() + 1
            val weight = FloatArray(reach + 1) { exp(-0.5f * (it / sigma) * (it / sigma)) }
            val total = weight[0] + 2f * weight.drop(1).sum()
            return FloatArray(v.size) { i ->
                var sum = v[i] * weight[0]
                for (k in 1..reach) sum += weight[k] * (v[max(0, i - k)] + v[min(v.size - 1, i + k)])
                sum / total
            }
        }

        private fun lerp(v: FloatArray, position: Float): Float {
            val p = position.coerceIn(0f, (v.size - 1).toFloat())
            val i = p.toInt()
            val j = min(i + 1, v.size - 1)
            return v[i] + (v[j] - v[i]) * (p - i)
        }
    }
}
