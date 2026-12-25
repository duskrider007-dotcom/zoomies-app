package com.example.zoomies.coach

import com.example.zoomies.data.coach.CoachCue
import com.example.zoomies.data.coach.CoachDanger
import com.example.zoomies.data.coach.CoachEngine
import com.example.zoomies.data.coach.CoachModel
import com.example.zoomies.data.coach.CoachReason
import com.example.zoomies.data.coach.CoachSample
import com.example.zoomies.data.coach.CoachState
import com.example.zoomies.data.coach.CoachStats
import com.example.zoomies.data.coach.DriveSignal
import com.example.zoomies.data.coach.signal
import com.example.zoomies.data.hypermiling.HypermilingCalculator
import com.example.zoomies.data.hypermiling.LuggingState
import com.example.zoomies.data.hypermiling.TripFiles
import com.example.zoomies.data.model.TripPoint
import com.example.zoomies.data.model.TripSession
import com.example.zoomies.data.model.VehicleProfile
import com.example.zoomies.data.motion.MotionFrame
import com.example.zoomies.data.roads.RoadLimitTracker
import com.example.zoomies.data.roads.SpeedLimitMap
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.atan2
import kotlin.math.cos

/**
 * Drives the coach through real recorded trips and prints how often it speaks.
 *
 * Trip files hold GPS tracks, so they stay out of the repository: point ZOOMIES_TRIPS_DIR at a
 * pulled `files/trips` folder to run this. Without it the test is skipped.
 */
class CoachTripReplayTest {

    private val map = SpeedLimitMap(File("src/main/assets/${SpeedLimitMap.ASSET}").readBytes())
    private val profile = VehicleProfile()
    private var model = CoachModel()

