package hu.stohlberg.photo2drawing.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import hu.stohlberg.photo2drawing.AppViewModel
import hu.stohlberg.photo2drawing.model.Part
import hu.stohlberg.photo2drawing.model.ReferenceType
import hu.stohlberg.photo2drawing.model.fmt
import hu.stohlberg.photo2drawing.ui.theme.P2D
import hu.stohlberg.photo2drawing.ui.theme.PlexMono
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(vm: AppViewModel, onTakePhoto: () -> Unit, onPickPhoto: () -> Unit) {
    val parts by vm.parts.collectAsState()
    val reference by vm.reference.collectAsState()
    var query by remember { mutableStateOf("") }
    var showNew by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<Part?>(null) }
    val shown = parts.filter { query.isBlank() || it.name.contains(query, ignoreCase = true) }

    Column(Modifier.fillMaxSize().background(P2D.Paper).statusBarsPadding()) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    Text("PHOTO2DRAWING", fontFamily = PlexMono, fontSize = 12.sp, color = P2D.Muted)
                    Text("Parts", fontSize = 32.sp, fontWeight = FontWeight.SemiBold, color = P2D.Ink)
                }
                Text("${parts.size} part${if (parts.size == 1) "" else "s"}", fontFamily = PlexMono, fontSize = 13.sp, color = P2D.Muted)
            }
            if (parts.size > 3) {
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Search parts") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    singleLine = true, shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = P2D.Surface, unfocusedContainerColor = P2D.Surface,
                        unfocusedBorderColor = P2D.Border, focusedBorderColor = P2D.Ink),
                )
            }
        }

        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(shown, key = { it.id }) { p ->
                PartCard(p, onOpen = { vm.openPart(p.id) }, onLongPress = { confirmDelete = p })
            }
            item {
                NewPartCard { showNew = true }
            }
        }

        BottomBar(onCamera = { showNew = true }, onSettings = vm::openSettings)
    }

    if (showNew) {
        ModalBottomSheet(onDismissRequest = { showNew = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = P2D.Paper) {
            NewPartSheet(
                reference = reference,
                onReference = vm::setReference,
                onTakePhoto = { showNew = false; onTakePhoto() },
                onPickPhoto = { showNew = false; onPickPhoto() },
                onManual = { showNew = false; vm.newManualPart() },
            )
        }
    }

    confirmDelete?.let { p ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete “${p.name}”?") },
            text = { Text("The photo, dimensions and drawing of this part are removed from the app. Files you already exported stay where you saved them.") },
            confirmButton = { TextButton(onClick = { vm.delete(p.id); confirmDelete = null }) { Text("Delete", color = Color(0xFFB42318)) } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Keep") } },
            containerColor = P2D.Surface,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PartCard(p: Part, onOpen: () -> Unit, onLongPress: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.clip(shape).background(P2D.Surface).border(1.dp, P2D.Border, shape)
            .combinedClickable(onClick = onOpen, onLongClick = onLongPress, onClickLabel = "Open", onLongClickLabel = "Delete", role = Role.Button),
    ) {
        Box(Modifier.fillMaxWidth().height(118.dp)) {
            Canvas(Modifier.fillMaxSize()) {
                drawGraphPaper(12.dp.toPx())
                val sw = p.sweep
                if (p.kind == hu.stohlberg.photo2drawing.model.PartKind.SWEEP && sw != null) {
                    val o = hu.stohlberg.photo2drawing.drawing.SweepDrawing.outline(sw)
                    drawSweepOutline(o, sweepSchematicMap(o, Rect(0f, 0f, size.width, size.height), 14.dp.toPx()), P2D.Ink, 1.5.dp.toPx())
                } else if (p.segments.isNotEmpty()) {
                    val m = schematicMapper(p, Rect(0f, 0f, size.width, size.height), 18.dp.toPx())
                    drawPartOutline(p, m, P2D.Ink, 1.5.dp.toPx(), showAxis = true)
                }
            }
            if (p.problems().isNotEmpty() || !p.hasShape) {
                Text("Draft", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = P2D.SignalDark,
                    modifier = Modifier.padding(8.dp).clip(RoundedCornerShape(6.dp)).background(P2D.SignalTint).padding(horizontal = 8.dp, vertical = 2.dp))
            }
        }
        Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(p.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = P2D.Ink, maxLines = 1)
            val sw = p.sweep
            val size = when {
                p.kind == hu.stohlberg.photo2drawing.model.PartKind.SWEEP && sw != null -> "R${fmt(sw.radius.value)} · ${fmt(sw.angle.value)}°"
                p.segments.isEmpty() -> "No sizes yet"
                else -> "Ø${fmt(p.maxDiameter)} × ${fmt(p.totalLength)}"
            }
            Text("$size · ${shortDate(p.updatedAt)}", fontSize = 12.sp, color = P2D.Muted, maxLines = 1)
        }
    }
}

@Composable
private fun NewPartCard(onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.heightIn(min = 172.dp).clip(shape)
            .border(1.5.dp, Color(0xFFC9C2B1), shape)
            .combinedClickableCompat(onClick)
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Filled.Add, contentDescription = null, tint = P2D.Muted, modifier = Modifier.size(26.dp))
        Spacer(Modifier.height(8.dp))
        Text("New part", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = P2D.Muted)
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.combinedClickableCompat(onClick: () -> Unit) = this.combinedClickable(onClick = onClick, role = Role.Button)

@Composable
private fun BottomBar(onCamera: () -> Unit, onSettings: () -> Unit) {
    Row(
        Modifier.navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)
            .fillMaxWidth().height(68.dp).clip(RoundedCornerShape(20.dp)).background(P2D.Ink).padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.SpaceAround,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NavItem(Icons.Filled.Home, "Parts", active = true) {}
        Box(
            Modifier.size(56.dp).clip(RoundedCornerShape(18.dp)).background(P2D.Signal).combinedClickableCompat(onCamera),
            contentAlignment = Alignment.Center,
        ) {
            CameraIcon(Color.White)
        }
        NavItem(Icons.Filled.Settings, "Settings", active = false, onClick = onSettings)
    }
}

