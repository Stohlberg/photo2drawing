package hu.stohlberg.photo2drawing.ui

import androidx.compose.ui.geometry.Rect
import hu.stohlberg.photo2drawing.drawing.SweepDrawing
import hu.stohlberg.photo2drawing.model.Dim
import hu.stohlberg.photo2drawing.model.Part
import hu.stohlberg.photo2drawing.model.PartKind
import hu.stohlberg.photo2drawing.model.PhotoInfo
import hu.stohlberg.photo2drawing.model.Pt
import hu.stohlberg.photo2drawing.model.SweepSpec
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot

/** The curved-tube overlay must land on the photographed bend: same centre, radius, start and direction. */
class SweepOverlayTest {

    private fun angleOf(x: Double, y: Double, c: Pt) = ((atan2(y - c.y, x - c.x) + 2 * PI) % (2 * PI))

    private fun check(dir: Int) {
        val center = Pt(500.0, 400.0)
        val ppm = 4.0
        val start = 1.0 // image radians
        val sw = SweepSpec(radius = Dim(40.0), angle = Dim(120.0), tubeDia = Dim(20.0))
        val part = Part("t", kind = PartKind.SWEEP, sweep = sw,
            photo = PhotoInfo("p.jpg", pxPerMm = ppm, sweepCenter = center, sweepStartAngle = start, sweepDir = dir))
        // Identity fit: image pixels = canvas pixels.
        val fit = ImageFit(1f, 0f, 0f, Rect(0f, 0f, 2000f, 2000f))
        val map = sweepPhotoMap(part, fit)!!
        val o = SweepDrawing.outline(sw)
        // Every centre-line point of the bend sits at the bend radius from the centre.
        for (p in o.centerLine.drop(2).dropLast(1)) {
            val q = map(p.first, p.second)
            assertEquals(40.0 * ppm, hypot(q.x - center.x, q.y - center.y), 0.5)
        }
        // The bend starts at the measured start angle and runs the measured way.
        val first = map(o.centerLine[1].first, o.centerLine[1].second)
        assertEquals(start, angleOf(first.x.toDouble(), first.y.toDouble(), center), 1e-3)
        val last = map(o.centerLine[o.centerLine.size - 2].first, o.centerLine[o.centerLine.size - 2].second)
        val expectedEnd = ((start + dir * Math.toRadians(120.0)) + 2 * PI) % (2 * PI)
        assertEquals(expectedEnd, angleOf(last.x.toDouble(), last.y.toDouble(), center), 1e-3)
    }

    @Test fun overlayRunsTowardsIncreasingAngles() = check(+1)
    @Test fun overlayRunsTowardsDecreasingAngles() = check(-1)
}
