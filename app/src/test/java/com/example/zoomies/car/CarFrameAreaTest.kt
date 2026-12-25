package com.example.zoomies.car

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The frame-area choice: visible wins, stable is the fallback, then the whole surface —
 * always clipped to the surface, and never an empty or off-surface rectangle.
 */
class CarFrameAreaTest {

    @Test
    fun visibleAreaIsPreferred() {
        assertEquals(
            CarArea(10, 20, 300, 200),
            chooseCarFrameArea(800, 600, CarArea(10, 20, 300, 200), CarArea(0, 0, 800, 600))
        )
    }

    @Test
    fun emptyVisibleAreaFallsBackToStableArea() {
        assertEquals(
            CarArea(5, 5, 400, 300),
            chooseCarFrameArea(800, 600, CarArea.EMPTY, CarArea(5, 5, 400, 300))
        )
    }

    @Test
    fun bothAreasEmptyFallsBackToFullSurface() {
        assertEquals(
            CarArea(0, 0, 800, 600),
            chooseCarFrameArea(800, 600, CarArea.EMPTY, CarArea.EMPTY)
        )
    }

    @Test
    fun areasLargerThanTheSurfaceAreClipped() {
        assertEquals(
            CarArea(0, 0, 800, 600),
            chooseCarFrameArea(800, 600, CarArea(-50, -20, 900, 700), CarArea.EMPTY)
        )
        assertEquals(
            CarArea(700, 500, 800, 600),
            chooseCarFrameArea(800, 600, CarArea.EMPTY, CarArea(700, 500, 900, 700))
        )
    }

    @Test
    fun areaEntirelyOutsideTheSurfaceFallsBack() {
        // Visible is off-surface, so the stable area is used.
        assertEquals(
            CarArea(0, 0, 400, 300),
            chooseCarFrameArea(800, 600, CarArea(900, 700, 1000, 800), CarArea(0, 0, 400, 300))
        )
        // Both are off-surface, so the whole surface is used.
        assertEquals(
            CarArea(0, 0, 800, 600),
            chooseCarFrameArea(
                800, 600,
                CarArea(900, 700, 1000, 800),
                CarArea(-300, -300, -100, -100)
            )
        )
    }
}
