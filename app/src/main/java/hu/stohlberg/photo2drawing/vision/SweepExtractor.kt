package hu.stohlberg.photo2drawing.vision

import hu.stohlberg.photo2drawing.model.Pt
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** Something at one end of the bend: a flange (wider than the tube) or a straight piece of tube. */
data class MeasuredEnd(val isFlange: Boolean, val widthMm: Double, val lengthMm: Double)

/** A curved tube measured from its top-view silhouette. Sizes in mm, positions in mask pixels. */
data class MeasuredSweep(
    /** Bend radius to the tube's centre line. */
    val radiusMm: Double,
    val angleDeg: Double,
    /** Width of the tube seen from above (its outside diameter). */
    val tubeDiaMm: Double,
    val start: MeasuredEnd?,
    val end: MeasuredEnd?,
    val center: Pt,
    /** Image angle (radians, y down) where the bend starts. */
    val startAngle: Double,
    /** +1 when the bend runs towards increasing image angles. */
    val dir: Int,
    /** Mean distance of the tube's edges from the fitted circles, in mm. */
    val fitErrorMm: Double,
    /** Share of the bend's outline within 1 mm of the two circles: near 1 for a clean bend. */
    val coverage: Double = 0.0,
    /** True millimetres per apparent millimetre after the height correction (1 = none). */
    val scale: Double = 1.0,
) {
    fun scaled(k: Double) = copy(
        scale = scale * k,
        radiusMm = radiusMm * k, tubeDiaMm = tubeDiaMm * k,
        start = start?.let { it.copy(widthMm = it.widthMm * k, lengthMm = it.lengthMm * k) },
        end = end?.let { it.copy(widthMm = it.widthMm * k, lengthMm = it.lengthMm * k) },
        fitErrorMm = fitErrorMm * k,
    )

    /** Widest feature: the tube or a flange. */
    val maxWidthMm: Double get() = listOfNotNull(tubeDiaMm, start?.widthMm, end?.widthMm).max()
}

/**
 * Reads a bent tube from its silhouette seen from above.
 *
 * 1. The outer edge of the bend is the longest circular arc in the outline: a RANSAC circle fit
 *    finds it (and with it, the centre of the bend).
 * 2. The inner edge is a second circle round the same centre: the second most common distance of
 *    the outline from that centre.
 * 3. Around the centre, every direction where the silhouette spans exactly the band between the
 *    two circles belongs to the bend; the longest run of such directions is the bend's angle.
 * 4. Beyond each end, whatever continues the tube is a flange when wider than the tube, otherwise
 *    a straight piece.
 */
object SweepExtractor {

