package hu.stohlberg.photo2drawing.vision

import hu.stohlberg.photo2drawing.model.Pt
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** The object's silhouette in a working crop of the rectified image. */
class Silhouette(
    val mask: BinaryMask,
    /** Working pixels per millimetre. */
    val pxPerMm: Double,
    /** Factor from working pixels to rectified-image pixels. */
    val toRectified: Double,
    /** Where the working crop's (0, 0) lies in the rectified image. */
    val offset: Pt,
    /** Outline in rectified-image pixels. */
    val outline: List<Pt>,
) {
    fun toRectified(p: Pt) = Pt(offset.x + p.x * toRectified, offset.y + p.y * toRectified)
}

/** A plain boolean image, so the measuring code does not depend on OpenCV. */
class BinaryMask(val width: Int, val height: Int, val data: BooleanArray) {
    operator fun get(x: Int, y: Int) = data[y * width + x]
    val count: Int get() = data.count { it }
}

/**
 * Separates the part from the surface it lies on.
 *
 * The surface is assumed to be fairly even: its colour is estimated from the border of the image
 * and everything clearly different from it belongs to the object. Small gaps from reflections are
 * closed and the outline is filled. The reference card is masked out first. A plain surface that
 * contrasts with the part (a cutting mat, coloured paper) gives the best result.
 *
 * A quick pass over the whole image finds the part; a second pass then measures it in a crop
 * around the part at full resolution.
 */
object ObjectSegmenter {

    fun segment(rect: Rectified, seed: Pt? = null): Silhouette? {
        val whole = Rect(0, 0, rect.image.cols(), rect.image.rows())
        val coarse = run(rect, whole, seed, workSize = 1200) ?: return null
        val bbox = Imgproc.boundingRect(coarse.contour)
        coarse.release()

        // Bounding box back in rectified pixels, plus a margin of plain surface around it.
        val f = coarse.scale
        val margin = max(10.0 * rect.pxPerMm, 0.2 * max(bbox.width, bbox.height) / f)
        val x0 = max(0.0, bbox.x / f - margin).toInt()
        val y0 = max(0.0, bbox.y / f - margin).toInt()
        val x1 = min(rect.image.cols().toDouble(), (bbox.x + bbox.width) / f + margin).toInt()
        val y1 = min(rect.image.rows().toDouble(), (bbox.y + bbox.height) / f + margin).toInt()
        val roi = Rect(x0, y0, x1 - x0, y1 - y0)
        val seedInRoi = seed?.let { Pt(it.x, it.y) }
        val fine = run(rect, roi, seedInRoi, workSize = 1600) ?: return null

        val w = fine.mask.cols()
        val h = fine.mask.rows()
        val bytes = ByteArray(w * h)
        fine.mask.get(0, 0, bytes)
        val data = BooleanArray(w * h) { bytes[it].toInt() != 0 }

        val c2f = MatOfPoint2f(*fine.contour.toArray())
        val simplified = MatOfPoint2f()
        Imgproc.approxPolyDP(c2f, simplified, 0.8, true)
        val offset = Pt(roi.x.toDouble(), roi.y.toDouble())
        val outline = simplified.toArray().map { Pt(offset.x + it.x / fine.scale, offset.y + it.y / fine.scale) }
        val sil = Silhouette(BinaryMask(w, h, data), rect.pxPerMm * fine.scale, 1.0 / fine.scale, offset, outline)
        fine.release()
        return sil
    }

    private class Found(val mask: Mat, val contour: MatOfPoint, val scale: Double) {
        fun release() {
            mask.release(); contour.release()
        }
    }

