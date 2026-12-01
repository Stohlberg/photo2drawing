package hu.stohlberg.photo2drawing.drawing

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Drawing primitives in paper millimetres (y down): lines, text, arrows, dimensions, hatching,
 * frame and title block. Everything is appended to [entities].
 */
class DrawKit(val entities: MutableList<Entity> = mutableListOf()) {

    fun line(x1: Double, y1: Double, x2: Double, y2: Double, layer: Layer) {
        if (abs(x1 - x2) < 1e-9 && abs(y1 - y2) < 1e-9) return
        entities += Line(x1, y1, x2, y2, layer)
    }

    fun arc(cx: Double, cy: Double, r: Double, startDeg: Double, endDeg: Double, layer: Layer) {
        if (r <= 0) return
        entities += Arc(cx, cy, r, startDeg, endDeg, layer)
    }

    fun text(x: Double, y: Double, v: String, h: Double = TEXT_H, rot: Double = 0.0, align: HAlign = HAlign.CENTER,
             masked: Boolean = false, bold: Boolean = false, layer: Layer = Layer.TEXT) {
        entities += Text(x, y, h, v, rot, align, layer, masked, bold)
    }

    /** Filled arrowhead with its tip at (tipX, tipY), pointing along (dx, dy). */
    fun arrow(tipX: Double, tipY: Double, dx: Double, dy: Double) {
        val len = hypot(dx, dy).takeIf { it > 1e-12 } ?: return
        val ux = dx / len
        val uy = dy / len
        val bx = tipX - ux * ARROW
        val by = tipY - uy * ARROW
        val hw = ARROW * 0.18
        entities += Solid(listOf(tipX to tipY, (bx - uy * hw) to (by + ux * hw), (bx + uy * hw) to (by - ux * hw)), Layer.DIM)
    }

    /**
     * Dimension between points a and b, drawn parallel to a–b and shifted by [offset] to the left of
     * a→b (negative: right), with extension lines and the text above the dimension line.
     */
    fun dimAligned(ax: Double, ay: Double, bx: Double, by: Double, offset: Double, label: String) {
        val len = hypot(bx - ax, by - ay).takeIf { it > 1e-9 } ?: return
        val ux = (bx - ax) / len
        val uy = (by - ay) / len
        // Left of a→b on paper (y down) is (uy, −ux).
        val nx = uy
        val ny = -ux
        val s = if (offset >= 0) 1.0 else -1.0
        val p1x = ax + nx * offset
        val p1y = ay + ny * offset
        val p2x = bx + nx * offset
        val p2y = by + ny * offset
        line(ax + nx * s * 1.0, ay + ny * s * 1.0, p1x + nx * s * 2.0, p1y + ny * s * 2.0, Layer.DIM)
        line(bx + nx * s * 1.0, by + ny * s * 1.0, p2x + nx * s * 2.0, p2y + ny * s * 2.0, Layer.DIM)
        if (len >= 2 * ARROW + 1) {
            line(p1x, p1y, p2x, p2y, Layer.DIM)
            arrow(p1x, p1y, -ux, -uy)
            arrow(p2x, p2y, ux, uy)
        } else {
            line(p1x - ux * 6, p1y - uy * 6, p2x + ux * 6, p2y + uy * 6, Layer.DIM)
            arrow(p1x, p1y, ux, uy)
            arrow(p2x, p2y, -ux, -uy)
        }
        // Text reads along the line, upright; it sits on the outer side of the dimension line.
        var ang = Math.toDegrees(atan2(-uy, ux))
        if (ang > 90.0) ang -= 180.0
        if (ang <= -90.0) ang += 180.0
        val tx = (p1x + p2x) / 2 + nx * s * TEXT_H * 0.75
        val ty = (p1y + p2y) / 2 + ny * s * TEXT_H * 0.75
        val fits = estimateTextWidth(label, TEXT_H) + 1 <= len
        if (fits) text(tx, ty, label, rot = ang, masked = true, layer = Layer.DIM)
        else text(p2x + ux * (8 + estimateTextWidth(label, TEXT_H) / 2), p2y + uy * (8 + estimateTextWidth(label, TEXT_H) / 2),
            label, rot = ang, masked = true, layer = Layer.DIM)
    }

