package hu.stohlberg.photo2drawing

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import hu.stohlberg.photo2drawing.ui.App
import hu.stohlberg.photo2drawing.ui.theme.Photo2DrawingTheme
import org.opencv.android.OpenCVLoader

class MainActivity : ComponentActivity() {

    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!OpenCVLoader.initLocal()) vm.showMessage("The image library couldn't start, so photos can't be measured.")
        enableEdgeToEdge()
        setContent {
            Photo2DrawingTheme { App(vm) }
        }
    }
}