    @Test
    fun `coach stays quiet enough and never contradicts its limits on real trips`() {
        val dir = System.getenv("ZOOMIES_TRIPS_DIR")?.let(::File)
        assumeTrue("ZOOMIES_TRIPS_DIR not set", dir != null && dir.isDirectory)

        val trips = TripFiles.listTripIds(dir!!).parallelStream()
            .map { TripFiles.readFullTrip(dir, it) }.toList().filterNotNull()
        // Coach with what the phone will have learned from these same trips.
        model = CoachStats().apply { trips.forEach { addTrip(it, profile) } }.toModel()
        val tallies = trips.parallelStream().map { tally(it.id, it) }.toList()
        val total = Tally().apply { tallies.forEach(::add) }

        val minutes = total.movingMs / 60_000f
        println("moving %.0f min, %.1f cue changes/min".format(minutes, total.changes / minutes))
        println("up to %.2f L of %.1f L from shifting when told".format(total.shiftLitres, total.litres))
        total.msByCue.entries.sortedByDescending { it.value }.forEach { (cue, ms) ->
            val l = total.lengths[cue].orEmpty().sorted()
            println("%-13s %5.1f%% of moving time, median %4.1f s, under 1.5 s: %d of %d".format(
                cue, ms * 100f / total.movingMs, (l.getOrNull(l.size / 2) ?: 0L) / 1000f, l.count { it < 1_500 }, l.size))
        }
        total.shown.entries.sortedByDescending { it.value }
            .forEach { println("  %-28s %.2f/min".format(it.key, it.value / minutes)) }
        total.upshifts.toSortedMap().forEach { (gear, v) ->
            v.sort()
            println("  up to $gear: n ${v.size} at ${v[v.size / 10].toInt()} / ${v[v.size / 2].toInt()} / ${v[v.size * 9 / 10].toInt()} km/h")
        }
        println("hill advice: %d down, %d up, %d slower; %d reversed within 20 s".format(
            total.shown["SHIFT_DOWN/CLIMB"] ?: 0, total.shown["SHIFT_UP/CLIMB"] ?: 0,
            total.shown["SLOW_DOWN/CLIMB"] ?: 0, total.reversals))
        println("hill advice for a shift the driver then made: %d down, %d up".format(total.downTaken, total.upTaken))
        println("right-gear-for-the-climb shown %.0f min, %.0f%% of it past the knock limit".format(
            (total.msByCue[CoachCue.CLIMB] ?: 0L) / 60_000f, 100f * total.climbOverMs / (total.msByCue[CoachCue.CLIMB] ?: 1L)))
        val km = trips.sumOf { it.distanceKm.toDouble() }
        println("lugging flagged %d times, about to lug %d: %.1f and %.1f per 100 km; by gear %s; %d within 15 s of a shift up the coach asked for".format(
            total.lugged, total.nearlyLugged, 100 * total.lugged / km, 100 * total.nearlyLugged / km,
            total.luggedByGear.toSortedMap(), total.luggedAfterCoach))
        assertTrue("lugging warnings: ${total.lugged + total.nearlyLugged} in $km km", total.lugged + total.nearlyLugged < km * 0.05)
        println("signal changes %.1f/min; ".format(total.signalChanges / minutes) + DriveSignal.entries.joinToString { s ->
            val l = total.signalLengths[s].orEmpty().sorted()
            "%s %.1f%% (%d, median %.1f s)".format(s, 100f * (total.msBySignal[s] ?: 0L) / total.movingMs, l.size, (l.getOrNull(l.size / 2) ?: 0L) / 1000f)
        })
        println("reds per hour %.1f: %s".format(total.dangers.values.sum() / (minutes / 60), total.dangers))
        println("limit posted for %.0f%% of moving time, changed %.0f times per 100 km, %.0f of them within 10 s; pace against the best range: %.0f%% below, %.0f%% inside, %.0f%% above".format(
            100f * total.postedMs / total.movingMs, 100 * total.limitChanges / km, 100 * total.limitBlips / km,
            100f * total.belowMs / total.movingMs, 100f * total.insideMs / total.movingMs, 100f * total.aboveMs / total.movingMs))
        assertTrue("reds: ${total.dangers}", total.dangers.values.sum() < 4 * minutes / 60)
        val hillShifts = (total.shown["SHIFT_DOWN/CLIMB"] ?: 0) + (total.shown["SHIFT_UP/CLIMB"] ?: 0)
        assertTrue("${total.reversals} of $hillShifts hill shifts reversed", total.reversals <= hillShifts / 10)
        assertTrue("too chatty: ${total.changes / minutes}/min", total.changes / minutes < 12f)
    }

    private class Tally {
        val msByCue = HashMap<CoachCue, Long>()
        val shown = HashMap<String, Int>()
        val lengths = HashMap<CoachCue, MutableList<Long>>()
        val upshifts = HashMap<Int, MutableList<Float>>()
        var movingMs = 0L
        var changes = 0
        var litres = 0.0
        var shiftLitres = 0.0
        /** The coach asked for a gear on a hill, got it, and asked for the old one back within 20 s. */
        var reversals = 0
        var downTaken = 0
        var upTaken = 0
        var climbOverMs = 0L
        var lugged = 0
        var nearlyLugged = 0
        var luggedAfterCoach = 0
        val luggedByGear = HashMap<Int, Int>()
        var signalChanges = 0
        val signalLengths = HashMap<DriveSignal, MutableList<Long>>()
        val msBySignal = HashMap<DriveSignal, Long>()
        val dangers = HashMap<CoachDanger, Int>()
        var postedMs = 0L
        var limitChanges = 0
        var limitBlips = 0
        var belowMs = 0L
        var insideMs = 0L
        var aboveMs = 0L