    /** Radius dimension: a line from the centre to the arc with one arrow at the arc. */
    fun dimRadius(cx: Double, cy: Double, r: Double, atDeg: Double, label: String) {
        val a = Math.toRadians(atDeg)
        val ux = cos(a)
        val uy = -sin(a)
        line(cx, cy, cx + ux * r, cy + uy * r, Layer.DIM)
        arrow(cx + ux * r, cy + uy * r, ux, uy)
        var ang = atDeg
        if (ang > 90.0) ang -= 180.0
        if (ang <= -90.0) ang += 180.0
        val t = r * 0.55
        text(cx + ux * t - uy * TEXT_H * 0.75, cy + uy * t + ux * TEXT_H * 0.75, label, rot = ang, masked = true, layer = Layer.DIM)
    }

    /** Angle dimension: an arc of radius [r] round (cx, cy) from [fromDeg] counter-clockwise to [toDeg]. */
    fun dimAngle(cx: Double, cy: Double, r: Double, fromDeg: Double, toDeg: Double, label: String) {
        val span = ((toDeg - fromDeg) % 360.0 + 360.0) % 360.0
        arc(cx, cy, r, fromDeg, fromDeg + span, Layer.DIM)
        val a0 = Math.toRadians(fromDeg)
        val a1 = Math.toRadians(fromDeg + span)
        // Arrow tips at the ends, pointing along the arc away from its middle.
        arrow(cx + r * cos(a0), cy - r * sin(a0), sin(a0), cos(a0))
        arrow(cx + r * cos(a1), cy - r * sin(a1), -sin(a1), -cos(a1))
        val mid = Math.toRadians(fromDeg + span / 2)
        val tr = r + TEXT_H * 1.2
        text(cx + tr * cos(mid), cy - tr * sin(mid), label, masked = true, layer = Layer.DIM)
    }

    /**
     * 45° hatching inside a region bounded by one or more closed polygons (outer outline and
     * holes alike; even–odd rule), on a fixed grid so neighbouring regions line up.
     */
    fun hatch(rings: List<List<Pair<Double, Double>>>, spacing: Double = 2.5) {
        val all = rings.flatten()
        if (all.isEmpty()) return
        val cs = all.map { it.first + it.second }
        val step = spacing * sqrt(2.0)
        var c = kotlin.math.ceil(cs.min() / step) * step
        val cMax = cs.max()
        while (c < cMax) {
            val hits = mutableListOf<Pair<Double, Double>>()
            for (ring in rings) for (i in ring.indices) {
                val (x1, y1) = ring[i]
                val (x2, y2) = ring[(i + 1) % ring.size]
                val f1 = x1 + y1 - c
                val f2 = x2 + y2 - c
                if ((f1 <= 0 && f2 > 0) || (f1 > 0 && f2 <= 0)) {
                    val t = f1 / (f1 - f2)
                    hits += (x1 + (x2 - x1) * t) to (y1 + (y2 - y1) * t)
                }
            }
            val sorted = hits.sortedBy { it.first }
            var k = 0
            while (k + 1 < sorted.size) {
                line(sorted[k].first, sorted[k].second, sorted[k + 1].first, sorted[k + 1].second, Layer.HATCH)
                k += 2
            }
            c += step
        }
    }

    /** Frame and ISO title block for an A4 landscape sheet. */
    fun frameAndTitle(t: TitleInfo, scale: Double, width: Double = 297.0, height: Double = 210.0) {
        val l = 10.0
        val top = 10.0
        val r = width - 10
        val bot = height - 10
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
        field(bx + 48, by + 12, "SCALE", RevolveDrawing.scaleLabel(scale))
        field(bx + 81, by + 12, "UNITS", "mm")
        field(bx + 3, by + 22, "GENERAL TOL.", t.generalTolerance.ifBlank { "—" })
        field(bx + 48, by + 22, "DATE", t.date)
        field(bx + 81, by + 22, "SHEET", "1 / 1")
        text(l + 3, bot - 3, "Photo2Drawing · dimensions in mm · first measured from a photo, check before use",
            h = 2.2, align = HAlign.START, layer = Layer.THIN)
    }

    companion object {
        const val TEXT_H = 3.5
        const val ARROW = 3.0
    }
}
