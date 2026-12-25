package com.example.zoomies.car

/**
 * Rects for the car screen: the cue panel on top, the speed bar under it and three live cells in a
 * row at the bottom. [headlineRight] is the x the cue headline must stay left of (the host button's
 * left edge minus its margin in header mode, the panel's right edge otherwise).
 */
data class CarCoachLayout(
    val cue: CarArea,
    val headlineRight: Int,
    val speedBar: CarArea?,
    val cells: List<CarArea>
)

/**
 * Splits [area] into cue (42%), speed bar (36%) and cells (the rest) with 12 px between them and
 * 10 px between cells. Pure integer maths; the remainder from splitting goes to the first cells.
 *
 * Header mode (full screen on the measured host, `area.top >= 64 && width >= 2*height`):
 * the cue panel may start at y=12 because the band left of the host button is free to draw
 * in, and [CarCoachLayout.headlineRight] keeps the headline clear of that button. Every
 * other rect stays inside [area]. Areas under 160x160 get only the cue panel.
 */
fun layoutCarCoach(area: CarArea): CarCoachLayout {
    if (area.width < 160 || area.height < 160) {
        return CarCoachLayout(cue = area, headlineRight = area.right, speedBar = null, cells = emptyList())
    }
    val headerMode = area.top >= 64 && area.width >= 2 * area.height
    val top = if (headerMode) 12 else area.top
    val available = area.bottom - top - 24

    val cue = CarArea(area.left, top, area.right, top + available * 42 / 100)
    val barTop = cue.bottom + 12
    val speedBar = CarArea(area.left, barTop, area.right, barTop + available * 36 / 100)
    return CarCoachLayout(
        cue = cue,
        headlineRight = if (headerMode) area.right - 88 else area.right,
        speedBar = speedBar,
        cells = equalCells(area.left, speedBar.bottom + 12, area.right, area.bottom, count = 3)
    )
}

/** [count] equal cells in one row (10 px gaps) filling the rect; remainder goes to the first cells. */
private fun equalCells(left: Int, top: Int, right: Int, bottom: Int, count: Int): List<CarArea> {
    val gap = 10
    val available = (right - left) - gap * (count - 1)
    val base = available / count
    val remainder = available - base * count
    val cells = mutableListOf<CarArea>()
    var x = left
    for (i in 0 until count) {
        val width = base + if (i < remainder) 1 else 0
        cells.add(CarArea(x, top, x + width, bottom))
        x += width + gap
    }
    return cells
}

/** Where the car screen's horizon lies, as a share of its height: just under the cue. */
fun carHorizon(layout: CarCoachLayout, height: Int): Float =
    ((layout.speedBar?.let { it.top - 4 } ?: (height / 2)) / height.toFloat()).coerceIn(0.30f, 0.60f)
