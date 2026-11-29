package hu.stohlberg.photo2drawing.vision

import hu.stohlberg.photo2drawing.model.Pt
import hu.stohlberg.photo2drawing.model.ReferenceType
import org.opencv.core.Mat

/** Result of analysing one photo. */
class Analysis(
    /** Reference corners in the photo, or null when none was found. */
    val referenceCorners: List<Pt>?,
    val rectified: Rectified?,
    val silhouette: Silhouette?,
    val profile: Profile?,
    /** Short, plain-language notes about anything that went wrong or looks doubtful. */
    val notes: List<String>,
) {
    /** Profile axis converted to rectified-image pixels. */
    val axisOriginRectified: Pt?
        get() = profile?.let { p -> silhouette?.toRectified(p.axisOrigin) }

    fun release() = rectified?.release()
}

object VisionPipeline {

    /**
     * Photo → reference → straightened image → silhouette → profile.
     * [manualCorners] replaces the automatic reference search (after the user moved the corners).
     */
    fun analyze(
        bgr: Mat,
        reference: ReferenceType,
        manualCorners: List<Pt>? = null,
        seed: Pt? = null,
        swapAxis: Boolean = false,
        cameraDistanceMm: Double? = null,
    ): Analysis {
        val notes = mutableListOf<String>()
        val corners = manualCorners ?: ReferenceDetector.detect(bgr, reference)
        if (corners == null) {
            notes += "The ${reference.label.lowercase()} wasn't found. Drag its four corners into place."
            return Analysis(null, null, null, null, notes)
        }
        val rect = Rectifier.rectify(bgr, corners, reference)
        val sil = ObjectSegmenter.segment(rect, seed)
        if (sil == null) {
            notes += "The part couldn't be separated from the background. Try a plain, contrasting surface."
            return Analysis(corners, rect, null, null, notes)
        }
        val raw = ProfileExtractor.extract(sil.mask, sil.pxPerMm, swapAxis)
        val profile = if (raw != null && cameraDistanceMm != null) correctForHeight(raw, cameraDistanceMm) else raw
        if (profile == null) notes += "The part's outline was too small to measure."
        else if (profile.segments.size > 12) notes += "The outline looks noisy. Check the sections before you continue."
        return Analysis(corners, rect, sil, profile, notes)
    }

    /**
     * A turned part lying on its side shows its outline at axis height, one radius above the
     * reference, so it looks bigger than it is: by the factor D / (D − r) for a camera D above
     * the table. Every measured size is scaled back by that factor. The part is assumed to rest
     * on its largest diameter.
     */
    fun correctForHeight(p: Profile, cameraDistanceMm: Double): Profile {
        val k = heightFactor(p.segments.maxOf { maxOf(it.dStartMm, it.dEndMm) }, cameraDistanceMm)
        return p.copy(
            segments = p.segments.map { MeasuredSegment(it.lengthMm * k, it.dStartMm * k, it.dEndMm * k) },
            diameters = p.diameters.map { it * k },
            scaleFactor = p.scaleFactor * k,
        )
    }

    /**
     * True size = apparent size × k. With the true largest diameter d and apparent d', the axis
     * sits at d / 2 and d = d' (D − d / 2) / D, so d = d' / (1 + d' / 2D) and k = d / d'.
     */
    fun heightFactor(apparentMaxDiameter: Double, cameraDistanceMm: Double): Double =
        1.0 / (1.0 + apparentMaxDiameter / (2.0 * cameraDistanceMm))

    /**
     * Camera-to-reference distance from the reference's size in the photo and the lens's
     * 35 mm-equivalent focal length (a 35 mm frame has a 43.27 mm diagonal).
     */
    fun cameraDistance(referenceLongSidePx: Double, referenceLongMm: Double, focal35mm: Double, imageDiagonalPx: Double): Double {
        val focalPx = focal35mm / 43.27 * imageDiagonalPx
        return focalPx * referenceLongMm / referenceLongSidePx
    }
}