@Composable
private fun NavItem(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, active: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).combinedClickableCompat(onClick).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = if (active) Color.White else P2D.InkOnDark, modifier = Modifier.size(22.dp))
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = if (active) Color.White else P2D.InkOnDark)
    }
}

/** Outline camera icon (Material's core icon set has none). */
@Composable
fun CameraIcon(tint: Color, sizeDp: Int = 26) {
    Canvas(Modifier.size(sizeDp.dp)) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.08f)
        val body = androidx.compose.ui.graphics.Path().apply {
            moveTo(w * 0.08f, h * 0.32f); lineTo(w * 0.3f, h * 0.32f); lineTo(w * 0.38f, h * 0.18f); lineTo(w * 0.62f, h * 0.18f)
            lineTo(w * 0.7f, h * 0.32f); lineTo(w * 0.92f, h * 0.32f); lineTo(w * 0.92f, h * 0.82f); lineTo(w * 0.08f, h * 0.82f); close()
        }
        drawPath(body, tint, style = stroke)
        drawCircle(tint, w * 0.16f, center = androidx.compose.ui.geometry.Offset(w * 0.5f, h * 0.55f), style = stroke)
    }
}

@Composable
private fun NewPartSheet(
    reference: ReferenceType,
    onReference: (ReferenceType) -> Unit,
    onTakePhoto: () -> Unit,
    onPickPhoto: () -> Unit,
    onManual: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("New part", fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = P2D.Ink)
        SectionLabel("Size reference in the photo")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ReferenceType.entries.forEach { r -> Pill(r.label, selected = r == reference, onClick = { onReference(r) }) }
        }
        Card {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Tip("1", "Lay the part on its side on a plain surface that contrasts with it, like a cutting mat or coloured paper.")
                Tip("2", "Put the ${reference.label.lowercase()} flat next to it. Keep it fully visible and uncovered.")
                Tip("3", "Shoot from straight above, from about 30–40 cm, without zoom.")
            }
        }
        PrimaryButton("Take photo", onTakePhoto, Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton("Choose photo", onPickPhoto, Modifier.weight(1f))
            SecondaryButton("Type sizes in", onManual, Modifier.weight(1f))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Filled.Edit, contentDescription = null, tint = P2D.Muted, modifier = Modifier.size(16.dp))
            Text("Draws turned parts (shafts, knobs, bushings) and curved tubes (bends, track pieces). Boxy parts come next.",
                fontSize = 12.sp, color = P2D.Muted)
        }
    }
}

@Composable
private fun Tip(n: String, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(n, fontFamily = PlexMono, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = P2D.Signal)
        Text(text, fontSize = 14.sp, color = P2D.Body, lineHeight = 19.sp)
    }
}

private fun shortDate(t: Long): String {
    val days = (System.currentTimeMillis() - t) / 86_400_000L
    return when {
        days < 1 -> "today"
        days < 2 -> "yesterday"
        else -> SimpleDateFormat("d MMM", Locale.US).format(Date(t))
    }
}
