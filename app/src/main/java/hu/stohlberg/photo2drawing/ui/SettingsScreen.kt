package hu.stohlberg.photo2drawing.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import hu.stohlberg.photo2drawing.AppViewModel
import hu.stohlberg.photo2drawing.BuildConfig
import hu.stohlberg.photo2drawing.model.ReferenceType
import hu.stohlberg.photo2drawing.model.fmt
import hu.stohlberg.photo2drawing.ui.theme.P2D

@Composable
fun SettingsScreen(vm: AppViewModel) {
    val reference by vm.reference.collectAsState()
    Column(Modifier.fillMaxSize().background(P2D.Paper).statusBarsPadding().navigationBarsPadding()) {
        ScreenHeader("Settings", "Photo2Drawing ${BuildConfig.VERSION_NAME}", onBack = vm::goHome)
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionLabel("Default size reference")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReferenceType.entries.forEach { r -> Pill(r.label, selected = r == reference, onClick = { vm.setReference(r) }) }
            }
            Text("${reference.label}: ${fmt(reference.longMm)} × ${fmt(reference.shortMm)} mm. Any card in the standard ID-1 size works (bank, ID, loyalty card).",
                fontSize = 13.sp, color = P2D.Muted, lineHeight = 18.sp)

            SectionLabel("Getting accurate sizes", Modifier.padding(top = 8.dp))
            Card {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Para("The photo is straightened using the reference, so the reference and the part must lie on the same flat surface.")
                    Para("A part lying on its side is closer to the camera than the reference. The app corrects for this using the lens data in the photo; photos without it (screenshots, some messengers) assume the camera was 32 cm above.")
                    Para("Expect about ±0.3–0.5 mm. Measure anything that has to fit with calipers and type the value in.")
                    Para("Holes along the axis can't be seen from the side: add them on the Dimensions screen.")
                }
            }

            SectionLabel("Licences", Modifier.padding(top = 8.dp))
            Card {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Para("OpenCV — Apache License 2.0")
                    Para("IBM Plex Sans and Plex Mono — SIL Open Font License 1.1")
                    Para("osifont (ISO 3098 lettering) — GNU LGPL 3 with font exception")
                }
            }
        }
    }
}

@Composable
private fun Para(text: String) {
    Text(text, fontSize = 14.sp, color = P2D.Body, lineHeight = 20.sp, fontWeight = FontWeight.Normal)
}
