package com.example.zoomies

import androidx.compose.runtime.saveable.SaverScope
import com.example.zoomies.ui.SwitchbackBackStackSaver
import com.example.zoomies.ui.components.SwitchbackScreen
import com.example.zoomies.ui.screenNames
import com.example.zoomies.ui.screensFromNames
import org.junit.Assert.assertEquals
import org.junit.Test

class NavigationStateTest {

    @Test
    fun namesRoundTrip() {
        val stack = listOf(
            SwitchbackScreen.HOME,
            SwitchbackScreen.TRIPS,
            SwitchbackScreen.TRIP_DETAIL
        )
        assertEquals(stack, screensFromNames(screenNames(stack)))
    }

    @Test
    fun unknownNamesAreDroppedAndOrderIsKept() {
        val restored = screensFromNames(listOf("TRIPS", "NOT_A_SCREEN", "HOME"))
        assertEquals(listOf(SwitchbackScreen.TRIPS, SwitchbackScreen.HOME), restored)
    }

    @Test
    fun emptyOrFullyUnknownStateFallsBackToHome() {
        assertEquals(listOf(SwitchbackScreen.HOME), screensFromNames(emptyList()))
        assertEquals(listOf(SwitchbackScreen.HOME), screensFromNames(listOf("garbage")))
    }

    @Test
    fun removedScreenNamesFromOldSavedStacksAreDropped() {
        // A back stack saved before a screen was removed (e.g. the old chat screen) must
        // restore to the remaining screens instead of crashing or resurrecting it.
        assertEquals(listOf(SwitchbackScreen.HOME), screensFromNames(listOf("HOME", "CHAT")))
    }

    @Test
    fun saverSavesNamesAndRestoresScreens() {
        val stack = listOf(SwitchbackScreen.HOME, SwitchbackScreen.TRIPS)
        val saveScope = SaverScope { true }

        val saved = with(SwitchbackBackStackSaver) { saveScope.save(stack) }

        assertEquals(arrayListOf("HOME", "TRIPS"), saved)
        assertEquals(stack, SwitchbackBackStackSaver.restore(saved!!))
    }
}
