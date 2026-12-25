package com.example.zoomies.car

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.ui.graphics.toArgb
import com.example.zoomies.data.coach.DriveSignal
import com.example.zoomies.data.model.UnitSystem
import com.example.zoomies.theme.SignalDanger
import com.example.zoomies.theme.SignalDown
import com.example.zoomies.theme.SignalGood
import com.example.zoomies.theme.SignalUp
import com.example.zoomies.theme.SwitchbackAccent
import com.example.zoomies.theme.SwitchbackBg
import com.example.zoomies.theme.SwitchbackInk
import com.example.zoomies.theme.SwitchbackMuted
import com.example.zoomies.theme.SwitchbackOnAccent
import com.example.zoomies.ui.alive.MotionLevel
import com.example.zoomies.ui.alive.NightRoadPainter
import com.example.zoomies.ui.alive.RoadScene
import com.example.zoomies.ui.alive.WorldAim
import com.example.zoomies.ui.alive.WorldGlow
import com.example.zoomies.ui.alive.WorldMath
import com.example.zoomies.ui.screens.dashboard.DialTone
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.roundToInt

class CarFonts(val bold: Typeface = Typeface.DEFAULT_BOLD, val normal: Typeface = Typeface.DEFAULT)

/**
 * Draws the car screen each frame: one large cue in one of four colours ([DriveSignal]), a speed
 * bar zoomed in on the road's limit, and three live cells, on smoked glass over the same night road
 * as the phone. The glow on the horizon takes the colour of the cue.
 *
 * This screen is for a driver, so the road is never more than [MotionLevel.CALM] here, parked or
 * not, and [stillBackground] stops it altogether. Changes fade in where they stand; the only thing
 * that travels is the marker on the speed bar. Red does not wait for a fade.
 *
 * All Paint/Path/Rect/RectF/Typeface objects are fields reused every frame; only their
 * properties change. Text never goes below 14 px, and sizes are measured on fixed proxy
 * strings so nothing jumps between frames for the same reading.
 */