        fun add(o: Tally) {
            o.msByCue.forEach { (k, v) -> msByCue.merge(k, v, Long::plus) }
            o.shown.forEach { (k, v) -> shown.merge(k, v, Int::plus) }
            o.lengths.forEach { (k, v) -> lengths.getOrPut(k) { mutableListOf() }.addAll(v) }
            o.upshifts.forEach { (k, v) -> upshifts.getOrPut(k) { mutableListOf() }.addAll(v) }
            movingMs += o.movingMs
            changes += o.changes
            litres += o.litres
            shiftLitres += o.shiftLitres
            reversals += o.reversals
            downTaken += o.downTaken
            upTaken += o.upTaken
            climbOverMs += o.climbOverMs
            lugged += o.lugged
            nearlyLugged += o.nearlyLugged
            luggedAfterCoach += o.luggedAfterCoach
            signalChanges += o.signalChanges
            o.signalLengths.forEach { (k, v) -> signalLengths.getOrPut(k) { mutableListOf() }.addAll(v) }
            o.msBySignal.forEach { (k, v) -> msBySignal.merge(k, v, Long::plus) }
            o.dangers.forEach { (k, v) -> dangers.merge(k, v, Int::plus) }
            postedMs += o.postedMs
            limitChanges += o.limitChanges
            limitBlips += o.limitBlips
            belowMs += o.belowMs
            insideMs += o.insideMs
            aboveMs += o.aboveMs
            o.luggedByGear.forEach { (k, v) -> luggedByGear.merge(k, v, Int::plus) }
        }
    }

    private fun tally(id: String, trip: TripSession): Tally {
        val t = Tally()
        var previous: CoachState? = null
        var previousMs = 0L
        var since = 0L
        var askedFrom = 0
        var askedTo = 0
        var askedMs = 0L
        var taken = false
        var lugging = LuggingState.NONE
        var upTo = 0
        var upMs = 0L
        var signalSince = 0L
        var limitSince = 0L
        replay(trip) { sample, state ->
            previous?.let { last ->
                val dt = (sample.timestampMs - previousMs).coerceIn(0L, 3_000L)
                if ((sample.speedKmh ?: 0f) > 5f) {
                    t.msBySignal.merge(last.signal, dt, Long::plus)
                    if (last.road?.posted == true) t.postedMs += dt
                    val best = last.best
                    if (best != null) when {
                        sample.speedKmh!! < best.lowKmh -> t.belowMs += dt
                        sample.speedKmh!! > best.highKmh -> t.aboveMs += dt
                        else -> t.insideMs += dt
                    }
                }
                if (last.signal != state.signal) {
                    t.signalChanges++
                    t.signalLengths.getOrPut(last.signal) { mutableListOf() }.add(sample.timestampMs - signalSince)
                    signalSince = sample.timestampMs
                    state.danger?.let { t.dangers.merge(it, 1, Int::plus) }
                }
                if (last.road?.kmh != state.road?.kmh && state.road != null) {
                    t.limitChanges++
                    if (sample.timestampMs - limitSince < 10_000L) t.limitBlips++
                    limitSince = sample.timestampMs
                }
            } ?: run { signalSince = sample.timestampMs }
            if (sample.lugging > lugging) {
                if (sample.lugging == LuggingState.LUGGING) t.lugged++ else t.nearlyLugged++
                sample.gear?.let { t.luggedByGear.merge(it, 1, Int::plus) }
                if (sample.gear == upTo && sample.timestampMs - upMs < 15_000L) t.luggedAfterCoach++
            }
            lugging = sample.lugging
            if (state.cue == CoachCue.SHIFT_UP) {
                upTo = state.gear!!
                upMs = sample.timestampMs
            }
            if (askedTo != 0 && sample.timestampMs - askedMs > 20_000L) askedTo = 0
            if (askedTo != 0 && !taken && sample.gear == askedTo) {
                taken = true
                if (askedTo < askedFrom) t.downTaken++ else t.upTaken++
            }
            val shift = state.cue == CoachCue.SHIFT_UP || state.cue == CoachCue.SHIFT_DOWN
            if (shift && taken && askedTo != 0 && sample.gear == askedTo &&
                (state.gear!! - askedTo) * (askedFrom - askedTo) > 0
            ) {
                t.reversals++
                askedTo = 0
            } else if (shift && state.reason == CoachReason.CLIMB && sample.gear != null &&
                (askedTo == 0 || state.gear != askedTo)
            ) {
                askedFrom = sample.gear!!
                askedTo = state.gear!!
                askedMs = sample.timestampMs
                taken = false
            }
            val last = previous
            val dt = (sample.timestampMs - previousMs).coerceIn(0L, 3_000L)
            if (last != null && (sample.speedKmh ?: 0f) > 5f) {
                t.movingMs += dt
                t.msByCue.merge(last.cue, dt, Long::plus)
                if (last.cue == CoachCue.CLIMB && last.reason == CoachReason.CLIMB && (last.fill ?: 0f) > (last.fillLimit ?: 1f) + 0.03f) t.climbOverMs += dt
                val burned = (sample.flowLph ?: 0f) * dt / 3_600_000.0
                t.litres += burned
                if (last.cue == CoachCue.SHIFT_UP) t.shiftLitres += burned * (last.savingPercent ?: 0) / 100.0
            }
            if (last == null || last.cue != state.cue || last.gear != state.gear) {
                if (last != null) t.lengths.getOrPut(last.cue) { mutableListOf() }.add(sample.timestampMs - since)
                since = sample.timestampMs
                t.changes++
                t.shown.merge("${state.cue}/${state.reason ?: "-"}", 1, Int::plus)
                if (state.cue == CoachCue.SHIFT_UP) {
                    t.upshifts.getOrPut(state.gear!!) { mutableListOf() }.add(sample.speedKmh!!)
                    // A new shift-up must never land the engine in lugging territory.
                    val rpm = sample.rpm!! * profile.gearRatios[state.gear!! - 1] / profile.gearRatios[sample.gear!! - 1]
                    assertTrue("$id: up to ${state.gear} at $rpm rpm", rpm >= 1_150f)
                }
            }
            if (state.cue == CoachCue.PULSE) assertTrue(state.targetSpeedKmh!! <= model.cruiseCeilingKmh)
            previous = state
            previousMs = sample.timestampMs
        }
        return t
    }