    /**
     * Segments [roi] of the rectified image at up to [workSize] pixels.
     * [seed] is in rectified pixels.
     */
    private fun run(rect: Rectified, roi: Rect, seed: Pt?, workSize: Int): Found? {
        val longSide = max(roi.width, roi.height)
        val f = if (longSide > workSize) workSize.toDouble() / longSide else 1.0
        val size = Size(max(1, (roi.width * f).roundToInt()).toDouble(), max(1, (roi.height * f).roundToInt()).toDouble())
        val img = Mat()
        Imgproc.resize(rect.image.submat(roi), img, size, 0.0, 0.0, Imgproc.INTER_AREA)
        val usable = Mat()
        Imgproc.resize(rect.valid.submat(roi), usable, size, 0.0, 0.0, Imgproc.INTER_NEAREST)
        val ppm = rect.pxPerMm * f
        fun local(p: Pt) = Point((p.x - roi.x) * f, (p.y - roi.y) * f)

        // Remove the reference, plus a margin for its edge and shadow.
        val ref = MatOfPoint(*rect.referenceCorners.map { local(it) }.toTypedArray())
        val refMask = Mat.zeros(usable.size(), CvType.CV_8UC1)
        Imgproc.fillPoly(refMask, listOf(ref), Scalar(255.0))
        val k = (3.0 * ppm).roundToInt().coerceAtLeast(3) * 2 + 1
        Imgproc.dilate(refMask, refMask, Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(k.toDouble(), k.toDouble())))
        Core.subtract(usable, refMask, usable)

        val blurred = Mat()
        Imgproc.GaussianBlur(img, blurred, Size(5.0, 5.0), 0.0)
        val lab = Mat()
        Imgproc.cvtColor(blurred, lab, Imgproc.COLOR_BGR2Lab)

        val w = lab.cols()
        val h = lab.rows()
        val labBytes = ByteArray(w * h * 3)
        lab.get(0, 0, labBytes)
        val usableBytes = ByteArray(w * h)
        usable.get(0, 0, usableBytes)

        val toRelease = mutableListOf(img, usable, refMask, blurred, lab, ref)
        val bg = estimateBackground(labBytes, usableBytes, w, h) ?: run {
            toRelease.forEach { it.release() }
            return null
        }

        // Colour distance to the surface; lightness counts a little less so soft shadows stay out.
        val dist = Mat(h, w, CvType.CV_8UC1)
        val distBytes = ByteArray(w * h)
        for (i in 0 until w * h) {
            if (usableBytes[i].toInt() == 0) continue
            val l = (labBytes[i * 3].toInt() and 0xFF) - bg[0]
            val a = (labBytes[i * 3 + 1].toInt() and 0xFF) - bg[1]
            val b = (labBytes[i * 3 + 2].toInt() and 0xFF) - bg[2]
            distBytes[i] = sqrt(0.55 * l * l + a * a + b * b).coerceAtMost(255.0).toInt().toByte()
        }
        dist.put(0, 0, distBytes)
        toRelease += dist

        // Otsu splits off only the most different pixels (a bright highlight); metal also has
        // mid-tones closer to the surface, so the cut is lowered towards the noise floor.
        val fg = Mat()
        val otsu = Imgproc.threshold(dist, fg, 0.0, 255.0, Imgproc.THRESH_BINARY or Imgproc.THRESH_OTSU)
        val cut = (otsu * 0.5).coerceIn(MIN_CONTRAST, MAX_CUT)
        Imgproc.threshold(dist, fg, cut, 255.0, Imgproc.THRESH_BINARY)
        toRelease += fg
        refineEdges(dist, fg, cut, ppm)

