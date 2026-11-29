package hu.stohlberg.photo2drawing.vision

import org.junit.Assert.assertEquals
import org.junit.Test

class HeightCorrectionTest {

    @Test
    fun partAtAxisHeightIsScaledBack() {
        // A Ø32 part lying on its side: its outline is 16 mm above the table. Seen from 320 mm,
        // it looks 320 / (320 − 16) larger.
        val apparent = 32.0 * 320.0 / (320.0 - 16.0)
        val k = VisionPipeline.heightFactor(apparent, 320.0)
        assertEquals(32.0, apparent * k, 1e-9)
    }

    @Test
    fun cameraDistanceFromCardSize() {
        // 26 mm (35 mm equivalent) lens, 4000 × 3000 photo, card 800 px long.
        val d = VisionPipeline.cameraDistance(800.0, 85.6, 26.0, 5000.0)
        assertEquals(321.5, d, 0.5)
    }
}
