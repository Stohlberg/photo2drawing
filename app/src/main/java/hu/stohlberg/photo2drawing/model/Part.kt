package hu.stohlberg.photo2drawing.model

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.roundToLong

/** How the solid is built from the drawing. */
@Serializable
enum class PartKind(val label: String, val hint: String, val available: Boolean) {
    REVOLVE("Revolve", "Turned parts", true),
    SWEEP("Sweep", "Curved tubes", true),
    BOX("Box", "2–3 views", false),
}

/** A single dimension value in millimetres. */
@Serializable
data class Dim(
    /** The value written on the drawing. */
    val value: Double,
    /** Symmetric tolerance (±), or null to fall back to the general tolerance. */
    val tol: Double? = null,
    /** What the photo measured, kept so the user can compare. Null for typed-in values. */
    val measured: Double? = null,
)

/**
 * One section of a turned part along its axis: a cylinder, or a cone when [dEnd] is set.
 * Sections are listed from left to right.
 */
@Serializable
data class Segment(
    val length: Dim,
    val dStart: Dim,
    val dEnd: Dim? = null,
) {
    val isCone: Boolean get() = dEnd != null && abs(dEnd.value - dStart.value) > 1e-6
    val diameterAtEnd: Double get() = dEnd?.value ?: dStart.value
    val maxDiameter: Double get() = maxOf(dStart.value, diameterAtEnd)
}

/** A bore along the axis, drilled from the left or right end. [depth] null means through. */
@Serializable
data class Bore(
    val diameter: Dim,
    val depth: Dim? = null,
    val fromRight: Boolean = false,
)

/** Cross-section of a curved tube. Half tubes and U-channels are open on the top. */
@Serializable
enum class TubeShape(val label: String) {
    FULL("Full tube"),
    HALF("Half tube"),
    U("U-channel"),
}

/** A flange at one end of a curved tube: a plate across the tube's end. */
@Serializable
data class Flange(val diameter: Dim, val thickness: Dim)

/**
 * A curved tube: a cross-section swept along a path of an optional straight piece, a bend of
 * [radius] (to the tube's centre line) through [angle] degrees, and another optional straight
 * piece. Flanges sit beyond the path's ends.
 */
@Serializable
data class SweepSpec(
    val radius: Dim,
    val angle: Dim,
    /** Outside diameter of the tube; for a U-channel, its outside width. */
    val tubeDia: Dim,
    val wall: Dim = Dim(2.0),
    val shape: TubeShape = TubeShape.FULL,
    val straightStart: Dim? = null,
    val straightEnd: Dim? = null,
    val flangeStart: Flange? = null,
    val flangeEnd: Flange? = null,
) {
    /** Widest feature across the path: the tube or a flange. */
    val maxWidth: Double get() = listOfNotNull(tubeDia.value, flangeStart?.diameter?.value, flangeEnd?.diameter?.value).max()
}

@Serializable
enum class ReferenceType(val label: String, val longMm: Double, val shortMm: Double) {
    CARD("Bank card", 85.60, 53.98),
    A4("A4 sheet", 297.0, 210.0),
    A5("A5 sheet", 210.0, 148.0),
}

@Serializable
data class Pt(val x: Double, val y: Double)

/**
 * One brush stroke on the outline: [add] paints part, otherwise it erases. Coordinates and
 * radius are in pixels of the saved straightened photo (rectified.jpg).
 */
@Serializable
data class OutlineEdit(val add: Boolean, val radius: Double, val points: List<Pt>)

