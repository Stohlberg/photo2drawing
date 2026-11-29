package hu.stohlberg.photo2drawing.drawing

import hu.stohlberg.photo2drawing.model.Dim
import hu.stohlberg.photo2drawing.model.Part
import hu.stohlberg.photo2drawing.model.dimText
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sqrt

/** Title block contents. */
data class TitleInfo(val name: String, val material: String, val generalTolerance: String, val date: String)

/**
 * Lays out the technical drawing of a turned part: a side view (a full section when the part has
 * a bore), an end view, all dimensions, a frame and a title block on A4 landscape.
 */
object RevolveDrawing {

    const val A4_W = 297.0
    const val A4_H = 210.0
    private const val TEXT_H = 3.5
    private const val ARROW = 3.0
    private const val HATCH_SPACING = 2.5

    /** Preferred ISO scales, largest first. */
    val SCALES = listOf(10.0, 5.0, 2.0, 1.0, 0.5, 0.2, 0.1, 0.05, 0.02)

    fun scaleLabel(s: Double): String = if (s >= 1) "${fmtScale(s)}:1" else "1:${fmtScale(1 / s)}"
    private fun fmtScale(v: Double) = if (abs(v - v.roundToLong()) < 1e-9) v.roundToLong().toString() else v.toString()

    /** The full A4 sheet. */
    fun sheet(part: Part, title: TitleInfo): Sheet {
        val geo = Geometry(part)
        val scale = chooseScale(geo)
        val b = Builder(scale)

        // Horizontal layout: main view, a gap, then the end view; centred in the drawing area.
        val mainW = geo.length * scale
        val endW = geo.maxR * 2 * scale
        val gap = 30.0
        val areaLeft = 20.0
        val areaRight = 277.0
        val total = mainW + gap + endW
        val startX = areaLeft + (areaRight - areaLeft - total) / 2 + 4
        val areaTop = 22.0
        val areaBottom = 160.0
        val above = if (geo.blindBore) 16.0 else 6.0
        val below = 30.0
        val mainH = geo.maxR * 2 * scale
        val axisY = areaTop + above + mainH / 2 + ((areaBottom - areaTop) - (above + mainH + below)) / 2

        b.mainView(geo, startX, axisY, dimensions = true)
        b.endView(geo, startX + mainW + gap + endW / 2, axisY, labels = true)
        b.frameAndTitle(title, scale)
        return Sheet(A4_W, A4_H, b.entities, scale)
    }

    /**
     * All views at true size (1:1) without frame, for importing into CAD.
     * Origin: the left end of the axis sits at (20, 20 + largest radius + 20).
     */
    fun trueSize(part: Part): Sheet {
        val geo = Geometry(part)
        val b = Builder(1.0)
        val axisY = 20.0 + geo.maxR + 20.0
        b.mainView(geo, 20.0, axisY, dimensions = true)
        b.endView(geo, 20.0 + geo.length + 30.0 + geo.maxR, axisY, labels = false)
        val w = 20.0 + geo.length + 30.0 + geo.maxR * 2 + 20.0
        val h = axisY + geo.maxR + 50.0
        return Sheet(w, h, b.entities, 1.0)
    }

    /**
     * The half profile above the axis at 1:1 as a closed outline of (x, r) points, plus nothing
     * else: revolving it around the x axis in CAD gives the solid.
     */
    fun halfProfile(part: Part): List<Pair<Double, Double>> {
        val geo = Geometry(part)
        val outer = mutableListOf<Pair<Double, Double>>()
        for (iv in geo.intervals) {
            outer += iv.a to iv.roA
            outer += iv.b to iv.roB
        }
        val inner = mutableListOf<Pair<Double, Double>>()
        for (iv in geo.intervals.reversed()) {
            inner += iv.b to iv.inner
            inner += iv.a to iv.inner
        }
        return dedupe(outer + inner)
    }

    /** Drops repeated points and points in the middle of a straight edge. */
    private fun dedupe(pts: List<Pair<Double, Double>>): List<Pair<Double, Double>> {
        val out = mutableListOf<Pair<Double, Double>>()
        for (p in pts) {
            val last = out.lastOrNull()
            if (last == null || abs(last.first - p.first) > 1e-9 || abs(last.second - p.second) > 1e-9) out += p
        }
        if (out.size > 1 && out.first() == out.last()) out.removeAt(out.size - 1)
        var changed = true
        while (changed && out.size > 3) {
            changed = false
            for (i in out.indices) {
                val a = out[(i - 1 + out.size) % out.size]
                val b = out[i]
                val c = out[(i + 1) % out.size]
                val cross = (b.first - a.first) * (c.second - a.second) - (b.second - a.second) * (c.first - a.first)
                if (abs(cross) < 1e-9) { out.removeAt(i); changed = true; break }
            }
        }
        return out
    }

