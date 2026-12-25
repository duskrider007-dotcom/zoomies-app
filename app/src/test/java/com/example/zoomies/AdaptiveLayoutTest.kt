package com.example.zoomies

import com.example.zoomies.ui.components.isLandscapeCompact
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveLayoutTest {

    @Test
    fun phoneLandscapeIsCompact() {
        assertTrue(isLandscapeCompact(widthDp = 891, heightDp = 411))
        assertTrue(isLandscapeCompact(widthDp = 915, heightDp = 412))
        assertTrue(isLandscapeCompact(widthDp = 800, heightDp = 360))
    }

    @Test
    fun phonePortraitIsNotCompact() {
        assertFalse(isLandscapeCompact(widthDp = 411, heightDp = 891))
        assertFalse(isLandscapeCompact(widthDp = 360, heightDp = 780))
    }

    @Test
    fun thresholdIsStrictlyBelow600DpOfHeight() {
        assertTrue(isLandscapeCompact(widthDp = 900, heightDp = 599))
        assertFalse(isLandscapeCompact(widthDp = 900, heightDp = 600))
        assertFalse(isLandscapeCompact(widthDp = 900, heightDp = 720))
    }

    @Test
    fun squareWindowsAreNotCompact() {
        assertFalse(isLandscapeCompact(widthDp = 600, heightDp = 600))
        assertFalse(isLandscapeCompact(widthDp = 500, heightDp = 500))
    }

    @Test
    fun widerButTallWindowsKeepTheRegularLayout() {
        // Tablets in landscape have plenty of height and should keep the roomy layout.
        assertFalse(isLandscapeCompact(widthDp = 1280, heightDp = 800))
    }
}
