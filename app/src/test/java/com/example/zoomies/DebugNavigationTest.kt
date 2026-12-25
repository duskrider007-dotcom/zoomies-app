package com.example.zoomies

import com.example.zoomies.ui.DebugNavigation
import com.example.zoomies.ui.components.SwitchbackScreen
import com.example.zoomies.ui.screens.dashboard.DashboardLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DebugNavigationTest {

    @Test
    fun parsesScreenNameCaseInsensitively() {
        val request = DebugNavigation.parse("live_dash", hub = false, tripId = null, dashTab = null)
        assertEquals(SwitchbackScreen.LIVE_DASH, request?.screen)
        assertFalse(request!!.openHub)
    }

    @Test
    fun parsesHubAndTripId() {
        val request = DebugNavigation.parse("TRIPS", hub = true, tripId = "trip-42", dashTab = null)
        assertEquals(SwitchbackScreen.TRIPS, request?.screen)
        assertEquals("trip-42", request?.tripId)
        assertTrue(request!!.openHub)
    }

    @Test
    fun parsesDashboardTab() {
        val request = DebugNavigation.parse(null, hub = false, tripId = null, dashTab = "sensors")
        assertEquals(DashboardLayout.SENSORS, request?.dashTab)
        assertNull(request?.screen)
    }

    @Test
    fun parsesExplorerScreenDeepLink() {
        val request = DebugNavigation.parse("EXPLORER", hub = false, tripId = null, dashTab = null)
        assertEquals(SwitchbackScreen.EXPLORER, request?.screen)
    }

    @Test
    fun tripIdOrTabAloneIsEnough() {
        val trip = DebugNavigation.parse(null, hub = false, tripId = "abc", dashTab = null)
        assertEquals("abc", trip?.tripId)

        val tab = DebugNavigation.parse(null, hub = false, tripId = null, dashTab = "GRAPH")
        assertEquals(DashboardLayout.GRAPH, tab?.dashTab)
    }

    @Test
    fun unknownNamesAreIgnored() {
        assertNull(DebugNavigation.parse("NOPE", hub = false, tripId = null, dashTab = null))
        assertNull(DebugNavigation.parse(null, hub = false, tripId = null, dashTab = "NOPE"))
        assertNull(DebugNavigation.parse("   ", hub = false, tripId = "  ", dashTab = ""))
    }

    @Test
    fun hubAloneIsARequest() {
        val request = DebugNavigation.parse(null, hub = true, tripId = null, dashTab = null)
        assertTrue(request!!.openHub)
        assertNull(request.screen)
    }

    @Test
    fun parsesDialDemoAlone() {
        val request = DebugNavigation.parse(null, hub = false, tripId = null, dashTab = null, dialDemo = true)
        assertTrue(request!!.dialDemo)
        assertNull(request.screen)
        assertNull(request.dashTab)
    }

    @Test
    fun dialDemoDefaultsOff() {
        val request = DebugNavigation.parse("LIVE_DASH", hub = false, tripId = null, dashTab = "ENGINE")
        assertFalse(request!!.dialDemo)
    }

    @Test
    fun parsesMoreScreenDeepLink() {
        val request = DebugNavigation.parse("MORE", hub = false, tripId = null, dashTab = null)
        assertEquals(SwitchbackScreen.MORE, request?.screen)
    }
}
