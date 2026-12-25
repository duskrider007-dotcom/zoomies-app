package com.example.zoomies.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.zoomies.data.TelemetryRepository
import com.example.zoomies.data.hypermiling.TripFiles
import com.example.zoomies.data.model.ObdPid
import com.example.zoomies.data.obd.ConnectionState
import com.example.zoomies.theme.SwitchbackInk
import com.example.zoomies.ui.alive.LocalMotion
import com.example.zoomies.ui.alive.LocalNavSpace
import com.example.zoomies.ui.alive.LocalNightWorld
import com.example.zoomies.ui.alive.LocalPageEnteredMs
import com.example.zoomies.ui.alive.LocalRouteArt
import com.example.zoomies.ui.alive.Motion
import com.example.zoomies.ui.alive.NAV_BAR_HEIGHT
import com.example.zoomies.ui.alive.NavItem
import com.example.zoomies.ui.alive.NavPill
import com.example.zoomies.ui.alive.NightWorld
import com.example.zoomies.ui.alive.NightWorldState
import com.example.zoomies.ui.alive.RouteArtStore
import com.example.zoomies.ui.alive.TouchLight
import com.example.zoomies.ui.alive.WorldAim
import com.example.zoomies.ui.alive.WorldGlow
import com.example.zoomies.ui.alive.rememberMotionLevel
import com.example.zoomies.ui.components.BluetoothScanModal
import com.example.zoomies.ui.components.GpsWarningBanner
import com.example.zoomies.ui.components.MainTab
import com.example.zoomies.ui.components.MainTabs
import com.example.zoomies.ui.components.SwitchbackScreen
import com.example.zoomies.ui.components.isLandscapeCompact
import com.example.zoomies.ui.screens.dashboard.DashboardLayout
import com.example.zoomies.ui.screens.dashboard.DashboardScreen
import com.example.zoomies.ui.screens.diagnostics.DiagnosticTab
import com.example.zoomies.ui.screens.diagnostics.DiagnosticsScreen
import com.example.zoomies.ui.screens.home.HomeScreen
import com.example.zoomies.ui.screens.more.MoreScreen
import com.example.zoomies.ui.screens.performance.AccelerationTestScreen
import com.example.zoomies.ui.screens.sensors.SensorsScreen
import com.example.zoomies.ui.screens.settings.SettingsScreen
import com.example.zoomies.ui.screens.trips.TripsScreen
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull

/**
 * Root Application Container for Zoomies with bottom-tab navigation shell
 * (Home · Live · Trips · Diag · More; a navigation rail in landscape).
 *
 * [backStack] always starts at HOME; tab roots are reached via [MainTabs.stackFor] and
 * secondary screens are pushed on top. All navigation state is saveable, so rotation
 * (handled in-place via configChanges) and process death do not throw the user back to Home.
 */