    fun extract(mask: BinaryMask, pxPerMm: Double, seed: Long = 7): MeasuredSweep? {
        val boundary = boundaryPoints(mask)
        if (boundary.size < 60) return null
        val maxR = max(mask.width, mask.height) * 1.5
        val minR = 3.0 * pxPerMm
        val tol = max(1.0, 0.35 * pxPerMm)

        // 1. Outer (or inner) arc: RANSAC, then least-squares refinement on its inliers.
        val sample = if (boundary.size > 4000) boundary.shuffled(Random(seed)).take(4000) else boundary
        val rnd = Random(seed)
        var best: DoubleArray? = null
        var bestCount = 0
        repeat(700) {
            val a = sample[rnd.nextInt(sample.size)]
            val b = sample[rnd.nextInt(sample.size)]
            val c = sample[rnd.nextInt(sample.size)]
            val circle = circleThrough(a, b, c) ?: return@repeat
            if (circle[2] < minR || circle[2] > maxR) return@repeat
            var count = 0
            for (p in sample) if (abs(hypot(p.x - circle[0], p.y - circle[1]) - circle[2]) < tol) count++
            if (count > bestCount) { bestCount = count; best = circle }
        }
        var circle = best ?: return null
        repeat(3) {
            val inliers = boundary.filter { abs(hypot(it.x - circle[0], it.y - circle[1]) - circle[2]) < tol * 1.5 }
            if (inliers.size >= 10) fitCircle(inliers)?.let { circle = it }
        }
        var cx = circle[0]
        var cy = circle[1]
        val r1 = circle[2]

        // 2. The other edge: the most common distance at least 2 mm away from the first one.
        val dists = boundary.map { hypot(it.x - cx, it.y - cy) }
        val bin = max(1.0, 0.25 * pxPerMm)
        val counts = HashMap<Int, Int>()
        for (d in dists) if (abs(d - r1) > 2.0 * pxPerMm) counts.merge((d / bin).toInt(), 1, Int::plus)
        // Smooth over neighbouring bins so a slightly blurred edge still forms one peak.
        val peakBin = counts.keys.maxByOrNull { k -> (counts[k - 1] ?: 0) + 2 * (counts[k] ?: 0) + (counts[k + 1] ?: 0) } ?: return null
        val near = dists.filter { abs(it / bin - (peakBin + 0.5)) <= 1.5 }
        if (near.size < 20) return null
        val r2 = near.sorted()[near.size / 2]
        var rIn = min(r1, r2)
        var rOut = max(r1, r2)
        if (System.getProperty("p2d.debug") != null) println("DEBUG sweep r1=$r1 r2=$r2 ppm=$pxPerMm c=($cx,$cy) n=${boundary.size}")
        if (rOut - rIn < 1.5 * pxPerMm) return null

        // First pass finds the bend; then centre and both radii are refined together over it,
        // and the bend is found again with the better fit.
        var pass = 0
        while (true) {
        val width = rOut - rIn

        // 3. Directions where the silhouette spans the band between the two circles.
        val steps = (2 * PI * rOut).toInt().coerceIn(360, 7200)
        val bandTol = max(2.0, 1.2 * pxPerMm)
        val minD = DoubleArray(steps) { Double.MAX_VALUE }
        val maxD = DoubleArray(steps) { -1.0 }
        // Nearest pixel at or beyond the inner circle: where the band starts in that direction.
        val bandStart = DoubleArray(steps) { Double.MAX_VALUE }
        for (y in 0 until mask.height) for (x in 0 until mask.width) if (mask[x, y]) {
            val d = hypot(x - cx, y - cy)
            val i = angleIndex(atan2(y - cy, x - cx), steps)
            if (d < minD[i]) minD[i] = d
            if (d > maxD[i]) maxD[i] = d
            if (d >= rIn - bandTol && d < bandStart[i]) bandStart[i] = d
        }
        // A direction is tube when the silhouette spans the band from the inner to the outer edge
        // and stops there. A little reaching inside the inner edge (a fillet where the tube meets
        // a flange) is fine; sticking out past the outer edge means a flange or something else.
        // Real bends aren't perfect circles (reflections on the wall, the tube sitting higher than
        // the reference): the outer edge gets more room. Flanges stick out much further.
        val outTol = max(2.5 * pxPerMm, 0.06 * width)
        val isTube = BooleanArray(steps) { i ->
            maxD[i] >= 0 && bandStart[i] <= rIn + bandTol && maxD[i] >= rOut - outTol && maxD[i] <= rOut + outTol
        }
        if (System.getProperty("p2d.debug") != null) {
            val sb = StringBuilder()
            val per = steps / 72
            for (k in 0 until 72) {
                val idx = (k * per until (k + 1) * per)
                val tube = idx.count { isTube[it] }
                val empty = idx.count { maxD[it] < 0 }
                val wide = idx.count { maxD[it] > rOut + outTol }
                val inner = idx.count { maxD[it] >= 0 && bandStart[it] > rIn + bandTol }
                val narrow = idx.count { maxD[it] >= 0 && maxD[it] < rOut - outTol }
                sb.append(when { tube > per * 0.8 -> 'T'; empty > per / 2 -> '.'; wide >= inner && wide >= narrow -> 'w'; inner >= narrow -> 'i'; else -> 'n' })
            }
            println("DEBUG sectors(5deg from 0): $sb")
        }
        // Hard stops: nothing there, or something sticking out like a flange.
        val flangeTol = max(4.0 * pxPerMm, 0.15 * width)
        val isHard = BooleanArray(steps) { i -> maxD[i] < 0 || maxD[i] > rOut + flangeTol }
        val run = bendRun(isTube, isHard, softGap = steps / 36, hardGap = 3) ?: return null
        if (pass == 0) {
            pass = 1
            refineConcentric(boundary, cx, cy, rIn, rOut, run, steps, pxPerMm)?.let { f ->
                cx = f[0]; cy = f[1]; rIn = f[2]; rOut = f[3]
            }
            continue
        }
        val spanSteps = run.second
        if (System.getProperty("p2d.debug") != null) println("DEBUG sweep run=${run} of $steps = ${spanSteps * 360.0 / steps} deg, rIn=${rIn / pxPerMm} rOut=${rOut / pxPerMm}")
        val angleDeg = spanSteps * 360.0 / steps
        if (angleDeg < 12.0 || angleDeg > 350.0) return null
        val startAngle = run.first * 2 * PI / steps
        val endAngle = (run.first + spanSteps) * 2 * PI / steps

        val dists = boundary.map { hypot(it.x - cx, it.y - cy) }
        // Fit quality along the bend: how far its edges sit from the two circles (median, so a
        // reflection or a peg doesn't dominate), and the share that lies right on them.
        val errs = ArrayList<Double>()
        for ((i, p) in boundary.withIndex()) {
            val idx = angleIndex(atan2(p.y - cy, p.x - cx), steps)
            if (!inRun(idx, run.first, spanSteps, steps)) continue
            errs += min(abs(dists[i] - rIn), abs(dists[i] - rOut))
        }
        if (errs.isEmpty()) return null
        errs.sort()
        val fitErr = errs[errs.size / 2] / pxPerMm
        val coverage = errs.count { it < 1.0 * pxPerMm }.toDouble() / errs.size
        // A straight edge fits a huge circle: that's no bend.
        if (rOut > 0.66 * maxR) return null

        // 4. What lies beyond each end.
        val rc = (rIn + rOut) / 2
        val start = endFeature(mask, cx, cy, rc, width, startAngle, endAngle, -1, run, steps, pxPerMm)
        val end = endFeature(mask, cx, cy, rc, width, endAngle, startAngle, +1, run, steps, pxPerMm)

        return MeasuredSweep(
            radiusMm = rc / pxPerMm,
            angleDeg = angleDeg,
            tubeDiaMm = width / pxPerMm,
            start = start, end = end,
            center = Pt(cx, cy),
            startAngle = startAngle,
            dir = 1,
            fitErrorMm = fitErr,
            coverage = coverage,
        )
        }
    }

