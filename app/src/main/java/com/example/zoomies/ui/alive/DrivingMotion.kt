package com.example.zoomies.ui.alive

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.example.zoomies.data.TelemetryRepository
import com.example.zoomies.data.model.ObdPid
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The one answer to "may things move right now?", shared by the phone and the car screen.
 * Kept for the whole process, so closing the app or a page at a red light forgets nothing.
 */
object DrivingMotion {
    private const val PREFS = "zoomies_ui"
    private const val KEY_MOVING = "moving_background"
    private const val FRESH_MS = 6_000L

    private val policy = MotionPolicy()
    private var moving: MutableStateFlow<Boolean>? = null

    /** The "Moving background" switch in Settings. */
    fun movingEnabled(context: Context): StateFlow<Boolean> = flow(context)

    fun setMovingEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_MOVING, enabled).apply()
        flow(context).value = enabled
    }

    @Synchronized
    private fun flow(context: Context): MutableStateFlow<Boolean> = moving
        ?: MutableStateFlow(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_MOVING, true)).also { moving = it }

    @Synchronized
    fun level(context: Context, repository: TelemetryRepository, extraSpeedKmh: Float? = null): MotionLevel {
        val speed = speedKmh(repository)
        // A trip is running but nothing says how fast: assume the car is moving.
        val assumed = speed ?: if (repository.tripRecorder.currentTrip.value != null) MotionPolicy.MOVING_KMH else null
        val fastest = listOfNotNull(assumed, extraSpeedKmh).maxOrNull()
        return policy.level(SystemClock.elapsedRealtime(), fastest, flow(context).value && Motion.systemAllows(context))
    }

    /** The car's speed from the adapter or, failing that, GPS; null when neither is fresh. */
    fun speedKmh(repository: TelemetryRepository): Float? {
        val now = System.currentTimeMillis()
        repository.sensorReadings.value[ObdPid.VEHICLE_SPEED]
            ?.takeIf { now - it.timestamp in 0..FRESH_MS }?.rawValue?.let { return it }
        val fix = repository.gpsTracker.freshFix(FRESH_MS)?.location ?: return null
        return if (fix.hasSpeed() && fix.accuracy <= 25f) fix.speed * 3.6f else null
    }
}

/** [DrivingMotion] as Compose state, checked twice a second. [demoSpeedKmh] is for debug links only. */
@Composable
fun rememberMotionLevel(repository: TelemetryRepository, demoSpeedKmh: Float?): State<MotionLevel> {
    val context = LocalContext.current
    val enabled by remember { DrivingMotion.movingEnabled(context) }.collectAsState()
    val level = remember { mutableStateOf(DrivingMotion.level(context, repository, demoSpeedKmh)) }
    LaunchedEffect(enabled, demoSpeedKmh) {
        while (true) {
            level.value = DrivingMotion.level(context, repository, demoSpeedKmh)
            delay(500)
        }
    }
    return level
}
