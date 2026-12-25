package com.example.zoomies.ui.components

/** Screen identifiers for the Switchback Navigation Architecture. */
enum class SwitchbackScreen {
    HOME,          // Home tab root
    LIVE_DASH,     // Live tab root: Live Dash (Cockpit, HUD, Sensors, Graph)
    SENSORS,       // Full Sensors List & Toggles (pushed from More)
    DIAGNOSTICS,   // Diagnostics tab root: Diagnostics & Fault Codes
    EXPLORER,      // Mode 22 DID explorer (debug/reviewer deep link)
    PERFORMANCE,   // 0-100 km/h Performance Acceleration Timer (pushed from More)
    TRIPS,         // Trips tab root: Trips History & Weekly Bar Graph
    TRIP_DETAIL,   // Interactive GPS Route Map (drawn inside TripsScreen)
    TUNING,        // Tuning & Hardware Settings (pushed from More)
    MORE           // More tab root: Sensors / 0-100 / Adapter / Settings links
}
