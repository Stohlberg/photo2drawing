package hu.stohlberg.photo2drawing.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import hu.stohlberg.photo2drawing.drawing.SweepDrawing
import hu.stohlberg.photo2drawing.model.DimItem
import hu.stohlberg.photo2drawing.model.DimRef
import hu.stohlberg.photo2drawing.model.Part
import hu.stohlberg.photo2drawing.model.Pt
import hu.stohlberg.photo2drawing.ui.theme.P2D
import kotlin.math.max
import kotlin.math.min

/**
 * Maps a point on the part (x along the axis, r from the axis, both in mm) to canvas pixels,
 * plus the outward direction used to place tags.
 */
class PartMapper(val map: (x: Double, r: Double) -> Offset, val pxPerMm: Float, val up: Offset)

/** Mapper onto the straightened photo, using the axis the vision step found. */
fun photoMapper(part: Part, fit: ImageFit): PartMapper? {
    val ph = part.photo ?: return null
    val o = ph.axisOrigin ?: return null
    val d = ph.axisDir ?: return null
    val ppm = ph.pxPerMm
    // Image y points down; "up" for r > 0 is the normal on the left of the axis direction.
    val nx = d.y
    val ny = -d.x
    val scale = fit.scale
    return PartMapper(
        map = { x, r -> fit.toCanvas(Pt(o.x + d.x * x * ppm + nx * r * ppm, o.y + d.y * x * ppm + ny * r * ppm)) },
        pxPerMm = (ppm * scale).toFloat(),
        up = Offset(nx.toFloat(), ny.toFloat()),
    )
}

/** Mapper that fits the part into [box], axis horizontal, for parts without a photo. */
fun schematicMapper(part: Part, box: Rect, margin: Float): PartMapper {
    val len = max(part.totalLength, 1.0)
    val dia = max(part.maxDiameter, 1.0)
    val s = min((box.width - 2 * margin) / len, (box.height - 2 * margin) / dia).toFloat()
    val left = box.left + (box.width - len.toFloat() * s) / 2
    val cy = box.center.y
    return PartMapper({ x, r -> Offset(left + x.toFloat() * s, cy - r.toFloat() * s) }, s, Offset(0f, -1f))
}

/** Outline of the part as currently dimensioned (not as photographed). */
fun DrawScope.drawPartOutline(part: Part, m: PartMapper, color: Color, width: Float, showAxis: Boolean = true) {
    if (part.segments.isEmpty()) return
    val path = Path()
    var x = 0.0
    val top = mutableListOf<Offset>()
    val bottom = mutableListOf<Offset>()
    for (s in part.segments) {
        top += m.map(x, s.dStart.value / 2); bottom += m.map(x, -s.dStart.value / 2)
        x += s.length.value
        top += m.map(x, s.diameterAtEnd / 2); bottom += m.map(x, -s.diameterAtEnd / 2)
    }
    path.moveTo(top.first().x, top.first().y)
    top.drop(1).forEach { path.lineTo(it.x, it.y) }
    bottom.reversed().forEach { path.lineTo(it.x, it.y) }
    path.close()
    drawPath(path, color, style = Stroke(width))
    // Shoulders.
    var xs = 0.0
    for (i in 0 until part.segments.size - 1) {
        val s = part.segments[i]
        xs += s.length.value
        val r = max(s.diameterAtEnd, part.segments[i + 1].dStart.value) / 2
        drawLine(color, m.map(xs, r), m.map(xs, -r), width * 0.7f)
    }
    part.bore?.let { b ->
        val len = part.boreLength
        val from = if (b.fromRight) part.totalLength - len else 0.0
        val to = from + len
        val rb = b.diameter.value / 2
        val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 6f))
        drawLine(color, m.map(from, rb), m.map(to, rb), width * 0.7f, pathEffect = dash)
        drawLine(color, m.map(from, -rb), m.map(to, -rb), width * 0.7f, pathEffect = dash)
    }
    if (showAxis) {
        drawLine(P2D.Axis, m.map(-3.0, 0.0), m.map(part.totalLength + 3.0, 0.0), width * 0.6f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 5f, 4f, 5f)))
    }
}

