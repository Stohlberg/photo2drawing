package hu.stohlberg.photo2drawing.vision

import hu.stohlberg.photo2drawing.model.OutlineEdit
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

    /** Receives intermediate images (name, image) when set; used by diagnostic tests only. */
    @Volatile
    var debugSink: ((String, Mat) -> Unit)? = null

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
        val fine = run(rect, roi, seedInRoi, workSize = 1600, refine = true) ?: return null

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

    /**
     * Applies the user's brush strokes (in full-resolution straightened pixels) to the automatic
     * silhouette and re-reads its outline. Works without a silhouette too: the user can paint the
     * part in by hand when nothing was found.
     */
    fun applyEdits(sil: Silhouette?, rect: Rectified, edits: List<OutlineEdit>): Silhouette? {
        if (edits.isEmpty()) return sil
        val imgW = rect.image.cols().toDouble()
        val imgH = rect.image.rows().toDouble()

        // Canvas: the silhouette's area grown to hold every stroke, at the silhouette's scale.
        val t = sil?.toRectified ?: max(1.0, max(imgW, imgH) / 1600.0)
        var x0 = sil?.offset?.x ?: Double.MAX_VALUE
        var y0 = sil?.offset?.y ?: Double.MAX_VALUE
        var x1 = sil?.let { it.offset.x + it.mask.width * t } ?: -Double.MAX_VALUE
        var y1 = sil?.let { it.offset.y + it.mask.height * t } ?: -Double.MAX_VALUE
        val strokes = if (sil == null) edits.filter { it.add } else edits
        if (strokes.isEmpty()) return null
        for (e in strokes) for (p in e.points) {
            x0 = min(x0, p.x - e.radius); y0 = min(y0, p.y - e.radius)
            x1 = max(x1, p.x + e.radius); y1 = max(y1, p.y + e.radius)
        }
        x0 = x0.coerceAtLeast(0.0); y0 = y0.coerceAtLeast(0.0)
        x1 = x1.coerceAtMost(imgW); y1 = y1.coerceAtMost(imgH)
        val w = kotlin.math.ceil((x1 - x0) / t).toInt().coerceAtLeast(1)
        val h = kotlin.math.ceil((y1 - y0) / t).toInt().coerceAtLeast(1)
        val canvas = Mat.zeros(h, w, CvType.CV_8UC1)
        if (sil != null) {
            val old = Mat(sil.mask.height, sil.mask.width, CvType.CV_8UC1)
            old.put(0, 0, ByteArray(sil.mask.data.size) { if (sil.mask.data[it]) -1 else 0 })
            val dx = ((sil.offset.x - x0) / t).roundToInt()
            val dy = ((sil.offset.y - y0) / t).roundToInt()
            val cw = min(old.cols(), w - dx)
            val ch = min(old.rows(), h - dy)
            if (cw > 0 && ch > 0) old.submat(0, ch, 0, cw).copyTo(canvas.submat(dy, dy + ch, dx, dx + cw))
            old.release()
        }

        for (e in edits) {
            val colour = Scalar(if (e.add) 255.0 else 0.0)
            val r = (e.radius / t).roundToInt().coerceAtLeast(1)
            val pts = e.points.map { Point((it.x - x0) / t, (it.y - y0) / t) }
            pts.forEach { Imgproc.circle(canvas, it, r, colour, -1) }
            pts.zipWithNext().forEach { (a, b) -> Imgproc.line(canvas, a, b, colour, 2 * r) }
        }

        val contours = ArrayList<MatOfPoint>()
        Imgproc.findContours(canvas.clone(), contours, Mat(), Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_NONE)
        val best = contours.maxByOrNull { Imgproc.contourArea(it) } ?: run { canvas.release(); return null }
        val mask = Mat.zeros(canvas.size(), CvType.CV_8UC1)
        Imgproc.drawContours(mask, listOf(best), 0, Scalar(255.0), -1)
        val bytes = ByteArray(w * h)
        mask.get(0, 0, bytes)
        mask.release(); canvas.release()

        val simplified = MatOfPoint2f()
        Imgproc.approxPolyDP(MatOfPoint2f(*best.toArray()), simplified, 0.8, true)
        val outline = simplified.toArray().map { Pt(x0 + it.x * t, y0 + it.y * t) }
        return Silhouette(BinaryMask(w, h, BooleanArray(w * h) { bytes[it].toInt() != 0 }), rect.pxPerMm / t, t, Pt(x0, y0), outline)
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
    private fun run(rect: Rectified, roi: Rect, seed: Pt?, workSize: Int, refine: Boolean = false): Found? {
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

        // Distance to the surface in units of the surface's own variation, per colour channel.
        // Wood grain or a printed mat varies a lot in lightness but little in colour, so a part
        // that differs in colour stands out even when the surface is busy.
        val dist = Mat(h, w, CvType.CV_8UC1)
        val distBytes = ByteArray(w * h)
        // Unclipped copy: strongly coloured parts go far past 255, and edge placement needs the
        // true values to find the halfway point.
        val distFloats = FloatArray(w * h)
        fun normDist(i: Int): Double {
            val lightness = (labBytes[i * 3].toInt() and 0xFF).toDouble()
            val darker = lightness < bg.median[0]
            // In dark pixels the colour channels are mostly noise, so colour counts less there.
            val colourTrust = if (darker) (lightness / max(bg.median[0], 1.0)).coerceIn(0.25, 1.0) else 1.0
            var sum = 0.0
            for (c in 0 until 3) {
                var d = ((labBytes[i * 3 + c].toInt() and 0xFF) - bg.median[c]) / bg.sigma[c]
                // Shadows only darken the surface: darkening alone counts for less.
                if (c == 0 && darker) d *= SHADOW_WEIGHT
                if (c > 0) d *= colourTrust
                sum += d * d
            }
            return sqrt(sum) * DIST_SCALE
        }
        for (i in 0 until w * h) {
            if (usableBytes[i].toInt() == 0) continue
            val d = normDist(i)
            distFloats[i] = d.toFloat()
            distBytes[i] = d.coerceAtMost(255.0).toInt().toByte()
        }
        dist.put(0, 0, distBytes)
        toRelease += dist

        // The cut sits above what the bare surface itself reaches (its 95th percentile), between
        // three and eight of its standard deviations. The upper limit keeps a frame that happens to
        // contain some of the part from raising the cut above the part itself.
        val surface = bg.samples.map { normDist(it) }.sorted()
        val noise = surface[(surface.size * 0.95).toInt().coerceAtMost(surface.size - 1)]
        val cut = (noise * 1.3).coerceIn(MIN_SIGMAS * DIST_SCALE, MAX_SIGMAS * DIST_SCALE)
        val fg = Mat()
        Imgproc.threshold(dist, fg, cut, 255.0, Imgproc.THRESH_BINARY)
        toRelease += fg
        debugSink?.invoke("seg-$workSize-dist", dist)
        debugSink?.invoke("seg-$workSize-raw", fg)
        val distF = Mat(h, w, CvType.CV_32F)
        distF.put(0, 0, distFloats)
        refineEdges(distF, fg, cut, ppm)
        distF.release()

        // Close small gaps (reflections) without rounding the inner corners at shoulders much.
        val closeK = (0.35 * ppm).roundToInt().coerceAtLeast(1) * 2 + 1
        Imgproc.morphologyEx(fg, fg, Imgproc.MORPH_CLOSE,
            Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(closeK.toDouble(), closeK.toDouble())))
        val openK = (0.25 * ppm).roundToInt().coerceAtLeast(1) * 2 + 1
        Imgproc.morphologyEx(fg, fg, Imgproc.MORPH_OPEN,
            Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(openK.toDouble(), openK.toDouble())))
        Core.bitwise_and(fg, usable, fg)

        debugSink?.invoke("seg-$workSize-clean", fg)
        val localSeed = seed?.let { val p = local(it); Pt(p.x, p.y) }
        var chosen = pickComponent(fg, localSeed, ppm)
        if (refine && chosen != null) {
            dropSoftPieces(blurred, chosen.first, ppm)?.let { better ->
                chosen!!.first.release()
                chosen = better
            }
        }
        toRelease.forEach { it.release() }
        val found = chosen ?: return null
        debugSink?.invoke("seg-$workSize-final", found.first)
        return Found(found.first, found.second, f)
    }

    /**
     * Moves each edge to where the colour is halfway between the part and the surface.
     *
     * A low global cut-off is needed for dull mid-tones, but around bright areas the lens blur
     * then makes the part look a few pixels too big. Near the outline, each pixel is therefore
     * compared with the average contrast of the part close to it instead.
     */
    private fun refineEdges(distF: Mat, fg: Mat, cut: Double, ppm: Double) {
        val k = (1.5 * ppm).roundToInt().coerceAtLeast(2) * 2 + 1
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
        listOf(maskF, weighted, share, localObject, refined, core).forEach { it.release() }
    }

    /**
     * Removes glow and soft shadow that cling to the part.
     *
     * Light through translucent plastic tints the surface next to the part in the part's own
     * colour, and soft shadows darken it, so both can pass the colour test. What gives them away
     * is the edge: the part ends in a crisp edge, a glow or shadow fades softly into the surface.
     * The silhouette is cut along crisp edges into pieces; a piece on the outside whose border
     * with the surface has hardly any crisp edge is glow or shadow and is dropped. Pieces are
     * kept or dropped whole, so the outline's edges never move.
     */
    private fun dropSoftPieces(img: Mat, component: Mat, ppm: Double): Pair<Mat, MatOfPoint>? {
        val release = mutableListOf<Mat>()
        val gray = Mat()
        Imgproc.cvtColor(img, gray, Imgproc.COLOR_BGR2GRAY)
        val edges = Mat()
        Imgproc.Canny(gray, edges, 40.0, 100.0)
        val edgeLines = Mat()
        Imgproc.dilate(edges, edgeLines, Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(3.0, 3.0)))
        val nearEdgeK = (0.5 * ppm).roundToInt().coerceAtLeast(1) * 2 + 1
        val nearEdge = Mat()
        Imgproc.dilate(edges, nearEdge, Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(nearEdgeK.toDouble(), nearEdgeK.toDouble())))
        release += listOf(gray, edges, edgeLines, nearEdge)

        // Pieces: the silhouette with its crisp edges cut out.
        val pieces = Mat()
        Core.subtract(component, edgeLines, pieces)
        val labels = Mat()
        val stats = Mat()
        val centroids = Mat()
        val n = Imgproc.connectedComponentsWithStats(pieces, labels, stats, centroids, 8, CvType.CV_32S)
        release += listOf(pieces, labels, stats, centroids)

        // Each piece's pixels that border the surface, and how many of those sit on a crisp edge.
        val outside = Mat()
        Imgproc.dilate(component, outside, Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(5.0, 5.0)))
        Core.subtract(outside, component, outside)
        val touching = Mat()
        Imgproc.dilate(outside, touching, Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(5.0, 5.0)))
        release += listOf(outside, touching)

        val w = component.cols()
        val h = component.rows()
        val lab = IntArray(w * h)
        labels.get(0, 0, lab)
        val touch = ByteArray(w * h)
        touching.get(0, 0, touch)
        val near = ByteArray(w * h)
        nearEdge.get(0, 0, near)
        val border = IntArray(n)
        val crisp = IntArray(n)
        for (i in 0 until w * h) {
            val l = lab[i]
            if (l == 0 || touch[i].toInt() == 0) continue
            border[l]++
            if (near[i].toInt() != 0) crisp[l]++
        }
        val minBorder = (2.0 * ppm).toInt()
        val drop = BooleanArray(n) { l -> l > 0 && border[l] >= minBorder && crisp[l] < SOFT_EDGE_SHARE * border[l] }
        // Never drop the biggest piece: that is the part itself.
        val areas = IntArray(n) { stats.get(it, Imgproc.CC_STAT_AREA)[0].toInt() }
        (1 until n).maxByOrNull { areas[it] }?.let { drop[it] = false }
        if (drop.none { it }) { release.forEach { it.release() }; return null }

        val kept = ByteArray(w * h)
        val comp = ByteArray(w * h)
        component.get(0, 0, comp)
        // Edge pixels (label 0) go with the pieces they bound: an edge line that touches only
        // dropped pieces (grain inside a glow) goes too; one that also touches a kept piece (the
        // part's own rim) stays, so the outline keeps its precise edge.
        val r = 2
        fun touches(x: Int, y: Int, wantDropped: Boolean): Boolean {
            for (dy in -r..r) for (dx in -r..r) {
                val xx = x + dx
                val yy = y + dy
                if (xx < 0 || yy < 0 || xx >= w || yy >= h) continue
                val l = lab[yy * w + xx]
                if (l > 0 && drop[l] == wantDropped) return true
            }
            return false
        }
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            if (comp[i].toInt() == 0) continue
            val l = lab[i]
            val keep = if (l > 0) !drop[l] else !touches(x, y, wantDropped = true) || touches(x, y, wantDropped = false)
            if (keep) kept[i] = -1
        }
        val mask = Mat(h, w, CvType.CV_8UC1)
        mask.put(0, 0, kept)
        // Edge pixels left standing on their own after a piece went are not part of the outline.
        Imgproc.morphologyEx(mask, mask, Imgproc.MORPH_OPEN, Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(3.0, 3.0)))
        debugSink?.invoke("seg-dropped-soft", mask)
        release.forEach { it.release() }

        val contours = ArrayList<MatOfPoint>()
        Imgproc.findContours(mask.clone(), contours, Mat(), Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_NONE)
        mask.release()
        val best = contours.maxByOrNull { Imgproc.contourArea(it) } ?: return null
        val filled = Mat.zeros(component.size(), CvType.CV_8UC1)
        Imgproc.drawContours(filled, listOf(best), 0, Scalar(255.0), -1)
        return filled to best
    }

    /** Otsu threshold of an 8-bit image, computed only over the pixels where [where] is set. */
    private fun otsuWithin(img: Mat, where: Mat): Double {
        val hist = IntArray(256)
        val n = img.rows() * img.cols()
        val px = ByteArray(n)
        val m = ByteArray(n)
        img.get(0, 0, px)
        where.get(0, 0, m)
        var total = 0
        for (i in 0 until n) if (m[i].toInt() != 0) { hist[px[i].toInt() and 0xFF]++; total++ }
        if (total == 0) return 0.0
        var sumAll = 0.0
        for (v in 0 until 256) sumAll += v.toDouble() * hist[v]
        var sumB = 0.0
        var wB = 0
        var best = 0.0
        var level = 0
        for (v in 0 until 256) {
            wB += hist[v]
            if (wB == 0) continue
            val wF = total - wB
            if (wF == 0) break
            sumB += v.toDouble() * hist[v]
            val mB = sumB / wB
            val mF = (sumAll - sumB) / wF
            val between = wB.toDouble() * wF * (mB - mF) * (mB - mF)
            if (between > best) { best = between; level = v }
        }
        return level.toDouble()
    }

    /** The bare surface: per-channel median and spread, and the sample pixels they came from. */
    private class Surface(val median: DoubleArray, val sigma: DoubleArray, val samples: List<Int>)

    /**
     * Models the surface from the usable pixels in an outer frame of the image: the part lies
     * inside, so the frame is mostly bare surface. The spread is the median absolute deviation,
     * which ignores the few frame pixels that do belong to the part.
     */
    private fun estimateBackground(lab: ByteArray, usable: ByteArray, w: Int, h: Int): Surface? {
        val band = (min(w, h) * 0.08).toInt().coerceAtLeast(4)
        val samples = ArrayList<Int>()
        val step = max(1, (w + h) / 800)
        for (y in 0 until h step step) for (x in 0 until w step step) {
            val inBand = x < band || y < band || x >= w - band || y >= h - band
            if (!inBand) continue
            val i = y * w + x
            if (usable[i].toInt() == 0) continue
            samples += i
        }
        if (samples.size < 50) return null
        val median = DoubleArray(3)
        val sigma = DoubleArray(3)
        for (c in 0 until 3) {
            val v = samples.map { (lab[it * 3 + c].toInt() and 0xFF).toDouble() }.sorted()
            val med = v[v.size / 2]
            val dev = v.map { kotlin.math.abs(it - med) }.sorted()
            median[c] = med
            sigma[c] = max(1.4826 * dev[dev.size / 2], SIGMA_FLOOR[c])
        }
        return Surface(median, sigma, samples)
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

    /** Normalised distances are stored ×8 in 8-bit images (1 standard deviation = 8). */
    private const val DIST_SCALE = 8.0
    private const val MIN_SIGMAS = 3.0
    private const val MAX_SIGMAS = 8.0
    private const val SHADOW_WEIGHT = 0.3
    /** Share of a piece's border that must be crisp edge for it to count as part. */
    private const val SOFT_EDGE_SHARE = 0.55
    /** Lowest spread assumed per Lab channel, so a perfectly even surface doesn't flag noise. */
    private val SIGMA_FLOOR = doubleArrayOf(3.0, 1.5, 1.5)
}