        // Close small gaps (reflections) without rounding the inner corners at shoulders much.
        val closeK = (0.35 * ppm).roundToInt().coerceAtLeast(1) * 2 + 1
        Imgproc.morphologyEx(fg, fg, Imgproc.MORPH_CLOSE,
            Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(closeK.toDouble(), closeK.toDouble())))
        val openK = (0.25 * ppm).roundToInt().coerceAtLeast(1) * 2 + 1
        Imgproc.morphologyEx(fg, fg, Imgproc.MORPH_OPEN,
            Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(openK.toDouble(), openK.toDouble())))
        Core.bitwise_and(fg, usable, fg)

        val localSeed = seed?.let { val p = local(it); Pt(p.x, p.y) }
        val chosen = pickComponent(fg, localSeed, ppm)
        toRelease.forEach { it.release() }
        chosen ?: return null
        return Found(chosen.first, chosen.second, f)
    }

    /**
     * Moves each edge to where the colour is halfway between the part and the surface.
     *
     * A low global cut-off is needed for dull mid-tones, but around bright areas the lens blur
     * then makes the part look a few pixels too big. Near the outline, each pixel is therefore
     * compared with the average contrast of the part close to it instead.
     */
    private fun refineEdges(dist: Mat, fg: Mat, cut: Double, ppm: Double) {
        val k = (1.5 * ppm).roundToInt().coerceAtLeast(2) * 2 + 1
        val distF = Mat()
        dist.convertTo(distF, CvType.CV_32F)
        val maskF = Mat()
        fg.convertTo(maskF, CvType.CV_32F, 1.0 / 255.0)
        val weighted = Mat()
        Core.multiply(distF, maskF, weighted)
        Imgproc.boxFilter(weighted, weighted, -1, Size(k.toDouble(), k.toDouble()))
        val share = Mat()
        Imgproc.boxFilter(maskF, share, -1, Size(k.toDouble(), k.toDouble()))
        Core.max(share, Scalar(1e-3), share)
        val localObject = Mat()
        Core.divide(weighted, share, localObject)
        // Halfway point (a little below, so dull rims are not eaten), never below the global cut.
        Core.multiply(localObject, Scalar(0.45), localObject)
        Core.max(localObject, Scalar(cut), localObject)
        val refined = Mat()
        Core.compare(distF, localObject, refined, Core.CMP_GT)

        // Only the outline band is re-decided; the inside stays as it was.
        val coreK = (0.8 * ppm).roundToInt().coerceAtLeast(1) * 2 + 1
        val core = Mat()
        Imgproc.erode(fg, core, Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(coreK.toDouble(), coreK.toDouble())))
        Core.bitwise_and(refined, fg, refined)
        Core.bitwise_or(core, refined, fg)
        listOf(distF, maskF, weighted, share, localObject, refined, core).forEach { it.release() }
    }

    /** Median Lab colour of the usable pixels in an outer frame of the image. */
    private fun estimateBackground(lab: ByteArray, usable: ByteArray, w: Int, h: Int): IntArray? {
        val band = (max(w, h) * 0.12).toInt().coerceAtLeast(4)
        val ls = ArrayList<Int>()
        val ass = ArrayList<Int>()
        val bs = ArrayList<Int>()
        val step = max(1, (w + h) / 600)
        for (y in 0 until h step step) for (x in 0 until w step step) {
            val inBand = x < band || y < band || x >= w - band || y >= h - band
            if (!inBand) continue
            val i = y * w + x
            if (usable[i].toInt() == 0) continue
            ls += lab[i * 3].toInt() and 0xFF
            ass += lab[i * 3 + 1].toInt() and 0xFF
            bs += lab[i * 3 + 2].toInt() and 0xFF
        }
        if (ls.size < 50) return null
        return intArrayOf(median(ls), median(ass), median(bs))
    }

    private fun median(v: ArrayList<Int>): Int {
        v.sort(); return v[v.size / 2]
    }

    /**
     * Keeps one blob: the one under the user's tap, or else the largest one that does not run
     * along the image border (which is usually the table edge or a shadow).
     */
    private fun pickComponent(fg: Mat, seed: Pt?, ppm: Double): Pair<Mat, MatOfPoint>? {
        val contours = ArrayList<MatOfPoint>()
        Imgproc.findContours(fg.clone(), contours, Mat(), Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_NONE)
        val minArea = (3.0 * ppm) * (3.0 * ppm)
        val w = fg.cols()
        val h = fg.rows()
        data class C(val c: MatOfPoint, val area: Double, val touches: Boolean)
        val cands = contours.mapNotNull { c ->
            val area = Imgproc.contourArea(c)
            if (area < minArea) return@mapNotNull null
            val r = Imgproc.boundingRect(c)
            val touches = r.x <= 2 || r.y <= 2 || r.x + r.width >= w - 2 || r.y + r.height >= h - 2
            C(c, area, touches)
        }
        if (cands.isEmpty()) return null
        val pick = seed?.let { s ->
            cands.minByOrNull { cand ->
                val d = Imgproc.pointPolygonTest(MatOfPoint2f(*cand.c.toArray()), Point(s.x, s.y), true)
                if (d >= 0) -1e9 else -d // inside the blob wins, else the nearest one
            }
        } ?: (cands.filter { !it.touches }.maxByOrNull { it.area } ?: cands.maxBy { it.area })

        val mask = Mat.zeros(fg.size(), CvType.CV_8UC1)
        // Filled outer contour: holes from reflections or a visible bore end are part of the solid.
        Imgproc.drawContours(mask, listOf(pick.c), 0, Scalar(255.0), -1)
        return mask to pick.c
    }

    private const val MIN_CONTRAST = 12.0
    private const val MAX_CUT = 28.0
}
