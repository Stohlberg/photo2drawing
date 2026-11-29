package hu.stohlberg.photo2drawing.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import hu.stohlberg.photo2drawing.AppViewModel
import hu.stohlberg.photo2drawing.model.Bore
import hu.stohlberg.photo2drawing.model.Dim
import hu.stohlberg.photo2drawing.model.DimItem
import hu.stohlberg.photo2drawing.model.DimRef
import hu.stohlberg.photo2drawing.model.Part
import hu.stohlberg.photo2drawing.model.Segment
import hu.stohlberg.photo2drawing.model.dimensionItems
import hu.stohlberg.photo2drawing.model.fmt
import hu.stohlberg.photo2drawing.model.fmt2
import hu.stohlberg.photo2drawing.model.snapSuggestions
import hu.stohlberg.photo2drawing.model.withDim
import hu.stohlberg.photo2drawing.ui.theme.P2D
import hu.stohlberg.photo2drawing.ui.theme.PlexMono
import java.io.File
import kotlin.math.hypot

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DimensionScreen(vm: AppViewModel) {
    val part by vm.part.collectAsState()
    val p = part ?: return
    val items = remember(p) { p.dimensionItems() }
    var editing by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    val selected = items.firstOrNull { it.tag == editing }
    val photoBitmap = remember(p.id, p.photo?.rectifiedFile, p.photo?.pxPerMm) {
        p.photo?.rectifiedFile?.let { vm.repo.file(p.id, it) }?.takeIf(File::isFile)?.let { android.graphics.BitmapFactory.decodeFile(it.path) }
    }

    Column(Modifier.fillMaxSize().background(P2D.Paper).statusBarsPadding().navigationBarsPadding()) {
        ScreenHeader("Dimensions", "${p.name} · ${items.size} values", onBack = vm::back)

        Box(Modifier.fillMaxWidth().height(250.dp).padding(horizontal = 16.dp).clip(RoundedCornerShape(16.dp))) {
            PartPicture(p, items, selected?.tag, photoBitmap) { editing = it }
        }

        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Card {
                Column {
                    TableRow(header = true, tag = "TAG", feature = "FEATURE", photo = "PHOTO", value = "VALUE", selected = false) {}
                    items.forEach { it ->
                        TableRow(
                            header = false, tag = it.tag, feature = it.label,
                            photo = it.dim.measured?.let(::fmt2) ?: "—",
                            value = (if (it.isDiameter) "Ø" else "") + fmt(it.dim.value) + (it.dim.tol?.let { t -> " ±${fmt(t)}" } ?: ""),
                            selected = it.tag == selected?.tag,
                        ) { editing = it.tag }
                    }
                }
            }
            if (p.segments.size > 1) {
                Text("Overall length ${fmt(p.totalLength)} follows from the sections.", fontSize = 12.sp, color = P2D.Muted)
            }
            if (p.bore == null) {
                Text("Has a hole along the axis? Add it with +. It can't be seen from the side.", fontSize = 12.sp, color = P2D.Muted)
            }
            p.problems().forEach { Text(it, fontSize = 13.sp, color = P2D.SignalDark) }
        }

        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box {
                OutlinedButton(
                    onClick = { menu = true }, modifier = Modifier.size(54.dp), shape = RoundedCornerShape(14.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                    border = androidx.compose.foundation.BorderStroke(1.5.dp, P2D.Ink),
                ) { Icon(Icons.Filled.Add, contentDescription = "Add", tint = P2D.Ink) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = P2D.Surface) {
                    DropdownMenuItem(text = { Text("Add a section at the right end") }, onClick = {
                        menu = false
                        vm.update { it.copy(segments = it.segments + Segment(Dim(10.0), Dim(it.segments.lastOrNull()?.diameterAtEnd ?: 10.0))) }
                    })
                    DropdownMenuItem(text = { Text("Add a section at the left end") }, onClick = {
                        menu = false
                        vm.update { it.copy(segments = listOf(Segment(Dim(10.0), Dim(it.segments.firstOrNull()?.dStart?.value ?: 10.0))) + it.segments) }
                    })
                    if (p.bore == null) DropdownMenuItem(text = { Text("Add a bore") }, onClick = {
                        menu = false
                        val d = Math.round((p.segments.minOfOrNull { s -> minOf(s.dStart.value, s.diameterAtEnd) } ?: 10.0) * 0.4).toDouble().coerceAtLeast(1.0)
                        vm.update { it.copy(bore = Bore(Dim(d))) }
                        editing = p.copy(bore = Bore(Dim(d))).dimensionItems().first { it.ref == DimRef.BoreDia }.tag
                    })
                }
            }
            PrimaryButton("Create drawing", { vm.openDrawing(p.id) }, Modifier.weight(1f), enabled = p.problems().isEmpty()) {
                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
            }
        }
    }

    if (selected != null) {
        ModalBottomSheet(
            onDismissRequest = { editing = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = P2D.Surface,
        ) {
            EditSheet(p, selected, uncertainty = p.photo?.uncertaintyMm ?: 0.5, onApply = { updated -> vm.update { updated }; editing = null })
        }
    }
}

