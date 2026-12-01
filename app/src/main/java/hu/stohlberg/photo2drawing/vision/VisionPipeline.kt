package hu.stohlberg.photo2drawing.vision

import hu.stohlberg.photo2drawing.model.OutlineEdit
import hu.stohlberg.photo2drawing.model.PartKind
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
    /** The outline was found but isn't a turned part (not round along a straight axis). */
    val notTurned: Boolean = false,
    /** The part read as a curved tube (height-corrected), when it is one. */
    val sweep: MeasuredSweep? = null,
) {
    /** Centre of the bend in rectified-image pixels. */
    val sweepCenterRectified: Pt?
        get() = sweep?.let { sw -> silhouette?.toRectified(sw.center) }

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
        /** The user's outline corrections, in full-resolution straightened pixels. */
        edits: List<OutlineEdit> = emptyList(),
        /** Read the outline as this kind of part; null decides automatically. */
        kind: PartKind? = null,
    ): Analysis {
        val notes = mutableListOf<String>()
        val corners = manualCorners ?: ReferenceDetector.detect(bgr, reference)
        if (corners == null) {
            notes += "The ${reference.label.lowercase()} wasn't found. Drag its four corners into place."
            return Analysis(null, null, null, null, notes)
        }
        val rect = Rectifier.rectify(bgr, corners, reference)
        val sil = ObjectSegmenter.applyEdits(ObjectSegmenter.segment(rect, seed), rect, edits)
        if (sil == null) {
            notes += "The part couldn't be separated from the background. Try a plain, contrasting surface, or paint it in with Fix outline."
            return Analysis(corners, rect, null, null, notes)
        }
        val raw = ProfileExtractor.extract(sil.mask, sil.pxPerMm, swapAxis)
        val profile = if (raw != null && cameraDistanceMm != null) correctForHeight(raw, cameraDistanceMm) else raw
        if (profile == null) notes += "The part's outline was too small to measure."
        // A bend is tried too: a flat-ended bend is mirror-symmetric about its diagonal, so
        // symmetry alone would call it turned. Two concentric arcs over a real angle settle it.
        val rawSweep = if (kind == PartKind.REVOLVE) null else SweepExtractor.extract(sil.mask, sil.pxPerMm)
        val clearBend = rawSweep != null && SweepExtractor.isBend(rawSweep)
        if (System.getProperty("p2d.debug") != null) println("DEBUG rawSweep=$rawSweep clear=$clearBend")
        val notTurned = (profile != null && !looksTurned(profile)) || (kind == null && clearBend)
        // A part that isn't turned is explained on the result card, not as a note.
        if (!notTurned && profile != null && profile.segments.size > 8 && kind != PartKind.SWEEP) {
            notes += "The outline looks noisy. Check the sections before you continue."
        }
        // Clearly not turned and a reasonable bend: that's a curved tube even if its fit isn't
        // textbook-clean (real tubes aren't perfect circles).
        val sweep = rawSweep
            ?.takeIf { kind == PartKind.SWEEP || clearBend || (notTurned && it.angleDeg >= 25.0) }
            ?.takeIf { it.fitErrorMm < MAX_SWEEP_FIT_ERROR_MM }
            ?.let { sw -> if (cameraDistanceMm != null) sw.scaled(heightFactor(sw.maxWidthMm, cameraDistanceMm)) else sw }
        if (kind == PartKind.SWEEP && sweep == null) {
            notes += "No bend was found in the outline. A curved tube needs to lie flat, its whole bend visible from above."
        }
        return Analysis(corners, rect, sil, profile, notes, notTurned, sweep)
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

    /**
     * A turned part's outline mirrors itself about its axis and breaks into a few clean sections.
     * Measured turned parts score below 0.005; a 90° elbow, which is roughly symmetric about its
     * diagonal, scores about 0.02.
     */
    fun looksTurned(p: Profile): Boolean = p.asymmetry < MAX_TURNED_ASYMMETRY && p.segments.size <= MAX_TURNED_SECTIONS

    private const val MAX_TURNED_ASYMMETRY = 0.010
    private const val MAX_SWEEP_FIT_ERROR_MM = 1.5
    private const val MAX_TURNED_SECTIONS = 10
}
