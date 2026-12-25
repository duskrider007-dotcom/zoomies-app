package com.example.zoomies.ui

import com.example.zoomies.ui.components.SwitchbackScreen
import com.example.zoomies.ui.screens.dashboard.DashboardLayout

/**
 * Debug-only navigation request parsed from intent extras. Only [com.example.zoomies.MainActivity]
 * builds these, and only when the app is debuggable, so the reviewer can jump straight to a
 * screen with `adb shell am start`.
 *
 * Extras:
 * - `--es debug_screen <SwitchbackScreen name>` (e.g. LIVE_DASH, TRIPS, MORE)
 * - `--ez debug_hub true` (legacy flag; now opens the More tab)
 * - `--es debug_trip_id <trip id>`
 * - `--es debug_dash_tab ENGINE|SENSORS|GRAPH`
 * - `--ez debug_dial_demo true` (sample cluster-dial values on Live/Engine)
 * - `--ef debug_speed <km/h>` (pretend the car moves, to check the calm driving look)
 */
data class DebugNavigation(
    val screen: SwitchbackScreen? = null,
    val openHub: Boolean = false,
    val tripId: String? = null,
    val dashTab: DashboardLayout? = null,
    val dialDemo: Boolean = false,
    val speedKmh: Float? = null
) {
    companion object {
        /**
         * Parses raw extras. Unknown/misspelled names are ignored; returns null when the intent
         * carries no usable debug request.
         */
        fun parse(
            screen: String?,
            hub: Boolean,
            tripId: String?,
            dashTab: String?,
            dialDemo: Boolean = false,
            speedKmh: Float? = null
        ): DebugNavigation? {
            val parsedScreen = screen?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { name -> SwitchbackScreen.entries.firstOrNull { it.name.equals(name, ignoreCase = true) } }

            val parsedTab = dashTab?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { name -> DashboardLayout.entries.firstOrNull { it.name.equals(name, ignoreCase = true) } }

            val parsedTripId = tripId?.trim()?.takeIf { it.isNotEmpty() }

            if (parsedScreen == null && parsedTab == null && parsedTripId == null && !hub && !dialDemo && speedKmh == null) return null

            return DebugNavigation(
                screen = parsedScreen,
                openHub = hub,
                tripId = parsedTripId,
                dashTab = parsedTab,
                dialDemo = dialDemo,
                speedKmh = speedKmh
            )
        }
    }
}
