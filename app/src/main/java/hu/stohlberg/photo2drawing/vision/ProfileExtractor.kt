package hu.stohlberg.photo2drawing.vision

import hu.stohlberg.photo2drawing.model.Pt
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** One measured section along the axis, in millimetres. */
data class MeasuredSegment(val lengthMm: Double, val dStartMm: Double, val dEndMm: Double) {
    val isCone: Boolean get() = abs(dStartMm - dEndMm) > 1e-9
}

/** The part's side profile, measured from its silhouette. */
data class Profile(
    val segments: List<MeasuredSegment>,
    /** Start of the axis (x = 0 mm) in mask pixels. */
    val axisOrigin: Pt,
    /** Unit vector along the axis in mask pixels. */
    val axisDir: Pt,
    /** Typical measuring uncertainty in mm at this resolution. */
    val uncertaintyMm: Double,
    /** Diameter samples (mm), one per pixel step along the axis, for display and tests. */
    val diameters: List<Double>,
    /** True millimetres per apparent millimetre after any height correction (1 = none). */
    val scaleFactor: Double = 1.0,
    /**
     * How far the outline is from mirror-symmetric about the axis: mean offset of the edge
     * midpoints relative to the part's width. Turned parts stay near 0.
     */
    val asymmetry: Double = 0.0,
)

/**
 * Reads a turned part's profile from its side-view silhouette.
 *
 * 1. Finds the rotation axis: the direction the outline is mirror-symmetric about.
 * 2. Measures the diameter at every pixel step along that axis.
 * 3. Splits the curve into constant sections (cylinders) and sloped ones (cones).
 */
object ProfileExtractor {

    fun extract(mask: BinaryMask, pxPerMm: Double, swapAxis: Boolean = false): Profile? {
        val n = mask.count
        if (n < 50) return null
        val xs = IntArray(n)
        val ys = IntArray(n)
        var k = 0
        for (y in 0 until mask.height) for (x in 0 until mask.width) if (mask[x, y]) {
            xs[k] = x; ys[k] = y; k++
        }
        val cx = xs.average()
        val cy = ys.average()

        // A rotation axis is the line the outline mirrors itself about. Search all directions
        // coarsely on a sample of the pixels, then refine around the best ones.
        val sampleStep = max(1, n / 40_000)
        fun asymmetryAt(deg: Double) = scan(xs, ys, cx, cy, dirOf(deg), sampleStep).asymmetry
        val coarse = (0 until 180 step 2).map { it.toDouble() to asymmetryAt(it.toDouble()) }
        val best = coarse.minOf { it.second }
        // Every direction about as symmetric as the best one is a candidate (a plain cylinder
        // is symmetric both along and across its axis).
        val candidates = coarse.filter { it.second <= best * 1.15 + 0.004 }
            .map { (deg, _) -> refine(deg) { asymmetryAt(it) } }
            .distinctBy { Math.round(it / 10.0) % 18 }
            .map { scan(xs, ys, cx, cy, dirOf(it), 1) }
        // Of near-equally symmetric directions, assume the part is longer than it is wide.
        val ranked = candidates.sortedByDescending { it.widthPx.size }
        var chosen = if (swapAxis && ranked.size > 1) ranked[1]
        else if (swapAxis) scan(xs, ys, cx, cy, Pt(-ranked[0].dir.y, ranked[0].dir.x), 1)
        else ranked[0]
        // Read left to right on screen.
        if (chosen.dir.x < -1e-9 || (abs(chosen.dir.x) < 1e-9 && chosen.dir.y < 0)) chosen = chosen.reversed()

        val diam = chosen.widthPx.map { it / pxPerMm }
        val smooth = medianFilter(diam, 5)
        val segments = segmentProfile(smooth, pxPerMm)
        if (segments.isEmpty()) return null

        val origin = Pt(
            cx + chosen.dir.x * chosen.tMin + chosen.normal.x * chosen.axisOffset,
            cy + chosen.dir.y * chosen.tMin + chosen.normal.y * chosen.axisOffset,
        )
        return Profile(segments, origin, chosen.dir, uncertaintyMm = 1.5 / pxPerMm + 0.1, diameters = smooth, asymmetry = chosen.asymmetry)
    }

