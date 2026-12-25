package com.example.zoomies.data.motion

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log

/**
 * Streams the phone accelerometer and gyroscope into a [MotionAverager] while
 * driving, on its own thread so sensor delivery never blocks the polling cycle.
 *
 * A phone without either sensor simply yields null from [take]; motion sensing
 * must never cost the trip or the coach, so no method here throws.
 */
class MotionSensors(context: Context) {

    private val sensorManager =
        context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager

    private val averager = MotionAverager()

    @Volatile private var running = false
    @Volatile private var available = false

    private var handlerThread: HandlerThread? = null
    private var failureLogged = false

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val values = event.values
            if (values.size < 3) return
            when (event.sensor.type) {
                Sensor.TYPE_ACCELEROMETER -> averager.onAccelerometer(values[0], values[1], values[2])
                Sensor.TYPE_GYROSCOPE -> averager.onGyroscope(values[0], values[1], values[2])
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    /** Starts listening. Safe to call again while already running. */
    @Synchronized
    fun start() {
        if (running) return
        try {
            val manager = sensorManager
            val accelerometer = manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            val gyroscope = manager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
            if (manager == null || accelerometer == null || gyroscope == null) {
                logFailureOnce("motion sensors unavailable on this phone")
                return
            }

            val thread = HandlerThread(THREAD_NAME).apply { start() }
            val threadHandler = Handler(thread.looper ?: run {
                thread.quitSafely()
                logFailureOnce("motion sensor thread has no looper")
                return
            })
            handlerThread = thread

            val accelOk = manager.registerListener(
                listener, accelerometer, SAMPLING_PERIOD_US, MAX_REPORT_LATENCY_US, threadHandler
            )
            val gyroOk = accelOk && manager.registerListener(
                listener, gyroscope, SAMPLING_PERIOD_US, MAX_REPORT_LATENCY_US, threadHandler
            )
            if (!accelOk || !gyroOk) {
                manager.unregisterListener(listener)
                stopThreadLocked()
                logFailureOnce("motion sensor registration failed")
                return
            }

            available = true
            running = true
            failureLogged = false
        } catch (e: Exception) {
            runCatching { sensorManager?.unregisterListener(listener) }
            stopThreadLocked()
            available = false
            running = false
            logFailureOnce("motion sensors could not start", e)
        }
    }

    /** Stops listening and drops any averaged data gathered so far. Safe when already stopped. */
    @Synchronized
    fun stop() {
        running = false
        available = false
        try {
            sensorManager?.unregisterListener(listener)
        } catch (e: Exception) {
            Log.w(TAG, "Motion sensor unregister failed", e)
        }
        stopThreadLocked()
        averager.reset()
    }

    /** The averaged sensors since the previous call, or null when not running or a window is unusable. */
    fun take(): MotionFrame? {
        return try {
            if (!running || !available) null else averager.take(SystemClock.elapsedRealtime())
        } catch (e: Exception) {
            null
        }
    }

    private fun stopThreadLocked() {
        val thread = handlerThread
        handlerThread = null
        try {
            thread?.quitSafely()
        } catch (e: Exception) {
            Log.w(TAG, "Motion sensor thread stop failed", e)
        }
    }

    /** Only called from the synchronized [start]; one failure is logged only once until a start succeeds. */
    private fun logFailureOnce(message: String, throwable: Throwable? = null) {
        available = false
        running = false
        if (failureLogged) return
        failureLogged = true
        if (throwable != null) {
            Log.w(TAG, message, throwable)
        } else {
            Log.w(TAG, message)
        }
    }

    private companion object {
        const val TAG = "MotionSensors"
        const val THREAD_NAME = "MotionSensors"
        // 50 Hz. Battery batching is capped at 100 ms so a window is never stale.
        const val SAMPLING_PERIOD_US = 20_000
        const val MAX_REPORT_LATENCY_US = 100_000
    }
}
