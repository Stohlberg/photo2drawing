package hu.stohlberg.photo2drawing.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import hu.stohlberg.photo2drawing.model.Pt
import hu.stohlberg.photo2drawing.ui.theme.LabelMono
import hu.stohlberg.photo2drawing.ui.theme.P2D
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun ScreenHeader(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (onBack != null) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.size(44.dp).border(1.dp, P2D.Border, CircleShape),
                colors = IconButtonDefaults.iconButtonColors(containerColor = P2D.Surface, contentColor = P2D.Ink),
            ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = P2D.Ink, maxLines = 1)
            subtitle?.let { Text(it, fontSize = 13.sp, color = P2D.Muted, maxLines = 1) }
        }
        actions()
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), style = LabelMono, modifier = modifier)
}

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, trailing: (@Composable () -> Unit)? = null) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(54.dp),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = P2D.Ink, contentColor = Color.White),
    ) {
        Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        trailing?.let { Spacer(Modifier.width(8.dp)); it() }
    }
}

@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(54.dp),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.5.dp, if (enabled) P2D.Ink else P2D.Border),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = P2D.Ink),
    ) { Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
}

/** White rounded card with a hairline border. */
@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(P2D.Surface)
            .border(1.dp, P2D.Border, RoundedCornerShape(16.dp)),
    ) { content() }
}

/** Maps between image pixels and canvas pixels for an image fitted into its box. */
class ImageFit(val scale: Float, val left: Float, val top: Float, val src: Rect) {
    fun toCanvas(p: Pt) = Offset(left + ((p.x - src.left) * scale).toFloat(), top + ((p.y - src.top) * scale).toFloat())
    fun toImage(o: Offset) = Pt(((o.x - left) / scale + src.left).toDouble(), ((o.y - top) / scale + src.top).toDouble())
}

/**
 * Shows [image] (or its [crop] region) fitted into the available space, with an overlay drawn in
 * image coordinates. Taps and drags are reported in image coordinates.
 */
@Composable
fun FittedImage(
    image: ImageBitmap,
    modifier: Modifier = Modifier,
    crop: Rect? = null,
    background: Color = Color(0xFFC7CAD0),
    onTap: ((Pt) -> Unit)? = null,
    dragHandles: List<Pt>? = null,
    onDragHandle: ((Int, Pt) -> Unit)? = null,
    /** Finger painting: (point, image pixels per screen pixel) on start; points while moving; null at the end. */
    onPaintStart: ((Pt, Float) -> Unit)? = null,
    onPaintMove: ((Pt) -> Unit)? = null,
    onPaintEnd: (() -> Unit)? = null,
    overlay: DrawScope.(ImageFit) -> Unit = {},
) {
    val src = crop ?: Rect(0f, 0f, image.width.toFloat(), image.height.toFloat())
    var fit by remember { mutableStateOf<ImageFit?>(null) }
    var dragging by remember { mutableStateOf(-1) }
    val handles by rememberUpdatedState(dragHandles.orEmpty())
    val tapHandler by rememberUpdatedState(onTap)
    val dragHandler by rememberUpdatedState(onDragHandle)
    var pointerInputs = Modifier as Modifier
    if (onTap != null) {
        pointerInputs = pointerInputs.pointerInput(Unit) {
            detectTapGestures { o -> fit?.let { f -> tapHandler?.invoke(f.toImage(o)) } }
        }
    }
    val paintStart by rememberUpdatedState(onPaintStart)
    val paintMove by rememberUpdatedState(onPaintMove)
    val paintEnd by rememberUpdatedState(onPaintEnd)
    if (onPaintStart != null) {
        pointerInputs = pointerInputs.pointerInput(Unit) {
            detectDragGestures(
                onDragStart = { o -> fit?.let { f -> paintStart?.invoke(f.toImage(o), 1f / f.scale) } },
                onDragEnd = { paintEnd?.invoke() },
                onDragCancel = { paintEnd?.invoke() },
                onDrag = { change, _ ->
                    change.consume()
                    fit?.let { f -> paintMove?.invoke(f.toImage(change.position)) }
                },
            )
        }
    }
    if (dragHandles != null && onDragHandle != null) {
        pointerInputs = pointerInputs.pointerInput(dragHandles.size) {
            detectDragGestures(
                onDragStart = { o ->
                    val f = fit ?: return@detectDragGestures
                    dragging = handles.indices.minByOrNull { i -> f.toCanvas(handles[i]).let { hypot(it.x - o.x, it.y - o.y) } }
                        ?.takeIf { i -> f.toCanvas(handles[i]).let { hypot(it.x - o.x, it.y - o.y) } < 56.dp.toPx() } ?: -1
                },
                onDragEnd = { dragging = -1 },
                onDragCancel = { dragging = -1 },
                onDrag = { change, amount ->
                    val f = fit ?: return@detectDragGestures
                    if (dragging >= 0) {
                        change.consume()
                        val cur = f.toCanvas(handles[dragging])
                        dragHandler?.invoke(dragging, f.toImage(Offset(cur.x + amount.x, cur.y + amount.y)))
                    }
                },
            )
        }
    }
    Canvas(modifier.background(background).then(pointerInputs)) {
        val s = min(size.width / src.width, size.height / src.height)
        val w = src.width * s
        val h = src.height * s
        val f = ImageFit(s, (size.width - w) / 2, (size.height - h) / 2, src)
        fit = f
        drawImage(
            image,
            srcOffset = IntOffset(src.left.roundToInt(), src.top.roundToInt()),
            srcSize = IntSize(src.width.roundToInt(), src.height.roundToInt()),
            dstOffset = IntOffset(f.left.roundToInt(), f.top.roundToInt()),
            dstSize = IntSize(w.roundToInt(), h.roundToInt()),
        )
        overlay(f)
    }
}

@Composable
fun Pill(text: String, selected: Boolean, onClick: () -> Unit, enabled: Boolean = true) {
    val shape = RoundedCornerShape(999.dp)
    Box(
        Modifier
            .clip(shape)
            .background(if (selected) P2D.SignalTint else P2D.Surface)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) P2D.Signal else P2D.Border, shape)
            .then(if (enabled) Modifier.pointerInput(onClick) { detectTapGestures { onClick() } } else Modifier)
            .padding(horizontal = 14.dp, vertical = 9.dp),
    ) {
        Text(
            text, fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = when {
                !enabled -> P2D.Muted
                selected -> P2D.SignalDark
                else -> P2D.Ink
            },
        )
    }
}
