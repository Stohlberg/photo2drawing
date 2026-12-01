package hu.stohlberg.photo2drawing.drawing

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import hu.stohlberg.photo2drawing.R

/**
 * Draws a [Sheet] on an Android canvas: used for the on-screen preview and, with a points-per-mm
 * scale, for the PDF. The ISO 3098 lettering font (osifont) is embedded into PDFs automatically.
 */
class SheetRenderer(context: Context) {

    private val iso: Typeface = ResourcesCompat.getFont(context, R.font.osifont) ?: Typeface.SANS_SERIF
    private val isoBold: Typeface = Typeface.create(iso, Typeface.BOLD)

    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = INK
        strokeCap = Paint.Cap.BUTT
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = INK }
    private val white = Paint().apply { style = Paint.Style.FILL; color = 0xFFFFFFFF.toInt() }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = INK }

    /** [mm] is pixels (or PDF points) per millimetre of paper. */
    fun draw(canvas: Canvas, sheet: Sheet, mm: Float, paintBackground: Boolean = true) {
        if (paintBackground) canvas.drawRect(0f, 0f, (sheet.width * mm).toFloat(), (sheet.height * mm).toFloat(), white)
        // Lines and fills first, text on top so its white mask covers what runs underneath.
        for (layer in Layer.entries) {
            stroke.strokeWidth = (layer.widthMm * mm).toFloat().coerceAtLeast(0.8f)
            stroke.pathEffect = layer.dash?.let { d -> DashPathEffect(FloatArray(d.size) { (d[it] * mm).toFloat() }, 0f) }
            for (e in sheet.entities) {
                if (e.layer != layer) continue
                when (e) {
                    is Line -> canvas.drawLine((e.x1 * mm).toFloat(), (e.y1 * mm).toFloat(), (e.x2 * mm).toFloat(), (e.y2 * mm).toFloat(), stroke)
                    is Circle -> canvas.drawCircle((e.cx * mm).toFloat(), (e.cy * mm).toFloat(), (e.r * mm).toFloat(), stroke)
                    is Arc -> {
                        val oval = RectF(((e.cx - e.r) * mm).toFloat(), ((e.cy - e.r) * mm).toFloat(), ((e.cx + e.r) * mm).toFloat(), ((e.cy + e.r) * mm).toFloat())
                        // Android measures angles clockwise (y down): counter-clockwise on paper is negative.
                        canvas.drawArc(oval, (-e.startDeg).toFloat(), (-e.spanDeg).toFloat(), false, stroke)
                    }
                    is Solid -> {
                        val p = Path()
                        e.points.forEachIndexed { i, (x, y) ->
                            if (i == 0) p.moveTo((x * mm).toFloat(), (y * mm).toFloat()) else p.lineTo((x * mm).toFloat(), (y * mm).toFloat())
                        }
                        p.close()
                        canvas.drawPath(p, fill)
                    }
                    is Text -> Unit
                }
            }
        }
        stroke.pathEffect = null
        for (e in sheet.entities) if (e is Text) drawText(canvas, e, mm)
    }

    private fun drawText(canvas: Canvas, t: Text, mm: Float) {
        textPaint.typeface = if (t.bold) isoBold else iso
        textPaint.textSize = (t.height * FONT_SIZE_PER_CAP_HEIGHT * mm).toFloat()
        textPaint.textAlign = when (t.align) {
            HAlign.START -> Paint.Align.LEFT
            HAlign.CENTER -> Paint.Align.CENTER
            HAlign.END -> Paint.Align.RIGHT
        }
        val x = (t.x * mm).toFloat()
        val y = (t.y * mm).toFloat()
        canvas.save()
        if (t.rotation != 0.0) canvas.rotate((-t.rotation).toFloat(), x, y)
        if (t.masked) {
            val w = textPaint.measureText(t.value) + (1.0 * mm).toFloat()
            val h = (t.height * 1.3 * mm).toFloat()
            val left = when (t.align) {
                HAlign.START -> x - (0.5 * mm).toFloat()
                HAlign.CENTER -> x - w / 2
                HAlign.END -> x - w + (0.5 * mm).toFloat()
            }
            canvas.drawRect(RectF(left, y - h / 2, left + w, y + h / 2), white)
        }
        canvas.drawText(t.value, x, y + (t.height * 0.5 * mm).toFloat(), textPaint)
        canvas.restore()
    }

    companion object {
        private const val INK = 0xFF111111.toInt()
    }
}
