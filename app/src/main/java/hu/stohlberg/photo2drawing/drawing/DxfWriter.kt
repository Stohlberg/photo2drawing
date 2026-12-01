package hu.stohlberg.photo2drawing.drawing

import java.util.Locale

/**
 * Writes ASCII DXF R12 (AC1009), the version every CAD program reads: Fusion 360, FreeCAD,
 * Onshape, LibreCAD, AutoCAD, laser cutter software. Units are millimetres, y points up.
 */
object DxfWriter {

    /** The drawing sheet (or true-size views) with layers per line type. */
    fun sheet(sheet: Sheet): String {
        val out = StringBuilder()
        header(out, sheet.width, sheet.height)
        tables(out)
        out.pair(0, "SECTION").pair(2, "ENTITIES")
        val flip = { y: Double -> sheet.height - y }
        for (e in sheet.entities) when (e) {
            is Line -> out.pair(0, "LINE").pair(8, e.layer.dxfName)
                .num(10, e.x1).num(20, flip(e.y1)).num(30, 0.0)
                .num(11, e.x2).num(21, flip(e.y2)).num(31, 0.0)
            is Circle -> out.pair(0, "CIRCLE").pair(8, e.layer.dxfName)
                .num(10, e.cx).num(20, flip(e.cy)).num(30, 0.0).num(40, e.r)
            // Paper angles are already counter-clockwise with y up, as DXF expects.
            is Arc -> out.pair(0, "ARC").pair(8, e.layer.dxfName)
                .num(10, e.cx).num(20, flip(e.cy)).num(30, 0.0).num(40, e.r)
                .num(50, e.startDeg).num(51, e.startDeg + e.spanDeg)
            is Solid -> {
                // SOLID takes four corners; a triangle repeats the last one.
                val p = e.points + e.points.last()
                out.pair(0, "SOLID").pair(8, e.layer.dxfName)
                    .num(10, p[0].first).num(20, flip(p[0].second)).num(30, 0.0)
                    .num(11, p[1].first).num(21, flip(p[1].second)).num(31, 0.0)
                    .num(12, p[2].first).num(22, flip(p[2].second)).num(32, 0.0)
                    .num(13, p[3].first).num(23, flip(p[3].second)).num(33, 0.0)
            }
            is Text -> text(out, e, flip)
        }
        out.pair(0, "ENDSEC").pair(0, "EOF")
        return out.toString()
    }

    /**
     * Only the half profile of a turned part as one closed polyline on layer PROFILE, plus the
     * axis on layer AXIS. In CAD: Revolve the profile 360° around the axis to get the solid.
     */
    fun profile(points: List<Pair<Double, Double>>, length: Double): String {
        val out = StringBuilder()
        val maxR = points.maxOfOrNull { it.second } ?: 10.0
        header(out, length, maxR)
        tables(out, extraLayers = listOf("PROFILE" to 7, "AXIS" to 1))
        out.pair(0, "SECTION").pair(2, "ENTITIES")
        out.pair(0, "POLYLINE").pair(8, "PROFILE").pair(66, "1").num(10, 0.0).num(20, 0.0).num(30, 0.0).pair(70, "1")
        for ((x, r) in points) {
            out.pair(0, "VERTEX").pair(8, "PROFILE").num(10, x).num(20, r).num(30, 0.0)
        }
        out.pair(0, "SEQEND").pair(8, "PROFILE")
        out.pair(0, "LINE").pair(8, "AXIS").pair(6, "CENTER")
            .num(10, -5.0).num(20, 0.0).num(30, 0.0).num(11, length + 5).num(21, 0.0).num(31, 0.0)
        out.pair(0, "ENDSEC").pair(0, "EOF")
        return out.toString()
    }

    private fun text(out: StringBuilder, t: Text, flip: (Double) -> Double) {
        val h = when (t.align) { HAlign.START -> 0; HAlign.CENTER -> 1; HAlign.END -> 2 }
        out.pair(0, "TEXT").pair(8, t.layer.dxfName)
            .num(10, t.x).num(20, flip(t.y)).num(30, 0.0)
            .num(40, t.height).pair(1, t.value.replace("Ø", "%%c").replace("±", "%%p").replace("–", "-"))
            .num(50, t.rotation).pair(7, "ISO")
            .pair(72, h.toString()).pair(73, "2")
            .num(11, t.x).num(21, flip(t.y)).num(31, 0.0)
    }

    private fun header(out: StringBuilder, w: Double, h: Double) {
        out.pair(0, "SECTION").pair(2, "HEADER")
            .pair(9, "\$ACADVER").pair(1, "AC1009")
            .pair(9, "\$INSUNITS").pair(70, "4")
            .pair(9, "\$MEASUREMENT").pair(70, "1")
            .pair(9, "\$EXTMIN").num(10, 0.0).num(20, 0.0).num(30, 0.0)
            .pair(9, "\$EXTMAX").num(10, w).num(20, h).num(30, 0.0)
            .pair(9, "\$LTSCALE").num(40, 1.0)
            .pair(0, "ENDSEC")
    }

    private fun tables(out: StringBuilder, extraLayers: List<Pair<String, Int>> = emptyList()) {
        out.pair(0, "SECTION").pair(2, "TABLES")
        // Line types.
        val types = listOf(
            Triple("CONTINUOUS", "Solid line", doubleArrayOf()),
            Triple("CENTER", "Center ____ _ ____ _", doubleArrayOf(8.0, -1.5, 1.0, -1.5)),
            Triple("HIDDEN", "Hidden __ __ __", doubleArrayOf(3.0, -1.5)),
        )
        out.pair(0, "TABLE").pair(2, "LTYPE").pair(70, types.size.toString())
        for ((name, desc, pattern) in types) {
            out.pair(0, "LTYPE").pair(2, name).pair(70, "0").pair(3, desc).pair(72, "65")
                .pair(73, pattern.size.toString()).num(40, pattern.sumOf { kotlin.math.abs(it) })
            pattern.forEach { out.num(49, it) }
        }
        out.pair(0, "ENDTAB")
        // Layers.
        val layers = Layer.entries.map { Triple(it.dxfName, it.dxfColor, ltype(it)) } +
            extraLayers.map { (n, c) -> Triple(n, c, "CONTINUOUS") }
        out.pair(0, "TABLE").pair(2, "LAYER").pair(70, layers.size.toString())
        for ((name, color, lt) in layers) {
            out.pair(0, "LAYER").pair(2, name).pair(70, "0").pair(62, color.toString()).pair(6, lt)
        }
        out.pair(0, "ENDTAB")
        // Text style: CAD programs substitute their own ISO font for "isocp".
        out.pair(0, "TABLE").pair(2, "STYLE").pair(70, "1")
            .pair(0, "STYLE").pair(2, "ISO").pair(70, "0").num(40, 0.0).num(41, 1.0).num(50, 0.0)
            .pair(71, "0").num(42, 2.5).pair(3, "isocp.shx").pair(4, "")
            .pair(0, "ENDTAB")
        out.pair(0, "ENDSEC")
    }

    private fun ltype(l: Layer) = when (l) {
        Layer.CENTER -> "CENTER"
        Layer.HIDDEN -> "HIDDEN"
        else -> "CONTINUOUS"
    }

    private fun StringBuilder.pair(code: Int, value: String): StringBuilder {
        append(code.toString().padStart(3)).append('\n').append(value).append('\n')
        return this
    }

    private fun StringBuilder.num(code: Int, v: Double): StringBuilder = pair(code, String.format(Locale.US, "%.4f", v))
}
