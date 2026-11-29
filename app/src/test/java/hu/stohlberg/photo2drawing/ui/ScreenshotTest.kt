package hu.stohlberg.photo2drawing.ui

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import hu.stohlberg.photo2drawing.AppViewModel
import hu.stohlberg.photo2drawing.data.PartRepository
import hu.stohlberg.photo2drawing.model.Bore
import hu.stohlberg.photo2drawing.model.Dim
import hu.stohlberg.photo2drawing.model.Part
import hu.stohlberg.photo2drawing.model.Segment
import hu.stohlberg.photo2drawing.ui.theme.Photo2DrawingTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File

/**
 * Renders the real screens on the JVM (no device needed) so layout problems show up in review.
 * Run with -Proborazzi.record=true to write the images to build/outputs/roborazzi.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
class ScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    private fun seed(): AppViewModel {
        val repo = PartRepository(File(app.filesDir, "projects"))
        val now = System.currentTimeMillis()
        repo.save(Part("bushing", "Flanged bushing", updatedAt = now,
            segments = listOf(Segment(Dim(4.0, measured = 4.13), Dim(32.0, measured = 31.53)), Segment(Dim(18.0, measured = 17.83), Dim(20.0, 0.1, 19.74))),
            bore = Bore(Dim(8.0))))
        repo.save(Part("knob", "Volume knob", updatedAt = now - 86_400_000L * 3,
            segments = listOf(Segment(Dim(6.0), Dim(10.0)), Segment(Dim(12.0), Dim(24.0), Dim(18.0)), Segment(Dim(30.0), Dim(18.0))),
            bore = Bore(Dim(6.0), Dim(15.0))))
        repo.save(Part("pin", "Axle pin", updatedAt = now - 86_400_000L * 9, segments = listOf(Segment(Dim(40.0), Dim(5.0)))))
        return AppViewModel(app)
    }

    private fun shot(name: String, vm: AppViewModel) {
        compose.setContent { Photo2DrawingTheme { App(vm) } }
        ShadowLooper.idleMainLooper()
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Test
    fun home() {
        val vm = seed()
        Thread.sleep(300); ShadowLooper.idleMainLooper()
        shot("1-home", vm)
    }

    @Test
    fun dimensions() {
        val vm = seed()
        vm.openPart("bushing"); vm.openDimensions("bushing")
        shot("3-dimensions", vm)
    }

    @Test
    fun drawing() {
        val vm = seed()
        vm.openPart("knob")
        shot("4-drawing", vm)
    }

    @Test
    fun settings() {
        val vm = seed()
        vm.openSettings()
        shot("5-settings", vm)
    }
}
