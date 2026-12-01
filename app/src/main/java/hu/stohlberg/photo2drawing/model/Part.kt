package hu.stohlberg.photo2drawing.model

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.roundToLong

/** How the solid is built from the drawing. Only [REVOLVE] is available in this version. */
@Serializable
enum class PartKind(val label: String, val hint: String, val available: Boolean) {
    REVOLVE("Revolve", "Turned parts", true),
    SWEEP("Sweep", "Curved tubes", false),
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
) {
    val totalLength: Double get() = segments.sumOf { it.length.value }
    val maxDiameter: Double get() = segments.maxOfOrNull { it.maxDiameter } ?: 0.0
    val boreLength: Double get() = bore?.let { b -> b.depth?.value?.coerceAtMost(totalLength) ?: totalLength } ?: 0.0
    val isThroughBore: Boolean get() = bore != null && (bore.depth == null || bore.depth.value >= totalLength - 1e-6)

    /** Problems that make the drawing impossible or misleading, in plain words. */
    fun problems(): List<String> = buildList {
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
}

data class DimItem(val tag: String, val ref: DimRef, val label: String, val dim: Dim, val isDiameter: Boolean)

/** Every editable dimension of the part, tagged A, B, C… in a stable order. */
fun Part.dimensionItems(): List<DimItem> {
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
    return items.mapIndexed { idx, (ref, label, pair) -> DimItem(tagFor(idx), ref, label, pair.first, pair.second) }
}

private fun tagFor(i: Int): String = if (i < 26) ('A' + i).toString() else "A${i - 25}"

fun Part.withDim(ref: DimRef, dim: Dim): Part = when (ref) {
    is DimRef.SegLength -> copy(segments = segments.replaceAt(ref.index) { it.copy(length = dim) })
    is DimRef.SegDiaStart -> copy(segments = segments.replaceAt(ref.index) { it.copy(dStart = dim) })
    is DimRef.SegDiaEnd -> copy(segments = segments.replaceAt(ref.index) { it.copy(dEnd = dim) })
    DimRef.BoreDia -> copy(bore = bore?.copy(diameter = dim))
    DimRef.BoreDepth -> copy(bore = bore?.copy(depth = dim))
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
fun dimText(dim: Dim, diameter: Boolean): String {
    val base = (if (diameter) "Ø" else "") + fmt(dim.value)
    return dim.tol?.let { "$base ±${fmt(it)}" } ?: base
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
