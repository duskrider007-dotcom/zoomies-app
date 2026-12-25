package com.example.zoomies.car

/**
 * A plain-Kotlin rectangle (no `android.graphics.Rect`) so the frame-area choice can be
 * unit-tested on the JVM.
 */
data class CarArea(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val isEmpty: Boolean get() = right <= left || bottom <= top
    val width: Int get() = right - left
    val height: Int get() = bottom - top

    companion object {
        val EMPTY = CarArea(0, 0, 0, 0)
    }
}

/**
 * Picks the area to draw in: the visible area if it intersects the surface, else the stable
 * area, else the whole surface. Every candidate is clipped to the surface; a candidate that
 * ends up empty (including one lying entirely outside) falls through to the next.
 */
fun chooseCarFrameArea(
    surfaceWidth: Int,
    surfaceHeight: Int,
    visibleArea: CarArea,
    stableArea: CarArea
): CarArea {
    if (surfaceWidth <= 0 || surfaceHeight <= 0) return CarArea.EMPTY
    val full = CarArea(0, 0, surfaceWidth, surfaceHeight)
    for (candidate in listOf(visibleArea, stableArea, full)) {
        val clipped = CarArea(
            left = candidate.left.coerceIn(0, surfaceWidth),
            top = candidate.top.coerceIn(0, surfaceHeight),
            right = candidate.right.coerceIn(0, surfaceWidth),
            bottom = candidate.bottom.coerceIn(0, surfaceHeight)
        )
        if (!clipped.isEmpty) return clipped
    }
    return full
}
