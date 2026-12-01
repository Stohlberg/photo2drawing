package hu.stohlberg.photo2drawing.drawing

import hu.stohlberg.photo2drawing.model.Bore
import hu.stohlberg.photo2drawing.model.Dim
import hu.stohlberg.photo2drawing.model.Part
import hu.stohlberg.photo2drawing.model.Segment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class DrawingTest {

    private val title = TitleInfo("Flanged bushing", "PLA", "ISO 2768-m", "2026-11-29")

    private fun bushing(bore: Bore? = Bore(Dim(8.0))) = Part(
        id = "t",
        segments = listOf(Segment(Dim(4.0), Dim(32.0)), Segment(Dim(18.0), Dim(20.0, tol = 0.1))),
        bore = bore,
    )

    private fun knob() = Part(
        id = "k",
        segments = listOf(
            Segment(Dim(6.0), Dim(10.0)),
            Segment(Dim(12.0), Dim(24.0), Dim(18.0)),
            Segment(Dim(30.0), Dim(18.0)),
        ),
        bore = Bore(Dim(6.0), depth = Dim(15.0)),
    )

    @Test
    fun bushingFitsA4AtTwoToOne() {
        val sheet = RevolveDrawing.sheet(bushing(), title)
        assertEquals(2.0, sheet.scale, 0.0)
        assertEquals("2:1", RevolveDrawing.scaleLabel(sheet.scale))
        val texts = sheet.entities.filterIsInstance<Text>().map { it.value }
        assertTrue(texts.toString(), texts.containsAll(listOf("Ø32", "Ø20 ±0.1", "Ø8", "4", "18", "(22)", "SECTION A–A")))
        // Everything stays on the paper.
        for (e in sheet.entities.filterIsInstance<Line>()) {
            assertTrue(e.toString(), e.x1 in 0.0..297.0 && e.x2 in 0.0..297.0 && e.y1 in 0.0..210.0 && e.y2 in 0.0..210.0)
        }
        dump("bushing", sheet)
    }

    @Test
    fun partWithoutBoreIsASideViewWithoutHatching() {
        val sheet = RevolveDrawing.sheet(bushing(bore = null), title)
        assertTrue(sheet.entities.none { it.layer == Layer.HATCH })
        assertTrue(sheet.entities.filterIsInstance<Text>().any { it.value == "SIDE VIEW" })
    }

    @Test
    fun largePartIsScaledDown() {
        val shaft = Part("s", segments = listOf(Segment(Dim(300.0), Dim(40.0))))
        val sheet = RevolveDrawing.sheet(shaft, title)
        assertEquals(0.5, sheet.scale, 0.0)
    }

    @Test
    fun knobWithConeAndBlindBore() {
        val sheet = RevolveDrawing.sheet(knob(), title)
        val texts = sheet.entities.filterIsInstance<Text>().map { it.value }
        assertTrue(texts.toString(), texts.containsAll(listOf("Ø24", "Ø18", "Ø6", "15", "(48)")))
        dump("knob", sheet)
    }

    @Test
    fun halfProfileIsClosedAndFollowsTheBore() {
        val pts = RevolveDrawing.halfProfile(bushing())
        assertEquals(
            listOf(0.0 to 16.0, 4.0 to 16.0, 4.0 to 10.0, 22.0 to 10.0, 22.0 to 4.0, 0.0 to 4.0),
            pts,
        )
    }

    @Test
    fun svgIsWellFormed() {
        val svg = SvgWriter.write(RevolveDrawing.sheet(knob(), title))
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(svg.byteInputStream())
        assertEquals("svg", doc.documentElement.tagName)
        assertEquals("297mm", doc.documentElement.getAttribute("width"))
    }

    @Test
    fun dxfHasSectionsAndEntities() {
        val dxf = DxfWriter.sheet(RevolveDrawing.sheet(bushing(), title))
        assertTrue(dxf.contains("AC1009"))
        assertTrue(dxf.trimEnd().endsWith("EOF"))
        assertTrue(dxf.contains("%%c32"))
        val profile = DxfWriter.profile(RevolveDrawing.halfProfile(bushing()), 22.0)
        assertTrue(profile.contains("POLYLINE"))
        assertEquals(6, Regex("\n\\s*0\nVERTEX\n").findAll(profile).count())
        System.getenv("P2D_DEBUG_DIR")?.let { dir ->
            File(dir).mkdirs()
            File(dir, "bushing.dxf").writeText(dxf)
            File(dir, "bushing-profile.dxf").writeText(profile)
            File(dir, "knob-true.dxf").writeText(DxfWriter.sheet(RevolveDrawing.trueSize(knob())))
        }
    }

    private fun dump(name: String, sheet: Sheet) {
        val dir = System.getenv("P2D_DEBUG_DIR") ?: return
        File(dir).mkdirs()
        File(dir, "$name.svg").writeText(SvgWriter.write(sheet))
    }

    private fun uBend() = Part(
        id = "u", name = "Track U-bend", kind = hu.stohlberg.photo2drawing.model.PartKind.SWEEP,
        sweep = hu.stohlberg.photo2drawing.model.SweepSpec(
            radius = Dim(40.0), angle = Dim(166.0), tubeDia = Dim(40.0), wall = Dim(2.5),
            shape = hu.stohlberg.photo2drawing.model.TubeShape.HALF,
            flangeStart = hu.stohlberg.photo2drawing.model.Flange(Dim(48.0), Dim(3.5)),
            flangeEnd = hu.stohlberg.photo2drawing.model.Flange(Dim(48.0), Dim(3.5)),
        ),
    )

    private fun elbow() = Part(
        id = "e", name = "Elbow 90", kind = hu.stohlberg.photo2drawing.model.PartKind.SWEEP,
        sweep = hu.stohlberg.photo2drawing.model.SweepSpec(
            radius = Dim(38.0), angle = Dim(82.5), tubeDia = Dim(42.0), wall = Dim(2.0),
            straightEnd = Dim(10.0),
            flangeStart = hu.stohlberg.photo2drawing.model.Flange(Dim(53.0), Dim(5.0)),
            flangeEnd = hu.stohlberg.photo2drawing.model.Flange(Dim(52.0), Dim(8.0)),
        ),
    )

    @Test
    fun curvedTubeSheetsHaveTheirDimensions() {
        val u = Drawings.sheet(uBend(), title.copy(name = "Track U-bend"))
        val ut = u.entities.filterIsInstance<Text>().map { it.value }
        assertTrue(ut.toString(), ut.containsAll(listOf("R40", "166°", "Ø40", "2.5", "2× Ø48", "2× 3.5", "SECTION A–A", "PLAN VIEW", "FLANGE")))
        assertTrue(u.entities.any { it is Arc })
        // Everything on the paper.
        for (e in u.entities.filterIsInstance<Line>()) assertTrue(e.toString(), e.x1 in 0.0..297.0 && e.y1 in 0.0..210.0)
        val el = Drawings.sheet(elbow(), title.copy(name = "Elbow 90"))
        val et = el.entities.filterIsInstance<Text>().map { it.value }
        assertTrue(et.toString(), et.containsAll(listOf("R38", "82.5°", "Ø42", "10", "Ø53", "Ø52", "5", "8", "START FLANGE")))
        dump("ubend", u)
        dump("elbow", el)
        System.getenv("P2D_DEBUG_DIR")?.let { dir ->
            File(dir, "ubend-sweep.dxf").writeText(DxfWriter.sheet(SweepDrawing.pathAndProfile(uBend())))
        }
        val svg = SvgWriter.write(u)
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(svg.byteInputStream())
        assertTrue(DxfWriter.sheet(u).contains("\nARC\n"))
    }
}