    /**
     * Least-squares fit of one centre and two radii to the bend's edge points (Gauss–Newton):
     * each point belongs to the nearer of the two circles. Returns cx, cy, rIn, rOut.
     */
    private fun refineConcentric(
        boundary: List<Pt>, cx0: Double, cy0: Double, rIn0: Double, rOut0: Double,
        run: Pair<Int, Int>, steps: Int, ppm: Double,
    ): DoubleArray? {
        var cx = cx0; var cy = cy0; var rIn = rIn0; var rOut = rOut0
        val pts = boundary.filter { inRun(angleIndex(atan2(it.y - cy0, it.x - cx0), steps), run.first, run.second, steps) }
        if (pts.size < 30) return null
        repeat(8) {
            val a = Array(4) { DoubleArray(4) }
            val b = DoubleArray(4)
            var used = 0
            for (p in pts) {
                val dx = p.x - cx
                val dy = p.y - cy
                val d = hypot(dx, dy)
                if (d < 1e-6) continue
                val inner = abs(d - rIn) < abs(d - rOut)
                val res = d - (if (inner) rIn else rOut)
                if (abs(res) > 3.0 * ppm) continue // a peg or reflection, not the edge
                val j = doubleArrayOf(dx / d, dy / d, if (inner) 1.0 else 0.0, if (inner) 0.0 else 1.0)
                // Residual r = d − R; ∂r/∂cx = −dx/d, ∂r/∂cy = −dy/d, ∂r/∂R = −1.
                val jr = doubleArrayOf(-j[0], -j[1], -j[2], -j[3])
                for (r in 0 until 4) {
                    b[r] -= jr[r] * res
                    for (c in 0 until 4) a[r][c] += jr[r] * jr[c]
                }
                used++
            }
            if (used < 30) return null
            val step = solve4(a, b) ?: return null
            cx += step[0]; cy += step[1]; rIn += step[2]; rOut += step[3]
            if (abs(step[0]) + abs(step[1]) + abs(step[2]) + abs(step[3]) < 0.01) return doubleArrayOf(cx, cy, rIn, rOut)
        }
        return if (rIn > 0 && rOut > rIn) doubleArrayOf(cx, cy, rIn, rOut) else null
    }

    /** Solves a 4×4 linear system by Gaussian elimination with partial pivoting. */
    private fun solve4(a: Array<DoubleArray>, b: DoubleArray): DoubleArray? {
        val n = 4
        val m = Array(n) { r -> DoubleArray(n + 1) { c -> if (c < n) a[r][c] else b[r] } }
        for (col in 0 until n) {
            val piv = (col until n).maxBy { abs(m[it][col]) }
            if (abs(m[piv][col]) < 1e-12) return null
            val tmp = m[col]; m[col] = m[piv]; m[piv] = tmp
            for (r in col + 1 until n) {
                val f = m[r][col] / m[col][col]
                for (c in col..n) m[r][c] -= f * m[col][c]
            }
        }
        val x = DoubleArray(n)
        for (r in n - 1 downTo 0) {
            var sum = m[r][n]
            for (c in r + 1 until n) sum -= m[r][c] * x[c]
            x[r] = sum / m[r][r]
        }
        return x
    }