    private fun dirOf(deg: Double): Pt {
        val r = Math.toRadians(deg)
        return Pt(kotlin.math.cos(r), kotlin.math.sin(r))
    }

    /** Golden-section-free local search: halves the step around [start] down to 0.1°. */
    private fun refine(start: Double, f: (Double) -> Double): Double {
        var best = start
        var bestV = f(start)
        var step = 1.0
        while (step >= 0.1) {
            for (c in listOf(best - step, best + step)) {
                val v = f(c)
                if (v < bestV) { bestV = v; best = c }
            }
            step /= 2
        }
        return best
    }

    private class Scan(
        val dir: Pt,
        val normal: Pt,
        val tMin: Double,
        /** Width of the silhouette across the axis, one entry per pixel along it. */
        val widthPx: List<Double>,
        val axisOffset: Double,
        val asymmetry: Double,
    ) {
        fun reversed(): Scan {
            val count = widthPx.size
            return Scan(Pt(-dir.x, -dir.y), Pt(-normal.x, -normal.y), -(tMin + count - 1), widthPx.reversed(), -axisOffset, asymmetry)
        }
    }

    private fun scan(xs: IntArray, ys: IntArray, cx: Double, cy: Double, dir: Pt, step: Int): Scan {
        val normal = Pt(-dir.y, dir.x)
        var tLo = Double.MAX_VALUE
        var tHi = -Double.MAX_VALUE
        for (i in xs.indices step step) {
            val t = (xs[i] - cx) * dir.x + (ys[i] - cy) * dir.y
            tLo = min(tLo, t); tHi = max(tHi, t)
        }
        val t0 = kotlin.math.floor(tLo).toInt()
        val bins = kotlin.math.ceil(tHi).toInt() - t0 + 1
        val sMin = DoubleArray(bins) { Double.MAX_VALUE }
        val sMax = DoubleArray(bins) { -Double.MAX_VALUE }
        for (i in xs.indices step step) {
            val dx = xs[i] - cx
            val dy = ys[i] - cy
            val t = dx * dir.x + dy * dir.y
            val s = dx * normal.x + dy * normal.y
            val b = (t - t0).toInt().coerceIn(0, bins - 1)
            if (s < sMin[b]) sMin[b] = s
            if (s > sMax[b]) sMax[b] = s
        }
        val width = ArrayList<Double>(bins)
        val mids = ArrayList<Double>(bins)
        for (i in 0 until bins) {
            if (sMin[i] == Double.MAX_VALUE) {
                width += width.lastOrNull() ?: 0.0
                mids += mids.lastOrNull() ?: 0.0
            } else {
                width += sMax[i] - sMin[i] + 1.0
                mids += (sMax[i] + sMin[i]) / 2
            }
        }
        val midSorted = mids.sorted()
        val axisOffset = midSorted[midSorted.size / 2]
        val widthSorted = width.sorted()
        val typicalWidth = max(1.0, widthSorted[widthSorted.size / 2])
        // Mean distance of the edge midpoints from the axis line, relative to the part's width.
        val asym = mids.sumOf { abs(it - axisOffset) } / mids.size / typicalWidth
        return Scan(dir, normal, t0.toDouble(), width, axisOffset, asym)
    }

    private fun medianFilter(v: List<Double>, window: Int): List<Double> {
        val half = window / 2
        return v.indices.map { i ->
            val from = max(0, i - half)
            val to = min(v.size - 1, i + half)
            val w = v.subList(from, to + 1).sorted()
            w[w.size / 2]
        }
    }

    private class Run(val from: Int, val to: Int) // inclusive sample indices

