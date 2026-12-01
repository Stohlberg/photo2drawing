package hu.stohlberg.photo2drawing.vision

import hu.stohlberg.photo2drawing.model.ReferenceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.BeforeClass
import org.junit.Test
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

/**
 * Renders a fake photo — a bank card and a flanged bushing on a grey mat, seen at a slant — and
 * checks that the whole pipeline reads the bushing's real sizes back.
 */
class VisionPipelineTest {

    companion object {
        @BeforeClass
        @JvmStatic
        fun loadOpenCv() {
            nu.pattern.OpenCV.loadLocally()
        }

        const val WORLD_PPM = 8.0 // world canvas pixels per mm
    }

    private fun mm(v: Double) = v * WORLD_PPM

    /** Part outline segments: (length, diameter) from left to right. */
    private fun renderScene(sections: List<Pair<Double, Double>>, tilt: Double, custom: ((Mat) -> Unit)? = null): Mat {
        val world = Mat(mm(300.0).toInt(), mm(400.0).toInt(), CvType.CV_8UC3, Scalar(74.0, 108.0, 52.0)) // green cutting mat
        val noise = Mat(world.size(), CvType.CV_8UC3)
        Core.randn(noise, 0.0, 5.0)
        Core.add(world, noise, world)

        // Card with 3 mm rounded corners at (40, 170) mm.
        drawRoundedRect(world, 40.0, 170.0, 85.6, 53.98, 3.0, Scalar(170.0, 100.0, 40.0))
        Imgproc.rectangle(world, Point(mm(48.0), mm(180.0)), Point(mm(60.0), mm(189.0)), Scalar(90.0, 190.0, 220.0), -1)

        custom?.invoke(world)
        // The part, axis horizontal at y = 120 mm, starting at x = 200 mm. Metallic shading.
        var x = 200.0
        val axisY = 120.0
        for ((len, d) in sections) {
            val top = mm(axisY - d / 2).toInt()
            val bottom = mm(axisY + d / 2).toInt()
            for (row in top until bottom) {
                val rel = (row - top).toDouble() / (bottom - top)
                val shade = 120.0 + 110.0 * (1.0 - kotlin.math.abs(rel - 0.4) * 1.6).coerceIn(0.0, 1.0)
                Imgproc.line(world, Point(mm(x), row.toDouble()), Point(mm(x + len) - 1, row.toDouble()),
                    Scalar(shade, shade, shade + 6), 1)
            }
            x += len
        }
        noise.release()

        // Camera: slanted view of the world plane.
        val w = world.cols().toDouble()
        val h = world.rows().toDouble()
        val src = MatOfPoint2f(Point(0.0, 0.0), Point(w, 0.0), Point(w, h), Point(0.0, h))
        val outW = 3000.0
        val outH = 2250.0
        val dst = MatOfPoint2f(
            Point(outW * tilt, outH * 0.04), Point(outW * (1 - tilt), outH * 0.0),
            Point(outW, outH), Point(0.0, outH * 0.97),
        )
        val hm = Imgproc.getPerspectiveTransform(src, dst)
        val photo = Mat()
        Imgproc.warpPerspective(world, photo, hm, Size(outW, outH), Imgproc.INTER_LINEAR, Core.BORDER_REPLICATE)
        Imgproc.GaussianBlur(photo, photo, Size(3.0, 3.0), 0.0)
        world.release()
        return photo
    }

    /** A flat-ended bend (annular sector): centre-line radius [r], width [w], image angles in degrees. */
    private fun drawBend(img: Mat, cxMm: Double, cyMm: Double, r: Double, w: Double, fromDeg: Double, toDeg: Double, colour: Scalar) {
        val pts = ArrayList<Point>()
        val n = 180
        for (i in 0..n) {
            val a = Math.toRadians(fromDeg + (toDeg - fromDeg) * i / n)
            pts += Point(mm(cxMm + (r + w / 2) * Math.cos(a)), mm(cyMm + (r + w / 2) * Math.sin(a)))
        }
        for (i in n downTo 0) {
            val a = Math.toRadians(fromDeg + (toDeg - fromDeg) * i / n)
            pts += Point(mm(cxMm + (r - w / 2) * Math.cos(a)), mm(cyMm + (r - w / 2) * Math.sin(a)))
        }
        Imgproc.fillPoly(img, listOf(org.opencv.core.MatOfPoint(*pts.toTypedArray())), colour)
    }