    /** A clean bend: most of the outline on two concentric arcs, over a real angle. */
    fun isBend(s: MeasuredSweep): Boolean = s.coverage >= 0.6 && s.angleDeg >= 25.0 && s.fitErrorMm < 0.8

    /**
     * Measures what continues the tube beyond the end at [angle]. [side] -1 looks back past the
     * start, +1 forward past the end. Positions are measured along the tangent from the end of the
     * centre line, and across it.
     */
    private fun endFeature(
        mask: BinaryMask, cx: Double, cy: Double, rc: Double, width: Double,
        angle: Double, otherAngle: Double, side: Int, run: Pair<Int, Int>, steps: Int, ppm: Double,
    ): MeasuredEnd? {
        val ux = cos(angle)
        val uy = sin(angle)
        // Tangent pointing away from the bend (the bend runs towards increasing angles).
        val tx = -uy * side
        val ty = ux * side
        val ex = cx + rc * ux
        val ey = cy + rc * uy
        val along = ArrayList<Double>()
        val across = ArrayList<Double>()
        for (y in 0 until mask.height) for (x in 0 until mask.width) if (mask[x, y]) {
            val phi = atan2(y - cy, x - cx)
            val idx = angleIndex(phi, steps)
            if (inRun(idx, run.first, run.second, steps)) continue
            // Each pixel beyond the bend belongs to the nearer end (matters for U-bends, whose
            // ends lie side by side).
            if (angularDistance(phi, angle) > angularDistance(phi, otherAngle)) continue
            val a = (x - ex) * tx + (y - ey) * ty
            if (a < -0.5 * ppm || a > 40 * ppm) continue
            val b = (x - ex) * ux + (y - ey) * uy
            if (abs(b) > 3 * width) continue
            along += a; across += b
        }
        if (along.size < 30) return null
        val sortedAcross = across.sorted()
        val spread = sortedAcross[(across.size * 0.99).toInt().coerceAtMost(across.size - 1)] - sortedAcross[(across.size * 0.01).toInt()]
        // Length: how far the feature keeps at least half its full width. Small clips or pegs
        // sticking out of a flange are narrow, so they don't count.
        val bin = max(1.0, 0.25 * ppm)
        val lo = HashMap<Int, Double>()
        val hi = HashMap<Int, Double>()
        for (i in along.indices) {
            val k = (along[i].coerceAtLeast(0.0) / bin).toInt()
            lo[k] = min(lo[k] ?: Double.MAX_VALUE, across[i])
            hi[k] = max(hi[k] ?: -Double.MAX_VALUE, across[i])
        }
        var last = -1
        var k = 0
        var misses = 0
        while (k <= (hi.keys.maxOrNull() ?: -1)) {
            val wide = (hi[k] ?: Double.NaN) - (lo[k] ?: Double.NaN) >= 0.5 * spread
            if (wide) { last = k; misses = 0 } else if (++misses > 2) break
            k++
        }
        val length = (last + 1) * bin
        if (last < 0 || length < 0.8 * ppm) return null
        return MeasuredEnd(isFlange = spread > 1.15 * width, widthMm = max(spread, width) / ppm, lengthMm = length / ppm)
    }

    private fun angularDistance(a: Double, b: Double): Double {
        var d = abs(a - b) % (2 * PI)
        if (d > PI) d = 2 * PI - d
        return d
    }

    private fun angleIndex(a: Double, steps: Int): Int {
        var t = a
        if (t < 0) t += 2 * PI
        return ((t / (2 * PI)) * steps).toInt().coerceIn(0, steps - 1)
    }

    private fun inRun(i: Int, start: Int, len: Int, steps: Int): Boolean = ((i - start + steps) % steps) < len

