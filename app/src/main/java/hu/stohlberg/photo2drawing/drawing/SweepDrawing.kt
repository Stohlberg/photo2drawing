package hu.stohlberg.photo2drawing.drawing

import hu.stohlberg.photo2drawing.model.DimKind
import hu.stohlberg.photo2drawing.model.DimRef
import hu.stohlberg.photo2drawing.model.Flange
import hu.stohlberg.photo2drawing.model.Part
import hu.stohlberg.photo2drawing.model.SweepSpec
import hu.stohlberg.photo2drawing.model.TubeShape
import hu.stohlberg.photo2drawing.model.dimText
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Lays out the drawing of a curved tube on A4 landscape: a plan view (path, bend radius, angle,
 * straight pieces, flanges), section A–A through the tube and, when it has flanges, a flange view.
 *
 * Model coordinates are millimetres with y up. The bend's centre is the origin; the path starts
 * at angle 180° (left of the centre) heading up and turns clockwise through the bend angle.
 */
object SweepDrawing {

    private const val H = DrawKit.TEXT_H
    /** Room for dimensions around the plan view, and the gap to the section view (paper mm). */
    private const val PLAN_MARGIN = 14.0
    private const val GAP = 22.0
    private const val ROW_GAP = 16.0

    fun sheet(part: Part, title: TitleInfo): Sheet {
        val sw = part.sweep ?: return Sheet(RevolveDrawing.A4_W, RevolveDrawing.A4_H, emptyList(), 1.0)
        val geo = Geometry(sw)
        val sectionSize = crossSectionSize(sw)
        val flangeSize = flangeViewSize(sw)

        // Pick the largest ISO scale at which plan + section (+ flange view) fit the drawing area;
        // the side views stack vertically, or sit side by side when stacking is too tall.
        val planW = geo.maxX - geo.minX
        val planH = geo.maxY - geo.minY
        fun sideSize(s: Double, row: Boolean): Pair<Double, Double> {
            val sec = sectionSize.first * s to sectionSize.second * s + 24
            val fl = flangeSize?.let { it.first * s to it.second * s + 24 } ?: return sec.first to sec.second
            return if (row) (sec.first + ROW_GAP + fl.first) to max(sec.second, fl.second)
            else max(sec.first, fl.first) to (sec.second + 12 + fl.second)
        }
        var scale = RevolveDrawing.SCALES.last()
        var row = false
        search@ for (s in RevolveDrawing.SCALES) for (r in listOf(false, true)) {
            val (sw2, sh2) = sideSize(s, r)
            val w = planW * s + 2 * PLAN_MARGIN + GAP + sw2 + 10
            val h = max(planH * s + 40, sh2)
            if (w <= 257 && h <= 136) { scale = s; row = r; break@search }
        }

        val kit = DrawKit()
        val (sideW, sideH) = sideSize(scale, row)
        val total = planW * scale + 2 * PLAN_MARGIN + GAP + sideW
        val left = 20.0 + (257.0 - total) / 2 + PLAN_MARGIN
        val areaTop = 24.0
        val areaBottom = 158.0
        val planTop = areaTop + (areaBottom - areaTop - planH * scale) / 2
        // Paper position of the bend's centre.
        val ox = left - geo.minX * scale
        val oy = planTop + geo.maxY * scale
        planView(kit, sw, geo, ox, oy, scale)

        val sideLeft = left + planW * scale + PLAN_MARGIN + GAP
        val top = areaTop + (areaBottom - areaTop - sideH) / 2
        val secW = sectionSize.first * scale
        val secH = sectionSize.second * scale
        if (flangeSize == null) {
            sectionView(kit, sw, sideLeft + sideW / 2, top + secH / 2, scale)
        } else if (row) {
            val flW = flangeSize.first * scale
            sectionView(kit, sw, sideLeft + secW / 2, top + secH / 2, scale)
            flangeView(kit, sw, sideLeft + secW + ROW_GAP + flW / 2, top + flangeSize.second * scale / 2, scale)
        } else {
            sectionView(kit, sw, sideLeft + sideW / 2, top + secH / 2, scale)
            flangeView(kit, sw, sideLeft + sideW / 2, top + secH + 24 + 12 + flangeSize.second * scale / 2, scale)
        }
        kit.frameAndTitle(title, scale)
        return Sheet(RevolveDrawing.A4_W, RevolveDrawing.A4_H, kit.entities, scale)
    }

