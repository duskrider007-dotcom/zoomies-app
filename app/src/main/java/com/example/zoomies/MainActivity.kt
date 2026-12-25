package com.example.zoomies

import android.Manifest
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.zoomies.data.power.PowerPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.example.zoomies.data.TelemetryRepository
import com.example.zoomies.data.LegacyAiCleanup
import com.example.zoomies.theme.DarkBg
import com.example.zoomies.theme.ZoomiesTheme
import com.example.zoomies.ui.DebugNavigation
import com.example.zoomies.ui.ZoomiesApp
import kotlinx.coroutines.Dispatchers

class MainActivity : ComponentActivity() {

    private lateinit var repository: TelemetryRepository

    /**
     * Debug-only navigation requests (intent extras). Empty in normal use and always ignored
     * in non-debuggable builds, so a release APK cannot be steered by an external intent.
     */
    private val debugNavigation = MutableStateFlow<DebugNavigation?>(null)
    // CONFLATED channels, sent with trySend: an intent extra consumed in onCreate fires before
    // setContent subscribes, so each event must be buffered and delivered once, not dropped.
    /** Emits when the fill-up notification asked us to open the prefilled sheet. */
    private val openFillUpSuggestion = Channel<Unit>(Channel.CONFLATED)
    /** Emits when a Shell receipts notification asked us to open the review sheet. */
    private val openShellReceipts = Channel<Unit>(Channel.CONFLATED)
    /** Emits when a "logged Shell fill-up" notification asked us to show the Trips screen. */
    private val openTrips = Channel<Unit>(Channel.CONFLATED)
    private val openFillUpSuggestionFlow = openFillUpSuggestion.receiveAsFlow()
    private val openShellReceiptsFlow = openShellReceipts.receiveAsFlow()
    private val openTripsFlow = openTrips.receiveAsFlow()

    private val isDebuggable: Boolean
        get() = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        // Whatever was granted, start what we can (Bluetooth connect needs BLUETOOTH_CONNECT,
        // GPS needs location). start() is idempotent and checks permissions itself.
        onPermissionsSettled()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        repository = TelemetryRepository.getInstance(this)

        // A fresh launch may carry reviewer screenshot extras. On recreation we keep the
        // restored Compose state instead of replaying them. Everything below is idempotent.
        if (savedInstanceState == null) {
            handleDebugIntent(intent)
            if (intent.getBooleanExtra(EXTRA_OPEN_FILLUP_SUGGESTION, false)) openFillUpSuggestion.trySend(Unit)
            if (intent.getBooleanExtra(EXTRA_OPEN_SHELL_RECEIPTS, false)) openShellReceipts.trySend(Unit)
            if (intent.getBooleanExtra(EXTRA_OPEN_TRIPS, false)) openTrips.trySend(Unit)
        }

        // Cancel any legacy summary work queued by older builds (its Worker classes no longer exist).
        lifecycleScope.launch(Dispatchers.IO) {
            LegacyAiCleanup.cancelLeftoverWork(applicationContext)
        }

        // Keep the screen on only while driving (and only if the user wants it).
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(repository.powerMode, repository.keepScreenOnWhileDriving) { mode, enabled ->
                    PowerPolicy.keepScreenOn(mode, enabled)
                }.collect { keepOn ->
                    if (keepOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }

        // Nothing that needs Bluetooth or location runs before the permission dialog is answered.
        if (!requestNeededPermissions()) onPermissionsSettled()

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        setContent {
            ZoomiesTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = DarkBg
                ) {
                    ZoomiesApp(
                        repository = repository,
                        debugNavigation = debugNavigation.takeIf { isDebuggable },
                        openFillUpSuggestion = openFillUpSuggestionFlow,
                        openShellReceipts = openShellReceiptsFlow,
                        openTrips = openTripsFlow
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDebugIntent(intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_FILLUP_SUGGESTION, false)) openFillUpSuggestion.trySend(Unit)
        if (intent.getBooleanExtra(EXTRA_OPEN_SHELL_RECEIPTS, false)) openShellReceipts.trySend(Unit)
        if (intent.getBooleanExtra(EXTRA_OPEN_TRIPS, false)) openTrips.trySend(Unit)
    }

    /** Reads the reviewer extras; no-op unless the build is debuggable. */
    private fun handleDebugIntent(intent: Intent?) {
        if (!isDebuggable || intent == null) return
        val navigation = DebugNavigation.parse(
            screen = intent.getStringExtra(EXTRA_DEBUG_SCREEN),
            hub = intent.getBooleanExtra(EXTRA_DEBUG_HUB, false),
            tripId = intent.getStringExtra(EXTRA_DEBUG_TRIP_ID),
            dashTab = intent.getStringExtra(EXTRA_DEBUG_DASH_TAB),
            dialDemo = intent.getBooleanExtra(EXTRA_DEBUG_DIAL_DEMO, false),
            speedKmh = intent.getFloatExtra(EXTRA_DEBUG_SPEED, -1f).takeIf { it >= 0f }
        ) ?: return
        debugNavigation.value = navigation
    }

    private fun onPermissionsSettled() {
        // The logging service is not started here: the repository starts it when the adapter
        // connects or a trip begins, and it stops itself when idle (battery).
        repository.start()
    }

    override fun onStart() {
        super.onStart()
        // Opening the app is a strong hint the user is about to drive: reconnect now
        // instead of waiting out a long retry delay.
        repository.onAppForeground()
    }

    override fun onStop() {
        super.onStop()
        repository.onAppBackground()
    }

    /** Returns true when a permission request was launched. */
    private fun requestNeededPermissions(): Boolean {
        val permissions = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                permissions.add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                permissions.add(Manifest.permission.BLUETOOTH_SCAN)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                permissions.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            permissions.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            permissions.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }

        if (permissions.isNotEmpty()) {
            permissionLauncher.launch(permissions.toTypedArray())
            return true
        }
        return false
    }

    override fun onDestroy() {
        super.onDestroy()
        // We do not stop the repository prematurely if background logging is active
    }

    companion object {
        const val EXTRA_DEBUG_SCREEN = "debug_screen"
        const val EXTRA_DEBUG_HUB = "debug_hub"
        const val EXTRA_DEBUG_TRIP_ID = "debug_trip_id"
        const val EXTRA_DEBUG_DASH_TAB = "debug_dash_tab"
        const val EXTRA_DEBUG_DIAL_DEMO = "debug_dial_demo"
        const val EXTRA_DEBUG_SPEED = "debug_speed"
        const val EXTRA_OPEN_FILLUP_SUGGESTION = "open_fillup_suggestion"
        const val EXTRA_OPEN_SHELL_RECEIPTS = "open_shell_receipts"
        const val EXTRA_OPEN_TRIPS = "open_trips"
    }
}