    /**
     * Longest run of tube directions on a circle (start, length). Imperfect directions between them
     * are bridged up to [softGap]; directions that are empty or stick out like a flange only up to
     * [hardGap]. The run starts and ends on tube directions.
     */
    private fun bendRun(tube: BooleanArray, hard: BooleanArray, softGap: Int, hardGap: Int): Pair<Int, Int>? {
        val n = tube.size
        if (tube.all { it }) return 0 to n
        val origin = (0 until n).firstOrNull { !tube[it] && hard[it] } ?: (0 until n).first { !tube[it] }
        var bestStart = -1
        var bestLen = 0
        var runStart = -1
        var lastTube = -1
        var softCount = 0
        var hardCount = 0
        for (k in 1..n) {
            val i = (origin + k) % n
            when {
                tube[i] -> {
                    if (runStart < 0) runStart = k
                    lastTube = k
                    softCount = 0; hardCount = 0
                    val len = lastTube - runStart + 1
                    if (len > bestLen) { bestLen = len; bestStart = runStart }
                }
                runStart < 0 -> Unit
                hard[i] -> if (++hardCount > hardGap) { runStart = -1; softCount = 0; hardCount = 0 }
                else -> if (++softCount > softGap) { runStart = -1; softCount = 0; hardCount = 0 }
            }
        }
        if (bestLen == 0) return null
        return ((origin + bestStart) % n) to bestLen
    }

    /** Longest run of true values on a circle, bridging gaps of up to [gapAllowed]. (start, length) */
    private fun longestCircularRun(v: BooleanArray, gapAllowed: Int): Pair<Int, Int>? {
        val n = v.size
        if (v.all { it }) return 0 to n
        // Start scanning just after a false entry so no run is split by the wrap-around.
        val origin = (0 until n).first { !v[it] }
        var bestStart = -1
        var bestLen = 0
        var runStart = -1
        var lastTrue = -1
        for (k in 1..n) {
            val i = (origin + k) % n
            if (v[i]) {
                if (runStart < 0 || k - lastTrue > gapAllowed + 1) runStart = k
                lastTrue = k
                val len = lastTrue - runStart + 1
                if (len > bestLen) { bestLen = len; bestStart = runStart }
            }
        }
        if (bestLen == 0) return null
        return ((origin + bestStart) % n) to bestLen
    }

    private fun boundaryPoints(mask: BinaryMask): List<Pt> {
        val out = ArrayList<Pt>()
        for (y in 0 until mask.height) for (x in 0 until mask.width) {
            if (!mask[x, y]) continue
            val edge = x == 0 || y == 0 || x == mask.width - 1 || y == mask.height - 1 ||
                !mask[x - 1, y] || !mask[x + 1, y] || !mask[x, y - 1] || !mask[x, y + 1]
            if (edge) out += Pt(x.toDouble(), y.toDouble())
        }
        return out
    }

    private fun circleThrough(a: Pt, b: Pt, c: Pt): DoubleArray? {
        val d = 2 * (a.x * (b.y - c.y) + b.x * (c.y - a.y) + c.x * (a.y - b.y))
        if (abs(d) < 1e-6) return null
        val a2 = a.x * a.x + a.y * a.y
        val b2 = b.x * b.x + b.y * b.y
        val c2 = c.x * c.x + c.y * c.y
        val ux = (a2 * (b.y - c.y) + b2 * (c.y - a.y) + c2 * (a.y - b.y)) / d
        val uy = (a2 * (c.x - b.x) + b2 * (a.x - c.x) + c2 * (b.x - a.x)) / d
        return doubleArrayOf(ux, uy, hypot(a.x - ux, a.y - uy))
    }

    /** Algebraic least-squares circle (Kåsa), centred on the points' mean for stability. */
    private fun fitCircle(pts: List<Pt>): DoubleArray? {
        val mx = pts.sumOf { it.x } / pts.size
        val my = pts.sumOf { it.y } / pts.size
        var suu = 0.0; var svv = 0.0; var suv = 0.0; var suuu = 0.0; var svvv = 0.0; var suvv = 0.0; var svuu = 0.0
        for (p in pts) {
            val u = p.x - mx
            val v = p.y - my
            suu += u * u; svv += v * v; suv += u * v
            suuu += u * u * u; svvv += v * v * v; suvv += u * v * v; svuu += v * u * u
        }
        val det = suu * svv - suv * suv
        if (abs(det) < 1e-9) return null
        val r1 = 0.5 * (suuu + suvv)
        val r2 = 0.5 * (svvv + svuu)
        val uc = (r1 * svv - r2 * suv) / det
        val vc = (r2 * suu - r1 * suv) / det
        val r = kotlin.math.sqrt(uc * uc + vc * vc + (suu + svv) / pts.size)
        return doubleArrayOf(uc + mx, vc + my, r)
    }
}