    private fun chooseScale(geo: Geometry): Double {
        for (s in SCALES) {
            val w = 8 + geo.length * s + 30 + geo.maxR * 2 * s + 8
            val above = if (geo.blindBore) 16.0 else 6.0
            val h = above + geo.maxR * 2 * s + 30
            // Keep dimension text readable but don't blow tiny parts up beyond 10:1.
            if (w <= 250 && h <= 136) return s
        }
        return SCALES.last()
    }

    /** Interval between two consecutive "events" (section ends, bore ends) along the axis. */
    private class Interval(val a: Double, val b: Double, val roA: Double, val roB: Double, val inner: Double)

    /** The part's profile in a form convenient for drawing. All values in mm, radii not diameters. */
    private class Geometry(part: Part) {
        val segments = part.segments
        val bounds: List<Double> = buildList {
            var x = 0.0
            add(x)
            for (s in segments) { x += s.length.value; add(x) }
        }
        val length = bounds.last()
        val maxR = (part.maxDiameter / 2).coerceAtLeast(0.5)
        val bore = part.bore
        val rb = (bore?.diameter?.value ?: 0.0) / 2
        val boreFrom: Double
        val boreTo: Double
        init {
            val len = part.boreLength
            if (bore == null) { boreFrom = 0.0; boreTo = 0.0 } else if (bore.fromRight) { boreFrom = length - len; boreTo = length } else { boreFrom = 0.0; boreTo = len }
        }
        val hasBore = bore != null && rb > 0 && boreTo > boreFrom
        val blindBore = hasBore && !part.isThroughBore
        val boreDia: Dim? = bore?.diameter
        val boreDepth: Dim? = bore?.depth
        val opensRight = hasBore && boreTo >= length - 1e-9

        /** Outer radius at x, approached from the left (side = -1) or right (side = +1). */
        fun outerR(x: Double, side: Int): Double {
            if (side < 0 && x <= 1e-9) return 0.0
            if (side > 0 && x >= length - 1e-9) return 0.0
            for (i in segments.indices) {
                val a = bounds[i]
                val b = bounds[i + 1]
                val inside = if (side < 0) x > a + 1e-9 && x <= b + 1e-9 else x >= a - 1e-9 && x < b - 1e-9
                if (inside) {
                    val s = segments[i]
                    val t = if (b - a > 1e-12) (x - a) / (b - a) else 0.0
                    return (s.dStart.value + (s.diameterAtEnd - s.dStart.value) * t) / 2
                }
            }
            return 0.0
        }

        fun boreCovers(x: Double) = hasBore && x > boreFrom + 1e-9 && x < boreTo - 1e-9

        val intervals: List<Interval> = run {
            val xs = (bounds + listOfNotNull(boreFrom.takeIf { hasBore }, boreTo.takeIf { hasBore }))
                .map { (it * 1e6).roundToLong() / 1e6 }.distinct().sorted()
            xs.zipWithNext().filter { (a, b) -> b - a > 1e-9 }.map { (a, b) ->
                val mid = (a + b) / 2
                Interval(a, b, outerR(a, +1), outerR(b, -1), if (boreCovers(mid)) rb else 0.0)
            }
        }
    }

    private class Builder(val s: Double) {
        val entities = mutableListOf<Entity>()

        fun line(x1: Double, y1: Double, x2: Double, y2: Double, layer: Layer) {
            if (abs(x1 - x2) < 1e-9 && abs(y1 - y2) < 1e-9) return
            entities += Line(x1, y1, x2, y2, layer)
        }

        fun text(x: Double, y: Double, v: String, h: Double = TEXT_H, rot: Double = 0.0, align: HAlign = HAlign.CENTER,
                 masked: Boolean = false, bold: Boolean = false, layer: Layer = Layer.TEXT) {
            entities += Text(x, y, h, v, rot, align, layer, masked, bold)
        }