    /** All views at 1:1, without frame, for CAD. */
    fun trueSize(part: Part): Sheet {
        val sw = part.sweep ?: return Sheet(100.0, 100.0, emptyList(), 1.0)
        val geo = Geometry(sw)
        val kit = DrawKit()
        val ox = 30 - geo.minX
        val oy = 30 + geo.maxY
        planView(kit, sw, geo, ox, oy, 1.0)
        val sec = crossSectionSize(sw)
        val sx = ox + geo.maxX + 40 + sec.first / 2
        sectionView(kit, sw, sx, oy - geo.maxY + sec.second / 2 + 10, 1.0)
        flangeViewSize(sw)?.let { fs -> flangeView(kit, sw, sx, oy - geo.maxY + sec.second + 50 + fs.second / 2, 1.0) }
        val w = sx + max(sec.first, flangeViewSize(sw)?.first ?: 0.0) / 2 + 40
        val h = oy - geo.minY + 40 + sec.second
        return Sheet(w, max(h, oy - geo.minY + 40), kit.entities, 1.0)
    }

    /**
     * For CAD's Sweep command: the path (layer PATH) and, beside it, the cross-section (layer
     * PROFILE) and flange outline, at 1:1. The profile must be placed square to the path's start.
     */
    fun pathAndProfile(part: Part): Sheet {
        val sw = part.sweep ?: return Sheet(100.0, 100.0, emptyList(), 1.0)
        val geo = Geometry(sw)
        val kit = DrawKit()
        val ox = 20 - geo.minX
        val oy = 20 + geo.maxY
        fun px(x: Double) = ox + x
        fun py(y: Double) = oy - y
        // Path: straight, arc, straight.
        kit.line(px(geo.s.first), py(geo.s.second), px(geo.a.first), py(geo.a.second), Layer.PATH)
        kit.arc(px(0.0), py(0.0), sw.radius.value, geo.a1Deg, geo.a0Deg, Layer.PATH)
        kit.line(px(geo.b.first), py(geo.b.second), px(geo.e.first), py(geo.e.second), Layer.PATH)
        val sec = crossSectionSize(sw)
        val sx = px(geo.maxX) + 30 + sec.first / 2
        val sy = py(geo.maxY) + sec.second / 2
        profileOutline(kit, sw, sx, sy, 1.0, Layer.PROFILE)
        kit.text(sx, sy + sec.second / 2 + 8, "PROFILE: place square to the path at its start, then Sweep", h = 3.0)
        flangeViewSize(sw)?.let { fs ->
            val fy = sy + sec.second / 2 + 20 + fs.second / 2
            flangeOutline(kit, sw, sx, fy, 1.0, sw.flangeStart ?: sw.flangeEnd!!, Layer.PROFILE)
            kit.text(sx, fy + fs.second / 2 + 8, "FLANGE: extrude by its thickness at each end", h = 3.0)
        }
        val w = sx + max(sec.first, flangeViewSize(sw)?.first ?: 0.0) / 2 + 30
        val h = max(py(geo.minY), sy + sec.second / 2 + (flangeViewSize(sw)?.second ?: 0.0) + 40) + 20
        return Sheet(w, h, kit.entities, 1.0)
    }

    /** The tube's outline in model millimetres (y up, bend centre at the origin), for screens. */
    data class Outline(
        val edges: List<List<Pair<Double, Double>>>,
        val centerLine: List<Pair<Double, Double>>,
        /** Where each dimension's tag goes. */
        val anchors: Map<DimRef, Pair<Double, Double>>,
        val minX: Double, val maxX: Double, val minY: Double, val maxY: Double,
    )

