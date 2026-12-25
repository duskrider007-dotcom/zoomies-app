package com.example.zoomies.car

import android.app.Presentation
import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import android.view.View
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/** One frame's geometry and clock, handed to the renderer so drawing stays testable. */
data class CarFrame(
    val width: Int,
    val height: Int,
    val dpi: Int,
    val area: CarArea,
    val nowMs: Long
)

/** Draws one frame. [CarGaugeRenderer] renders the live dashboard behind this. */
fun interface CarFrameRenderer {
    fun draw(canvas: Canvas, frame: CarFrame)

    /** How long the last frame may stay up. Shorter only while something on it is moving. */
    val frameIntervalMs: Long get() = 100L
}

/**
 * Owns the car's background surface: tracks its geometry and areas, and redraws as often as the
 * renderer asks on the main thread while the lifecycle is at least STARTED.
 *
 * Frames go through a virtual display, not `Surface.lockCanvas`. A surface locked directly
 * stays connected to our process even after the process is killed; the restarted app could
 * then never draw again and the last frame, with its old speed, stayed on screen looking
 * live. The system owns the virtual display and lets go of the surface when we die.
 */
class CarSurfaceHost(
    private val carContext: CarContext,
    private val renderer: CarFrameRenderer
) : SurfaceCallback, DefaultLifecycleObserver {

    private val handler = Handler(Looper.getMainLooper())

    private var surfaceWidth = 0
    private var surfaceHeight = 0
    private var surfaceDpi = 0
    private var visibleArea = CarArea.EMPTY
    private var stableArea = CarArea.EMPTY

    private var virtualDisplay: VirtualDisplay? = null
    private var presentation: Presentation? = null
    private var frameView: FrameView? = null
    private var started = false

    private val redraw = object : Runnable {
        override fun run() {
            val view = frameView ?: return
            if (!started) return
            view.invalidate()
            handler.postDelayed(this, renderer.frameIntervalMs)
        }
    }

    init {
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(this)
    }

    // --- SurfaceCallback ---------------------------------------------------

    // Library 1.8 delivers geometry with the surface itself; there is no separate
    // surface-changed callback, so a new size arrives as a new available surface.
    override fun onSurfaceAvailable(container: SurfaceContainer) {
        hideFrames()
        val surface = container.surface ?: return
        if (container.width <= 0 || container.height <= 0 || container.dpi <= 0) return
        surfaceWidth = container.width
        surfaceHeight = container.height
        surfaceDpi = container.dpi
        showFrames(surface)
        requestDrawNow()
    }

    override fun onVisibleAreaChanged(rect: Rect) {
        visibleArea = CarArea(rect.left, rect.top, rect.right, rect.bottom)
        requestDrawNow()
    }

    override fun onStableAreaChanged(rect: Rect) {
        stableArea = CarArea(rect.left, rect.top, rect.right, rect.bottom)
        requestDrawNow()
    }

    override fun onSurfaceDestroyed(container: SurfaceContainer) = hideFrames()

    // --- Lifecycle ---------------------------------------------------------

    override fun onStart(owner: LifecycleOwner) {
        started = true
        requestDrawNow()
    }

    override fun onStop(owner: LifecycleOwner) {
        started = false
        handler.removeCallbacks(redraw)
    }

    override fun onDestroy(owner: LifecycleOwner) {
        started = false
        hideFrames()
    }

    // --- Drawing -----------------------------------------------------------

    private fun showFrames(surface: Surface) {
        try {
            val display = carContext.getSystemService(DisplayManager::class.java).createVirtualDisplay(
                DISPLAY_NAME, surfaceWidth, surfaceHeight, surfaceDpi, surface,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
            )
            virtualDisplay = display
            val view = FrameView(carContext)
            presentation = Presentation(carContext, display.display).apply {
                setContentView(view)
                show()
            }
            frameView = view
        } catch (e: RuntimeException) {
            // The host can take the surface away again while we set up; the next one retries.
            Log.w(TAG, "Showing the gauges on the car surface failed", e)
            hideFrames()
        }
    }

    private fun hideFrames() {
        handler.removeCallbacks(redraw)
        frameView = null
        presentation?.dismiss()
        presentation = null
        virtualDisplay?.release()
        virtualDisplay = null
    }

    /** Redraws at once (area/surface/lifecycle change), then resumes the throttled loop. */
    private fun requestDrawNow() {
        handler.removeCallbacks(redraw)
        handler.post(redraw)
    }

    private inner class FrameView(context: Context) : View(context) {
        override fun onDraw(canvas: Canvas) {
            val area = chooseCarFrameArea(surfaceWidth, surfaceHeight, visibleArea, stableArea)
            renderer.draw(
                canvas,
                CarFrame(surfaceWidth, surfaceHeight, surfaceDpi, area, SystemClock.uptimeMillis())
            )
        }
    }

    private companion object {
        const val TAG = "ZoomiesCarSurface"
        const val DISPLAY_NAME = "ZoomiesCarGauges"
    }
}
