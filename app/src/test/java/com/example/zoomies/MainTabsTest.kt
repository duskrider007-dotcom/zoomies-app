package com.example.zoomies

import com.example.zoomies.ui.components.MainTab
import com.example.zoomies.ui.components.MainTabs
import com.example.zoomies.ui.components.SwitchbackScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainTabsTest {

    @Test
    fun tabForCoversEveryScreen() {
        assertEquals(MainTab.HOME, MainTabs.tabFor(SwitchbackScreen.HOME))
        assertEquals(MainTab.LIVE, MainTabs.tabFor(SwitchbackScreen.LIVE_DASH))
        assertEquals(MainTab.TRIPS, MainTabs.tabFor(SwitchbackScreen.TRIPS))
        assertEquals(MainTab.TRIPS, MainTabs.tabFor(SwitchbackScreen.TRIP_DETAIL))
        assertEquals(MainTab.DIAG, MainTabs.tabFor(SwitchbackScreen.DIAGNOSTICS))
        assertEquals(MainTab.DIAG, MainTabs.tabFor(SwitchbackScreen.EXPLORER))
        assertEquals(MainTab.MORE, MainTabs.tabFor(SwitchbackScreen.MORE))
        assertEquals(MainTab.MORE, MainTabs.tabFor(SwitchbackScreen.SENSORS))
        assertEquals(MainTab.MORE, MainTabs.tabFor(SwitchbackScreen.PERFORMANCE))
        assertEquals(MainTab.MORE, MainTabs.tabFor(SwitchbackScreen.TUNING))
    }

    @Test
    fun stackForCoversEveryTab() {
        assertEquals(listOf(SwitchbackScreen.HOME), MainTabs.stackFor(MainTab.HOME))
        assertEquals(
            listOf(SwitchbackScreen.HOME, SwitchbackScreen.LIVE_DASH),
            MainTabs.stackFor(MainTab.LIVE)
        )
        assertEquals(
            listOf(SwitchbackScreen.HOME, SwitchbackScreen.TRIPS),
            MainTabs.stackFor(MainTab.TRIPS)
        )
        assertEquals(
            listOf(SwitchbackScreen.HOME, SwitchbackScreen.DIAGNOSTICS),
            MainTabs.stackFor(MainTab.DIAG)
        )
        assertEquals(
            listOf(SwitchbackScreen.HOME, SwitchbackScreen.MORE),
            MainTabs.stackFor(MainTab.MORE)
        )
    }

    @Test
    fun isRootScreenCoversEveryScreen() {
        assertTrue(MainTabs.isRootScreen(SwitchbackScreen.HOME))
        assertTrue(MainTabs.isRootScreen(SwitchbackScreen.LIVE_DASH))
        assertTrue(MainTabs.isRootScreen(SwitchbackScreen.TRIPS))
        assertTrue(MainTabs.isRootScreen(SwitchbackScreen.DIAGNOSTICS))
        assertTrue(MainTabs.isRootScreen(SwitchbackScreen.MORE))
        assertFalse(MainTabs.isRootScreen(SwitchbackScreen.TRIP_DETAIL))
        assertFalse(MainTabs.isRootScreen(SwitchbackScreen.EXPLORER))
        assertFalse(MainTabs.isRootScreen(SwitchbackScreen.SENSORS))
        assertFalse(MainTabs.isRootScreen(SwitchbackScreen.PERFORMANCE))
        assertFalse(MainTabs.isRootScreen(SwitchbackScreen.TUNING))
    }

    @Test
    fun isTabRootForTabStacks() {
        assertTrue(MainTabs.isTabRoot(listOf(SwitchbackScreen.HOME)))
        assertTrue(
            MainTabs.isTabRoot(listOf(SwitchbackScreen.HOME, SwitchbackScreen.TRIPS))
        )
        assertTrue(
            MainTabs.isTabRoot(listOf(SwitchbackScreen.HOME, SwitchbackScreen.LIVE_DASH))
        )
        assertTrue(
            MainTabs.isTabRoot(listOf(SwitchbackScreen.HOME, SwitchbackScreen.DIAGNOSTICS))
        )
        assertTrue(
            MainTabs.isTabRoot(listOf(SwitchbackScreen.HOME, SwitchbackScreen.MORE))
        )
    }

    @Test
    fun isTabRootFalseForPushedScreens() {
        assertFalse(
            MainTabs.isTabRoot(
                listOf(
                    SwitchbackScreen.HOME,
                    SwitchbackScreen.MORE,
                    SwitchbackScreen.SENSORS
                )
            )
        )
        assertFalse(
            MainTabs.isTabRoot(
                listOf(
                    SwitchbackScreen.HOME,
                    SwitchbackScreen.MORE,
                    SwitchbackScreen.TUNING
                )
            )
        )
        assertFalse(
            MainTabs.isTabRoot(
                listOf(SwitchbackScreen.HOME, SwitchbackScreen.EXPLORER)
            )
        )
        assertFalse(MainTabs.isTabRoot(emptyList()))
    }
}