class CarGaugeRenderer(
    private val input: () -> CarGaugeInput,
    private val demoMode: Boolean = false,
    private val stillBackground: () -> Boolean = { false },
    fonts: CarFonts = CarFonts()
) : CarFrameRenderer {

    private val road = NightRoadPainter()
    private var scene = RoadScene(strength = 0.7f)
    private var roadKmh = 0f
    private var lastSceneMs: Long? = null

    private var cueNow: CoachMessage? = null
    private var cueBefore: CoachMessage? = null
    private var cueChangedMs = 0L

    private var barNow: SpeedBar? = null
    private var barBefore: SpeedBar? = null
    private var barChangedMs = 0L
    private var barFading = false

    override var frameIntervalMs: Long = 100L
        private set

    private val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val shaders = HashMap<CarArea, Shader>()
    private val rims = HashMap<CarArea, Shader>()
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xD92B3035.toInt()
    }
    private val bestPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = SignalUp.toArgb()
    }
    private val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = SwitchbackInk.toArgb()
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val rectF = RectF()
    private val digitBounds = Rect()
    private val symbolPath = Path()
    private val trackClip = Path()
    private val boldTypeface = fonts.bold
    private val normalTypeface = fonts.normal

    // Speed-bar marker smoothing (marker only, never the digits): ~150 ms approach,
    // jumping on the first value or after a gap, like the old dial arc.
    private var smoothedSpeedKmh: Float? = null
    private var lastSpeedFrameMs: Long? = null

    override fun draw(canvas: Canvas, frame: CarFrame) {
        val current = input()
        val dashboard = CarGaugeModel.build(current)
        val layout = layoutCarCoach(frame.area)
        val message = coachMessage(current, dashboard.status)

        drawRoad(canvas, frame, layout, current, dashboard)
        drawCues(canvas, message, layout, frame.nowMs)
        layout.speedBar?.let { drawSpeedBar(canvas, current, dashboard, it, frame.nowMs) }
        val cells = cellGauges(dashboard)
        val stacked = layout.cells.isNotEmpty() && layout.cells.all(::unitGoesUnderValue)
        val commonSize = commonCellValueSize(cells, layout.cells, stacked)
        val unitSize = if (stacked) STACKED_UNIT_SIZE else (commonSize * 0.38f).coerceIn(14f, 22f)
        cells.zip(layout.cells).forEach { (gauge, rect) ->
            drawCell(canvas, gauge, rect, commonSize, unitSize, stacked)
        }
    }

    /** The road behind everything: the horizon lies along the lower edge of the cue. */
    private fun drawRoad(canvas: Canvas, frame: CarFrame, layout: CarCoachLayout, current: CarGaugeInput, dashboard: CarDashboard) {
        val fresh = !coachIsStale(current.coach, current.nowMs)
        val aim = WorldAim(
            speedKmh = dashboard.speedKmh ?: 0f,
            gradePercent = if (fresh) current.coach.gradePercent ?: 0f else 0f,
            glow = if (fresh) WorldGlow.forCoach(current.coach, resting = WorldGlow.CALM) else WorldGlow.CALM,
            lights = if (dashboard.status == null) 1f else 0f
        )
        val level = if (stillBackground()) MotionLevel.STILL else MotionLevel.CALM
        val dtS = lastSceneMs?.let { (frame.nowMs - it) / 1000f } ?: 0f
        lastSceneMs = frame.nowMs
        val (next, kmh) = WorldMath.advance(scene, aim, level, roadKmh, dtS)
        scene = next
        roadKmh = kmh
        road.draw(canvas, frame.width, frame.height, carHorizon(layout, frame.height), scene)
        frameIntervalMs = when {
            level == MotionLevel.STILL -> 100L
            kmh > 0.3f -> 60L
            else -> 100L
        }
    }

    /** The old cue fades out where it stands while the new one fades in: nothing travels. */
    private fun drawCues(canvas: Canvas, message: CoachMessage, layout: CarCoachLayout, nowMs: Long) {
        val shown = cueNow
        // Another gear inside the same cue is not a new cue; it just updates.
        if (shown == null || shown.signal != message.signal || shown.headline != message.headline) {
            cueBefore = shown.takeIf { message.signal != DriveSignal.DANGER }
            cueChangedMs = nowMs
        }
        cueNow = message
        val before = cueBefore
        val t = if (before == null) 1f else ((nowMs - cueChangedMs) / CUE_FADE_MS).coerceIn(0f, 1f)
        if (before == null || t >= 1f) {
            cueBefore = null
            drawCue(canvas, message, layout)
            return
        }
        frameIntervalMs = FADE_FRAME_MS
        faded(canvas, layout.cue, 1f - t) { drawCue(canvas, before, layout) }
        faded(canvas, layout.cue, t) { drawCue(canvas, message, layout) }
    }

    private inline fun faded(canvas: Canvas, area: CarArea, alpha: Float, draw: () -> Unit) {
        val saved = canvas.saveLayerAlpha(
            area.left - 4f, area.top - 4f, area.right + 4f, area.bottom + 4f, (alpha * 255).toInt()
        )
        draw()
        canvas.restoreToCount(saved)
    }

    /** Smoked glass lit from the top left; [cover] is how much of the road it hides at the top. */
    private fun drawGlass(canvas: Canvas, rect: CarArea, radius: Float, cover: Float) {
        rectF.set(rect.left.toFloat(), rect.top.toFloat(), rect.right.toFloat(), rect.bottom.toFloat())
        if (shaders.size > 24) { shaders.clear(); rims.clear() }
        glassPaint.shader = shaders.getOrPut(rect) {
            fun smoke(alpha: Float) = ((alpha * 255).toInt() shl 24) or 0x15181B
            LinearGradient(
                rectF.left, rectF.top, rectF.left, rectF.bottom,
                smoke(cover), smoke((cover + 0.14f).coerceAtMost(0.95f)), Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(rectF, radius, radius, glassPaint)
        rimPaint.shader = rims.getOrPut(rect) {
            LinearGradient(
                rectF.left, rectF.top, rectF.right, rectF.bottom,
                intArrayOf(0x5CFFFFFF, 0x16FFFFFF, 0x0DFFFFFF, 0x26FFFFFF), floatArrayOf(0f, 0.35f, 0.75f, 1f), Shader.TileMode.CLAMP
            )
        }
        rimPaint.strokeWidth = 1.5f
        rectF.inset(0.75f, 0.75f)
        canvas.drawRoundRect(rectF, radius, radius, rimPaint)
    }

    /** Economy, rpm and coolant, left to right. */
    private fun cellGauges(dashboard: CarDashboard): List<CarGauge> {
        val byId = dashboard.strips.associateBy { it.id }
        return listOfNotNull(
            byId[CarGaugeId.ECONOMY],
            byId[CarGaugeId.RPM],
            byId[CarGaugeId.COOLANT]
        )
    }

    // --- Cue panel -----------------------------------------------------------

    private fun signalColor(signal: DriveSignal): Int = when (signal) {
        DriveSignal.UP -> SignalUp
        DriveSignal.GOOD -> SignalGood
        DriveSignal.DOWN -> SignalDown
        DriveSignal.DANGER -> SignalDanger
    }.toArgb()

    private fun drawCue(canvas: Canvas, message: CoachMessage, layout: CarCoachLayout) {
        val panel = layout.cue
        if (panel.isEmpty) return
        val signal = message.signal
        val danger = signal == DriveSignal.DANGER
        if (danger) {
            rectF.set(panel.left.toFloat(), panel.top.toFloat(), panel.right.toFloat(), panel.bottom.toFloat())
            badgePaint.color = SignalDanger.toArgb()
            canvas.drawRoundRect(rectF, 20f, 20f, badgePaint)
        } else {
            drawGlass(canvas, panel, 20f, 0.42f)
        }
        if (signal == DriveSignal.UP || signal == DriveSignal.DOWN) {
            // Enough of the colour over the whole panel to be seen without looking at it.
            rectF.set(panel.left + 2f, panel.top + 2f, panel.right - 2f, panel.bottom - 2f)
            badgePaint.color = signalColor(signal)
            badgePaint.alpha = 46
            canvas.drawRoundRect(rectF, 18f, 18f, badgePaint)
            strokePaint.color = signalColor(signal)
            strokePaint.strokeWidth = 4f
            canvas.drawRoundRect(rectF, 18f, 18f, strokePaint)
        }
        if (demoMode) drawDemoMarker(canvas, panel)

        val badge = message.badge
        var textLeft = panel.left + 24f
        if (badge != null && signal != null) {
            val size = min(panel.height - 32, panel.width * 34 / 100).toFloat()
            if (size > 0f) {
                val left = panel.left + 16f
                val top = panel.top + (panel.height - size) / 2f
                rectF.set(left, top, left + size, top + size)
                badgePaint.color = if (danger) SwitchbackInk.toArgb() else signalColor(signal)
                canvas.drawRoundRect(rectF, 18f, 18f, badgePaint)
                val content = if (danger) SignalDanger.toArgb() else SwitchbackOnAccent.toArgb()
                drawBadge(canvas, badge, content, left + size / 2f, top + size / 2f, size)
                textLeft = left + size + 22f
            }
        }
        val headlineColor = when (signal) {
            null -> SOFT_INK
            DriveSignal.GOOD, DriveSignal.DANGER -> SwitchbackInk.toArgb()
            else -> signalColor(signal)
        }
        drawCueText(canvas, message, headlineColor, layout, textLeft)
    }

    /** The gear alone, or with a solid triangle above it (up) or below it (down). */
    private fun drawBadge(canvas: Canvas, badge: CoachBadge, color: Int, centreX: Float, centreY: Float, size: Float) {
        textPaint.typeface = boldTypeface
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.color = color
        if (badge.arrow == CueArrow.NONE) {
            textPaint.textSize = size * 0.80f
            textPaint.getTextBounds("0", 0, 1, digitBounds)
            canvas.drawText(badge.text, centreX, centreY - (digitBounds.top + digitBounds.bottom) / 2f, textPaint)
            textPaint.textAlign = Paint.Align.LEFT
            return
        }
        textPaint.textSize = size * 0.68f
        textPaint.getTextBounds("0", 0, 1, digitBounds)
        val digitHeight = digitBounds.height().toFloat()
        val half = size * 0.23f
        val triangleHeight = size * 0.21f
        val gap = size * 0.08f
        val top = centreY - (digitHeight + gap + triangleHeight) / 2f
        val up = badge.arrow == CueArrow.UP
        val digitTop = if (up) top + triangleHeight + gap else top
        canvas.drawText(badge.text, centreX, digitTop - digitBounds.top, textPaint)
        textPaint.textAlign = Paint.Align.LEFT

        val base = if (up) top + triangleHeight else top + digitHeight + gap
        symbolPath.reset()
        symbolPath.moveTo(centreX - half, base)
        symbolPath.lineTo(centreX + half, base)
        symbolPath.lineTo(centreX, if (up) base - triangleHeight else base + triangleHeight)
        symbolPath.close()
        badgePaint.color = color
        canvas.drawPath(symbolPath, badgePaint)
    }

    private fun drawCueText(canvas: Canvas, message: CoachMessage, color: Int, layout: CarCoachLayout, textLeft: Float) {
        val panel = layout.cue
        val headlineWidth = min(layout.headlineRight, panel.right) - 16f - textLeft
        val detailWidth = panel.right - 16f - textLeft
        if (headlineWidth <= 0f) return

        val hasDetail = message.detail.isNotEmpty()
        val detailSize = if (hasDetail) {
            fittedTextSize(message.detail, min(30f, panel.height * 0.20f).coerceAtLeast(18f), detailWidth, bold = false)
        } else {
            0f
        }
        val gap = if (hasDetail) 10f else 0f
        val headlineSize = fittedTextSize(
            message.headline, min(92f, panel.height * if (hasDetail) 0.42f else 0.60f), headlineWidth, bold = true
        )
        val top = panel.top + (panel.height - headlineSize - gap - detailSize) / 2f

        textPaint.typeface = boldTypeface
        textPaint.textSize = headlineSize
        textPaint.color = color
        textPaint.getTextBounds("0", 0, 1, digitBounds)
        canvas.drawText(
            ellipsized(message.headline, headlineWidth), textLeft,
            top + headlineSize / 2f - (digitBounds.top + digitBounds.bottom) / 2f, textPaint
        )
        if (hasDetail) {
            textPaint.typeface = normalTypeface
            textPaint.textSize = detailSize
            textPaint.color = SOFT_INK
            textPaint.getTextBounds("0", 0, 1, digitBounds)
            val centre = top + headlineSize + gap + detailSize / 2f
            canvas.drawText(
                ellipsized(message.detail, detailWidth), textLeft,
                centre - (digitBounds.top + digitBounds.bottom) / 2f, textPaint
            )
        }
    }

    private fun drawDemoMarker(canvas: Canvas, panel: CarArea) {
        // Bottom right corner: clear of the badge, the text pair and the host button.
        textPaint.typeface = boldTypeface
        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.color = SwitchbackAccent.toArgb()
        textPaint.textSize = 14f
        canvas.drawText("DEMO", panel.right - 14f, panel.bottom - 12f, textPaint)
        textPaint.textAlign = Paint.Align.LEFT
    }

    // --- Speed bar -----------------------------------------------------------

    /**
     * The speed in large digits, and beside it a track that reaches 20 km/h either side of the
     * road's limit with the best speeds for the engaged gear in green.
     */
    private fun drawSpeedBar(
        canvas: Canvas, input: CarGaugeInput, dashboard: CarDashboard,
        panel: CarArea, nowMs: Long
    ) {
        if (panel.isEmpty) return
        drawGlass(canvas, panel, 16f, 0.66f)
        val trackLeft = drawSpeed(canvas, dashboard.speed, panel) + 26f
        // The chevrons for speeds off the bar need the room at the end.
        val trackRight = panel.right - 28f

        val speedKmh = dashboard.speedKmh
        val markerKmh = if (speedKmh != null) {
            updateSmoothing(speedKmh, nowMs)
        } else {
            smoothedSpeedKmh = null
            lastSpeedFrameMs = nowMs
            null
        }
        if (trackRight - trackLeft < 60f) return

        val trackHeight = (panel.height * 0.32f).coerceAtLeast(14f)
        val labelSize = min(panel.height * 0.17f, (trackRight - trackLeft) * 0.062f).coerceIn(14f, 22f)
        val signHeight = labelSize + 10f
        val content = MARKER_OVERHANG + trackHeight + LABEL_GAP + signHeight
        val trackTop = panel.top + (panel.height - content) / 2f + MARKER_OVERHANG
        rectF.set(trackLeft, trackTop, trackRight, trackTop + trackHeight)
        canvas.drawRoundRect(rectF, TRACK_RADIUS, TRACK_RADIUS, trackPaint)

        val bar = speedBar(input.coach, input.nowMs)
        if (bar != barNow) {
            barBefore = barNow
            barNow = bar
            barChangedMs = nowMs
            barFading = true
        }
        val imperial = input.unitSystem == UnitSystem.IMPERIAL
        fun drawBar(which: SpeedBar?) {
            if (which == null) return
            drawTrack(canvas, which, trackLeft, trackRight, trackTop, trackHeight)
            drawTrackLabels(
                canvas, which, imperial, trackLeft, trackRight,
                trackTop + trackHeight + LABEL_GAP + signHeight / 2f, labelSize, signHeight
            )
            if (markerKmh != null) drawMarker(canvas, which, markerKmh, trackLeft, trackRight, trackTop, trackHeight)
        }
        val t = ((nowMs - barChangedMs) / BAR_FADE_MS).coerceIn(0f, 1f)
        if (!barFading || t >= 1f) {
            barFading = false
            drawBar(bar)
            return
        }
        frameIntervalMs = FADE_FRAME_MS
        faded(canvas, panel, 1f - t) { drawBar(barBefore) }
        faded(canvas, panel, t) { drawBar(bar) }
    }

    /** The digits with their unit underneath; returns the right edge of a column as wide as "188", so nothing jitters. */
    private fun drawSpeed(canvas: Canvas, gauge: CarGauge, panel: CarArea): Float {
        val left = panel.left + 18f
        val digitSize = (panel.height * 0.58f).coerceIn(14f, 76f)
        val unitSize = (digitSize * 0.28f).coerceAtLeast(14f)
        textPaint.typeface = boldTypeface
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = digitSize
        textPaint.color = SwitchbackInk.toArgb()
        val width = textPaint.measureText("188")
        textPaint.getTextBounds("0", 0, 1, digitBounds)
        val digitHeight = digitBounds.height().toFloat()
        val top = panel.top + (panel.height - digitHeight - 8f - unitSize) / 2f
        canvas.drawText(gauge.reading.readout, left, top - digitBounds.top, textPaint)
        textPaint.typeface = normalTypeface
        textPaint.textSize = unitSize
        textPaint.color = SOFT_MUTED
        canvas.drawText(gauge.reading.unit, left + 2f, top + digitHeight + 8f + unitSize * 0.80f, textPaint)
        return left + width
    }

    private fun drawTrack(canvas: Canvas, bar: SpeedBar, left: Float, right: Float, top: Float, height: Float) {
        fun x(kmh: Int) = left + bar.fraction(kmh.toFloat()) * (right - left)
        val saved = canvas.save()
        rectF.set(left, top, right, top + height)
        trackClip.reset()
        trackClip.addRoundRect(rectF, TRACK_RADIUS, TRACK_RADIUS, Path.Direction.CW)
        canvas.clipPath(trackClip)
        if (bar.bestLowKmh != null && bar.bestHighKmh != null && bar.bestHighKmh > bar.bestLowKmh) {
            rectF.set(x(bar.bestLowKmh), top, x(bar.bestHighKmh), top + height)
            canvas.drawRoundRect(rectF, TRACK_RADIUS, TRACK_RADIUS, bestPaint)
        }
        strokePaint.color = SwitchbackBg.toArgb()
        strokePaint.strokeWidth = 2f
        var tick = (bar.lowKmh / 10 + 1) * 10
        while (tick < bar.highKmh) {
            canvas.drawLine(x(tick), top, x(tick), top + height, strokePaint)
            tick += 10
        }
        canvas.restoreToCount(saved)
    }

    /** The limit under the middle as a small road sign, or as bare text when it is only a guess. */
    private fun drawTrackLabels(
        canvas: Canvas, bar: SpeedBar, imperial: Boolean,
        left: Float, right: Float, centreY: Float, size: Float, signHeight: Float
    ) {
        fun text(kmh: Int): String = (if (imperial) (kmh * 0.621371f).roundToInt() else kmh).toString()
        fun x(kmh: Int) = left + bar.fraction(kmh.toFloat()) * (right - left)
        // Most important first: the limit, the ends of the green, the ends of the track.
        val speeds = listOfNotNull(bar.limitKmh, bar.bestLowKmh, bar.bestHighKmh, bar.lowKmh, bar.highKmh)
        val ends = speeds.size - 2
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = size
        textPaint.typeface = boldTypeface
        val widths = speeds.mapIndexed { i, kmh ->
            textPaint.measureText(text(kmh)) + if (i == 0 && bar.posted) signHeight * 0.40f else 0f
        }
        val centres = placeLabels(speeds.map(::x), widths, left, right, gap = 4f)
        textPaint.getTextBounds("0", 0, 1, digitBounds)
        val baseline = centreY - (digitBounds.top + digitBounds.bottom) / 2f
        for (i in speeds.indices) {
            val centre = centres[i] ?: continue
            val sign = i == 0 && bar.posted
            if (sign) {
                rectF.set(centre - widths[i] / 2f, centreY - signHeight / 2f, centre + widths[i] / 2f, centreY + signHeight / 2f)
                canvas.drawRoundRect(rectF, 5f, 5f, inkPaint)
            }
            textPaint.typeface = if (i < ends) boldTypeface else normalTypeface
            textPaint.color = when {
                sign -> SwitchbackOnAccent.toArgb()
                i == 0 -> SwitchbackInk.toArgb()
                i < ends -> SignalUp.toArgb()
                else -> SOFT_MUTED
            }
            canvas.drawText(text(speeds[i]), centre, baseline, textPaint)
        }
        textPaint.textAlign = Paint.Align.LEFT
    }

    /** A white bar at the current speed; off the end of the track it becomes a chevron pointing that way. */
    private fun drawMarker(
        canvas: Canvas, bar: SpeedBar, kmh: Float, left: Float, right: Float, top: Float, height: Float
    ) {
        val side = bar.side(kmh)
        val x = left + bar.fraction(kmh) * (right - left)
        strokePaint.color = SwitchbackBg.toArgb()
        strokePaint.strokeWidth = 6f
        if (side != 0) {
            val base = x - side * 6f
            symbolPath.reset()
            symbolPath.moveTo(base, top - MARKER_OVERHANG)
            symbolPath.lineTo(base + side * 24f, top + height / 2f)
            symbolPath.lineTo(base, top + height + MARKER_OVERHANG)
            symbolPath.close()
            canvas.drawPath(symbolPath, strokePaint)
            canvas.drawPath(symbolPath, inkPaint)
            return
        }
        rectF.set(x - 4.5f, top - MARKER_OVERHANG, x + 4.5f, top + height + MARKER_OVERHANG)
        canvas.drawRoundRect(rectF, 4.5f, 4.5f, strokePaint)
        canvas.drawRoundRect(rectF, 4.5f, 4.5f, inkPaint)
    }

    /** Exponential approach to the target (≈150 ms time constant); jumps on first value or a >1 s gap. */
    private fun updateSmoothing(targetKmh: Float, nowMs: Long): Float {
        val previous = smoothedSpeedKmh
        val last = lastSpeedFrameMs
        val next = when {
            previous == null || last == null || nowMs - last > 1_000L || nowMs < last -> targetKmh
            else -> {
                val dt = (nowMs - last).toFloat()
                val alpha = (1.0 - exp(-dt / 150.0)).toFloat()
                previous + (targetKmh - previous) * alpha
            }
        }
        smoothedSpeedKmh = next
        lastSpeedFrameMs = nowMs
        return next
    }

    // --- Cells ---------------------------------------------------------------

    /** Narrow, tall cells (split screen) put the unit under the value so the digits stay large. */
    private fun unitGoesUnderValue(rect: CarArea): Boolean =
        rect.width < 140 && cellMiddleHeight(rect) >= 50f

    /**
     * One value size for all the cells: the smallest per-cell candidate, where a candidate
     * fills the middle area under the label and never lets the widest fixed string (plus
     * its unit) exceed the inner width, so the size does not jitter as digits change.
     */
    private fun commonCellValueSize(cells: List<CarGauge>, rects: List<CarArea>, stacked: Boolean): Float {
        var common = Float.POSITIVE_INFINITY
        cells.zip(rects).forEach { (gauge, rect) ->
            val candidate = cellValueCandidate(gauge, rect, stacked)
            if (candidate < common) common = candidate
        }
        return if (common.isFinite()) common.coerceAtLeast(14f) else 14f
    }

    private fun cellValueCandidate(gauge: CarGauge, rect: CarArea, stacked: Boolean): Float {
        val innerWidth = (rect.width - 24).toFloat().coerceAtLeast(0f)
        val middleHeight = cellMiddleHeight(rect) - if (stacked) STACKED_UNIT_SIZE + STACKED_UNIT_GAP else 0f
        if (innerWidth <= 0f || middleHeight <= 0f) return 14f

        textPaint.typeface = boldTypeface
        textPaint.textSize = 100f
        textPaint.getTextBounds("0", 0, 1, digitBounds)
        val digitHeightAt100 = digitBounds.height().toFloat()
        var candidate = if (digitHeightAt100 > 0f) middleHeight * 100f / digitHeightAt100 else middleHeight
        candidate = candidate.coerceAtLeast(14f)

        val widest = widestCellReadout(gauge.id)
        textPaint.textSize = candidate
        val readoutWidth = textPaint.measureText(widest)
        val unitSize = (candidate * 0.38f).coerceIn(14f, 22f)
        textPaint.typeface = normalTypeface
        textPaint.textSize = unitSize
        val unitWidth = if (stacked || gauge.reading.unit.isEmpty()) 0f else textPaint.measureText(gauge.reading.unit)
        val total = readoutWidth + if (unitWidth > 0f) 6f + unitWidth else 0f
        if (total > innerWidth && total > 0f) {
            candidate = (candidate * innerWidth / total).coerceAtLeast(14f)
        }
        return candidate
    }

    private fun widestCellReadout(id: CarGaugeId): String = when (id) {
        CarGaugeId.RPM -> "7000"
        CarGaugeId.COOLANT -> "212"
        CarGaugeId.ECONOMY -> "88.8"
        CarGaugeId.SPEED -> "188"
    }

    /** What is left under the label and its 6 px gap, with 8 px above and 12 px below. */
    private fun cellMiddleHeight(rect: CarArea): Float {
        val middleTop = rect.top + 8f + CELL_LABEL_SIZE + 6f
        val middleBottom = rect.bottom - 12f
        return (middleBottom - middleTop).coerceAtLeast(0f)
    }

    private fun drawCell(
        canvas: Canvas, gauge: CarGauge, rect: CarArea,
        valueSize: Float, unitSize: Float, stacked: Boolean
    ) {
        if (rect.isEmpty) return
        drawGlass(canvas, rect, 16f, 0.66f)

        val innerLeft = rect.left + 12f
        val innerRight = rect.right - 12f
        val innerTop = rect.top + 8f
        val innerBottom = rect.bottom - 12f
        val innerWidth = (innerRight - innerLeft).coerceAtLeast(0f)
        if (innerWidth <= 0f || innerBottom <= innerTop) return

        val reading = gauge.reading

        val label = cellLabel(gauge.label)
        val labelSize = fittedTextSize(label, CELL_LABEL_SIZE, innerWidth, bold = true)
        textPaint.typeface = boldTypeface
        textPaint.textSize = labelSize
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = SOFT_MUTED
        canvas.drawText(label, innerLeft, innerTop + labelSize * 0.85f, textPaint)

        val middleTop = innerTop + labelSize + 6f
        val middleHeight = (innerBottom - middleTop).coerceAtLeast(0f)
        if (middleHeight <= 0f) return

        // Value at the common size; shrunk only if this actual string beats the widest proxy.
        textPaint.typeface = boldTypeface
        textPaint.textSize = valueSize
        val unitWidth = if (stacked || reading.unit.isEmpty()) {
            0f
        } else {
            textPaint.typeface = normalTypeface
            textPaint.textSize = unitSize
            val w = textPaint.measureText(reading.unit)
            textPaint.typeface = boldTypeface
            textPaint.textSize = valueSize
            w
        }
        val availableForValue = innerWidth - if (unitWidth > 0f) 6f + unitWidth else 0f
        val actualWidth = textPaint.measureText(reading.readout)
        if (actualWidth > availableForValue && actualWidth > 0f && availableForValue > 0f) {
            textPaint.textSize = (valueSize * availableForValue / actualWidth).coerceAtLeast(14f)
        }
        textPaint.getTextBounds("0", 0, 1, digitBounds)
        val valueHeight = middleHeight - if (stacked) STACKED_UNIT_SIZE + STACKED_UNIT_GAP else 0f
        val baseline = middleTop + valueHeight / 2f - (digitBounds.top + digitBounds.bottom) / 2f
        // White like everything that is fine; only an overheating engine earns the red.
        textPaint.color = when (reading.tone) {
            DialTone.MUTED -> SwitchbackMuted
            DialTone.ALERT -> SignalDanger
            else -> SwitchbackInk
        }.toArgb()
        canvas.drawText(reading.readout, innerLeft, baseline, textPaint)
        if (reading.unit.isNotEmpty()) {
            val valueWidth = textPaint.measureText(reading.readout)
            textPaint.typeface = normalTypeface
            textPaint.textSize = unitSize
            textPaint.color = SOFT_MUTED
            if (stacked) {
                canvas.drawText(ellipsized(reading.unit, innerWidth), innerLeft, innerBottom - 3f, textPaint)
            } else {
                canvas.drawText(reading.unit, innerLeft + valueWidth + 6f, baseline, textPaint)
            }
        }
    }

    // --- Text helpers --------------------------------------------------------

    /** Largest size ≤ [desired] (never below 14 px) at which [text] fits [maxWidth]. */
    private fun fittedTextSize(text: String, desired: Float, maxWidth: Float, bold: Boolean): Float {
        if (text.isEmpty()) return desired
        var size = desired.coerceAtLeast(14f)
        textPaint.typeface = if (bold) boldTypeface else normalTypeface
        textPaint.textSize = size
        val width = textPaint.measureText(text)
        if (width > maxWidth && width > 0f && maxWidth > 0f) {
            // Glyph widths do not scale exactly with the size, so aim a little under the limit.
            size = (size * 0.98f * maxWidth / width).coerceAtLeast(14f)
            textPaint.textSize = size
        }
        return size
    }

    private fun ellipsized(text: String, maxWidth: Float): String {
        if (maxWidth <= 0f) return ""
        if (textPaint.measureText(text) <= maxWidth) return text
        var trimmed = text
        while (trimmed.length > 1 && textPaint.measureText("$trimmed…") > maxWidth) {
            trimmed = trimmed.dropLast(1)
        }
        return "$trimmed…"
    }

    /** "ECONOMY" to "Economy"; RPM stays as it is written. */
    private fun cellLabel(label: String): String = if (label == "RPM") label else label.lowercase().replaceFirstChar(Char::uppercase)

    private companion object {
        const val CUE_FADE_MS = 180f
        const val BAR_FADE_MS = 300f
        const val FADE_FRAME_MS = 33L
        const val TRACK_RADIUS = 7f
        const val MARKER_OVERHANG = 9f
        const val LABEL_GAP = 13f
        const val CELL_LABEL_SIZE = 17f
        const val SOFT_MUTED = 0xFFB4BABF.toInt()
        const val SOFT_INK = 0xFFC9CED3.toInt()
        const val STACKED_UNIT_SIZE = 15f
        const val STACKED_UNIT_GAP = 6f
    }
}
