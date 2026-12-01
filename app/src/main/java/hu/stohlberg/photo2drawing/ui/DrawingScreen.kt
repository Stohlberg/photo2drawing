package hu.stohlberg.photo2drawing.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import hu.stohlberg.photo2drawing.AppViewModel
import hu.stohlberg.photo2drawing.data.DxfContent
import hu.stohlberg.photo2drawing.data.ExportFormat
import hu.stohlberg.photo2drawing.data.ExportOptions
import hu.stohlberg.photo2drawing.drawing.RevolveDrawing
import hu.stohlberg.photo2drawing.drawing.SheetRenderer
import hu.stohlberg.photo2drawing.ui.theme.P2D
import hu.stohlberg.photo2drawing.ui.theme.PlexMono
import java.io.File

private enum class DrawingTab(val label: String) { SHEET("Sheet"), PROFILE("Profile"), PHOTO("Photo") }

@Composable
fun DrawingScreen(vm: AppViewModel) {
    val part by vm.part.collectAsState()
    val p = part ?: return
    val context = LocalContext.current
    val renderer = remember { SheetRenderer(context) }
    val sheet = remember(p) { runCatching { vm.exporter.sheet(p) }.getOrNull() }
    var tab by remember { mutableStateOf(DrawingTab.SHEET) }
    var options by remember { mutableStateOf(ExportOptions()) }
    var editTitle by remember { mutableStateOf(false) }
    var pendingSave by remember { mutableStateOf<List<File>>(emptyList()) }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && pendingSave.isNotEmpty()) vm.saveToFolder(uri, pendingSave)
        pendingSave = emptyList()
    }

    Column(Modifier.fillMaxSize().background(P2D.Paper).statusBarsPadding().navigationBarsPadding()) {
        ScreenHeader(
            p.name,
            sheet?.let { "A4 · ${RevolveDrawing.scaleLabel(it.scale)} · ISO 3098" },
            onBack = vm::back,
        ) {
            TextButton(onClick = { editTitle = true }) { Text("Title block", color = P2D.Ink, fontWeight = FontWeight.Medium) }
        }

        // Tabs.
        Row(
            Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(P2D.SurfaceAlt).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            DrawingTab.entries.forEach { t ->
                val sel = t == tab
                Box(
                    Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(9.dp))
                        .background(if (sel) P2D.Surface else Color.Transparent).clickable { tab = t },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(t.label, fontSize = 14.sp, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal, color = if (sel) P2D.Ink else P2D.Body)
                }
            }
        }

        Box(
            Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp).fillMaxWidth().aspectRatio(297f / 210f)
                .shadow(6.dp, RoundedCornerShape(6.dp)).clip(RoundedCornerShape(6.dp)).background(Color.White)
                .border(1.dp, P2D.Border, RoundedCornerShape(6.dp)),
        ) {
            when (tab) {
                DrawingTab.SHEET -> if (sheet != null) ZoomableSheet { mm, canvas -> renderer.draw(canvas, sheet, mm) }
                DrawingTab.PROFILE -> if (p.kind == hu.stohlberg.photo2drawing.model.PartKind.SWEEP) {
                    val kit = remember(p) { runCatching { hu.stohlberg.photo2drawing.drawing.SweepDrawing.pathAndProfile(p) }.getOrNull() }
                    if (kit != null) FitSheet(kit) { mm, canvas -> renderer.draw(canvas, kit, mm) }
                } else ProfilePreview(p)
                DrawingTab.PHOTO -> PhotoPreview(vm, p)
            }
        }
        if (tab == DrawingTab.SHEET) {
            Text("Pinch to zoom. Tap Edit to change a value.", fontSize = 12.sp, color = P2D.Muted, modifier = Modifier.padding(start = 16.dp, top = 8.dp))
        }

        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SectionLabel("Export")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ExportFormat.entries.forEach { f ->
                    val on = f in options.formats
                    Column(
                        Modifier.weight(1f).height(76.dp).clip(RoundedCornerShape(14.dp))
                            .background(if (on) P2D.SignalTint else P2D.Surface)
                            .border(if (on) 2.dp else 1.dp, if (on) P2D.Signal else P2D.Border, RoundedCornerShape(14.dp))
                            .clickable { options = options.copy(formats = if (on) options.formats - f else options.formats + f) },
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                    ) {
                        Text(f.label, fontFamily = PlexMono, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = if (on) P2D.SignalDark else P2D.Ink)
                        Text(f.hint, fontSize = 12.sp, color = P2D.Body)
                    }
                }
            }
            if (ExportFormat.DXF in options.formats) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("DXF:", fontSize = 13.sp, color = P2D.Body)
                    DxfContent.entries.forEach { c -> Pill(c.label, selected = options.dxfContent == c, onClick = { options = options.copy(dxfContent = c) }) }
                }
                Text(options.dxfContent.hint, fontSize = 12.sp, color = P2D.Muted, lineHeight = 17.sp)
            }
            if (ExportFormat.PDF in options.formats && p.photo?.rectifiedFile != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = options.photoPage, onCheckedChange = { options = options.copy(photoPage = it) },
                        colors = CheckboxDefaults.colors(checkedColor = P2D.Signal))
                    Text("Add the photo as a second PDF page", fontSize = 14.sp, color = P2D.Body)
                }
            }
            Text(if (p.kind == hu.stohlberg.photo2drawing.model.PartKind.SWEEP)
                "For a 3D print: open the DXF in Fusion 360, FreeCAD or Onshape, stand the profile square to the path's start and Sweep it; add the flanges by extruding their outline."
                else "For a 3D print: open the DXF profile in Fusion 360, FreeCAD or Onshape and Revolve it around the axis.",
                fontSize = 13.sp, color = P2D.Muted, lineHeight = 18.sp)
        }

        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val n = options.formats.size
            SecondaryButton("Edit", { vm.openDimensions(p.id) })
            SecondaryButton("Save", {
                vm.export(options) { files -> pendingSave = files; pickFolder.launch(null) }
            }, enabled = n > 0)
            PrimaryButton(if (n == 1) "Share file" else "Share $n files", {
                vm.export(options) { files -> context.startActivity(vm.exporter.shareIntent(files).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }, Modifier.weight(1f), enabled = n > 0)
        }
    }

    if (editTitle) {
        var name by remember { mutableStateOf(p.name) }
        var material by remember { mutableStateOf(p.material) }
        var tol by remember { mutableStateOf(p.generalTolerance) }
        AlertDialog(
            onDismissRequest = { editTitle = false },
            title = { Text("Title block") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("Part name") }, singleLine = true)
                    OutlinedTextField(material, { material = it }, label = { Text("Material") }, singleLine = true)
                    OutlinedTextField(tol, { tol = it }, label = { Text("General tolerance") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.update { it.copy(name = name.trim().ifEmpty { it.name }, material = material.trim(), generalTolerance = tol.trim()) }
                    editTitle = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editTitle = false }) { Text("Cancel") } },
            containerColor = P2D.Surface,
        )
    }
}

