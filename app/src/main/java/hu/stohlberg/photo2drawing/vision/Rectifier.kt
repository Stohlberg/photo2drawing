package hu.stohlberg.photo2drawing.vision

import hu.stohlberg.photo2drawing.model.Pt
import hu.stohlberg.photo2drawing.model.ReferenceType
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** A top-down view of the reference plane, with a uniform scale of [pxPerMm]. */
class Rectified(
    val image: Mat,
    /** 255 where the image has real photo content, 0 where the warp left it empty. */
    val valid: Mat,
    val pxPerMm: Double,
    /** Reference corners in rectified pixels, clockwise from top-left. */
    val referenceCorners: List<Pt>,
) {
    fun release() {
        image.release(); valid.release()
    }
}

object Rectifier {

    /**
     * Warps the photo so the reference becomes an exact rectangle of its real size.
     * Everything lying in the same plane as the reference is then measurable in millimetres.
     */
    fun rectify(bgr: Mat, corners: List<Pt>, reference: ReferenceType, maxOutPx: Int = 3200): Rectified {
        val side01 = hypot(corners[1].x - corners[0].x, corners[1].y - corners[0].y)
        val side12 = hypot(corners[2].x - corners[1].x, corners[2].y - corners[1].y)
        val side23 = hypot(corners[3].x - corners[2].x, corners[3].y - corners[2].y)
        val side30 = hypot(corners[0].x - corners[3].x, corners[0].y - corners[3].y)
        val firstIsLong = side01 + side23 >= side12 + side30
        val wMm = if (firstIsLong) reference.longMm else reference.shortMm
        val hMm = if (firstIsLong) reference.shortMm else reference.longMm

        // Keep about the photo's own resolution at the reference.
        val longPx = if (firstIsLong) (side01 + side23) / 2 else (side12 + side30) / 2
        var ppm = longPx / reference.longMm

        // Content further than this from the reference is cut off: perspective stretches it
        // without bound towards the horizon, and the part always lies next to the reference.
        val reachMm = if (reference == ReferenceType.CARD) 200.0 else 450.0

        val src = MatOfPoint2f(*corners.map { Point(it.x, it.y) }.toTypedArray())
        fun homography(scale: Double, offX: Double, offY: Double): Mat {
            val dst = MatOfPoint2f(
                Point(offX, offY),
                Point(offX + wMm * scale, offY),
                Point(offX + wMm * scale, offY + hMm * scale),
                Point(offX, offY + hMm * scale),
            )
            return Imgproc.getPerspectiveTransform(src, dst)
        }

        // Where do the photo's borders land (in mm, relative to the reference's top-left)?
        val unit = homography(1.0, 0.0, 0.0)
        val photoCorners = MatOfPoint2f(
            Point(0.0, 0.0), Point(bgr.cols().toDouble(), 0.0),
            Point(bgr.cols().toDouble(), bgr.rows().toDouble()), Point(0.0, bgr.rows().toDouble()),
        )
        val mapped = MatOfPoint2f()
        Core.perspectiveTransform(photoCorners, mapped, unit)
        val pts = mapped.toArray()
        val cx = wMm / 2
        val cy = hMm / 2
        val minX = max(pts.minOf { it.x }, cx - reachMm)
        val maxX = min(pts.maxOf { it.x }, cx + reachMm)
        val minY = max(pts.minOf { it.y }, cy - reachMm)
        val maxY = min(pts.maxOf { it.y }, cy + reachMm)
        val spanMm = max(maxX - minX, maxY - minY)
        if (spanMm * ppm > maxOutPx) ppm = maxOutPx / spanMm

        val outW = ceil((maxX - minX) * ppm).toInt().coerceAtLeast(16)
        val outH = ceil((maxY - minY) * ppm).toInt().coerceAtLeast(16)
        val offX = -floor(minX * ppm)
        val offY = -floor(minY * ppm)
        val h = homography(ppm, offX, offY)

        val out = Mat()
        Imgproc.warpPerspective(bgr, out, h, Size(outW.toDouble(), outH.toDouble()), Imgproc.INTER_LINEAR,
            Core.BORDER_CONSTANT, Scalar(0.0, 0.0, 0.0))
        val ones = Mat(bgr.rows(), bgr.cols(), CvType.CV_8UC1, Scalar(255.0))
        val valid = Mat()
        Imgproc.warpPerspective(ones, valid, h, Size(outW.toDouble(), outH.toDouble()), Imgproc.INTER_NEAREST,
            Core.BORDER_CONSTANT, Scalar(0.0))
        ones.release()
        // Trim the soft edge of the valid area so its border never counts as an object edge.
        Imgproc.erode(valid, valid, Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(5.0, 5.0)))
        // Paint the empty corners in the photo's average colour, so they don't show as black bars.
        val empty = Mat()
        Core.compare(valid, Scalar(0.0), empty, Core.CMP_EQ)
        out.setTo(Core.mean(out, valid), empty)
        empty.release()

        val refCorners = listOf(
            Pt(offX, offY), Pt(offX + wMm * ppm, offY),
            Pt(offX + wMm * ppm, offY + hMm * ppm), Pt(offX, offY + hMm * ppm),
        )
        unit.release(); h.release(); src.release(); mapped.release(); photoCorners.release()
        return Rectified(out, valid, ppm, refCorners)
    }
}
