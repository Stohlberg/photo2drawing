package hu.stohlberg.photo2drawing.drawing

import java.util.Locale

/** Writes the sheet as SVG in millimetres (1 user unit = 1 mm), ready for Inkscape or a laser cutter. */
object SvgWriter {

    fun write(sheet: Sheet): String {
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        sb.append("""<svg xmlns="http://www.w3.org/2000/svg" width="${f(sheet.width)}mm" height="${f(sheet.height)}mm" viewBox="0 0 ${f(sheet.width)} ${f(sheet.height)}">""").append('\n')
        sb.append("""<rect x="0" y="0" width="${f(sheet.width)}" height="${f(sheet.height)}" fill="#ffffff"/>""").append('\n')
        for (layer in Layer.entries) {
            val items = sheet.entities.filter { it.layer == layer }
            if (items.isEmpty()) continue
            val dash = layer.dash?.joinToString(" ") { f(it) }?.let { """ stroke-dasharray="$it"""" } ?: ""
            sb.append("""<g id="${layer.dxfName.lowercase()}" stroke="#111111" stroke-width="${f(layer.widthMm)}" stroke-linecap="round" fill="none"$dash>""").append('\n')
            for (e in items) when (e) {
                is Line -> sb.append("""<line x1="${f(e.x1)}" y1="${f(e.y1)}" x2="${f(e.x2)}" y2="${f(e.y2)}"/>""").append('\n')
                is Circle -> sb.append("""<circle cx="${f(e.cx)}" cy="${f(e.cy)}" r="${f(e.r)}"/>""").append('\n')
                is Arc -> {
                    val a0 = Math.toRadians(e.startDeg)
                    val a1 = Math.toRadians(e.startDeg + e.spanDeg)
                    val large = if (e.spanDeg > 180) 1 else 0
                    // Counter-clockwise on paper is SVG's negative sweep direction (sweep-flag 0).
                    sb.append("""<path d="M ${f(e.cx + e.r * Math.cos(a0))} ${f(e.cy - e.r * Math.sin(a0))} A ${f(e.r)} ${f(e.r)} 0 $large 0 ${f(e.cx + e.r * Math.cos(a1))} ${f(e.cy - e.r * Math.sin(a1))}"/>""").append('\n')
                }
                is Solid -> sb.append("""<polygon points="${e.points.joinToString(" ") { "${f(it.first)},${f(it.second)}" }}" fill="#111111" stroke="none"/>""").append('\n')
                is Text -> text(sb, e)
            }
            sb.append("</g>\n")
        }
        sb.append("</svg>\n")
        return sb.toString()
    }

    private fun text(sb: StringBuilder, t: Text) {
        val anchor = when (t.align) { HAlign.START -> "start"; HAlign.CENTER -> "middle"; HAlign.END -> "end" }
        val transform = if (t.rotation != 0.0) """ transform="rotate(${f(-t.rotation)} ${f(t.x)} ${f(t.y)})"""" else ""
        val open = "<g$transform>"
        sb.append(open)
        if (t.masked) {
            val w = estimateTextWidth(t.value, t.height) + 1.0
            val x0 = when (t.align) { HAlign.START -> t.x - 0.5; HAlign.CENTER -> t.x - w / 2; HAlign.END -> t.x - w + 0.5 }
            sb.append("""<rect x="${f(x0)}" y="${f(t.y - t.height * 0.65)}" width="${f(w)}" height="${f(t.height * 1.3)}" fill="#ffffff" stroke="none"/>""")
        }
        val weight = if (t.bold) " font-weight=\"600\"" else ""
        sb.append("""<text x="${f(t.x)}" y="${f(t.y + t.height * 0.5)}" font-size="${f(t.height * FONT_SIZE_PER_CAP_HEIGHT)}" font-family="osifont, ISOCPEUR, 'Barlow Semi Condensed', Arial, sans-serif" text-anchor="$anchor" fill="#111111" stroke="none"$weight>""")
        sb.append(escape(t.value)).append("</text></g>\n")
    }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun f(v: Double): String {
        val s = String.format(Locale.US, "%.3f", v).trimEnd('0').trimEnd('.')
        return if (s == "-0") "0" else s
    }
}
