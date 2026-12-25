package com.example.zoomies.ui.components

/**
 * The five bottom-tab roots. Pure model (no Compose/Android types) so tab routing is
 * JVM-testable; tab icons are mapped in UI code.
 */
enum class MainTab(val label: String, val root: SwitchbackScreen) {
    HOME("Home", SwitchbackScreen.HOME),
    LIVE("Live", SwitchbackScreen.LIVE_DASH),
    TRIPS("Trips", SwitchbackScreen.TRIPS),
    DIAG("Diag", SwitchbackScreen.DIAGNOSTICS),
    MORE("More", SwitchbackScreen.MORE)
}

object MainTabs {
    fun tabFor(screen: SwitchbackScreen): MainTab = when (screen) {
        SwitchbackScreen.HOME -> MainTab.HOME
        SwitchbackScreen.LIVE_DASH -> MainTab.LIVE
        SwitchbackScreen.TRIPS, SwitchbackScreen.TRIP_DETAIL -> MainTab.TRIPS
        SwitchbackScreen.DIAGNOSTICS, SwitchbackScreen.EXPLORER -> MainTab.DIAG
        SwitchbackScreen.MORE, SwitchbackScreen.SENSORS,
        SwitchbackScreen.PERFORMANCE, SwitchbackScreen.TUNING -> MainTab.MORE
    }

    fun stackFor(tab: MainTab): List<SwitchbackScreen> =
        if (tab == MainTab.HOME) listOf(SwitchbackScreen.HOME)
        else listOf(SwitchbackScreen.HOME, tab.root)

    fun isRootScreen(screen: SwitchbackScreen): Boolean =
        MainTab.entries.any { it.root == screen }

    fun isTabRoot(stack: List<SwitchbackScreen>): Boolean =
        stack.isNotEmpty() && stack == stackFor(tabFor(stack.last()))
}
