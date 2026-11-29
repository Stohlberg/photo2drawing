package hu.stohlberg.photo2drawing.vision

import hu.stohlberg.photo2drawing.model.Pt
import hu.stohlberg.photo2drawing.model.ReferenceType
import org.opencv.core.Mat
import org.opencv.core.MatOfInt
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Finds the reference object (a bank card or a paper sheet) in a photo.
 *
 * The card's corners are rounded, so the detector fits a straight line to the middle part of
 * each side and intersects them: the result is the card's "virtual" sharp corners, which is what
 * the nominal 85.6 × 53.98 mm refers to.
 */
object ReferenceDetector {

    /** Corners clockwise from the top-left, in the coordinates of the image that was passed in. */
    fun detect(bgr: Mat, reference: ReferenceType): List<Pt>? {
        val longSide = max(bgr.cols(), bgr.rows())
        val scale = if (longSide > WORK_SIZE) WORK_SIZE.toDouble() / longSide else 1.0
        val small = Mat()
        Imgproc.resize(bgr, small, Size(bgr.cols() * scale, bgr.rows() * scale), 0.0, 0.0, Imgproc.INTER_AREA)

        // Edges are searched in brightness and in each colour channel: a blue card on a green
        // mat can have the same brightness as the mat and only differ in colour.
        Imgproc.GaussianBlur(small, small, Size(5.0, 5.0), 0.0)
        val gray = Mat()
        Imgproc.cvtColor(small, gray, Imgproc.COLOR_BGR2GRAY)
        val channels = ArrayList<Mat>()
        org.opencv.core.Core.split(small, channels)
        channels.add(0, gray)

        val imageArea = small.cols().toDouble() * small.rows()
        val expectedRatio = reference.longMm / reference.shortMm
        val maxAreaShare = if (reference == ReferenceType.CARD) 0.5 else 0.9

        var best: Candidate? = null
        // Several edge thresholds: low contrast cards (white card on white table) need gentle ones.
        for ((lo, hi) in listOf(30.0 to 90.0, 60.0 to 160.0, 15.0 to 45.0)) {
            val edges = Mat.zeros(gray.size(), gray.type())
            val e = Mat()
            for (ch in channels) {
                Imgproc.Canny(ch, e, lo, hi)
                org.opencv.core.Core.bitwise_or(edges, e, edges)
            }
            e.release()
            Imgproc.dilate(edges, edges, Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(3.0, 3.0)))
            val contours = ArrayList<MatOfPoint>()
            Imgproc.findContours(edges, contours, Mat(), Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_NONE)
            for (c in contours) {
                val area = Imgproc.contourArea(c)
                if (area < imageArea * 0.004 || area > imageArea * maxAreaShare) continue
                val cand = quadFromContour(c, area, expectedRatio) ?: continue
                if (best == null || cand.score > best.score) best = cand
            }
            edges.release()
            contours.forEach { it.release() }
        }
        channels.forEach { it.release() }
        small.release()

