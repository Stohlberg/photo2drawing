package hu.stohlberg.photo2drawing.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import hu.stohlberg.photo2drawing.AppViewModel
import hu.stohlberg.photo2drawing.drawing.SweepDrawing
import hu.stohlberg.photo2drawing.model.PartKind
import hu.stohlberg.photo2drawing.model.Pt
import hu.stohlberg.photo2drawing.model.ReferenceType
import hu.stohlberg.photo2drawing.model.fmt
import hu.stohlberg.photo2drawing.ui.theme.P2D
import hu.stohlberg.photo2drawing.ui.theme.PlexMono

@Composable
fun DetectScreen(vm: AppViewModel, onRetake: () -> Unit) {
    val part by vm.part.collectAsState()
    val ui by vm.detect.collectAsState()
    val p = part ?: return
    val ref = p.photo?.reference ?: ReferenceType.CARD

    Column(Modifier.fillMaxSize().background(P2D.Paper).statusBarsPadding().navigationBarsPadding()) {
        ScreenHeader(
            title = when {
                ui.editingCorners -> "Mark the ${ref.label.lowercase()}"
                ui.editingOutline -> "Fix the outline"
                else -> "Recognized shape"
            },
            subtitle = p.photo?.let { ph -> if (ph.pxPerMm > 0 && !ui.editingCorners) "Straightened · ${fmt(ph.pxPerMm)} px/mm" else null },
            onBack = vm::back,
        )

        Box(Modifier.fillMaxWidth().height(340.dp).padding(horizontal = 16.dp).clip(RoundedCornerShape(16.dp))) {
            when {
                ui.editingCorners && ui.original != null -> CornerEditor(vm, ui.original!!, ui.originalScale, ui.corners)
                ui.rectified != null -> RectifiedView(vm, ui.rectified!!)
                else -> Box(Modifier.fillMaxSize().background(P2D.SurfaceAlt))
            }
            if (ui.busy) {
                Box(Modifier.fillMaxSize().background(Color(0x88F4F1EA)), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = P2D.Signal)
                        Text("Measuring…", fontSize = 14.sp, color = P2D.Ink, modifier = Modifier.padding(top = 10.dp))
                    }
                }
            }
        }

        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (ui.editingOutline) {
                Card {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Swipe over anything the orange outline got wrong. Erase removes it from the part, Add paints it in.",
                            fontSize = 14.sp, color = P2D.Body, lineHeight = 20.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Pill("Erase", selected = !ui.brushAdds, onClick = { vm.setBrushAdds(false) })
                            Pill("Add", selected = ui.brushAdds, onClick = { vm.setBrushAdds(true) })
                            Box(Modifier.weight(1f))
                            TextButton(onClick = vm::undoStroke, enabled = ui.draftEdits.isNotEmpty()) { Text("Undo", color = P2D.Ink) }
                            TextButton(onClick = vm::clearStrokes, enabled = ui.draftEdits.isNotEmpty()) { Text("Clear", color = P2D.Ink) }
                        }
                    }
                }
            } else if (ui.editingCorners) {
                Card {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Drag the four orange handles onto the corners of the ${ref.label.lowercase()}.", fontSize = 14.sp, color = P2D.Body)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ReferenceType.entries.forEach { r -> Pill(r.label, selected = r == ref, onClick = { vm.setPartReference(r) }) }
                        }
                    }
                }
            } else {
                ResultCard(vm)
                Row(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                    TextButton(onClick = vm::startOutlineEditing) { Text("Fix outline", color = P2D.Ink) }
                    TextButton(onClick = vm::startCornerEditing) { Text("Adjust corners", color = P2D.Ink) }
                    TextButton(onClick = vm::rotateAxis) { Text("Flip axis", color = P2D.Ink) }
                }
                SectionLabel("Build as")
                KindList(p.kind, vm::setKind)
            }
            ui.notes.forEach { n ->
                Text(n, fontSize = 13.sp, color = P2D.SignalDark, lineHeight = 18.sp)
            }
        }

        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (ui.editingOutline) {
                SecondaryButton("Cancel", vm::cancelOutlineEditing)
                PrimaryButton("Measure", vm::applyOutlineEdits, Modifier.weight(1f), enabled = !ui.busy)
            } else if (ui.editingCorners) {
                if (p.photo?.referenceCorners?.size == 4) SecondaryButton("Cancel", vm::cancelCornerEditing)
                else SecondaryButton("Retake", onRetake)
                PrimaryButton("Measure", vm::applyCorners, Modifier.weight(1f), enabled = !ui.busy && ui.corners != null)
            } else {
                SecondaryButton("Retake", onRetake)
                PrimaryButton("Add dimensions", { vm.openDimensions(p.id) }, Modifier.weight(1f),
                    enabled = !ui.busy && p.hasShape)
            }
        }
    }
}