    fun outline(sw: SweepSpec): Outline {
        val g = Geometry(sw)
        val half = sw.tubeDia.value / 2
        fun arcPts(r: Double) = (0..64).map { i -> g.at(g.a1 + (g.a0 - g.a1) * i / 64, r) }
        val edges = mutableListOf(arcPts(g.rc + half), arcPts(g.rc - half))
        for ((from, to, n) in listOf(Triple(g.s, g.a, g.n0), Triple(g.b, g.e, g.n1))) {
            if (abs(from.first - to.first) + abs(from.second - to.second) < 1e-9) continue
            for (off in listOf(half, -half)) edges += listOf(from.first + n.first * off to from.second + n.second * off, to.first + n.first * off to to.second + n.second * off)
        }
        val ends = listOf(Triple(g.s, g.n0, (-g.t0.first) to (-g.t0.second)) to sw.flangeStart, Triple(g.e, g.n1, g.t1) to sw.flangeEnd)
        val anchors = mutableMapOf<DimRef, Pair<Double, Double>>()
        for ((idx, pair) in ends.withIndex()) {
            val (end, f) = pair
            val (p, n, out) = end
            if (f != null) {
                val c = g.flangeCorners(p, n, out, f)
                edges += listOf(c[0], c[1], c[2], c[3], c[0])
                anchors[DimRef.FlangeDia(idx == 0)] = (p.first + out.first * (f.thickness.value + 7)) to (p.second + out.second * (f.thickness.value + 7))
                anchors[DimRef.FlangeThickness(idx == 0)] = (c[3].first + n.first * 7) to (c[3].second + n.second * 7)
            } else {
                edges += listOf(p.first + n.first * half to p.second + n.second * half, p.first - n.first * half to p.second - n.second * half)
            }
        }
        val center = buildList {
            add(g.s); add(g.a)
            for (i in 0..64) add(g.at(g.a0 - (g.a0 - g.a1) * i / 64, g.rc))
            add(g.e)
        }
        val mid = (g.a0 + g.a1) / 2
        val third = g.a0 - (g.a0 - g.a1) / 3
        val twoThirds = g.a0 - 2 * (g.a0 - g.a1) / 3
        anchors[DimRef.BendRadius] = g.at(mid, g.rc * 0.5)
        anchors[DimRef.BendAngle] = g.at(mid, g.rc + half + 9)
        anchors[DimRef.TubeDia] = g.at(third, g.rc + half + 7)
        anchors[DimRef.TubeWall] = g.at(twoThirds, g.rc - half - 7)
        if (sw.straightStart != null) anchors[DimRef.Straight(true)] = ((g.s.first + g.a.first) / 2 + g.n0.first * (half + 7)) to ((g.s.second + g.a.second) / 2 + g.n0.second * (half + 7))
        if (sw.straightEnd != null) anchors[DimRef.Straight(false)] = ((g.b.first + g.e.first) / 2 + g.n1.first * (half + 7)) to ((g.b.second + g.e.second) / 2 + g.n1.second * (half + 7))
        val all = edges.flatten() + anchors.values
        return Outline(edges, center, anchors, all.minOf { it.first }, all.maxOf { it.first }, all.minOf { it.second }, all.maxOf { it.second })
    }

    // ---------- geometry ----------

    /** Path and outline in model millimetres (y up). */
    private class Geometry(val sw: SweepSpec) {
        val rc = sw.radius.value
        val theta = sw.angle.value
        val a0Deg = 180.0
        val a1Deg = 180.0 - theta
        val a0 = Math.toRadians(a0Deg)
        val a1 = Math.toRadians(a1Deg)
        /** Travel direction at angle a for the clockwise bend. */
        fun travel(a: Double) = sin(a) to -cos(a)
        fun at(a: Double, r: Double) = r * cos(a) to r * sin(a)
        val a = at(a0, rc)
        val b = at(a1, rc)
        val ls = sw.straightStart?.value ?: 0.0
        val le = sw.straightEnd?.value ?: 0.0
        val t0 = travel(a0)
        val t1 = travel(a1)
        /** Path start and end. */
        val s = (a.first - t0.first * ls) to (a.second - t0.second * ls)
        val e = (b.first + t1.first * le) to (b.second + t1.second * le)
        /** Radial (outward) directions used for the straight pieces' sides. */
        val n0 = cos(a0) to sin(a0)
        val n1 = cos(a1) to sin(a1)

        val points: List<Pair<Double, Double>> = buildList {
            val half = sw.tubeDia.value / 2
            for (i in 0..96) {
                val ang = a1 + (a0 - a1) * i / 96
                add(at(ang, rc + half)); add(at(ang, rc - half))
            }
            for ((p, n) in listOf(s to n0, e to n1)) {
                add(p.first + n.first * half to p.second + n.second * half)
                add(p.first - n.first * half to p.second - n.second * half)
            }
            sw.flangeStart?.let { addAll(flangeCorners(s, n0, -t0.first to -t0.second, it)) }
            sw.flangeEnd?.let { addAll(flangeCorners(e, n1, t1, it)) }
            add(0.0 to 0.0)
        }
        val minX = points.minOf { it.first }
        val maxX = points.maxOf { it.first }
        val minY = points.minOf { it.second }
        val maxY = points.maxOf { it.second }