        val found = best ?: return null
        return orderClockwise(found.corners.map { Pt(it.x / scale, it.y / scale) })
    }

    private class Candidate(val corners: List<Point>, val score: Double)

    private fun quadFromContour(contour: MatOfPoint, area: Double, expectedRatio: Double): Candidate? {
        val c2f = MatOfPoint2f(*contour.toArray())
        val perimeter = Imgproc.arcLength(c2f, true)
        val approx = MatOfPoint2f()
        Imgproc.approxPolyDP(c2f, approx, 0.02 * perimeter, true)
        var corners = approx.toArray().toList()
        if (corners.size != 4) {
            // Rounded corners sometimes produce 5–8 points: fall back to the hull's best quad.
            val hullIdx = MatOfInt()
            Imgproc.convexHull(contour, hullIdx)
            val pts = contour.toArray()
            val hull = MatOfPoint2f(*hullIdx.toArray().map { pts[it] }.toTypedArray())
            val approx2 = MatOfPoint2f()
            Imgproc.approxPolyDP(hull, approx2, 0.03 * perimeter, true)
            corners = approx2.toArray().toList()
            if (corners.size != 4) return null
        }
        if (!Imgproc.isContourConvex(MatOfPoint(*corners.toTypedArray()))) return null

        // How well the contour fills its quad: rejects L-shapes and noisy blobs.
        val quadArea = abs(Imgproc.contourArea(MatOfPoint2f(*corners.toTypedArray())))
        if (quadArea <= 0 || area / quadArea < 0.85) return null

        val a = (dist(corners[0], corners[1]) + dist(corners[2], corners[3])) / 2
        val b = (dist(corners[1], corners[2]) + dist(corners[3], corners[0])) / 2
        if (min(a, b) < 20) return null
        val ratio = max(a, b) / min(a, b)
        val ratioError = abs(ratio - expectedRatio) / expectedRatio
        if (ratioError > 0.2) return null

        val refined = refineCorners(contour.toArray(), corners) ?: corners
        val score = quadArea * (1.0 - ratioError * 3.0) * (area / quadArea)
        return Candidate(refined, score)
    }

    /** Fits a line to the straight middle of each side and intersects neighbours. */
    private fun refineCorners(contour: Array<Point>, corners: List<Point>): List<Point>? {
        val lines = (0 until 4).map { i ->
            val p = corners[i]
            val q = corners[(i + 1) % 4]
            val len = dist(p, q)
            val ux = (q.x - p.x) / len
            val uy = (q.y - p.y) / len
            val near = contour.filter { pt ->
                val t = (pt.x - p.x) * ux + (pt.y - p.y) * uy
                val d = abs(-(pt.x - p.x) * uy + (pt.y - p.y) * ux)
                t > len * 0.15 && t < len * 0.85 && d < max(3.0, len * 0.03)
            }
            if (near.size < 8) return null
            fitLine(near)
        }
        return (0 until 4).map { i ->
            intersect(lines[(i + 3) % 4], lines[i]) ?: return null
        }
    }

    /** Total least squares line: point + unit direction. */
    private fun fitLine(points: List<Point>): DoubleArray {
        val mx = points.sumOf { it.x } / points.size
        val my = points.sumOf { it.y } / points.size
        var sxx = 0.0
        var syy = 0.0
        var sxy = 0.0
        for (p in points) {
            val dx = p.x - mx
            val dy = p.y - my
            sxx += dx * dx; syy += dy * dy; sxy += dx * dy
        }
        val angle = 0.5 * kotlin.math.atan2(2 * sxy, sxx - syy)
        return doubleArrayOf(mx, my, kotlin.math.cos(angle), kotlin.math.sin(angle))
    }

    private fun intersect(l1: DoubleArray, l2: DoubleArray): Point? {
        val (x1, y1, dx1, dy1) = l1
        val (x2, y2, dx2, dy2) = l2
        val den = dx1 * dy2 - dy1 * dx2
        if (abs(den) < 1e-9) return null
        val t = ((x2 - x1) * dy2 - (y2 - y1) * dx2) / den
        return Point(x1 + t * dx1, y1 + t * dy1)
    }

    private operator fun DoubleArray.component4() = this[3]

    private fun dist(a: Point, b: Point) = hypot(a.x - b.x, a.y - b.y)

    /** Orders four points clockwise starting at the one nearest the image's top-left. */
    fun orderClockwise(pts: List<Pt>): List<Pt> {
        val cx = pts.sumOf { it.x } / pts.size
        val cy = pts.sumOf { it.y } / pts.size
        val sorted = pts.sortedBy { kotlin.math.atan2(it.y - cy, it.x - cx) }
        val start = sorted.indices.minBy { sorted[it].x + sorted[it].y }
        return List(4) { sorted[(start + it) % 4] }
    }

    private const val WORK_SIZE = 1400
}