@Composable
private fun RectifiedView(vm: AppViewModel, bitmap: android.graphics.Bitmap) {
    val part by vm.part.collectAsState()
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val p = part ?: return
    val ph = p.photo
    // Show the region around the part (and the reference) rather than the whole straightened plane.
    val crop = remember(ph?.outline, ph?.referenceCorners, image) {
        val pts = ph?.outline.orEmpty()
        if (pts.isEmpty()) null else {
            val pad = 25.0 * (ph?.pxPerMm ?: 4.0)
            val minX = (pts.minOf { it.x } - pad).coerceAtLeast(0.0)
            val maxX = (pts.maxOf { it.x } + pad).coerceAtMost(image.width.toDouble())
            val minY = (pts.minOf { it.y } - pad).coerceAtLeast(0.0)
            val maxY = (pts.maxOf { it.y } + pad).coerceAtMost(image.height.toDouble())
            androidx.compose.ui.geometry.Rect(minX.toFloat(), minY.toFloat(), maxX.toFloat(), maxY.toFloat())
        }
    }
    Box(Modifier.fillMaxSize()) {
        val ui by vm.detect.collectAsState()
        val painting = ui.editingOutline
        val brushPx = with(androidx.compose.ui.platform.LocalDensity.current) { 14.dp.toPx() }
        FittedImage(
            image, Modifier.fillMaxSize(), crop = crop,
            onTap = if (painting) null else { pt -> vm.pickObjectAt(pt) },
            onPaintStart = if (painting) { pt, imgPerScreen -> vm.strokeStart(pt, (brushPx * imgPerScreen).toDouble()) } else null,
            onPaintMove = if (painting) { pt -> vm.strokeMove(pt) } else null,
            onPaintEnd = if (painting) { -> vm.strokeEnd() } else null,
        ) { fit ->
            val outline = ph?.outline.orEmpty()
            if (outline.size > 2) {
                val path = Path()
                outline.forEachIndexed { i, pt -> val o = fit.toCanvas(pt); if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
                path.close()
                drawPath(path, P2D.Signal, style = Stroke(width = 2.5.dp.toPx()))
            }
            // Brush strokes: translucent white erases, translucent orange adds.
            for (e in ui.draftEdits + listOfNotNull(ui.currentStroke)) {
                val colour = if (e.add) Color(0x99C2410C) else Color(0xB3FFFFFF)
                val width = (2 * e.radius * fit.scale).toFloat()
                val pts = e.points.map { fit.toCanvas(it) }
                // One path per stroke, so the translucent colour stays even where it overlaps.
                if (pts.size == 1) drawCircle(colour, width / 2, pts[0])
                else {
                    val path = Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) } }
                    drawPath(path, colour, style = Stroke(width, cap = androidx.compose.ui.graphics.StrokeCap.Round,
                        join = androidx.compose.ui.graphics.StrokeJoin.Round))
                }
            }
            if (p.kind == PartKind.SWEEP && p.sweep != null) {
                sweepPhotoMap(p, fit)?.let { map ->
                    val o = SweepDrawing.outline(p.sweep)
                    val pts = o.centerLine.map { map(it.first, it.second) }
                    pts.zipWithNext().forEach { (a, b) ->
                        drawLine(P2D.Axis, a, b, 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(28f, 8f, 6f, 8f)))
                    }
                }
            }
            val o = ph?.axisOrigin
            val d = ph?.axisDir
            if (o != null && d != null && p.kind == PartKind.REVOLVE && !ph.notTurned && p.segments.isNotEmpty()) {
                val len = p.totalLength * ph.pxPerMm
                val a = fit.toCanvas(Pt(o.x - d.x * 4 * ph.pxPerMm, o.y - d.y * 4 * ph.pxPerMm))
                val b = fit.toCanvas(Pt(o.x + d.x * (len + 4 * ph.pxPerMm), o.y + d.y * (len + 4 * ph.pxPerMm)))
                drawLine(P2D.Axis, a, b, 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(28f, 8f, 6f, 8f)))
            }
        }
        if (!painting) Text(
            "Wrong object? Tap the part.",
            fontSize = 12.sp, color = P2D.Ink,
            modifier = Modifier.align(Alignment.BottomStart).padding(10.dp).clip(RoundedCornerShape(8.dp)).background(Color.White).padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun CornerEditor(vm: AppViewModel, original: android.graphics.Bitmap, displayScale: Float, corners: List<Pt>?) {
    val image = remember(original) { original.asImageBitmap() }
    val handles = corners?.map { Pt(it.x * displayScale, it.y * displayScale) }
    FittedImage(
        image, Modifier.fillMaxSize(),
        dragHandles = handles,
        onDragHandle = { i, pt -> vm.moveCorner(i, Pt(pt.x / displayScale, pt.y / displayScale)) },
    ) { fit ->
        if (handles != null && handles.size == 4) {
            val pts = handles.map { fit.toCanvas(it) }
            val path = Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) }; close() }
            drawPath(path, Color(0x33C2410C))
            drawPath(path, P2D.Signal, style = Stroke(2.dp.toPx()))
            pts.forEach { c ->
                drawCircle(Color.White, 14.dp.toPx(), c)
                drawCircle(P2D.Signal, 14.dp.toPx(), c, style = Stroke(3.dp.toPx()))
                drawCircle(P2D.Signal, 3.dp.toPx(), c)
            }
        }
    }
}