@Composable
fun ZoomiesApp(
    repository: TelemetryRepository,
    debugNavigation: StateFlow<DebugNavigation?>? = null,
    /** Emits when the fill-up notification is tapped: open the pre-filled sheet on Trips. */
    openFillUpSuggestion: Flow<Unit>? = null,
    /** Emits when a Shell receipts notification is tapped: open the review sheet on Trips. */
    openShellReceipts: Flow<Unit>? = null,
    /** Emits when a "logged Shell fill-up" notification is tapped: show Trips. */
    openTrips: Flow<Unit>? = null,
    modifier: Modifier = Modifier
) {
    var backStack by rememberSaveable(stateSaver = SwitchbackBackStackSaver) {
        mutableStateOf(listOf(SwitchbackScreen.HOME))
    }
    var showBluetoothScanModal by rememberSaveable { mutableStateOf(false) }
    var isTripsSelecting by rememberSaveable { mutableStateOf(false) }
    // The detail screen only keeps the trip id in memory; the full point log is re-read on restore.
    var selectedTripId by rememberSaveable { mutableStateOf<String?>(null) }
    var requestedDashTab by remember { mutableStateOf<DashboardLayout?>(null) }
    var dialDemo by remember { mutableStateOf(false) }
    var fillUpSheetRequest by rememberSaveable { mutableStateOf(false) }
    var shellReceiptsRequest by rememberSaveable { mutableStateOf(false) }
    var logFillUpRequest by rememberSaveable { mutableStateOf(false) }
    var demoSpeed by remember { mutableStateOf<Float?>(null) }

    LaunchedEffect(openFillUpSuggestion) {
        val flow = openFillUpSuggestion ?: return@LaunchedEffect
        flow.collect {
            fillUpSheetRequest = true
            if (backStack.last() != SwitchbackScreen.TRIPS) {
                backStack = MainTabs.stackFor(MainTab.TRIPS)
            }
        }
    }

    LaunchedEffect(openShellReceipts) {
        val flow = openShellReceipts ?: return@LaunchedEffect
        flow.collect {
            shellReceiptsRequest = true
            if (backStack.last() != SwitchbackScreen.TRIPS) {
                backStack = MainTabs.stackFor(MainTab.TRIPS)
            }
        }
    }

    LaunchedEffect(openTrips) {
        val flow = openTrips ?: return@LaunchedEffect
        flow.collect {
            if (backStack.last() != SwitchbackScreen.TRIPS) {
                backStack = MainTabs.stackFor(MainTab.TRIPS)
            }
        }
    }

    val currentScreen = backStack.last()
    val motion by rememberMotionLevel(repository, demoSpeed)
    val compact = isLandscapeCompact()
    val selectedTab = MainTabs.tabFor(currentScreen)
    // Tab-root screens show no back arrow; Android back still pops via the BackHandler below.
    val showBackArrow = !MainTabs.isTabRoot(backStack)

    fun navigateTo(screen: SwitchbackScreen) {
        isTripsSelecting = false
        if (screen != SwitchbackScreen.TRIPS && screen != SwitchbackScreen.TRIP_DETAIL) {
            selectedTripId = null
        }
        if (currentScreen != screen) {
            backStack = if (MainTabs.isRootScreen(screen)) {
                MainTabs.stackFor(MainTabs.tabFor(screen))
            } else {
                backStack + screen
            }
        }
    }

    fun selectTab(tab: MainTab) {
        isTripsSelecting = false
        selectedTripId = null
        backStack = MainTabs.stackFor(tab)
    }

    fun popBack() {
        isTripsSelecting = false
        if (backStack.size > 1) {
            backStack = backStack.dropLast(1)
            selectedTripId = null
        }
    }

    // Debug-only deep links (reviewer screenshots). Ignored unless MainActivity is debuggable.
    LaunchedEffect(debugNavigation) {
        val requests = debugNavigation ?: return@LaunchedEffect
        requests.filterNotNull().collect { request ->
            request.speedKmh?.let { demoSpeed = it }
            request.screen?.let { screen ->
                val target = if (screen == SwitchbackScreen.TRIP_DETAIL) SwitchbackScreen.TRIPS else screen
                backStack = if (MainTabs.isRootScreen(target)) {
                    MainTabs.stackFor(MainTabs.tabFor(target))
                } else {
                    listOf(SwitchbackScreen.HOME, target)
                }
            }
            request.tripId?.let { id ->
                selectedTripId = id
                if (backStack.last() != SwitchbackScreen.TRIPS) {
                    backStack = MainTabs.stackFor(MainTab.TRIPS)
                }
            }
            request.dashTab?.let { tab ->
                requestedDashTab = tab
                if (backStack.last() != SwitchbackScreen.LIVE_DASH) {
                    backStack = MainTabs.stackFor(MainTab.LIVE)
                }
            }
            if (request.dialDemo) {
                dialDemo = true
                if (backStack.last() != SwitchbackScreen.LIVE_DASH) {
                    backStack = MainTabs.stackFor(MainTab.LIVE)
                }
            }
            // Legacy `--ez debug_hub true` now opens the More tab.
            if (request.openHub) {
                backStack = MainTabs.stackFor(MainTab.MORE)
            }
            isTripsSelecting = false
        }
    }

    // Android Hardware / Gesture Back Handling
    BackHandler(enabled = backStack.size > 1) { popBack() }

    @Composable
    fun androidx.compose.foundation.layout.BoxScope.ScreenContent() {
        AnimatedContent(
            targetState = currentScreen,
            transitionSpec = { Motion.page(motion, forward = pageOrder(targetState) >= pageOrder(initialState)) },
            label = "switchbackScreenTransition"
        ) { screen ->
            val entered = remember { SystemClock.uptimeMillis() }
            CompositionLocalProvider(LocalPageEnteredMs provides entered) {
            when (screen) {
                SwitchbackScreen.HOME -> HomeScreen(
                    repository = repository,
                    onNavigate = { dest -> navigateTo(dest) },
                    onOpenTrip = { id ->
                        backStack = MainTabs.stackFor(MainTab.TRIPS)
                        // The tab switch clears the selection, so set the id after it.
                        selectedTripId = id
                        isTripsSelecting = false
                    },
                    onLogFillUp = {
                        logFillUpRequest = true
                        backStack = MainTabs.stackFor(MainTab.TRIPS)
                    },
                    onOpenAdapter = { showBluetoothScanModal = true }
                )

                SwitchbackScreen.LIVE_DASH -> DashboardScreen(
                    repository = repository,
                    onBack = { popBack() },
                    showBack = showBackArrow,
                    onOpenBluetoothModal = { showBluetoothScanModal = true },
                    requestedTab = requestedDashTab,
                    dialDemo = dialDemo
                )

                SwitchbackScreen.SENSORS -> SensorsScreen(
                    repository = repository,
                    onBack = { popBack() }
                )

                SwitchbackScreen.DIAGNOSTICS -> DiagnosticsScreen(
                    repository = repository,
                    onBack = { popBack() },
                    showBack = showBackArrow
                )

                // Debug/reviewer deep link straight to the Diagnostics "Explorer" tab.
                SwitchbackScreen.EXPLORER -> DiagnosticsScreen(
                    repository = repository,
                    onBack = { popBack() },
                    showBack = showBackArrow,
                    initialTab = DiagnosticTab.EXPLORER
                )

                SwitchbackScreen.PERFORMANCE -> AccelerationTestScreen(
                    repository = repository,
                    onBack = { popBack() }
                )

                SwitchbackScreen.TRIPS,
                SwitchbackScreen.TRIP_DETAIL -> TripsScreen(
                    repository = repository,
                    onBack = { popBack() },
                    showBack = showBackArrow,
                    onSelectionModeChange = { isTripsSelecting = it },
                    selectedTripId = selectedTripId,
                    onSelectedTripChange = { selectedTripId = it },
                    openFillUpSuggestion = fillUpSheetRequest,
                    onFillUpSuggestionOpened = { fillUpSheetRequest = false },
                    openShellReceipts = shellReceiptsRequest,
                    onShellReceiptsOpened = { shellReceiptsRequest = false },
                    openLogFillUp = logFillUpRequest,
                    onLogFillUpOpened = { logFillUpRequest = false }
                )

                SwitchbackScreen.TUNING -> SettingsScreen(
                    repository = repository,
                    onBack = { popBack() },
                    onOpenScanner = { showBluetoothScanModal = true }
                )

                SwitchbackScreen.MORE -> MoreScreen(
                    repository = repository,
                    onNavigate = { dest -> navigateTo(dest) },
                    onOpenAdapter = { showBluetoothScanModal = true }
                )
            }
            }
        }

        // Location off / not allowed / no fix: trips would silently lose their route map
        GpsWarningBanner(
            repository = repository,
            modifier = Modifier.align(androidx.compose.ui.Alignment.TopCenter)
        )
    }

    val world = remember { NightWorldState() }
    WorldFeed(repository, world, demoSpeed, pan = (selectedTab.ordinal - 2) / 2f)

    val context = LocalContext.current
    val routes = remember { RouteArtStore(TripFiles.tripsDir(context.filesDir), File(context.cacheDir, "route_art")) }
    val barInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val barBottom = barInset.coerceAtLeast(10.dp)
    val navSpace = if (compact || isTripsSelecting) barInset + 16.dp else NAV_BAR_HEIGHT + barBottom + 22.dp
    val looksOut = currentScreen == SwitchbackScreen.HOME || currentScreen == SwitchbackScreen.LIVE_DASH ||
        currentScreen == SwitchbackScreen.PERFORMANCE

    CompositionLocalProvider(
        LocalMotion provides motion,
        LocalNightWorld provides world,
        LocalRouteArt provides routes,
        LocalNavSpace provides navSpace,
        LocalIndication provides remember { TouchLight(gives = false) },
        LocalContentColor provides SwitchbackInk
    ) {
        NightWorld(world, sharp = looksOut, modifier = modifier) {
            if (compact) {
                Row(modifier = Modifier.fillMaxSize()) {
                    if (!isTripsSelecting) {
                        NavPill(
                            items = NAV_ITEMS,
                            selected = selectedTab.ordinal,
                            onSelect = { selectTab(MainTab.entries[it]) },
                            vertical = true,
                            modifier = Modifier
                                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical))
                                .padding(start = 10.dp, top = 8.dp, bottom = 8.dp)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .then(
                                // The rail owns the start-side system inset; screens keep
                                // the top/right/bottom insets (status bar, cutout).
                                if (!isTripsSelecting) Modifier.consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))
                                else Modifier
                            )
                    ) {
                        ScreenContent()
                    }
                }
            } else {
                ScreenContent()
                if (!isTripsSelecting) {
                    // Pages scroll away into the dark under the bar.
                    Spacer(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(navSpace + 26.dp)
                            .background(Brush.verticalGradient(0f to Color.Transparent, 0.55f to Color(0xD90B0C0E), 1f to Color(0xF20B0C0E)))
                    )
                    NavPill(
                        items = NAV_ITEMS,
                        selected = selectedTab.ordinal,
                        onSelect = { selectTab(MainTab.entries[it]) },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(start = 14.dp, end = 14.dp, bottom = barBottom)
                            .widthIn(max = 520.dp)
                    )
                }
            }

            if (showBluetoothScanModal) {
                BluetoothScanModal(
                    repository = repository,
                    onDismissRequest = { showBluetoothScanModal = false }
                )
            }
        }
    }
}

