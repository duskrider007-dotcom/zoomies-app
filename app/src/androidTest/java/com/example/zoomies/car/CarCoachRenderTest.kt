package com.example.zoomies.car

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.zoomies.data.model.UnitSystem
import java.io.File
import java.io.FileOutputStream
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Renders every demo coach scenario to PNGs for visual review: all scenarios metric on the
 * full-screen area and on the split dash, and two imperial on full screen.
 * A grey disc marks where the host button sits, so headline overlap is visible at a glance.
 * Not run in CI with the unit tests; compile it and run it on a device when the layout changes.
 */
@RunWith(AndroidJUnit4::class)
class CarCoachRenderTest {

    private val fullArea = CarArea(12, 88, 788, 388)
    private val splitArea = CarArea(336, 34, 778, 376)

    @Test
    fun renderAllDemoScenarios() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val outDir = (context.getExternalFilesDir("car-render") ?: context.filesDir).apply { mkdirs() }
        val written = mutableListOf<File>()

        // Full screen, metric: every demo scenario, stamped at its own 5 s slot.
        demoCoachScenarios.forEachIndexed { index, scenario ->
            val nowMs = index * 5_000L
            val file = render(
                input = demoCarGaugeInput(nowMs, UnitSystem.METRIC),
                area = fullArea,
                outDir = outDir,
                name = "%02d_%s_full.png".format(index + 1, scenario.name),
                drawButtonDisc = true
            )
            written.add(file)
        }

        // Split dash: every scenario again, since labels and narrow cells run out of room here first.
        demoCoachScenarios.forEachIndexed { index, scenario ->
            val file = render(
                input = demoCarGaugeInput(index * 5_000L, UnitSystem.METRIC),
                area = splitArea,
                outDir = outDir,
                name = "%02d_%s_split.png".format(index + 1, scenario.name),
                drawButtonDisc = false
            )
            written.add(file)
        }

        // Imperial full screen: two scenarios whose speeds and labels need converting.
        listOf("good-highway", "above-window").forEach { name ->
            val index = demoCoachScenarios.indexOfFirst { it.name == name }
            require(index >= 0) { "demo scenario $name missing" }
            val file = render(
                input = demoCarGaugeInput(index * 5_000L, UnitSystem.IMPERIAL),
                area = fullArea,
                outDir = outDir,
                name = "%02d_%s_full-imperial.png".format(index + 1, name),
                drawButtonDisc = true
            )
            written.add(file)
        }

        assertTrue("no render files written", written.isNotEmpty())
        written.forEach { assertTrue("empty render ${it.name}", it.length() > 0L) }
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply {
            putString("car-render", outDir.absolutePath)
        })
    }

    private fun render(
        input: CarGaugeInput,
        area: CarArea,
        outDir: File,
        name: String,
        drawButtonDisc: Boolean
    ): File {
        val bitmap = Bitmap.createBitmap(800, 480, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val renderer = CarGaugeRenderer(input = { input }, demoMode = true)
        renderer.draw(canvas, CarFrame(width = 800, height = 480, dpi = 160, area = area, nowMs = input.nowMs))
        if (drawButtonDisc) {
            // The host button occupies 724..788 x 12..76 on the real screen.
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = 0xFF808080.toInt()
                alpha = 160
            }
            canvas.drawOval(RectF(724f, 12f, 788f, 76f), paint)
        }
        val file = File(outDir, name)
        FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
        bitmap.recycle()
        return file
    }
}