/** Where each dimension's tag goes: diameters above the part, lengths below. */
fun tagPositions(part: Part, items: List<DimItem>, m: PartMapper, gapPx: Float): Map<String, Offset> {
    val bounds = mutableListOf(0.0)
    part.segments.forEach { bounds += bounds.last() + it.length.value }
    val out = mutableMapOf<String, Offset>()
    val rMax = part.maxDiameter / 2
    fun push(p: Offset, dir: Float) = Offset(p.x + m.up.x * gapPx * dir, p.y + m.up.y * gapPx * dir)
    for (it in items) {
        out[it.tag] = when (val ref = it.ref) {
            is DimRef.SegDiaStart -> {
                val s = part.segments[ref.index]
                val x = if (s.dEnd != null) bounds[ref.index] + s.length.value * 0.2 else (bounds[ref.index] + bounds[ref.index + 1]) / 2
                push(m.map(x, s.dStart.value / 2), 1f)
            }
            is DimRef.SegDiaEnd -> {
                val s = part.segments[ref.index]
                push(m.map(bounds[ref.index] + s.length.value * 0.8, s.diameterAtEnd / 2), 1f)
            }
            is DimRef.SegLength -> push(m.map((bounds[ref.index] + bounds[ref.index + 1]) / 2, -rMax), 1.6f * -1f)
            DimRef.BoreDia -> m.map(part.totalLength * 0.5, 0.0)
            DimRef.BoreDepth -> push(m.map(part.boreLength / 2, rMax), 2.6f)
            else -> continue // curved-tube tags are placed by sweepTagPositions
        }
    }
    return out
}

private val tagText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    textAlign = Paint.Align.CENTER
    color = android.graphics.Color.WHITE
}

fun DrawScope.drawTag(center: Offset, letter: String, selected: Boolean) {
    val r = (if (selected) 13f else 11f) * density
    drawCircle(if (selected) P2D.Signal else P2D.Ink, r, center)
    tagText.textSize = 12f * density
    tagText.color = Color.White.toArgb()
    drawContext.canvas.nativeCanvas.drawText(letter, center.x, center.y + 4.2f * density, tagText)
}

/** Graph-paper background used behind schematics and thumbnails. */
fun DrawScope.drawGraphPaper(step: Float) {
    drawRect(P2D.PaperLight)
    var x = 0f
    while (x < size.width) { drawLine(P2D.Grid, Offset(x, 0f), Offset(x, size.height), 1f); x += step }
    var y = 0f
    while (y < size.height) { drawLine(P2D.Grid, Offset(0f, y), Offset(size.width, y), 1f); y += step }
}

// ---------- curved tubes ----------

/** Maps model millimetres of a curved tube (y up, bend centre at the origin) onto the canvas. */
typealias SweepMap = (Double, Double) -> Offset

/**
 * Onto the straightened photo: the model's bend starts at angle 180° and turns clockwise; on the
 * photo it starts at [PhotoInfo.sweepStartAngle] and runs towards increasing image angles when
 * sweepDir is +1. That is a rotation (plus a mirror for +1) about the bend's centre.
 */
fun sweepPhotoMap(part: Part, fit: ImageFit): SweepMap? {
    val ph = part.photo ?: return null
    val c = ph.sweepCenter ?: return null
    val ppm = ph.pxPerMm
    return if (ph.sweepDir >= 0) {
        val k = ph.sweepStartAngle + Math.PI
        val ck = kotlin.math.cos(k)
        val sk = kotlin.math.sin(k)
        val map: SweepMap = { x, y -> fit.toCanvas(Pt(c.x + ppm * (ck * x + sk * y), c.y + ppm * (sk * x - ck * y))) }
        map
    } else {
        val k = ph.sweepStartAngle - Math.PI
        val ck = kotlin.math.cos(k)
        val sk = kotlin.math.sin(k)
        val map: SweepMap = { x, y -> fit.toCanvas(Pt(c.x + ppm * (ck * x - sk * y), c.y + ppm * (sk * x + ck * y))) }
        map
    }
}

/** Fits the tube into [box] for parts without a photo and for thumbnails (y up on screen). */
fun sweepSchematicMap(o: SweepDrawing.Outline, box: Rect, margin: Float): SweepMap {
    val w = max(o.maxX - o.minX, 1.0)
    val h = max(o.maxY - o.minY, 1.0)
    val s = min((box.width - 2 * margin) / w, (box.height - 2 * margin) / h).toFloat()
    val left = box.left + (box.width - w.toFloat() * s) / 2
    val top = box.top + (box.height - h.toFloat() * s) / 2
    val map: SweepMap = { x, y -> Offset(left + ((x - o.minX) * s).toFloat(), top + ((o.maxY - y) * s).toFloat()) }
    return map
}

fun DrawScope.drawSweepOutline(o: SweepDrawing.Outline, map: SweepMap, color: Color, width: Float, showCenter: Boolean = true) {
    for (edge in o.edges) {
        val pts = edge.map { map(it.first, it.second) }
        pts.zipWithNext().forEach { (a, b) -> drawLine(color, a, b, width) }
    }
    if (showCenter) {
        val pts = o.centerLine.map { map(it.first, it.second) }
        val path = Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) } }
        drawPath(path, P2D.Axis, style = Stroke(width * 0.6f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 5f, 4f, 5f))))
    }
}

fun sweepTagPositions(o: SweepDrawing.Outline, items: List<DimItem>, map: SweepMap): Map<String, Offset> =
    items.mapNotNull { it -> o.anchors[it.ref]?.let { a -> it.tag to map(a.first, a.second) } }.toMap()