        /** Flange plate at end point p: across along n, outward along out. Inner-left, inner-right, outer-right, outer-left. */
        fun flangeCorners(p: Pair<Double, Double>, n: Pair<Double, Double>, out: Pair<Double, Double>, f: Flange): List<Pair<Double, Double>> {
            val hw = f.diameter.value / 2
            val t = f.thickness.value
            return listOf(
                (p.first + n.first * hw) to (p.second + n.second * hw),
                (p.first - n.first * hw) to (p.second - n.second * hw),
                (p.first - n.first * hw + out.first * t) to (p.second - n.second * hw + out.second * t),
                (p.first + n.first * hw + out.first * t) to (p.second + n.second * hw + out.second * t),
            )
        }
    }

    // ---------- plan view ----------

    private fun planView(kit: DrawKit, sw: SweepSpec, g: Geometry, ox: Double, oy: Double, s: Double) {
        fun px(x: Double) = ox + x * s
        fun py(y: Double) = oy - y * s
        fun lineM(p: Pair<Double, Double>, q: Pair<Double, Double>, layer: Layer) = kit.line(px(p.first), py(p.second), px(q.first), py(q.second), layer)
        val half = sw.tubeDia.value / 2
        val inner = (half - sw.wall.value).coerceAtLeast(0.0)
        val insideLayer = if (sw.shape == TubeShape.U) Layer.OUTLINE else Layer.HIDDEN

        // Bend: outer and inner edges, and the wall's inside (hidden unless the channel is open on top).
        kit.arc(px(0.0), py(0.0), (g.rc + half) * s, g.a1Deg, g.a0Deg, Layer.OUTLINE)
        kit.arc(px(0.0), py(0.0), (g.rc - half) * s, g.a1Deg, g.a0Deg, Layer.OUTLINE)
        if (inner > 0) {
            kit.arc(px(0.0), py(0.0), (g.rc + inner) * s, g.a1Deg, g.a0Deg, insideLayer)
            kit.arc(px(0.0), py(0.0), (g.rc - inner) * s, g.a1Deg, g.a0Deg, insideLayer)
        }
        // Straight pieces, their sides offset along the radial direction at each end of the bend.
        for ((from, to, n) in listOf(Triple(g.s, g.a, g.n0), Triple(g.b, g.e, g.n1))) {
            if (abs(from.first - to.first) + abs(from.second - to.second) < 1e-9) continue
            for (off in listOf(half, -half)) lineM(from.first + n.first * off to from.second + n.second * off, to.first + n.first * off to to.second + n.second * off, Layer.OUTLINE)
            if (inner > 0) for (off in listOf(inner, -inner)) {
                lineM(from.first + n.first * off to from.second + n.second * off, to.first + n.first * off to to.second + n.second * off, insideLayer)
            }
            // Where the straight piece meets the bend.
            lineM(to.first + n.first * half to to.second + n.second * half, to.first - n.first * half to to.second - n.second * half, Layer.THIN)
        }
        // Ends: a flange plate or the tube's open end.
        val starts = listOf(Triple(g.s, g.n0, (-g.t0.first) to (-g.t0.second)) to sw.flangeStart, Triple(g.e, g.n1, g.t1) to sw.flangeEnd)
        for ((end, f) in starts) {
            val (p, n, out) = end
            if (f != null) {
                val c = g.flangeCorners(p, n, out, f)
                for (i in 0 until 4) lineM(c[i], c[(i + 1) % 4], Layer.OUTLINE)
            } else {
                lineM(p.first + n.first * half to p.second + n.second * half, p.first - n.first * half to p.second - n.second * half, Layer.OUTLINE)
            }
        }

        // Centre line along the path, the bend's centre mark and its radial lines.
        kit.arc(px(0.0), py(0.0), g.rc * s, g.a1Deg, g.a0Deg, Layer.CENTER)
        val ext = 3.0 / s
        lineM(g.s.first - g.t0.first * ext to g.s.second - g.t0.second * ext, g.a, Layer.CENTER)
        lineM(g.b, g.e.first + g.t1.first * ext to g.e.second + g.t1.second * ext, Layer.CENTER)
        kit.line(px(0.0) - 4, py(0.0), px(0.0) + 4, py(0.0), Layer.CENTER)
        kit.line(px(0.0), py(0.0) - 4, px(0.0), py(0.0) + 4, Layer.CENTER)

        // Dimensions: radius, angle, straight pieces, flanges.
        val reach = max(half, max(sw.flangeStart?.diameter?.value ?: 0.0, sw.flangeEnd?.diameter?.value ?: 0.0) / 2)
        val midDeg = (g.a0Deg + g.a1Deg) / 2
        kit.dimRadius(px(0.0), py(0.0), g.rc * s, midDeg, dimText(sw.radius, DimKind.RADIUS))
        if (g.theta < 359) {
            val ra = g.rc * s + reach * s + 10
            for (deg in listOf(g.a0Deg, g.a1Deg)) {
                val r = Math.toRadians(deg)
                kit.line(px(0.0) + cos(r) * (g.rc + reach) * s + cos(r), py(0.0) - sin(r) * (g.rc + reach) * s - sin(r),
                    px(0.0) + cos(r) * (ra + 2), py(0.0) - sin(r) * (ra + 2), Layer.DIM)
                kit.line(px(0.0), py(0.0), px(0.0) + cos(r) * (g.rc - half) * s, py(0.0) - sin(r) * (g.rc - half) * s, Layer.THIN)
            }
            kit.dimAngle(px(0.0), py(0.0), ra, g.a1Deg, g.a0Deg, dimText(sw.angle, DimKind.ANGLE))
        }
        // Straight pieces: dimensioned on the outside of the bend.
        sw.straightStart?.takeIf { it.value > 0 }?.let { d ->
            val side = sideOf(px(g.s.first), py(g.s.second), px(g.a.first), py(g.a.second), g.n0.first, -g.n0.second)
            kit.dimAligned(px(g.s.first), py(g.s.second), px(g.a.first), py(g.a.second), side * (reach * s + 8), dimText(d, DimKind.LENGTH))
        }
        sw.straightEnd?.takeIf { it.value > 0 }?.let { d ->
            val side = sideOf(px(g.b.first), py(g.b.second), px(g.e.first), py(g.e.second), g.n1.first, -g.n1.second)
            kit.dimAligned(px(g.b.first), py(g.b.second), px(g.e.first), py(g.e.second), side * (reach * s + 8), dimText(d, DimKind.LENGTH))
        }
        val same = sw.flangeStart != null && sw.flangeStart == sw.flangeEnd
        for ((idx, pair) in starts.withIndex()) {
            val (end, f) = pair
            f ?: continue
            if (same && idx == 1) continue // identical flanges: dimensioned once, as "2×"
            val (p, n, out) = end
            val c = g.flangeCorners(p, n, out, f)
            val prefix = if (same) "2× " else ""
            // Across the flange's outer face, on the far side from the tube.
            kit.dimAligned(px(c[3].first), py(c[3].second), px(c[2].first), py(c[2].second),
                8.0 * sideOf(px(c[3].first), py(c[3].second), px(c[2].first), py(c[2].second), out.first, -out.second),
                prefix + dimText(f.diameter, DimKind.DIAMETER))
            // Thickness along the flange's edge on the outside of the bend.
            kit.dimAligned(px(c[0].first), py(c[0].second), px(c[3].first), py(c[3].second),
                7.0 * sideOf(px(c[0].first), py(c[0].second), px(c[3].first), py(c[3].second), n.first, -n.second),
                prefix + dimText(f.thickness, DimKind.LENGTH))
        }

        // Cutting plane A–A across the tube a third of the way along (the angle's label is mid-way).
        val m = Math.toRadians(g.a0Deg - g.theta / 3)
        val outer = g.rc + half
        val innerR = g.rc - half
        val cos0 = cos(m)
        val sin0 = sin(m)
        kit.line(px(cos0 * outer) + cos0 * 2, py(sin0 * outer) - sin0 * 2, px(cos0 * outer) + cos0 * 8, py(sin0 * outer) - sin0 * 8, Layer.CUT)
        kit.line(px(cos0 * innerR) - cos0 * 2, py(sin0 * innerR) + sin0 * 2, px(cos0 * innerR) - cos0 * 7, py(sin0 * innerR) + sin0 * 7, Layer.CUT)
        kit.text(px(cos0 * outer) + cos0 * 12, py(sin0 * outer) - sin0 * 12, "A", h = 5.0, bold = true)
        kit.text(px(cos0 * innerR) - cos0 * 11, py(sin0 * innerR) + sin0 * 11, "A", h = 5.0, bold = true)

        kit.text(px((g.minX + g.maxX) / 2), py(g.minY) + 16, "PLAN VIEW", h = 4.2, bold = true)
    }