@Composable
private fun PartPicture(p: Part, items: List<DimItem>, selected: String?, photo: android.graphics.Bitmap?, onTag: (String) -> Unit) {
    var tagSpots by remember { mutableStateOf<Map<String, Offset>>(emptyMap()) }
    val tapToTag = Modifier.pointerInput(Unit) {
        detectTapGestures { o ->
            tagSpots.minByOrNull { (_, c) -> hypot(c.x - o.x, c.y - o.y) }
                ?.takeIf { (_, c) -> hypot(c.x - o.x, c.y - o.y) < 28.dp.toPx() }?.let { onTag(it.key) }
        }
    }
    val ph = p.photo
    if (photo != null && ph?.axisOrigin != null && ph.axisDir != null && p.segments.isNotEmpty()) {
        val image = remember(photo) { photo.asImageBitmap() }
        // Crop around the part as currently dimensioned.
        val crop = remember(p, image) {
            val ppm = ph.pxPerMm
            val o = ph.axisOrigin
            val d = ph.axisDir
            val pad = 14.0 * ppm + 40
            val r = p.maxDiameter / 2 * ppm
            val ends = listOf(o, hu.stohlberg.photo2drawing.model.Pt(o.x + d.x * p.totalLength * ppm, o.y + d.y * p.totalLength * ppm))
            Rect(
                (ends.minOf { it.x } - r - pad).toFloat().coerceAtLeast(0f), (ends.minOf { it.y } - r - pad).toFloat().coerceAtLeast(0f),
                (ends.maxOf { it.x } + r + pad).toFloat().coerceAtMost(image.width.toFloat()), (ends.maxOf { it.y } + r + pad).toFloat().coerceAtMost(image.height.toFloat()),
            )
        }
        Box(Modifier.fillMaxSize().then(tapToTag)) {
            FittedImage(image, Modifier.fillMaxSize(), crop = crop) { fit ->
                val m = photoMapper(p, fit) ?: return@FittedImage
                drawPartOutline(p, m, P2D.Signal, 2.dp.toPx())
                val spots = tagPositions(p, items, m, 18.dp.toPx())
                spots.forEach { (t, c) -> drawTag(c, t, t == selected) }
                tagSpots = spots
            }
        }
    } else {
        Canvas(Modifier.fillMaxSize().then(tapToTag)) {
            drawGraphPaper(14.dp.toPx())
            if (p.segments.isEmpty()) return@Canvas
            val m = schematicMapper(p, Rect(0f, 0f, size.width, size.height), 46.dp.toPx())
            drawPartOutline(p, m, P2D.Ink, 2.dp.toPx())
            val spots = tagPositions(p, items, m, 18.dp.toPx())
            spots.forEach { (t, c) -> drawTag(c, t, t == selected) }
            tagSpots = spots
        }
    }
}

@Composable
private fun TableRow(header: Boolean, tag: String, feature: String, photo: String, value: String, selected: Boolean, onClick: () -> Unit) {
    val bg = when {
        header -> P2D.SurfaceAlt
        selected -> P2D.SignalTint
        else -> Color.Transparent
    }
    Column(Modifier.fillMaxWidth().background(bg).then(if (header) Modifier else Modifier.clickable(onClick = onClick))) {
        if (!header) Box(Modifier.fillMaxWidth().height(1.dp).background(P2D.Divider))
        Row(Modifier.padding(horizontal = 14.dp, vertical = if (header) 10.dp else 13.dp), verticalAlignment = Alignment.CenterVertically) {
            val small = if (header) 12.sp else 14.sp
            Text(tag, fontFamily = PlexMono, fontSize = small, fontWeight = if (header) FontWeight.Normal else FontWeight.SemiBold,
                color = if (header) P2D.Muted else if (selected) P2D.SignalDark else P2D.Ink, modifier = Modifier.width(40.dp))
            Text(feature, fontSize = if (header) 12.sp else 14.sp, fontFamily = if (header) PlexMono else null,
                color = if (header) P2D.Muted else P2D.Ink, modifier = Modifier.weight(1f), maxLines = 1)
            Text(photo, fontFamily = PlexMono, fontSize = if (header) 12.sp else 13.sp, color = P2D.Muted,
                textAlign = TextAlign.End, modifier = Modifier.width(64.dp))
            Text(value, fontFamily = PlexMono, fontSize = if (header) 12.sp else 15.sp,
                color = if (header) P2D.Muted else P2D.Ink, textAlign = TextAlign.End, modifier = Modifier.width(110.dp), maxLines = 1)
        }
    }
}

private fun parseMm(s: String): Double? = s.trim().replace(',', '.').removePrefix("±").removePrefix("Ø").trim().toDoubleOrNull()

