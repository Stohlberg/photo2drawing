package hu.stohlberg.photo2drawing.data

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.content.FileProvider
import hu.stohlberg.photo2drawing.drawing.Drawings
import hu.stohlberg.photo2drawing.drawing.DxfWriter
import hu.stohlberg.photo2drawing.drawing.SweepDrawing
import hu.stohlberg.photo2drawing.drawing.RevolveDrawing
import hu.stohlberg.photo2drawing.drawing.Sheet
import hu.stohlberg.photo2drawing.drawing.SheetRenderer
import hu.stohlberg.photo2drawing.drawing.SvgWriter
import hu.stohlberg.photo2drawing.drawing.TitleInfo
import hu.stohlberg.photo2drawing.model.Part
import hu.stohlberg.photo2drawing.model.PartKind
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min

enum class ExportFormat(val label: String, val hint: String, val ext: String, val mime: String) {
    PDF("PDF", "Print sheet", "pdf", "application/pdf"),
    DXF("DXF", "CAD", "dxf", "application/dxf"),
    SVG("SVG", "Vector", "svg", "image/svg+xml"),
}

/** What the DXF contains. */
enum class DxfContent(val label: String, val hint: String) {
    PROFILE("Profile 1:1", "Turned part: the half outline and the axis, to Revolve in CAD. Curved tube: the path and the cross-section, to Sweep."),
    VIEWS("All views 1:1", "Both views with dimensions at true size."),
    SHEET("Sheet", "The whole drawing sheet, as printed."),
}

data class ExportOptions(
    val formats: Set<ExportFormat> = setOf(ExportFormat.PDF, ExportFormat.DXF),
    val dxfContent: DxfContent = DxfContent.PROFILE,
    val photoPage: Boolean = false,
)

class Exporter(private val context: Context, private val repo: PartRepository) {

    private val renderer by lazy { SheetRenderer(context) }

    fun titleInfo(part: Part) = TitleInfo(
        name = part.name,
        material = part.material,
        generalTolerance = part.generalTolerance,
        date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(part.updatedAt)),
    )

    fun sheet(part: Part): Sheet = Drawings.sheet(part, titleInfo(part))

    /** Writes the chosen files into a fresh cache folder and returns them. */
    fun export(part: Part, options: ExportOptions): List<File> {
        val dir = File(context.cacheDir, "exports/${System.currentTimeMillis()}").apply { mkdirs() }
        val base = slug(part.name)
        val sheet = sheet(part)
        return options.formats.sortedBy { it.ordinal }.map { format ->
            val file = File(dir, "$base.${format.ext}")
            when (format) {
                ExportFormat.PDF -> writePdf(part, sheet, file, options.photoPage)
                ExportFormat.DXF -> file.writeText(
                    when (options.dxfContent) {
                        DxfContent.PROFILE -> if (part.kind == PartKind.SWEEP) DxfWriter.sheet(SweepDrawing.pathAndProfile(part))
                            else DxfWriter.profile(RevolveDrawing.halfProfile(part), part.totalLength)
                        DxfContent.VIEWS -> DxfWriter.sheet(Drawings.trueSize(part))
                        DxfContent.SHEET -> DxfWriter.sheet(sheet)
                    },
                )
                ExportFormat.SVG -> file.writeText(SvgWriter.write(sheet))
            }
            file
        }
    }

    private fun writePdf(part: Part, sheet: Sheet, file: File, photoPage: Boolean) {
        val pt = 72.0 / 25.4
        val doc = PdfDocument()
        val w = (sheet.width * pt).toInt()
        val h = (sheet.height * pt).toInt()
        val page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, 1).create())
        renderer.draw(page.canvas, sheet, pt.toFloat())
        doc.finishPage(page)

        val photo = part.photo?.rectifiedFile?.let { repo.file(part.id, it) }?.takeIf { it.isFile }
        if (photoPage && photo != null) {
            BitmapFactory.decodeFile(photo.path)?.let { bmp ->
                val p2 = doc.startPage(PdfDocument.PageInfo.Builder(w, h, 2).create())
                val margin = 36f
                val s = min((w - 2 * margin) / bmp.width, (h - 2 * margin - 24) / bmp.height)
                val dw = bmp.width * s
                val dh = bmp.height * s
                val left = (w - dw) / 2
                val top = margin + 24
                p2.canvas.drawBitmap(bmp, null, RectF(left, top, left + dw, top + dh), Paint(Paint.FILTER_BITMAP_FLAG))
                p2.canvas.drawText("${part.name}: photo, straightened to the reference", margin, margin + 6,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11f })
                doc.finishPage(p2)
                bmp.recycle()
            }
        }
        file.outputStream().use { doc.writeTo(it) }
        doc.close()
    }

    fun uriFor(file: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)

    fun shareIntent(files: List<File>): Intent {
        val uris = ArrayList(files.map { uriFor(it) })
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
                .setType(ExportFormat.entries.first { files[0].name.endsWith(it.ext) }.mime)
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris).setType("*/*")
        }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return Intent.createChooser(intent, "Share drawing")
    }

    /** Copies the files into a folder the user picked (Storage Access Framework). */
    fun saveToTree(resolver: ContentResolver, tree: Uri, files: List<File>): Int {
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        var saved = 0
        for (f in files) {
            val mime = ExportFormat.entries.firstOrNull { f.name.endsWith(".${it.ext}") }?.mime ?: "application/octet-stream"
            val doc = DocumentsContract.createDocument(resolver, parent, mime, f.name) ?: continue
            resolver.openOutputStream(doc)?.use { out -> f.inputStream().use { it.copyTo(out) } }
            saved++
        }
        return saved
    }

    private fun slug(name: String): String =
        name.trim().lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "part" }
}
