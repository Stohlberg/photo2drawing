package hu.stohlberg.photo2drawing.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import hu.stohlberg.photo2drawing.AppViewModel
import hu.stohlberg.photo2drawing.Screen
import hu.stohlberg.photo2drawing.ui.theme.P2D

@Composable
fun App(vm: AppViewModel) {
    val screen by vm.screen.collectAsState()
    val message by vm.message.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    // The camera app may outlive this activity; remember which part it is shooting for.
    var pendingCapture by rememberSaveable { mutableStateOf<String?>(null) }
    var retakeOf by rememberSaveable { mutableStateOf<String?>(null) }

    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val id = pendingCapture
        pendingCapture = null
        if (id != null) {
            if (ok) {
                retakeOf?.let { vm.delete(it) }
                vm.onPhotoReady(id)
            } else vm.discardCapture(id)
        }
        retakeOf = null
    }
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.onPhotoPicked(uri)
    }

    fun capture(replacing: String? = null) {
        val (id, file) = vm.prepareCapture()
        pendingCapture = id
        retakeOf = replacing
        try {
            takePicture.launch(vm.exporter.uriFor(file))
        } catch (e: ActivityNotFoundException) {
            pendingCapture = null
            vm.discardCapture(id)
            vm.showMessage("No camera app was found. Choose a photo instead.")
        }
    }

    BackHandler(enabled = screen != Screen.Home) { vm.back() }

    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it); vm.messageShown() }
    }

    Box(Modifier.fillMaxSize()) {
        when (val s = screen) {
            Screen.Home -> HomeScreen(vm, onTakePhoto = { capture() },
                onPickPhoto = { pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) })
            is Screen.Detect -> DetectScreen(vm, onRetake = { capture(replacing = s.id) })
            is Screen.Dimensions -> DimensionScreen(vm)
            is Screen.Drawing -> DrawingScreen(vm)
            Screen.Settings -> SettingsScreen(vm)
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 90.dp)) { data ->
            Snackbar(containerColor = P2D.Ink) { Text(data.visuals.message) }
        }
    }
}
