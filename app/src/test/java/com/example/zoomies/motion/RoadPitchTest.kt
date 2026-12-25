package com.example.zoomies.motion

import com.example.zoomies.data.motion.RoadPitch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The slope from the phone's sensors, on a made-up drive with the phone at random angles. */
class RoadPitchTest {

    private class Result(val moment: DriveMoment, val slope: Float?, val reference: Float)

    private fun drive(
        phone: PhoneInCar,
        referenceOffset: (DriveMoment) -> Double = { 0.0 },
        withReference: Boolean = true,
        onMoment: (DriveMoment, PhoneInCar) -> Unit = { _, _ -> }
    ): List<Result> {
        val pitch = RoadPitch()
        // The reference is what GPS and the engine manage: right on average, seconds late.
        var reference = 0.0
        return sampleDrive().map { m ->
            onMoment(m, phone)
            reference += (m.slope - reference) * 0.13
            val frame = phone.frame(650L, m.accelMs2, m.slope, m.yaw, m.speedKmh / 3.6)
            val seen = (reference + referenceOffset(m)).toFloat()
            val slope = pitch.update(m.atMs, frame, m.speedKmh.roundToInt().toFloat(), seen.takeIf { withReference })
            Result(m, slope, seen)
        }
    }

    private fun List<Result>.secondsToNotice(of: (Result) -> Float?): Double =
        first { it.moment.atMs - 1_000_000L >= HILL_START_S * 1000 && (of(it) ?: 0f) >= 1.5f }
            .let { (it.moment.atMs - 1_000_000L) / 1000.0 - HILL_START_S }

    @Test
    fun `any mounting angle gives the slope and sees a hill before the reference does`() {
        val headStarts = (1L..20L).map { seed ->
            val results = drive(PhoneInCar(seed))
            val ready = results.first { it.slope != null }.let { (it.moment.atMs - 1_000_000L) / 1000 }
            assertTrue("seed $seed: ready after $ready s", ready < 90)
            val open = results.filter { it.moment.atMs - 1_000_000L > 260_000L }
            val known = open.filter { it.slope != null }
            assertTrue("seed $seed: known ${known.size} of ${open.size}", known.size > open.size * 0.9)
            val error = sqrt(known.map { (it.slope!! - it.moment.slope).let { e -> e * e } }.average())
            assertTrue("seed $seed: error $error", error < 0.7)
            val tilt = results.secondsToNotice { it.slope }
            val reference = results.secondsToNotice { it.reference }
            assertTrue("seed $seed: noticed after $tilt s, reference after $reference s", tilt <= reference)
            reference - tilt
        }.sorted()
        assertTrue("head starts $headStarts", headStarts[headStarts.size / 2] >= 1.0)
    }

    @Test
    fun `picking the phone up silences it until it has learned the new angle`() {
        for (seed in 1L..10L) {
            var moved = false
            val results = drive(PhoneInCar(seed), onMoment = { m, phone ->
                if (!moved && m.atMs - 1_000_000L > 150_000L) { phone.pickUp(); moved = true }
            })
            val at = results.indexOfFirst { it.moment.atMs - 1_000_000L > 150_000L }
            assertTrue("seed $seed", results.subList(at, at + 20).all { it.slope == null })
            val wrong = results.drop(at).filter { it.slope != null && abs(it.slope - it.moment.slope) > 4f }
            assertTrue("seed $seed: ${wrong.size} badly wrong", wrong.size < 5)
        }
    }

    @Test
    fun `sensors that disagree with the reference are never believed`() {
        // A phone sliding about: a new angle every few seconds, slowly enough not to look handled.
        val loose = PhoneInCar(3L, bounceDeg = 4.0)
        assertTrue(drive(loose).all { it.slope == null })
        // A reference that swings on its own, as GPS does among tall buildings.
        val lost = drive(PhoneInCar(4L), referenceOffset = { if ((it.atMs / 15_000L) % 2L == 0L) 6.0 else -6.0 })
        assertTrue(lost.all { it.slope == null })
    }

    @Test
    fun `no GPS or no sensors means no slope`() {
        assertTrue(drive(PhoneInCar(5L), withReference = false).all { it.slope == null })
        val pitch = RoadPitch()
        sampleDrive().forEach { assertNull(pitch.update(it.atMs, null, it.speedKmh.toFloat(), 1f)) }
    }

    @Test
    fun `a long break forgets the old angle and a short one does not`() {
        val phone = PhoneInCar(6L)
        val pitch = RoadPitch()
        var reference = 0.0
        val moments = sampleDrive().filter { it.atMs - 1_000_000L < 390_000L }
        fun step(m: DriveMoment, shiftMs: Long): Float? {
            reference += (m.slope - reference) * 0.13
            return pitch.update(m.atMs + shiftMs, phone.frame(650L, m.accelMs2, m.slope, m.yaw, m.speedKmh / 3.6), m.speedKmh.toFloat(), reference.toFloat())
        }
        moments.forEach { step(it, 0L) }
        assertNotNull(pitch.slopePercent)
        assertNull(pitch.update(moments.last().atMs + 1_000L, null, 80f, 0f))
        val soon = (1..8).map { step(moments.last(), 1_000L + it * 650L) }
        assertNotNull(soon.last())
        assertNull(step(moments.last(), 120_000L))
        assertTrue((1..8).map { step(moments.last(), 120_000L + it * 650L) }.all { it == null })
    }
}