    /** Writes the intermediate images when P2D_DEBUG_DIR is set, for looking at failures. */
    private fun dump(name: String, photo: Mat, a: Analysis) {
        val dir = System.getenv("P2D_DEBUG_DIR") ?: return
        java.io.File(dir).mkdirs()
        org.opencv.imgcodecs.Imgcodecs.imwrite("$dir/$name-photo.jpg", photo)
        a.rectified?.let { org.opencv.imgcodecs.Imgcodecs.imwrite("$dir/$name-rect.jpg", it.image) }
        a.silhouette?.let { s ->
            val m = Mat(s.mask.height, s.mask.width, CvType.CV_8UC1)
            m.put(0, 0, ByteArray(s.mask.data.size) { if (s.mask.data[it]) -1 else 0 })
            org.opencv.imgcodecs.Imgcodecs.imwrite("$dir/$name-mask.png", m)
        }
    }

    private fun drawRoundedRect(img: Mat, xMm: Double, yMm: Double, wMm: Double, hMm: Double, rMm: Double, color: Scalar) {
        val x0 = mm(xMm); val y0 = mm(yMm); val x1 = mm(xMm + wMm); val y1 = mm(yMm + hMm); val r = mm(rMm)
        Imgproc.rectangle(img, Point(x0 + r, y0), Point(x1 - r, y1), color, -1)
        Imgproc.rectangle(img, Point(x0, y0 + r), Point(x1, y1 - r), color, -1)
        for (c in listOf(Point(x0 + r, y0 + r), Point(x1 - r, y0 + r), Point(x1 - r, y1 - r), Point(x0 + r, y1 - r))) {
            Imgproc.circle(img, c, r.toInt(), color, -1)
        }
    }

    @Test
    fun measuresFlangedBushingFromSlantedPhoto() {
        val photo = renderScene(listOf(4.0 to 32.0, 18.0 to 20.0), tilt = 0.08)
        val result = VisionPipeline.analyze(photo, ReferenceType.CARD)
        dump("bushing", photo, result)
        assertNotNull("reference found", result.referenceCorners)
        val profile = result.profile
        assertNotNull("profile measured: ${result.notes}", profile)
        profile!!
        val s = profile.segments
        println("bushing asymmetry: ${profile.asymmetry} sweep=${result.sweep}")
        assertEquals("sections: $s", 2, s.size)
        assertEquals("$s", 4.0, s[0].lengthMm, 0.5)
        assertEquals("$s", 32.0, s[0].dStartMm, 0.5)
        assertEquals("$s", 18.0, s[1].lengthMm, 0.5)
        assertEquals("$s", 20.0, s[1].dStartMm, 0.5)
        result.release()
        photo.release()
    }

    @Test
    fun measuresThreeStepShaft() {
        val photo = renderScene(listOf(10.0 to 12.0, 25.0 to 16.0, 8.0 to 10.0), tilt = 0.05)
        val result = VisionPipeline.analyze(photo, ReferenceType.CARD)
        dump("shaft", photo, result)
        println("shaft asymmetry: ${result.profile!!.asymmetry}")
        val s = result.profile!!.segments
        assertEquals("sections: $s", 3, s.size)
        assertEquals("$s", 10.0, s[0].lengthMm, 0.5)
        assertEquals("$s", 12.0, s[0].dStartMm, 0.5)
        assertEquals("$s", 25.0, s[1].lengthMm, 0.5)
        assertEquals("$s", 16.0, s[1].dStartMm, 0.5)
        assertEquals("$s", 8.0, s[2].lengthMm, 0.5)
        assertEquals("$s", 10.0, s[2].dStartMm, 0.5)
        result.release()
        photo.release()
    }

    @Test
    fun cardIsFoundAndCornersAreAccurate() {
        val photo = renderScene(listOf(20.0 to 20.0), tilt = 0.1)
        val corners = ReferenceDetector.detect(photo, ReferenceType.CARD)
        assertNotNull(corners)
        val rect = Rectifier.rectify(photo, corners!!, ReferenceType.CARD)
        // The rectified card must come out 85.6 × 53.98 mm: check via its corners.
        val c = rect.referenceCorners
        assertEquals(85.6, (c[1].x - c[0].x) / rect.pxPerMm, 0.01)
        assertEquals(53.98, (c[3].y - c[0].y) / rect.pxPerMm, 0.01)
        rect.release()
        photo.release()
    }

    @Test
    fun curvedElbowIsNotMistakenForATurnedPart() {
        // A quarter-circle tube seen from above (centre-line radius 40 mm, 24 mm wide), yellow.
        val photo = renderScene(emptyList(), tilt = 0.06) { world ->
            drawBend(world, 200.0, 150.0, 40.0, 24.0, 270.0, 360.0, Scalar(40.0, 190.0, 235.0))
        }
        val result = VisionPipeline.analyze(photo, ReferenceType.CARD)
        dump("elbow", photo, result)
        assertNotNull("outline found: ${result.notes}", result.silhouette)
        org.junit.Assert.assertTrue("asymmetry ${result.profile?.asymmetry}, ${result.profile?.segments?.size} sections", result.notTurned)
        val sw = result.sweep
        assertNotNull("bend measured", sw)
        sw!!
        println("plain bend: $sw")
        assertEquals("$sw", 40.0, sw.radiusMm, 0.8)
        assertEquals("$sw", 24.0, sw.tubeDiaMm, 1.0) // the rendered test scene itself comes out ~0.9 mm wide
        assertEquals("$sw", 90.0, sw.angleDeg, 3.0)
        result.release()
        photo.release()
    }