        fun arrow(tipX: Double, tipY: Double, dx: Double, dy: Double) {
            val bx = tipX - dx * ARROW
            val by = tipY - dy * ARROW
            val hw = ARROW * 0.18
            entities += Solid(listOf(tipX to tipY, (bx - dy * hw) to (by + dx * hw), (bx + dy * hw) to (by - dx * hw)), Layer.DIM)
        }

        // ---------- main view ----------

        fun mainView(g: Geometry, ox: Double, oy: Double, dimensions: Boolean) {
            fun px(x: Double) = ox + x * s
            fun py(r: Double) = oy - r * s
            val section = g.hasBore

            // Outer edges.
            for (iv in g.intervals) {
                line(px(iv.a), py(iv.roA), px(iv.b), py(iv.roB), Layer.OUTLINE)
                line(px(iv.a), py(-iv.roA), px(iv.b), py(-iv.roB), Layer.OUTLINE)
            }
            // Faces at section ends and shoulders.
            for (x in g.bounds) {
                val rl = g.outerR(x, -1)
                val rr = g.outerR(x, +1)
                val upper = max(rl, rr)
                val lower = if (section) {
                    val inner = if (g.hasBore && x >= g.boreFrom - 1e-9 && x <= g.boreTo + 1e-9) g.rb else 0.0
                    max(min(rl, rr), inner)
                } else 0.0
                if (upper - lower > 1e-9) {
                    line(px(x), py(upper), px(x), py(lower), Layer.OUTLINE)
                    line(px(x), py(-lower), px(x), py(-upper), Layer.OUTLINE)
                }
            }
            if (section) {
                line(px(g.boreFrom), py(g.rb), px(g.boreTo), py(g.rb), Layer.OUTLINE)
                line(px(g.boreFrom), py(-g.rb), px(g.boreTo), py(-g.rb), Layer.OUTLINE)
                // Flat bottom of a blind bore.
                val bottom = if (g.boreFrom > 1e-9) g.boreFrom else if (g.boreTo < g.length - 1e-9) g.boreTo else null
                bottom?.let { line(px(it), py(g.rb), px(it), py(-g.rb), Layer.OUTLINE) }
                // Hatching of the cut material.
                for (iv in g.intervals) {
                    if (iv.inner > 0) {
                        hatch(listOf(px(iv.a) to py(iv.inner), px(iv.b) to py(iv.inner), px(iv.b) to py(iv.roB), px(iv.a) to py(iv.roA)))
                        hatch(listOf(px(iv.a) to py(-iv.roA), px(iv.b) to py(-iv.roB), px(iv.b) to py(-iv.inner), px(iv.a) to py(-iv.inner)))
                    } else {
                        hatch(listOf(px(iv.a) to py(-iv.roA), px(iv.b) to py(-iv.roB), px(iv.b) to py(iv.roB), px(iv.a) to py(iv.roA)))
                    }
                }
            }
            line(px(0.0) - 4, oy, px(g.length) + 4, oy, Layer.CENTER)

            if (!dimensions) return
            val rMax = g.maxR
            val diaXs = mutableListOf<Double>()

            // Diameters, drawn inside the part.
            g.segments.forEachIndexed { i, seg ->
                val a = g.bounds[i]
                val b = g.bounds[i + 1]
                val positions = if (seg.dEnd != null) {
                    val inset = min(1.8 / s, (b - a) * 0.25)
                    // A cone end that meets a neighbour of the same diameter is already dimensioned there.
                    val prev = g.segments.getOrNull(i - 1)
                    val next = g.segments.getOrNull(i + 1)
                    buildList {
                        if (prev == null || abs(prev.diameterAtEnd - seg.dStart.value) > 1e-6) add(a + inset to seg.dStart)
                        if (next == null || abs(next.dStart.value - seg.dEnd.value) > 1e-6) add(b - inset to seg.dEnd)
                    }
                } else listOf((a + b) / 2 to seg.dStart)
                for ((x, dim) in positions) {
                    val r = g.outerR(x, +1).takeIf { it > 0 } ?: g.outerR(x, -1)
                    val textY = if (g.boreCovers(x)) py((g.rb + r) / 2) else oy
                    diameterInside(px(x), py(r), py(-r), dimText(dim, true), textY)
                    diaXs += px(x)
                }
            }
            if (g.hasBore) {
                val covered = g.intervals.filter { it.inner > 0 }.maxByOrNull { it.b - it.a }
                if (covered != null) {
                    var x = px(covered.a + (covered.b - covered.a) * 0.75)
                    if (diaXs.any { abs(it - x) < 7 }) x = px(covered.a + (covered.b - covered.a) * 0.25)
                    g.boreDia?.let { diameterInside(x, py(g.rb), py(-g.rb), dimText(it, true), oy) }
                }
            }

            // Lengths below: one chain of sections, then the overall length.
            val baseY = py(-rMax)
            val chainY = baseY + 10
            val totalY = chainY + 8
            val multi = g.segments.size > 1
            for (x in g.bounds) {
                val r = max(g.outerR(x, -1), g.outerR(x, +1))
                val endY = if (multi && (x == g.bounds.first() || x == g.bounds.last())) totalY + 2 else chainY + 2
                line(px(x), py(-r) + 1.0, px(x), endY, Layer.DIM)
            }
            g.segments.forEachIndexed { i, seg ->
                dimHorizontal(px(g.bounds[i]), px(g.bounds[i + 1]), chainY, dimText(seg.length, false))
            }
            if (multi) {
                // The chain already fixes the overall length, so it is shown as a reference (ISO 129).
                dimHorizontal(px(0.0), px(g.length), totalY, "(${dimText(Dim(g.length), false)})")
            }

            // Depth of a blind bore, above the part.
            if (g.blindBore) {
                val topY = py(rMax) - 10
                line(px(g.boreFrom), py(g.rb) - 1, px(g.boreFrom), topY - 2, Layer.DIM)
                line(px(g.boreTo), py(g.rb) - 1, px(g.boreTo), topY - 2, Layer.DIM)
                g.boreDepth?.let { dimHorizontal(px(g.boreFrom), px(g.boreTo), topY, dimText(it, false)) }
            }

            val label = if (section) "SECTION A–A" else "SIDE VIEW"
            text(px(g.length / 2), (if (multi) totalY else chainY) + 9, label, h = 4.2, bold = true)
        }

