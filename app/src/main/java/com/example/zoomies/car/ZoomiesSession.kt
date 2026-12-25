package com.example.zoomies.car

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.util.Log
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.core.content.res.ResourcesCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.example.zoomies.R
import com.example.zoomies.data.TelemetryRepository
import com.example.zoomies.data.hypermiling.HypermilingMetrics
import com.example.zoomies.data.model.UnitSystem
import com.example.zoomies.data.obd.ConnectionState
import com.example.zoomies.ui.alive.DrivingMotion
import com.example.zoomies.ui.alive.MotionLevel

/**
 * One Android Auto session. Its first screen is also the car-connect moment the phone app
 * already reacts to, so creating the screen wakes telemetry exactly once; failures are
 * logged, never fatal here. (Car-context is only available from `onCreateScreen` on.)
 *
 * The background surface is drawn by [CarGaugeRenderer] fed from the repository's flows.
 * In debuggable builds only, verbose logging for "ZoomiesCarDemo" swaps in demo input.
 */
class ZoomiesSession : Session() {

    private var surfaceHost: CarSurfaceHost? = null
    private var wokeTelemetry = false
    private var demoActive: Boolean? = null

    override fun onCreateScreen(intent: Intent): Screen {
        val host = surfaceHost ?: createSurfaceHost().also {
            surfaceHost = it
            lifecycle.addObserver(it)
            lifecycle.addObserver(screenActivity)
        }
        wakeTelemetryOnce()
        return GaugeScreen(
            carContext = carContext,
            onReconnect = {
                try {
                    TelemetryRepository.getInstance(carContext.applicationContext).reconnect()
                } catch (e: Exception) {
                    Log.w(TAG, "Reconnecting the adapter from Android Auto failed", e)
                }
            }
        )
    }

    /** Tells telemetry when the car is showing this screen, which is when shift sounds are wanted. */
    private val screenActivity = object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) = setCarScreenActive(true)
        override fun onStop(owner: LifecycleOwner) = setCarScreenActive(false)

        private fun setCarScreenActive(active: Boolean) {
            try {
                TelemetryRepository.getInstance(carContext.applicationContext).carScreenActive = active
            } catch (e: Exception) {
                Log.w(TAG, "Updating the car screen state failed", e)
            }
        }
    }

    private fun createSurfaceHost(): CarSurfaceHost {
        val repository = try {
            TelemetryRepository.getInstance(carContext.applicationContext)
        } catch (e: Exception) {
            Log.w(TAG, "Getting telemetry for the car screen failed", e)
            null
        }
        val demo = isDemoActive()
        val renderer = CarGaugeRenderer(
            input = {
                val unitSystem = repository?.vehicleProfile?.value?.unitSystem ?: UnitSystem.METRIC
                if (demo && repository != null) {
                    demoCarGaugeInput(System.currentTimeMillis(), unitSystem)
                } else if (repository != null) {
                    CarGaugeInput(
                        readings = repository.sensorReadings.value,
                        metrics = repository.hypermilingMetrics.value,
                        coach = repository.coachState.value,
                        unitSystem = unitSystem,
                        connectionState = repository.connectionManager.connectionState.value,
                        hasSavedAdapter = repository.savedAdapter.value != null,
                        nowMs = System.currentTimeMillis()
                    )
                } else {
                    // No repository (startup failure): honest no-data dashboard, never a crash.
                    CarGaugeInput(
                        readings = emptyMap(),
                        metrics = HypermilingMetrics(),
                        unitSystem = UnitSystem.METRIC,
                        connectionState = ConnectionState.DISCONNECTED,
                        hasSavedAdapter = false,
                        nowMs = System.currentTimeMillis()
                    )
                }
            },
            demoMode = demo && repository != null,
            stillBackground = {
                repository != null && DrivingMotion.level(carContext.applicationContext, repository) == MotionLevel.STILL
            },
            fonts = carFonts()
        )
        return CarSurfaceHost(carContext, renderer)
    }

    private fun carFonts(): CarFonts = try {
        CarFonts(
            bold = requireNotNull(ResourcesCompat.getFont(carContext, R.font.barlow_bold)),
            normal = requireNotNull(ResourcesCompat.getFont(carContext, R.font.barlow_medium))
        )
    } catch (e: RuntimeException) {
        Log.w(TAG, "Loading the car screen's font failed", e)
        CarFonts()
    }

    /** Evaluated once per session: debuggable build AND `adb shell setprop log.tag.ZoomiesCarDemo VERBOSE`. */
    private fun isDemoActive(): Boolean {
        demoActive?.let { return it }
        val active = try {
            val appInfo: ApplicationInfo = carContext.applicationContext.packageManager.getApplicationInfo(
                carContext.applicationContext.packageName, 0
            )
            val debuggable = appInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
            debuggable && Log.isLoggable(DEMO_TAG, Log.DEBUG)
        } catch (e: Exception) {
            Log.w(TAG, "Checking for demo mode failed", e)
            false
        }
        demoActive = active
        return active
    }

    private fun wakeTelemetryOnce() {
        if (wokeTelemetry) return
        wokeTelemetry = true
        try {
            TelemetryRepository.getInstance(carContext.applicationContext)
                .onCarConnectionEstablished()
        } catch (e: Exception) {
            Log.w(TAG, "Waking telemetry for the car connection failed", e)
        }
    }

    private companion object {
        const val TAG = "ZoomiesCarSession"
        const val DEMO_TAG = "ZoomiesCarDemo"
    }
}