    private fun replay(trip: TripSession, onState: (CoachSample, CoachState) -> Unit) {
        val calculator = HypermilingCalculator()
        val engine = CoachEngine()
        var motion: MotionFrame? = null
        val roads = RoadLimitTracker(map)
        var before: TripPoint? = null
        for (p in trip.points) {
            // Trips recorded before the app read the phone's motion sensors have none.
            motion = p.motion?.let { motion?.plus(it) ?: it } ?: motion
            if (p.obdStale) continue
            val metrics = calculator.calculate(
                speedKmh = p.speedKmh, engineRpm = p.engineRpm ?: 0f, mafGPerSec = p.mafGPerSec,
                throttlePosition = p.relativeThrottlePercent ?: 0f, engineLoad = p.engineLoad ?: 0f,
                coolantTempC = p.coolantTempC ?: 85f, mapKpa = p.intakeMapKpa, intakeTempC = p.intakeAirTempC,
                profile = profile, commandedLambda = p.commandedLambda, measuredLambda = p.measuredLambda,
                knockRetard = p.knockRetard, absoluteLoadPercent = p.absoluteLoadPercent, baroKpa = p.baroKpa,
                pedalPercent = p.pedalPercent, timestampMs = p.timestamp
            )
            val slope = p.slopePercent.takeIf { p.latitude != null }
            val limit = p.latitude?.let { lat ->
                val last = before?.takeIf { p.timestamp - it.timestamp < 5_000L && it.latitude != p.latitude }
                val heading = last?.let { atan2((p.longitude!! - it.longitude!!) * cos(Math.toRadians(lat)), lat - it.latitude!!) }
                if (before == null || last != null || p.timestamp - before!!.timestamp >= 5_000L) before = p
                roads.update(p.timestamp, lat, p.longitude!!, p.speedKmh, heading?.let { Math.toDegrees(it).toFloat() })
            }
            val sample = CoachSample.from(p.timestamp, p.speedKmh, p.engineRpm, p.coolantTempC, slope, metrics, motion, limit)
            motion = null
            onState(sample, engine.update(sample, profile, model))
        }
    }
}
