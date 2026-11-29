package hu.stohlberg.photo2drawing.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import hu.stohlberg.photo2drawing.R

/** Direction B, "light workshop": paper, ink and one signal colour. */
object P2D {
    val Paper = Color(0xFFF4F1EA)
    val PaperLight = Color(0xFFFAF8F3)
    val Grid = Color(0xFFECE7DB)
    val Surface = Color(0xFFFFFFFF)
    val SurfaceAlt = Color(0xFFEDE9DF)
    val Border = Color(0xFFD9D3C5)
    val Divider = Color(0xFFE6E1D5)
    val Ink = Color(0xFF1B1F27)
    val Body = Color(0xFF4A4F5A)
    val Muted = Color(0xFF5A5F6B)
    val Signal = Color(0xFFC2410C)
    val SignalDark = Color(0xFF9A3412)
    val SignalTint = Color(0xFFFBE7DC)
    val Axis = Color(0xFF2457A6)
    val Ok = Color(0xFF1F7A4D)
    val InkOnDark = Color(0xFFB9BDC6)
}

val PlexSans = FontFamily(
    Font(R.font.plex_sans_regular, FontWeight.Normal),
    Font(R.font.plex_sans_medium, FontWeight.Medium),
    Font(R.font.plex_sans_semibold, FontWeight.SemiBold),
)

val PlexMono = FontFamily(
    Font(R.font.plex_mono_regular, FontWeight.Normal),
    Font(R.font.plex_mono_medium, FontWeight.Medium),
    Font(R.font.plex_mono_semibold, FontWeight.SemiBold),
)

/** Small monospaced caps used as section labels ("BUILD AS", "EXPORT"). */
val LabelMono = TextStyle(fontFamily = PlexMono, fontSize = 12.sp, color = P2D.Muted, letterSpacing = 0.02.sp)

/** Numbers: tabular, so columns of values line up. */
val Numbers = TextStyle(fontFamily = PlexMono, fontSize = 15.sp, color = P2D.Ink)

private val typography = Typography().let { t ->
    fun TextStyle.plex(weight: FontWeight? = null) = copy(fontFamily = PlexSans, fontWeight = weight ?: fontWeight)
    Typography(
        displayLarge = t.displayLarge.plex(), displayMedium = t.displayMedium.plex(), displaySmall = t.displaySmall.plex(),
        headlineLarge = t.headlineLarge.plex(FontWeight.SemiBold), headlineMedium = t.headlineMedium.plex(FontWeight.SemiBold),
        headlineSmall = t.headlineSmall.plex(FontWeight.SemiBold),
        titleLarge = t.titleLarge.plex(FontWeight.SemiBold), titleMedium = t.titleMedium.plex(FontWeight.SemiBold),
        titleSmall = t.titleSmall.plex(FontWeight.Medium),
        bodyLarge = t.bodyLarge.plex(), bodyMedium = t.bodyMedium.plex(), bodySmall = t.bodySmall.plex(),
        labelLarge = t.labelLarge.plex(FontWeight.SemiBold), labelMedium = t.labelMedium.plex(FontWeight.Medium),
        labelSmall = t.labelSmall.plex(FontWeight.Medium),
    )
}

@Composable
fun Photo2DrawingTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = P2D.Ink, onPrimary = Color.White,
            secondary = P2D.Signal, onSecondary = Color.White,
            tertiary = P2D.Axis,
            background = P2D.Paper, onBackground = P2D.Ink,
            surface = P2D.Surface, onSurface = P2D.Ink,
            surfaceVariant = P2D.SurfaceAlt, onSurfaceVariant = P2D.Body,
            surfaceContainerLow = P2D.Surface, surfaceContainer = P2D.Surface, surfaceContainerHigh = P2D.Surface,
            outline = P2D.Border, outlineVariant = P2D.Divider,
            error = Color(0xFFB42318),
        ),
        typography = typography,
        content = content,
    )
}