/** The sheet, drawn by the same renderer as the PDF, with pinch zoom and pan. */
@Composable
private fun ZoomableSheet(draw: (Float, android.graphics.Canvas) -> Unit) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    Canvas(
        Modifier.fillMaxSize()
            .pointerInput(Unit) {
                detectTransformGestures { _, p, z, _ ->
                    zoom = (zoom * z).coerceIn(1f, 6f)
                    pan = if (zoom == 1f) Offset.Zero else pan + p
                }
            }
            .graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = pan.x; translationY = pan.y },
    ) {
        val mm = size.width / RevolveDrawing.A4_W.toFloat()
        draw(mm, drawContext.canvas.nativeCanvas)
    }
}

/** A sheet of any size fitted into the box (for the curved tube's path and profile). */
@Composable
private fun FitSheet(sheet: hu.stohlberg.photo2drawing.drawing.Sheet, draw: (Float, android.graphics.Canvas) -> Unit) {
    Canvas(Modifier.fillMaxSize()) {
        val mm = minOf(size.width / sheet.width.toFloat(), size.height / sheet.height.toFloat())
        val c = drawContext.canvas.nativeCanvas
        c.save()
        c.translate((size.width - sheet.width.toFloat() * mm) / 2, (size.height - sheet.height.toFloat() * mm) / 2)
        draw(mm, c)
        c.restore()
    }
}

@Composable
private fun ProfilePreview(p: hu.stohlberg.photo2drawing.model.Part) {
    Canvas(Modifier.fillMaxSize()) {
        drawGraphPaper(12.dp.toPx())
        if (p.segments.isEmpty()) return@Canvas
        val m = schematicMapper(p, Rect(0f, 0f, size.width, size.height), 28.dp.toPx())
        // Only the half above the axis: what the DXF profile contains.
        val pts = RevolveDrawing.halfProfile(p)
        val path = androidx.compose.ui.graphics.Path()
        pts.forEachIndexed { i, (x, r) -> val o = m.map(x, r); if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
        path.close()
        drawPath(path, P2D.SignalTint)
        drawPath(path, P2D.Ink, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
        drawLine(P2D.Axis, m.map(-4.0, 0.0), m.map(p.totalLength + 4, 0.0), 1.5.dp.toPx(),
            pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(18f, 5f, 4f, 5f)))
    }
}

@Composable
private fun PhotoPreview(vm: AppViewModel, p: hu.stohlberg.photo2drawing.model.Part) {
    val bmp = remember(p.id, p.photo?.rectifiedFile) {
        p.photo?.rectifiedFile?.let { vm.repo.file(p.id, it) }?.takeIf(File::isFile)?.let { android.graphics.BitmapFactory.decodeFile(it.path) }
    }
    if (bmp == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("This part was typed in, so it has no photo.", fontSize = 14.sp, color = P2D.Muted)
        }
    } else {
        val image = remember(bmp) { bmp.asImageBitmap() }
        FittedImage(image, Modifier.fillMaxSize()) { fit ->
            val tube = p.sweep
            if (p.kind == hu.stohlberg.photo2drawing.model.PartKind.SWEEP && tube != null) {
                sweepPhotoMap(p, fit)?.let { drawSweepOutline(hu.stohlberg.photo2drawing.drawing.SweepDrawing.outline(tube), it, P2D.Signal, 2.dp.toPx()) }
            } else {
                photoMapper(p, fit)?.let { drawPartOutline(p, it, P2D.Signal, 2.dp.toPx()) }
            }
        }
    }
}