@Composable
private fun ResultCard(vm: AppViewModel) {
    val part by vm.part.collectAsState()
    val p = part ?: return
    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val sw = p.sweep
                val isSweep = p.kind == PartKind.SWEEP && sw != null
                Text(
                    when {
                        isSweep -> "Curved tube · ${fmt(sw!!.angle.value)}° bend"
                        p.photo?.notTurned == true -> "Not a turned part"
                        p.segments.isEmpty() -> "No outline found"
                        else -> "Turned part · ${p.segments.size} section${if (p.segments.size == 1) "" else "s"}"
                    },
                    fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = P2D.Ink, modifier = Modifier.weight(1f),
                )
                if (isSweep) {
                    Text("R${fmt(sw!!.radius.value)} · Ø${fmt(sw.tubeDia.value)}", fontFamily = PlexMono, fontSize = 13.sp, color = P2D.Ok)
                } else if (p.segments.isNotEmpty()) {
                    Text("Ø${fmt(p.maxDiameter)} × ${fmt(p.totalLength)}", fontFamily = PlexMono, fontSize = 13.sp, color = P2D.Ok)
                }
            }
            val ph = p.photo
            val flanges = listOfNotNull(p.sweep?.flangeStart, p.sweep?.flangeEnd).size
            val note = when {
                p.kind == PartKind.SWEEP && p.sweep != null ->
                    "Bend radius, angle and width were measured from the photo" +
                        (if (flanges > 0) ", with $flanges flange${if (flanges == 1) "" else "s"}" else "") +
                        ". A top photo can't show the cross-section: choose full tube, half tube or U-channel and the wall thickness on the next screen."
                p.kind == PartKind.SWEEP ->
                    "No bend was found in the outline. Check the orange outline (Fix outline), or switch back to Revolve."
                ph?.notTurned == true -> "The outline (orange) was found, but the part isn't round along a straight axis. " +
                    "This version only draws turned parts; curved tubes and boxy parts come next. " +
                    "If the outline is wrong, tap Fix outline; if it is a turned part, try Flip axis."
                p.segments.isEmpty() -> "Tap the part in the photo, paint it in with Fix outline, or adjust the reference corners."
                ph?.distanceAssumed == true -> "Measured from the photo. A hidden bore can't be seen from the side: add it on the next screen."
                else -> "Measured from the photo, corrected for a camera ${fmt(Math.round((ph?.cameraDistanceMm ?: 0.0) / 10.0).toDouble())} cm above. " +
                    "A hidden bore can't be seen from the side: add it on the next screen."
            }
            Text(note, fontSize = 14.sp, color = P2D.Body, lineHeight = 20.sp)
        }
    }
}

@Composable
private fun KindList(selected: PartKind, onSelect: (PartKind) -> Unit) {
    Card {
        Column {
            PartKind.entries.forEachIndexed { i, k ->
                val isSel = k == selected
                Row(
                    Modifier.fillMaxWidth()
                        .background(if (isSel) P2D.SignalTint else Color.Transparent)
                        .selectable(selected = isSel, enabled = k.available, role = Role.RadioButton, onClick = { if (!isSel) onSelect(k) })
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = isSel, onClick = null, enabled = k.available,
                        colors = RadioButtonDefaults.colors(selectedColor = P2D.Signal))
                    Text(k.label, fontSize = 15.sp, fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (k.available) P2D.Ink else P2D.Muted, modifier = Modifier.weight(1f).padding(start = 8.dp))
                    Text(if (k.available) k.hint else "Next update", fontSize = 13.sp, color = if (isSel) P2D.SignalDark else P2D.Muted)
                }
                if (i < PartKind.entries.size - 1) Box(Modifier.fillMaxWidth().height(1.dp).background(P2D.Divider))
            }
        }
    }
}