        /** Vertical diameter dimension inside the outline: arrows touch the outline from inside. */
        fun diameterInside(x: Double, yTop: Double, yBottom: Double, label: String, textY: Double) {
            val len = yBottom - yTop
            if (len >= 2 * ARROW + 1) {
                line(x, yTop, x, yBottom, Layer.DIM)
                arrow(x, yTop, 0.0, -1.0)
                arrow(x, yBottom, 0.0, 1.0)
            } else {
                line(x, yTop - 6, x, yBottom + 6, Layer.DIM)
                arrow(x, yTop, 0.0, 1.0)
                arrow(x, yBottom, 0.0, -1.0)
            }
            text(x - TEXT_H * 0.75, textY, label, rot = 90.0, masked = true, layer = Layer.DIM)
        }

        /** Horizontal dimension line at [y] between two extension lines, text above. */
        fun dimHorizontal(x1: Double, x2: Double, y: Double, label: String) {
            val len = x2 - x1
            val tw = estimateTextWidth(label, TEXT_H)
            if (len >= 2 * ARROW + 1) {
                line(x1, y, x2, y, Layer.DIM)
                arrow(x1, y, -1.0, 0.0)
                arrow(x2, y, 1.0, 0.0)
            } else {
                line(x1 - 6, y, x2 + 6, y, Layer.DIM)
                arrow(x1, y, 1.0, 0.0)
                arrow(x2, y, -1.0, 0.0)
            }
            if (tw + 1 <= len) {
                text((x1 + x2) / 2, y - TEXT_H * 0.75, label, masked = true, layer = Layer.DIM)
            } else {
                // Too narrow: write it beside, past the right arrow.
                text(x2 + 7, y - TEXT_H * 0.75, label, align = HAlign.START, masked = true, layer = Layer.DIM)
            }
        }

        /** 45° hatch lines clipped to a convex polygon, on a fixed grid so neighbours line up. */
        fun hatch(poly: List<Pair<Double, Double>>) {
            // Lines x + y = c (in paper coordinates with y down this runs at 45°, rising to the right).
            val cs = poly.map { it.first + it.second }
            val cMin = cs.min()
            val cMax = cs.max()
            val step = HATCH_SPACING * sqrt(2.0)
            var c = kotlin.math.ceil(cMin / step) * step
            while (c < cMax) {
                val hits = mutableListOf<Pair<Double, Double>>()
                for (i in poly.indices) {
                    val (x1, y1) = poly[i]
                    val (x2, y2) = poly[(i + 1) % poly.size]
                    val f1 = x1 + y1 - c
                    val f2 = x2 + y2 - c
                    if ((f1 <= 0 && f2 > 0) || (f1 > 0 && f2 <= 0)) {
                        val t = f1 / (f1 - f2)
                        hits += (x1 + (x2 - x1) * t) to (y1 + (y2 - y1) * t)
                    }
                }
                if (hits.size >= 2) {
                    val sorted = hits.sortedBy { it.first }
                    line(sorted.first().first, sorted.first().second, sorted.last().first, sorted.last().second, Layer.HATCH)
                }
                c += step
            }
        }