/** Tells the world what the car is doing. On its own, so live readings do not recompose the pages. */
@Composable
private fun WorldFeed(repository: TelemetryRepository, world: NightWorldState, demoSpeedKmh: Float?, pan: Float) {
    val connection by repository.connectionManager.connectionState.collectAsState()
    val coach by repository.coachState.collectAsState()
    val readings by repository.sensorReadings.collectAsState()
    val live = connection == ConnectionState.CONNECTED
    val speed = demoSpeedKmh ?: readings[ObdPid.VEHICLE_SPEED]?.takeIf { live }?.rawValue ?: 0f
    SideEffect {
        world.car = WorldAim(
            speedKmh = speed,
            gradePercent = coach.gradePercent ?: 0f,
            glow = WorldGlow.forCoach(coach, resting = WorldGlow.RED),
            lights = if (live || demoSpeedKmh != null) 1f else 0f
        )
        world.pan = pan
    }
}

private val NAV_ITEMS = MainTab.entries.map { NavItem(it.label, tabIcon(it)) }

/** Left-to-right order of the pages, so a page always slides in from the side it lives on. */
private fun pageOrder(screen: SwitchbackScreen): Int =
    MainTabs.tabFor(screen).ordinal * 2 + if (MainTabs.isRootScreen(screen)) 0 else 1

private fun tabIcon(tab: MainTab): ImageVector = when (tab) {
    MainTab.HOME -> Icons.Default.Home
    MainTab.LIVE -> Icons.Default.Speed
    MainTab.TRIPS -> Icons.Default.Route
    MainTab.DIAG -> Icons.Default.Build
    MainTab.MORE -> Icons.Default.Menu
}