/** Everything the app learned from the photo. Pixel values refer to the rectified image. */
@Serializable
data class PhotoInfo(
    val originalFile: String,
    val rectifiedFile: String? = null,
    val reference: ReferenceType = ReferenceType.CARD,
    /** Reference corners in the original (EXIF-rotated) photo, clockwise from top-left. */
    val referenceCorners: List<Pt> = emptyList(),
    val pxPerMm: Double = 0.0,
    /** Object outline in rectified pixels. */
    val outline: List<Pt> = emptyList(),
    /** Point on the rotation axis where the part starts (x = 0 mm), rectified pixels. */
    val axisOrigin: Pt? = null,
    /** Unit vector along the axis, pointing towards the part's right end. */
    val axisDir: Pt? = null,
    /** Typical measuring uncertainty, for the snap suggestions. */
    val uncertaintyMm: Double = 0.5,
    /** Estimated camera distance used for the height correction, or null when none was applied. */
    val cameraDistanceMm: Double? = null,
    /** True when the camera distance had to be assumed (no focal length in the photo's data). */
    val distanceAssumed: Boolean = false,
    /** Whether the user asked to read the axis across instead of along the part. */
    val swapAxis: Boolean = false,
    /** The outline was found but the part isn't turned (round along a straight axis). */
    val notTurned: Boolean = false,
    /** Pixels of rectified.jpg per pixel of the full-resolution straightened image. */
    val rectifiedScale: Double = 1.0,
    /** The user's corrections to the automatic outline, applied in order. */
    val edits: List<OutlineEdit> = emptyList(),
    /** Curved tube: centre of the bend in rectified pixels. */
    val sweepCenter: Pt? = null,
    /** Curved tube: image angle (radians, y down) of the bend's start. */
    val sweepStartAngle: Double = 0.0,
    /** Curved tube: +1 when the bend runs towards increasing image angles, else -1. */
    val sweepDir: Int = 1,
    /** The user picked the kind of part (Revolve / Sweep) instead of leaving it to the app. */
    val kindChosen: Boolean = false,
)

@Serializable
data class Part(
    val id: String,
    val name: String = "New part",
    val material: String = "PLA",
    val generalTolerance: String = "ISO 2768-m",
    val kind: PartKind = PartKind.REVOLVE,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val segments: List<Segment> = emptyList(),
    val bore: Bore? = null,
    val photo: PhotoInfo? = null,
    val sweep: SweepSpec? = null,
) {
    /** Whether there is anything to draw yet. */
    val hasShape: Boolean get() = if (kind == PartKind.SWEEP) sweep != null else segments.isNotEmpty()

    val totalLength: Double get() = segments.sumOf { it.length.value }
    val maxDiameter: Double get() = segments.maxOfOrNull { it.maxDiameter } ?: 0.0
    val boreLength: Double get() = bore?.let { b -> b.depth?.value?.coerceAtMost(totalLength) ?: totalLength } ?: 0.0
    val isThroughBore: Boolean get() = bore != null && (bore.depth == null || bore.depth.value >= totalLength - 1e-6)

    /** Problems that make the drawing impossible or misleading, in plain words. */
    fun problems(): List<String> = if (kind == PartKind.SWEEP) sweepProblems() else buildList {
        if (segments.isEmpty()) add("The part has no sections yet.")
        segments.forEachIndexed { i, s ->
            if (s.length.value <= 0) add("Section ${i + 1} needs a length above 0.")
            if (s.dStart.value <= 0 || s.diameterAtEnd <= 0) add("Section ${i + 1} needs a diameter above 0.")
        }
        bore?.let { b ->
            if (b.diameter.value <= 0) add("The bore needs a diameter above 0.")
            val tightest = minDiameterAlong(b)
            if (tightest > 0 && b.diameter.value >= tightest) {
                add("The bore (Ø${fmt(b.diameter.value)}) is as wide as the part (Ø${fmt(tightest)}).")
            }
        }
    }

    private fun sweepProblems(): List<String> = buildList {
        val sw = sweep
        if (sw == null) {
            add("The tube has no sizes yet.")
            return@buildList
        }
        if (sw.tubeDia.value <= 0) add("The tube needs a diameter above 0.")
        if (sw.angle.value <= 0 || sw.angle.value > 359) add("The bend angle must be between 0° and 359°.")
        if (sw.radius.value < sw.tubeDia.value / 2) add("The bend radius must be at least half the tube diameter.")
        if (sw.wall.value <= 0 || sw.wall.value * 2 >= sw.tubeDia.value) add("The wall must be thinner than half the tube diameter.")
        listOfNotNull(sw.flangeStart, sw.flangeEnd).forEach { f ->
            if (f.thickness.value <= 0) add("A flange needs a thickness above 0.")
            if (f.diameter.value < sw.tubeDia.value) add("A flange must be at least as wide as the tube.")
        }
    }

    /** Smallest outer diameter over the stretch the bore runs through. */
    private fun minDiameterAlong(b: Bore): Double {
        val len = boreLength
        val from = if (b.fromRight) totalLength - len else 0.0
        val to = if (b.fromRight) totalLength else len
        var x = 0.0
        var min = Double.MAX_VALUE
        for (s in segments) {
            val x2 = x + s.length.value
            if (x2 > from + 1e-9 && x < to - 1e-9) min = minOf(min, s.dStart.value, s.diameterAtEnd)
            x = x2
        }
        return if (min == Double.MAX_VALUE) 0.0 else min
    }
}