    /** +1 if direction (wx, wy) on paper lies to the left of a→b (DrawKit's positive offset), else −1. */
    private fun sideOf(ax: Double, ay: Double, bx: Double, by: Double, wx: Double, wy: Double): Double {
        val ux = bx - ax
        val uy = by - ay
        return if (uy * wx + (-ux) * wy >= 0) 1.0 else -1.0
    }

    // ---------- section and flange ----------

    /** Width and height of the cross-section in model mm. */
    private fun crossSectionSize(sw: SweepSpec): Pair<Double, Double> = when (sw.shape) {
        TubeShape.FULL -> sw.tubeDia.value to sw.tubeDia.value
        TubeShape.HALF -> sw.tubeDia.value to sw.tubeDia.value / 2
        TubeShape.U -> sw.tubeDia.value to sw.tubeDia.value / 2
    }

    private fun flangeViewSize(sw: SweepSpec): Pair<Double, Double>? {
        val f = sw.flangeStart ?: sw.flangeEnd ?: return null
        val d = f.diameter.value
        return when (sw.shape) {
            TubeShape.FULL -> d to d
            TubeShape.HALF -> d to d / 2
            TubeShape.U -> d to (sw.tubeDia.value / 2 + (d - sw.tubeDia.value) / 2)
        }
    }