    /** Splits diameter samples into sections and fits each as a cylinder or a cone. */
    fun segmentProfile(d: List<Double>, pxPerMm: Double): List<MeasuredSegment> {
        if (d.isEmpty()) return emptyList()
        val minRun = max(3, (0.7 * pxPerMm).toInt())

        // 1. Break wherever the diameter jumps away from the running level for a while.
        val breaks = mutableListOf(0)
        var start = 0
        var i = 1
        while (i < d.size) {
            val level = median(d.subList(start, i))
            val thr = max(0.45, 0.025 * level)
            if (abs(d[i] - level) > thr) {
                // Must stay away for minRun samples to count (ignores single-pixel noise).
                val end = min(d.size, i + minRun)
                val stays = (i until end).all { abs(d[it] - level) > thr }
                if (stays && i - start >= 1) {
                    breaks += i
                    start = i
                }
            }
            i++
        }
        breaks += d.size
        var runs = breaks.zipWithNext { a, b -> Run(a, b - 1) }.filter { it.to >= it.from }.toMutableList()

        // 2. A slope shows up as a staircase of short runs: merge neighbours a straight line fits.
        var merged = true
        while (merged && runs.size > 1) {
            merged = false
            for (k in 0 until runs.size - 1) {
                val r = Run(runs[k].from, runs[k + 1].to)
                val fit = lineFit(d, r)
                val lenA = runs[k].to - runs[k].from + 1
                val lenB = runs[k + 1].to - runs[k + 1].from + 1
                val shortish = lenA < 4 * minRun || lenB < 4 * minRun
                if (shortish && fit.rms < 0.18 && abs(fit.slopePerPx) * pxPerMm > 0.05) {
                    runs[k] = r; runs.removeAt(k + 1); merged = true; break
                }
            }
        }

        // 3. Fold slivers (rounded edges, shadows) into the neighbour closest in diameter.
        val minLenPx = 0.6 * pxPerMm
        var changed = true
        while (changed && runs.size > 1) {
            changed = false
            val idx = runs.indices.minBy { runs[it].to - runs[it].from }
            val r = runs[idx]
            if (r.to - r.from + 1 < minLenPx) {
                val level = median(d.subList(r.from, r.to + 1))
                val left = if (idx > 0) median(d.subList(runs[idx - 1].from, runs[idx - 1].to + 1)) else null
                val right = if (idx < runs.size - 1) median(d.subList(runs[idx + 1].from, runs[idx + 1].to + 1)) else null
                val toLeft = when {
                    left == null -> false
                    right == null -> true
                    else -> abs(left - level) <= abs(right - level)
                }
                if (toLeft) {
                    runs[idx - 1] = Run(runs[idx - 1].from, r.to)
                } else {
                    runs[idx + 1] = Run(r.from, runs[idx + 1].to)
                }
                runs.removeAt(idx)
                changed = true
            }
        }

        return runs.map { r ->
            val lengthMm = (r.to - r.from + 1) / pxPerMm
            val level = median(d.subList(r.from, r.to + 1))
            // Judge the slope on the middle of the section: its ends are softened by the
            // outline's rounding and would make every short cylinder look like a cone.
            val trim = ((r.to - r.from + 1) * 0.15).toInt()
            val core = Run(r.from + trim, r.to - trim)
            val fit = lineFit(d, core)
            val dStart = fit.at(r.from.toDouble())
            val dEnd = fit.at(r.to.toDouble())
            val sloped = abs(dStart - dEnd) >= max(0.4, 0.03 * level) && lengthMm >= 1.5 && core.to - core.from >= 4
            if (sloped) MeasuredSegment(lengthMm, dStart, dEnd) else MeasuredSegment(lengthMm, level, level)
        }
    }

    private class Fit(val a: Double, val slopePerPx: Double, val rms: Double) {
        fun at(i: Double) = a + slopePerPx * i
    }

    private fun lineFit(d: List<Double>, r: Run): Fit {
        val n = (r.to - r.from + 1).toDouble()
        var sx = 0.0
        var sy = 0.0
        var sxx = 0.0
        var sxy = 0.0
        for (i in r.from..r.to) {
            sx += i; sy += d[i]; sxx += i.toDouble() * i; sxy += i * d[i]
        }
        val den = n * sxx - sx * sx
        val slope = if (abs(den) < 1e-9) 0.0 else (n * sxy - sx * sy) / den
        val a = (sy - slope * sx) / n
        var e = 0.0
        for (i in r.from..r.to) {
            val r0 = d[i] - (a + slope * i); e += r0 * r0
        }
        return Fit(a, slope, sqrt(e / n))
    }

    private fun median(v: List<Double>): Double {
        if (v.isEmpty()) return 0.0
        val s = v.sorted(); return s[s.size / 2]
    }
}