/** Which number of a [Part] a dimension row edits. */
sealed interface DimRef {
    data class SegLength(val index: Int) : DimRef
    data class SegDiaStart(val index: Int) : DimRef
    data class SegDiaEnd(val index: Int) : DimRef
    data object BoreDia : DimRef
    data object BoreDepth : DimRef
    data object BendRadius : DimRef
    data object BendAngle : DimRef
    data object TubeDia : DimRef
    data object TubeWall : DimRef
    data class Straight(val atStart: Boolean) : DimRef
    data class FlangeDia(val atStart: Boolean) : DimRef
    data class FlangeThickness(val atStart: Boolean) : DimRef
}

/** What a number means, for how it is written: "20", "Ø20", "R20" or "90°". */
enum class DimKind(val prefix: String, val suffix: String) {
    LENGTH("", ""), DIAMETER("Ø", ""), RADIUS("R", ""), ANGLE("", "°"),
}

data class DimItem(val tag: String, val ref: DimRef, val label: String, val dim: Dim, val kind: DimKind) {
    val isDiameter: Boolean get() = kind == DimKind.DIAMETER
}

/** Every editable dimension of the part, tagged A, B, C… in a stable order. */
fun Part.dimensionItems(): List<DimItem> {
    if (kind == PartKind.SWEEP) return sweepItems()
    val items = mutableListOf<Triple<DimRef, String, Pair<Dim, Boolean>>>()
    val single = segments.size == 1
    segments.forEachIndexed { i, s ->
        val name = if (single) "Body" else "Section ${i + 1}"
        if (s.dEnd != null) {
            items += Triple(DimRef.SegDiaStart(i), "$name Ø left", s.dStart to true)
            items += Triple(DimRef.SegDiaEnd(i), "$name Ø right", s.dEnd to true)
        } else {
            items += Triple(DimRef.SegDiaStart(i), "$name Ø", s.dStart to true)
        }
        items += Triple(DimRef.SegLength(i), "$name length", s.length to false)
    }
    bore?.let { b ->
        items += Triple(DimRef.BoreDia, "Bore Ø", b.diameter to true)
        b.depth?.let { items += Triple(DimRef.BoreDepth, "Bore depth", it to false) }
    }
    return items.mapIndexed { idx, (ref, label, pair) ->
        DimItem(tagFor(idx), ref, label, pair.first, if (pair.second) DimKind.DIAMETER else DimKind.LENGTH)
    }
}

private fun Part.sweepItems(): List<DimItem> {
    val sw = sweep ?: return emptyList()
    val items = mutableListOf<Triple<DimRef, String, Pair<Dim, DimKind>>>()
    items += Triple(DimRef.BendRadius, "Bend radius (centre line)", sw.radius to DimKind.RADIUS)
    items += Triple(DimRef.BendAngle, "Bend angle", sw.angle to DimKind.ANGLE)
    items += Triple(DimRef.TubeDia, if (sw.shape == TubeShape.U) "Channel width" else "Tube Ø", sw.tubeDia to
        (if (sw.shape == TubeShape.U) DimKind.LENGTH else DimKind.DIAMETER))
    items += Triple(DimRef.TubeWall, "Wall thickness", sw.wall to DimKind.LENGTH)
    sw.straightStart?.let { items += Triple(DimRef.Straight(true), "Straight at start", it to DimKind.LENGTH) }
    sw.straightEnd?.let { items += Triple(DimRef.Straight(false), "Straight at end", it to DimKind.LENGTH) }
    sw.flangeStart?.let {
        items += Triple(DimRef.FlangeDia(true), "Start flange Ø", it.diameter to DimKind.DIAMETER)
        items += Triple(DimRef.FlangeThickness(true), "Start flange thickness", it.thickness to DimKind.LENGTH)
    }
    sw.flangeEnd?.let {
        items += Triple(DimRef.FlangeDia(false), "End flange Ø", it.diameter to DimKind.DIAMETER)
        items += Triple(DimRef.FlangeThickness(false), "End flange thickness", it.thickness to DimKind.LENGTH)
    }
    return items.mapIndexed { idx, (ref, label, pair) -> DimItem(tagFor(idx), ref, label, pair.first, pair.second) }
}

