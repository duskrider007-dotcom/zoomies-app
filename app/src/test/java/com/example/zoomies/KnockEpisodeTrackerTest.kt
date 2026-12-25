package com.example.zoomies

import com.example.zoomies.data.hypermiling.KnockEpisodeTracker
import com.example.zoomies.data.hypermiling.TelemetrySample
import com.example.zoomies.data.hypermiling.TripRecorder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Live knock-episode tracking: boundaries, peak/avg, flags, hard pull, gaps and the cap. */
class KnockEpisodeTrackerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun KnockEpisodeTracker.feed(
        t: Long,
        retard: Float?,
        fill: Float? = 0.4f,
        flagged: Boolean = false,
        rpm: Float? = 2000f,
        speed: Float? = 60f,
        timing: Float? = 20f,
        coolant: Float? = 90f,
        iat: Float? = 25f
    ) = add(t, retard, fill, flagged, rpm, speed, timing, coolant, iat)

    @Test
    fun episodeStartsEndsAndKeepsPeakAndAverage() {
        val tracker = KnockEpisodeTracker()
        tracker.feed(1_000, -1.0f)
        tracker.feed(2_000, -2.0f, fill = 0.9f, flagged = true, rpm = 3000f)
        tracker.feed(3_000, 0f) // retard back inside the leeway ends the episode

        val episodes = tracker.snapshot()
        assertEquals(1, episodes.size)
        val episode = episodes.single()
        assertEquals(1_000L, episode.startMs)
        assertEquals(3_000L, episode.endMs)
        assertEquals(2.0f, episode.peakRetardDeg, 0.001f)
        assertEquals(1.5f, episode.avgRetardDeg, 0.001f)
        assertTrue(episode.flagged)
        assertEquals(0.9f, episode.maxFill!!, 0.001f)
        assertEquals(3000f, episode.rpmAtPeak!!, 0.001f)
        assertEquals(2, episode.sampleCount)
        assertFalse(episode.derivedFromPoints)
        assertTrue("fill 0.9 is a hard pull", episode.hardPull)
    }

    @Test
    fun retardAtOrBelowIgnoreLevelIsIgnored() {
        val tracker = KnockEpisodeTracker(ignoreDeg = 0.5f)
        tracker.feed(1_000, -0.5f) // exactly at the limit: ignored
        tracker.feed(2_000, 1.5f) // timing advance, not retard
        tracker.feed(3_000, null)
        assertTrue(tracker.snapshot().isEmpty())

        tracker.feed(4_000, -0.6f)
        tracker.finish()
        assertEquals(1, tracker.snapshot().size)
    }

    @Test
    fun aMissingKnockValueEndsTheEpisode() {
        val tracker = KnockEpisodeTracker()
        tracker.feed(1_000, -2.0f)
        tracker.feed(2_000, null) // no value (OBD stale)
        tracker.feed(3_000, -3.0f)
        tracker.finish()

        val episodes = tracker.snapshot()
        assertEquals(2, episodes.size)
        assertEquals(2_000L, episodes[0].endMs)
        assertEquals(3_000L, episodes[1].startMs)
    }

    @Test
    fun aGapLongerThanTwoSecondsSplitsEpisodes() {
        val tracker = KnockEpisodeTracker()
        tracker.feed(1_000, -2.0f)
        tracker.feed(3_000, -2.0f) // exactly 2 s: still the same episode
        tracker.feed(6_000, -2.0f) // 3 s gap: new episode
        tracker.finish()

        val episodes = tracker.snapshot()
        assertEquals(2, episodes.size)
        assertEquals(3_000L, episodes[0].endMs)
        assertEquals(6_000L, episodes[1].startMs)
    }

    @Test
    fun finishClosesAnOpenEpisodeAtItsLastSample() {
        val tracker = KnockEpisodeTracker()
        tracker.feed(1_000, -2.0f)
        tracker.feed(2_000, -1.5f)
        tracker.finish()

        val episode = tracker.snapshot().single()
        assertEquals(2_000L, episode.endMs)
        assertEquals(1_000L, episode.durationMs)
    }

    @Test
    fun episodesAreCappedAndTheTruncationFlagIsSet() {
        val tracker = KnockEpisodeTracker(maxEpisodes = 2)
        for (i in 0 until 3) {
            val start = 1_000L + i * 1_000L
            tracker.feed(start, -2.0f)
            tracker.feed(start + 500L, 0f)
        }
        assertEquals(2, tracker.snapshot().size)
        assertTrue(tracker.truncated)
    }

    @Test
    fun tripRecorderTracksEpisodesFromSamplesAndClosesOnFinish() {
        val recorder = TripRecorder(tmp.newFolder(), tmp.newFolder())
        recorder.setKnockThresholds(0.1f, 0.85f)
        recorder.startTrip()

        // 10 Hz samples, more frequent than the ~1 Hz point log.
        var t = 100_000L
        for (i in 0 until 20) {
            recorder.recordSample(
                TelemetrySample(
                    timestampMs = t,
                    obdSpeedKmh = 60f,
                    fuelFlowLph = 3f,
                    rpm = 2500f,
                    knockRetard = if (i in 5..12) -2.5f else 0f,
                    knockFlagged = i in 5..12,
                    fill = 0.9f
                )
            )
            t += 100L
        }
        val trip = recorder.finishTrip()!!
        recorder.flushPendingWrites()

        assertEquals("One live episode", 1, trip.knockEpisodes.size)
        val episode = trip.knockEpisodes.single()
        assertTrue(episode.flagged)
        assertEquals(2.5f, episode.peakRetardDeg, 0.001f)
        assertTrue("The episode must be closed on finish", episode.endMs >= episode.startMs)
        assertFalse(episode.derivedFromPoints)
        assertEquals("A 0.9 fill is a hard pull", true, episode.hardPull)
    }
}