        // ---------- end view ----------

        fun endView(g: Geometry, cx: Double, cy: Double, labels: Boolean) {
            // Looking from the right: a circle shows if nothing to its right is larger.
            val visible = mutableListOf<Double>()
            var maxRight = 0.0
            for (i in g.segments.indices.reversed()) {
                val seg = g.segments[i]
                for (d in listOf(seg.diameterAtEnd, seg.dStart.value)) {
                    val r = d / 2
                    if (r > maxRight + 1e-6) {
                        visible += r
                        maxRight = r
                    }
                }
            }
            visible.distinctBy { (it * 1000).roundToLong() }.forEach { entities += Circle(cx, cy, it * s, Layer.OUTLINE) }
            if (g.opensRight) entities += Circle(cx, cy, g.rb * s, Layer.OUTLINE)
            val ext = g.maxR * s + 4
            line(cx - ext, cy, cx + ext, cy, Layer.CENTER)
            line(cx, cy - ext, cx, cy + ext, Layer.CENTER)
            if (!labels) return
            if (g.hasBore) {
                // Cutting plane A–A: vertical through the axis, viewed towards the left.
                val top = cy - g.maxR * s - 5
                val bottom = cy + g.maxR * s + 5
                line(cx, top, cx, top - 6, Layer.CUT)
                line(cx, bottom, cx, bottom + 6, Layer.CUT)
                line(cx, top - 6, cx - 7, top - 6, Layer.THIN)
                line(cx, bottom + 6, cx - 7, bottom + 6, Layer.THIN)
                arrow(cx - 7, top - 6, -1.0, 0.0)
                arrow(cx - 7, bottom + 6, -1.0, 0.0)
                text(cx - 11, top - 6, "A", h = 5.0, bold = true)
                text(cx - 11, bottom + 6, "A", h = 5.0, bold = true)
            }
            text(cx, cy + g.maxR * s + (if (g.hasBore) 20.0 else 12.0), "VIEW FROM RIGHT", h = 4.2, bold = true)
        }

        // ---------- frame ----------

        fun frameAndTitle(t: TitleInfo, scale: Double) {
            val l = 10.0
            val top = 10.0
            val r = A4_W - 10
            val bot = A4_H - 10
            line(l, top, r, top, Layer.FRAME); line(r, top, r, bot, Layer.FRAME)
            line(r, bot, l, bot, Layer.FRAME); line(l, bot, l, top, Layer.FRAME)

            val bx = r - 110
            val by = bot - 32
            line(bx, by, r, by, Layer.FRAME); line(bx, by, bx, bot, Layer.FRAME)
            line(bx, by + 12, r, by + 12, Layer.THIN)
            line(bx, by + 22, r, by + 22, Layer.THIN)
            line(bx + 45, by + 12, bx + 45, bot, Layer.THIN)
            line(bx + 78, by + 12, bx + 78, bot, Layer.THIN)

            text(bx + 3, by + 6.5, t.name.uppercase(), h = 5.0, align = HAlign.START, bold = true)
            fun field(x: Double, y: Double, label: String, value: String) {
                text(x, y + 2.8, label, h = 2.2, align = HAlign.START, layer = Layer.THIN)
                text(x, y + 7.0, value, h = 3.2, align = HAlign.START)
            }
            field(bx + 3, by + 12, "MATERIAL", t.material.ifBlank { "—" })
            field(bx + 48, by + 12, "SCALE", scaleLabel(scale))
            field(bx + 81, by + 12, "UNITS", "mm")
            field(bx + 3, by + 22, "GENERAL TOL.", t.generalTolerance.ifBlank { "—" })
            field(bx + 48, by + 22, "DATE", t.date)
            field(bx + 81, by + 22, "SHEET", "1 / 1")
            text(l + 3, bot - 3, "Photo2Drawing · dimensions in mm · first measured from a photo, check before use",
                h = 2.2, align = HAlign.START, layer = Layer.THIN)
        }
    }
}