@Composable
private fun EditSheet(p: Part, item: DimItem, uncertainty: Double, onApply: (Part) -> Unit) {
    var valueText by remember(item.tag) { mutableStateOf(fmt(item.dim.value)) }
    var tolText by remember(item.tag) { mutableStateOf(item.dim.tol?.let(::fmt) ?: "") }
    var draft by remember(item.tag) { mutableStateOf(p) }
    val value = parseMm(valueText)
    val tol = if (tolText.isBlank()) null else parseMm(tolText)
    val valid = value != null && value > 0 && (tolText.isBlank() || (tol != null && tol >= 0))
    val segIndex = when (val r = item.ref) {
        is DimRef.SegLength -> r.index
        is DimRef.SegDiaStart -> r.index
        is DimRef.SegDiaEnd -> r.index
        else -> null
    }
    LaunchedEffect(item.tag) { draft = p }

    Column(Modifier.fillMaxWidth().imePadding().padding(start = 20.dp, end = 20.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text("${item.tag} · ${item.label}", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = P2D.Ink, modifier = Modifier.weight(1f))
            item.dim.measured?.let {
                Text("Photo ${fmt2(it)} ±${fmt(uncertainty)}", fontFamily = PlexMono, fontSize = 12.sp, color = P2D.Muted)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MmField("Value (mm)", valueText, { valueText = it }, Modifier.weight(1f), highlight = true)
            MmField("Tolerance ±", tolText, { tolText = it }, Modifier.weight(1f), placeholder = "General")
        }
        item.dim.measured?.let { m ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Snap to", fontSize = 12.sp, color = P2D.Muted)
                snapSuggestions(m, uncertainty).take(3).forEach { v ->
                    Pill(fmt(v), selected = value == v, onClick = { valueText = fmt(v) })
                }
            }
        }

        // Shape options for the section or the bore this value belongs to.
        if (segIndex != null && item.ref !is DimRef.SegLength) {
            val seg = draft.segments[segIndex]
            ToggleRow("Cone (different diameter at each end)", seg.dEnd != null) { on ->
                draft = draft.copy(segments = draft.segments.mapIndexed { i, s ->
                    if (i != segIndex) s else if (on) s.copy(dEnd = s.dStart) else s.copy(dEnd = null)
                })
            }
        }
        if (item.ref == DimRef.BoreDia || item.ref == DimRef.BoreDepth) {
            val b = draft.bore
            if (b != null) {
                ToggleRow("Goes all the way through", b.depth == null) { through ->
                    draft = draft.copy(bore = b.copy(depth = if (through) null else Dim((draft.totalLength / 2).coerceAtLeast(1.0).let { Math.round(it).toDouble() })))
                }
                if (b.depth != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Drilled from", fontSize = 14.sp, color = P2D.Body)
                        Pill("Left end", selected = !b.fromRight, onClick = { draft = draft.copy(bore = b.copy(fromRight = false)) })
                        Pill("Right end", selected = b.fromRight, onClick = { draft = draft.copy(bore = b.copy(fromRight = true)) })
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val canDelete = segIndex != null && p.segments.size > 1 || item.ref == DimRef.BoreDia
            if (canDelete) {
                TextButton(onClick = {
                    onApply(if (segIndex != null) p.copy(segments = p.segments.filterIndexed { i, _ -> i != segIndex }) else p.copy(bore = null))
                }, modifier = Modifier.height(54.dp)) {
                    Text(if (segIndex != null) "Remove section" else "Remove bore", color = Color(0xFFB42318), fontWeight = FontWeight.SemiBold)
                }
            }
            PrimaryButton("Apply", {
                val v = value ?: return@PrimaryButton
                // The draft may have changed shape (cone, bore type) — re-resolve the edited value on it.
                val ref = item.ref
                val base = draft
                val stillThere = when (ref) {
                    is DimRef.SegDiaEnd -> base.segments[ref.index].dEnd != null
                    DimRef.BoreDepth -> base.bore?.depth != null
                    else -> true
                }
                onApply(if (stillThere) base.withDim(ref, Dim(v, tol, item.dim.measured)) else base)
            }, Modifier.weight(1f), enabled = valid)
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 14.sp, color = P2D.Body, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = P2D.Signal, checkedThumbColor = Color.White))
    }
}

@Composable
fun MmField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, highlight: Boolean = false, placeholder: String? = null) {
    OutlinedTextField(
        value = value, onValueChange = onChange, modifier = modifier,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        singleLine = true,
        textStyle = androidx.compose.ui.text.TextStyle(fontFamily = PlexMono, fontSize = 18.sp, color = P2D.Ink),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = if (highlight) P2D.Signal else P2D.Ink,
            unfocusedBorderColor = if (highlight) P2D.Signal else P2D.Border,
            focusedLabelColor = P2D.Ink,
        ),
    )
}