    /** Closed outline(s) of the cross-section, centred at (cx, cy) on paper. */
    private fun profileRings(sw: SweepSpec, cx: Double, cy: Double, s: Double): List<List<Pair<Double, Double>>> {
        val ro = sw.tubeDia.value / 2 * s
        val ri = (sw.tubeDia.value / 2 - sw.wall.value).coerceAtLeast(0.0) * s
        val w = sw.wall.value * s
        return when (sw.shape) {
            TubeShape.FULL -> listOf(circle(cx, cy, ro), circle(cx, cy, ri))
            TubeShape.HALF -> {
                // Arch, open side down; base on the line y = cy + h/2.
                val by = cy + ro / 2
                listOf(buildList {
                    for (i in 0..48) { val a = Math.PI * i / 48; add(cx + ro * cos(a) to by - ro * sin(a)) }
                    for (i in 48 downTo 0) { val a = Math.PI * i / 48; add(cx + ri * cos(a) to by - ri * sin(a)) }
                })
            }
            TubeShape.U -> {
                val h = ro // depth = half the width
                val top = cy - h / 2
                val bot = cy + h / 2
                listOf(listOf(
                    cx - ro to top, cx - ro + w to top, cx - ro + w to bot - w, cx + ro - w to bot - w,
                    cx + ro - w to top, cx + ro to top, cx + ro to bot, cx - ro to bot,
                ))
            }
        }
    }

    private fun circle(cx: Double, cy: Double, r: Double): List<Pair<Double, Double>> =
        (0 until 96).map { i -> val a = 2 * Math.PI * i / 96; (cx + r * cos(a)) to (cy - r * sin(a)) }

    private fun profileOutline(kit: DrawKit, sw: SweepSpec, cx: Double, cy: Double, s: Double, layer: Layer) {
        val ro = sw.tubeDia.value / 2 * s
        val ri = (sw.tubeDia.value / 2 - sw.wall.value).coerceAtLeast(0.0) * s
        when (sw.shape) {
            TubeShape.FULL -> { kit.entities += Circle(cx, cy, ro, layer); if (ri > 0) kit.entities += Circle(cx, cy, ri, layer) }
            TubeShape.HALF -> {
                val by = cy + ro / 2
                kit.arc(cx, by, ro, 0.0, 180.0, layer); kit.arc(cx, by, ri, 0.0, 180.0, layer)
                kit.line(cx - ro, by, cx - ri, by, layer); kit.line(cx + ri, by, cx + ro, by, layer)
            }
            TubeShape.U -> profileRings(sw, cx, cy, s).forEach { ring -> ring.indices.forEach { i ->
                val p = ring[i]; val q = ring[(i + 1) % ring.size]; kit.line(p.first, p.second, q.first, q.second, layer)
            } }
        }
    }