    @Test
    fun flangedBendIsMeasured() {
        // Quarter bend R40 × 24 wide, with a Ø40 × 4 flange across each end.
        val colour = Scalar(40.0, 190.0, 235.0)
        val photo = renderScene(emptyList(), tilt = 0.06) { world ->
            drawBend(world, 200.0, 150.0, 40.0, 24.0, 270.0, 360.0, colour)
            // End at the right (240, 150): the tube leaves downwards, flange below it.
            Imgproc.rectangle(world, Point(mm(220.0), mm(150.0)), Point(mm(260.0), mm(154.0)), colour, -1)
            // End at the top (200, 110): the tube leaves to the left, flange left of it.
            Imgproc.rectangle(world, Point(mm(196.0), mm(90.0)), Point(mm(200.0), mm(130.0)), colour, -1)
        }
        val result = VisionPipeline.analyze(photo, ReferenceType.CARD)
        dump("flanged-bend", photo, result)
        val sw = result.sweep
        assertNotNull("bend measured: ${result.notes}", sw)
        sw!!
        println("flanged bend: $sw")
        assertEquals("$sw", 40.0, sw.radiusMm, 0.8)
        assertEquals("$sw", 24.0, sw.tubeDiaMm, 1.0) // the rendered test scene itself comes out ~0.9 mm wide
        assertEquals("$sw", 90.0, sw.angleDeg, 4.0)
        for (e in listOf(sw.start, sw.end)) {
            assertNotNull("$sw", e)
            org.junit.Assert.assertTrue("$sw", e!!.isFlange)
            assertEquals("$sw", 40.0, e.widthMm, 1.0)
            assertEquals("$sw", 4.0, e.lengthMm, 0.8)
        }
        result.release()
        photo.release()
    }

    @Test
    fun turnedPartsAreRecognisedAsTurned() {
        val photo = renderScene(listOf(4.0 to 32.0, 18.0 to 20.0), tilt = 0.08)
        val result = VisionPipeline.analyze(photo, ReferenceType.CARD)
        org.junit.Assert.assertFalse(result.notTurned)
        result.release()
        photo.release()
    }

    @Test
    fun brushStrokesEraseAndAddToTheOutline() {
        val photo = renderScene(listOf(10.0 to 12.0, 25.0 to 16.0, 8.0 to 10.0), tilt = 0.05)
        val first = VisionPipeline.analyze(photo, ReferenceType.CARD)
        val corners = first.referenceCorners!!
        val ppm = first.rectified!!.pxPerMm
        val outline = first.silhouette!!.outline
        val maxX = outline.maxOf { it.x }
        val minY = outline.minOf { it.y }
        val maxY = outline.maxOf { it.y }
        val axisY = (minY + maxY) / 2
        first.release()

        // Erase the last 8 mm section: a 10 mm wide stroke centred 3 mm inside the right end.
        val eraseX = maxX - 3 * ppm
        val erase = hu.stohlberg.photo2drawing.model.OutlineEdit(false, 5 * ppm,
            listOf(hu.stohlberg.photo2drawing.model.Pt(eraseX, minY - 10), hu.stohlberg.photo2drawing.model.Pt(eraseX, maxY + 10)))
        val erased = VisionPipeline.analyze(photo, ReferenceType.CARD, corners, edits = listOf(erase))
        val s1 = erased.profile!!.segments
        assertEquals("$s1", 2, s1.size)
        assertEquals("$s1", 35.0, s1.sumOf { it.lengthMm }, 0.6)
        erased.release()

        // Add a Ø4 × 10 mm pin on the right end, along the axis.
        val add = hu.stohlberg.photo2drawing.model.OutlineEdit(true, 2 * ppm,
            listOf(hu.stohlberg.photo2drawing.model.Pt(maxX, axisY), hu.stohlberg.photo2drawing.model.Pt(maxX + 8 * ppm, axisY)))
        val added = VisionPipeline.analyze(photo, ReferenceType.CARD, corners, edits = listOf(add))
        val s2 = added.profile!!.segments
        // The original three sections, then the pin (the round brush tip adds a short taper after it).
        org.junit.Assert.assertTrue("$s2", s2.size >= 4)
        assertEquals("$s2", 16.0, s2[1].dStartMm, 0.6)
        assertEquals("$s2", 4.0, s2[3].dStartMm, 0.6)
        org.junit.Assert.assertTrue("$s2", s2[3].lengthMm > 7.0)
        added.release()
        photo.release()
    }
}
