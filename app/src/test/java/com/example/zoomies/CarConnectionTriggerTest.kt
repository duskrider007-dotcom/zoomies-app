package com.example.zoomies

import com.example.zoomies.data.hypermiling.TripRecorder
import com.example.zoomies.data.power.CarConnectionRules
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The "getting into the car starts the drive" trigger (Android Auto brings up the car's
 * Bluetooth). These tests cover what counts as the car, when recording may start by itself,
 * and that a connection where the engine never starts leaves no phantom trip behind.
 */
class CarConnectionTriggerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    // --- Which connections count as the car ------------------------------------------------

    @Test
    fun savedCarAddressAlwaysMatches() {
        assertTrue(
            CarConnectionRules.isCarHeadUnit(
                address = "AA:BB:CC:DD:EE:FF",
                name = null,
                deviceClass = null,
                savedCarAddress = "aa:bb:cc:dd:ee:ff"
            )
        )
    }

    @Test
    fun carAudioDeviceClassMatchesWithoutASavedCar() {
        assertTrue(
            CarConnectionRules.isCarHeadUnit(
                address = "11:22:33:44:55:66",
                name = "Mazda Connect",
                deviceClass = CarConnectionRules.DEVICE_CLASS_CAR_AUDIO,
                savedCarAddress = null
            )
        )
    }

    @Test
    fun androidAutoHeadUnitNameMatches() {
        assertTrue(
            CarConnectionRules.isCarHeadUnit(
                address = "11:22:33:44:55:66",
                name = "Android Auto",
                deviceClass = null,
                savedCarAddress = null
            )
        )
        assertTrue(
            CarConnectionRules.isCarHeadUnit(
                address = "11:22:33:44:55:66",
                name = "Mazda",
                deviceClass = CarConnectionRules.DEVICE_CLASS_HANDSFREE,
                savedCarAddress = null
            )
        )
    }

    @Test
    fun probeDecisionSkipsSavedAdapterAndHeadphones() {
        assertTrue(CarConnectionRules.shouldProbeAndroidAutoForDevice(CarConnectionRules.DEVICE_CLASS_HANDSFREE, isSavedAdapter = false))
        assertFalse(CarConnectionRules.shouldProbeAndroidAutoForDevice(CarConnectionRules.DEVICE_CLASS_HANDSFREE, isSavedAdapter = true))
        assertFalse(CarConnectionRules.shouldProbeAndroidAutoForDevice(0x0404, isSavedAdapter = false))
    }

    @Test
    fun adapterFoundWindowControlsTripStartAfterWake() {
        val wake = 1_000_000L
        assertFalse(
            "Before waking, connecting must use normal RPM rules",
            CarConnectionRules.shouldStartTripWhenAdapterFound(0L, wake + 1_000L, enabled = true, autoTripRecording = true, hasAdapter = true)
        )
        assertTrue(
            "Finding the adapter within the wake window starts recording",
            CarConnectionRules.shouldStartTripWhenAdapterFound(wake, wake + 15_000L, enabled = true, autoTripRecording = true, hasAdapter = true)
        )
        assertFalse(
            "Expired wake window no longer auto-starts without RPM",
            CarConnectionRules.shouldStartTripWhenAdapterFound(wake, wake + CarConnectionRules.ADAPTER_SEARCH_WINDOW_MS + 1L, enabled = true, autoTripRecording = true, hasAdapter = true)
        )
    }

    @Test
    fun aHeadsetNeverStartsADrive() {
        // Hands-free class and an ordinary name: this is somebody's earphones, not the car.
        assertFalse(
            CarConnectionRules.isCarHeadUnit(
                address = "AA:BB:CC:00:11:22",
                name = "WH-1000XM4",
                deviceClass = 0x0408,
                savedCarAddress = "11:22:33:44:55:66"
            )
        )
        assertFalse(
            CarConnectionRules.isCarHeadUnit(
                address = null,
                name = "Android Auto",
                deviceClass = CarConnectionRules.DEVICE_CLASS_CAR_AUDIO,
                savedCarAddress = null
            )
        )
    }

    // --- When the connection may start a trip ----------------------------------------------

    @Test
    fun theThreeSwitchesMustAllAgree() {
        assertTrue(CarConnectionRules.shouldStartTripOnConnection(enabled = true, autoTripRecording = true, hasAdapter = true))
        assertFalse("Owner turned the feature off", CarConnectionRules.shouldStartTripOnConnection(enabled = false, autoTripRecording = true, hasAdapter = true))
        assertFalse("Automatic recording is off", CarConnectionRules.shouldStartTripOnConnection(enabled = true, autoTripRecording = false, hasAdapter = true))
        assertFalse("No OBD adapter set up", CarConnectionRules.shouldStartTripOnConnection(enabled = true, autoTripRecording = true, hasAdapter = false))
    }

    @Test
    fun provisionalTripIsDiscardedOnlyWhenTheEngineNeverRan() {
        val start = 1_000_000L
        val grace = CarConnectionRules.PROVISIONAL_TRIP_GRACE_MS

        assertFalse("Still inside the grace window", CarConnectionRules.shouldDiscardProvisionalTrip(start, start + grace - 1, engineActiveAtMs = 0L))
        assertTrue("Engine never sent data", CarConnectionRules.shouldDiscardProvisionalTrip(start, start + grace, engineActiveAtMs = 0L))
        assertFalse("Engine data arrived mid-trip", CarConnectionRules.shouldDiscardProvisionalTrip(start, start + grace, engineActiveAtMs = start + 5_000L))
        assertTrue(
            // The recorder zeroes its activity clock when a trip starts, so anything at or before
            // the start means this trip never saw engine data.
            "A stale activity time from before the trip does not count",
            CarConnectionRules.shouldDiscardProvisionalTrip(start, start + grace, engineActiveAtMs = start - 1_000L)
        )
    }

    // --- The recorder side of a discarded trip ---------------------------------------------

    @Test
    fun cancellingAProvisionalTripLeavesNoHistoryEntry() {
        val recorder = TripRecorder(tmp.newFolder("trips"), tmp.newFolder("exports"))
        recorder.awaitReady()
        assertTrue("The trigger starts a trip", recorder.startTripIfIdle(isManual = false))
        assertNotNull(recorder.currentTrip.value)

        assertTrue("The provisional trip is cancelled", recorder.cancelTrip("no engine data"))
        assertNull("Nothing is recording afterwards", recorder.currentTrip.value)
        recorder.flushPendingWrites()
        assertTrue("A cancelled trip must not appear in the log", recorder.tripHistory.value.isEmpty())

        // The next drive is unaffected.
        assertTrue("A new trip can start right after", recorder.startTripIfIdle(isManual = false))
        assertNotNull(recorder.currentTrip.value)
    }
}