private fun tagFor(i: Int): String = if (i < 26) ('A' + i).toString() else "A${i - 25}"

fun Part.withDim(ref: DimRef, dim: Dim): Part = when (ref) {
    is DimRef.SegLength -> copy(segments = segments.replaceAt(ref.index) { it.copy(length = dim) })
    is DimRef.SegDiaStart -> copy(segments = segments.replaceAt(ref.index) { it.copy(dStart = dim) })
    is DimRef.SegDiaEnd -> copy(segments = segments.replaceAt(ref.index) { it.copy(dEnd = dim) })
    DimRef.BoreDia -> copy(bore = bore?.copy(diameter = dim))
    DimRef.BoreDepth -> copy(bore = bore?.copy(depth = dim))
    DimRef.BendRadius -> copy(sweep = sweep?.copy(radius = dim))
    DimRef.BendAngle -> copy(sweep = sweep?.copy(angle = dim))
    DimRef.TubeDia -> copy(sweep = sweep?.copy(tubeDia = dim))
    DimRef.TubeWall -> copy(sweep = sweep?.copy(wall = dim))
    is DimRef.Straight -> copy(sweep = sweep?.let { if (ref.atStart) it.copy(straightStart = dim) else it.copy(straightEnd = dim) })
    is DimRef.FlangeDia -> copy(sweep = sweep?.let { sw ->
        if (ref.atStart) sw.copy(flangeStart = sw.flangeStart?.copy(diameter = dim)) else sw.copy(flangeEnd = sw.flangeEnd?.copy(diameter = dim))
    })
    is DimRef.FlangeThickness -> copy(sweep = sweep?.let { sw ->
        if (ref.atStart) sw.copy(flangeStart = sw.flangeStart?.copy(thickness = dim)) else sw.copy(flangeEnd = sw.flangeEnd?.copy(thickness = dim))
    })
}

private inline fun <T> List<T>.replaceAt(i: Int, f: (T) -> T): List<T> =
    mapIndexed { idx, t -> if (idx == i) f(t) else t }

/** Formats millimetres the way a drawing shows them: no trailing zeros, at most two decimals. */
fun fmt(mm: Double): String {
    val hundredths = (mm * 100).roundToLong()
    val whole = hundredths / 100
    val frac = abs(hundredths % 100)
    val sign = if (hundredths < 0 && whole == 0L) "-" else ""
    return when {
        frac == 0L -> "$sign$whole"
        frac % 10 == 0L -> "$sign$whole.${frac / 10}"
        else -> "$sign$whole.${frac.toString().padStart(2, '0')}"
    }
}

/** Two decimals, for the "measured" column. */
fun fmt2(mm: Double): String = String.format(java.util.Locale.US, "%.2f", mm)

/** Text of a dimension on the drawing, e.g. "Ø20 ±0.1". */
fun dimText(dim: Dim, diameter: Boolean): String = dimText(dim, if (diameter) DimKind.DIAMETER else DimKind.LENGTH)

/** Text of a dimension on the drawing: "Ø20 ±0.1", "R60", "90°". */
fun dimText(dim: Dim, kind: DimKind): String {
    val base = kind.prefix + fmt(dim.value) + kind.suffix
    return dim.tol?.let { "$base ±${fmt(it)}${kind.suffix}" } ?: base
}

/**
 * Nice values the user is likely to mean, nearest first: whole millimetres and halves that lie
 * inside the measuring uncertainty.
 */
fun snapSuggestions(measured: Double, uncertainty: Double): List<Double> {
    val out = linkedSetOf<Double>()
    val whole = Math.round(measured).toDouble()
    val half = Math.round(measured * 2) / 2.0
    val tenth = Math.round(measured * 10) / 10.0
    if (abs(whole - measured) <= uncertainty + 0.15) out += whole
    if (abs(half - measured) <= uncertainty) out += half
    out += tenth
    return out.filter { it > 0 }.sortedBy { abs(it - measured) }
}
