package com.example.zoomies.car

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Exact rects for the two measured host layouts, plus a containment/overlap sweep. */
class CarGaugeLayoutTest {

    private fun intersects(a: CarArea, b: CarArea): Boolean =
        a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    @Test
    fun fullScreenHeaderModeExactRects() {
        // Measured full screen: area [12, 88, 788, 388]; button occupies 724..788 x 12..76.
        val layout = layoutCarCoach(CarArea(12, 88, 788, 388))
        assertEquals(CarArea(12, 12, 788, 159), layout.cue)
        assertEquals(700, layout.headlineRight)
        assertEquals(CarArea(12, 171, 788, 297), layout.speedBar)
        assertEquals(
            listOf(
                CarArea(12, 309, 264, 388),
                CarArea(274, 309, 526, 388),
                CarArea(536, 309, 788, 388)
            ),
            layout.cells
        )
        val button = CarArea(724, 12, 788, 76)
        // The panel itself runs under the button (the host draws it on top); the headline
        // bound is what keeps text clear, and everything below the band stays clear.
        assertTrue(layout.headlineRight <= button.left)
        assertFalse(intersects(layout.speedBar!!, button))
        layout.cells.forEach { assertFalse(intersects(it, button)) }
    }

    @Test
    fun splitDashExactRects() {
        // Measured split dash: area [336, 34, 778, 376]; nothing outside it is drawable.
        val layout = layoutCarCoach(CarArea(336, 34, 778, 376))
        assertEquals(CarArea(336, 34, 778, 167), layout.cue)
        assertEquals(778, layout.headlineRight)
        assertEquals(CarArea(336, 179, 778, 293), layout.speedBar)
        assertEquals(
            listOf(
                CarArea(336, 305, 477, 376),
                CarArea(487, 305, 628, 376),
                CarArea(638, 305, 778, 376)
            ),
            layout.cells
        )
    }

    @Test
    fun narrowAreaKeepsTheSameOrder() {
        val layout = layoutCarCoach(CarArea(0, 0, 300, 400))
        assertEquals(CarArea(0, 0, 300, 157), layout.cue)
        assertEquals(CarArea(0, 169, 300, 304), layout.speedBar)
        assertEquals(
            listOf(
                CarArea(0, 316, 94, 400),
                CarArea(104, 316, 197, 400),
                CarArea(207, 316, 300, 400)
            ),
            layout.cells
        )
    }

    @Test
    fun smallerThan160GetsCueOnly() {
        val area = CarArea(10, 10, 110, 110)
        val layout = layoutCarCoach(area)
        assertEquals(area, layout.cue)
        assertEquals(area.right, layout.headlineRight)
        assertNull(layout.speedBar)
        assertTrue(layout.cells.isEmpty())
    }

    @Test
    fun sweepKeepsRectsPositiveDisjointAndContained() {
        val origins = listOf(0 to 0, 0 to 88, 8 to 88, 50 to 20, 200 to 100)
        for ((originLeft, originTop) in origins) {
            for (width in 160..1000 step 20) {
                for (height in 160..1000 step 20) {
                    val area = CarArea(originLeft, originTop, originLeft + width, originTop + height)
                    val layout = layoutCarCoach(area)
                    val headerMode = area.top >= 64 && area.width >= 2 * area.height
                    val rects = listOf(layout.cue) + listOfNotNull(layout.speedBar) + layout.cells

                    for (rect in rects) {
                        if (rect.isEmpty) {
                            fail("empty rect $rect for area $area")
                        }
                        assertTrue("left outside $rect in $area", rect.left >= area.left)
                        assertTrue("right outside $rect in $area", rect.right <= area.right)
                        assertTrue("bottom outside $rect in $area", rect.bottom <= area.bottom)
                        if (rect.top < area.top) {
                            // Only the cue panel in header mode may leave the area, into the band.
                            assertTrue("header mode expected for $rect in $area", headerMode)
                            assertEquals("cue is the only header rect", layout.cue, rect)
                            assertTrue("band top $rect in $area", rect.top >= 12)
                        } else {
                            assertTrue("top outside $rect in $area", rect.top >= area.top)
                        }
                    }
                    assertEquals("speed bar for $area", true, layout.speedBar != null)
                    assertEquals("cell count for $area", 3, layout.cells.size)
                    val expectedHeadlineRight = if (headerMode) area.right - 88 else area.right
                    assertEquals("headlineRight for $area", expectedHeadlineRight, layout.headlineRight)

                    for (i in rects.indices) {
                        for (j in i + 1 until rects.size) {
                            assertFalse(
                                "overlap ${rects[i]} vs ${rects[j]} for $area",
                                intersects(rects[i], rects[j])
                            )
                        }
                    }
                }
            }
        }
    }
}