    private fun sectionView(kit: DrawKit, sw: SweepSpec, cx: Double, cy: Double, s: Double) {
        profileOutline(kit, sw, cx, cy, s, Layer.OUTLINE)
        kit.hatch(profileRings(sw, cx, cy, s))
        val ro = sw.tubeDia.value / 2 * s
        val ri = (sw.tubeDia.value / 2 - sw.wall.value).coerceAtLeast(0.0) * s
        val (_, hgt) = crossSectionSize(sw).let { it.first * s to it.second * s }
        val bottom = cy + hgt / 2
        when (sw.shape) {
            TubeShape.FULL -> {
                kit.line(cx - ro - 3, cy, cx + ro + 3, cy, Layer.CENTER)
                kit.line(cx, cy - ro - 3, cx, cy + ro + 3, Layer.CENTER)
            }
            else -> kit.line(cx, cy - hgt / 2 - 3, cx, bottom + 3, Layer.CENTER)
        }
        // Outside diameter (or width) below, wall thickness at the right.
        val outer = if (sw.shape == TubeShape.U) DimKind.LENGTH else DimKind.DIAMETER
        kit.dimAligned(cx - ro, bottom, cx + ro, bottom, -8.0, dimText(sw.tubeDia, outer))
        val wy = if (sw.shape == TubeShape.FULL) cy else bottom
        kit.dimAligned(cx + ri, wy, cx + ro, wy, if (sw.shape == TubeShape.FULL) 4.0 else -16.0, dimText(sw.wall, DimKind.LENGTH))
        kit.text(cx, bottom + 22, "SECTION A–A", h = 4.2, bold = true)
    }

    private fun flangeOutline(kit: DrawKit, sw: SweepSpec, cx: Double, cy: Double, s: Double, f: Flange, layer: Layer) {
        val ro = f.diameter.value / 2 * s
        val ri = (sw.tubeDia.value / 2 - sw.wall.value).coerceAtLeast(0.0) * s
        when (sw.shape) {
            TubeShape.FULL -> { kit.entities += Circle(cx, cy, ro, layer); if (ri > 0) kit.entities += Circle(cx, cy, ri, layer) }
            TubeShape.HALF -> {
                val by = cy + ro / 2
                kit.arc(cx, by, ro, 0.0, 180.0, layer); if (ri > 0) kit.arc(cx, by, ri, 0.0, 180.0, layer)
                kit.line(cx - ro, by, cx - ri, by, layer); kit.line(cx + ri, by, cx + ro, by, layer)
            }
            TubeShape.U -> {
                val (_, h) = flangeViewSize(sw)!!
                val top = cy - h * s / 2
                val bot = cy + h * s / 2
                val w = sw.wall.value * s
                val half = sw.tubeDia.value / 2 * s
                val chBottom = top + (sw.tubeDia.value / 2 - sw.wall.value) * s
                val pts = listOf(cx - ro to top, cx - half + w to top, cx - half + w to chBottom, cx + half - w to chBottom,
                    cx + half - w to top, cx + ro to top, cx + ro to bot, cx - ro to bot)
                pts.indices.forEach { i -> val p = pts[i]; val q = pts[(i + 1) % pts.size]; kit.line(p.first, p.second, q.first, q.second, layer) }
            }
        }
    }

    private fun flangeView(kit: DrawKit, sw: SweepSpec, cx: Double, cy: Double, s: Double) {
        val f = sw.flangeStart ?: sw.flangeEnd ?: return
        flangeOutline(kit, sw, cx, cy, s, f, Layer.OUTLINE)
        val (_, h) = flangeViewSize(sw)!!
        val bottom = cy + h * s / 2
        val ro = f.diameter.value / 2 * s
        kit.line(cx, cy - h * s / 2 - 3, cx, bottom + 3, Layer.CENTER)
        val both = sw.flangeStart != null && sw.flangeEnd != null
        val label = (if (both && sw.flangeStart == sw.flangeEnd) "2× " else "") + dimText(f.diameter, DimKind.DIAMETER)
        kit.dimAligned(cx - ro, bottom, cx + ro, bottom, -8.0, label)
        val title = if (both && sw.flangeStart != sw.flangeEnd) "START FLANGE" else "FLANGE"
        kit.text(cx, bottom + 18, title, h = 4.2, bold = true)
    }
}
