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
        repo.save(Part("ubend", "Track U-bend", updatedAt = now - 3_600_000L, kind = hu.stohlberg.photo2drawing.model.PartKind.SWEEP,
            sweep = hu.stohlberg.photo2drawing.model.SweepSpec(
                radius = Dim(39.7, measured = 39.74), angle = Dim(165.5, measured = 165.47), tubeDia = Dim(39.7, measured = 39.72), wall = Dim(2.5),
                shape = hu.stohlberg.photo2drawing.model.TubeShape.HALF,
                flangeStart = hu.stohlberg.photo2drawing.model.Flange(Dim(48.6, measured = 48.59), Dim(3.5, measured = 3.5)),
                flangeEnd = hu.stohlberg.photo2drawing.model.Flange(Dim(46.4, measured = 46.44), Dim(8.0, measured = 8.0)),
            )))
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

    /** A part whose straightened photo shows a curved, non-turned piece (drawn, not a real photo). */
    private fun seedCurvedPart(vm: AppViewModel): String {
        val repo = PartRepository(File(app.filesDir, "projects"))
        val id = "elbow"
        val bmp = android.graphics.Bitmap.createBitmap(900, 900, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        c.drawColor(0xFF3A342F.toInt())
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFE8A21C.toInt(); style = android.graphics.Paint.Style.STROKE; strokeWidth = 180f
        }
        c.drawArc(android.graphics.RectF(150f, 150f, 750f, 750f), 180f, 90f, false, paint)
        repo.file(id, PartRepository.RECTIFIED).outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
        val outline = (0..90 step 5).map { a ->
            val r = Math.toRadians(180.0 + a); hu.stohlberg.photo2drawing.model.Pt(450 + 390 * Math.cos(r), 450 + 390 * Math.sin(r))
        } + (90 downTo 0 step 5).map { a ->
            val r = Math.toRadians(180.0 + a); hu.stohlberg.photo2drawing.model.Pt(450 + 210 * Math.cos(r), 450 + 210 * Math.sin(r))
        }
        repo.save(Part(id, "Elbow", photo = hu.stohlberg.photo2drawing.model.PhotoInfo(
            PartRepository.PHOTO, PartRepository.RECTIFIED, pxPerMm = 6.0, outline = outline, notTurned = true,
            referenceCorners = listOf(hu.stohlberg.photo2drawing.model.Pt(0.0, 0.0), hu.stohlberg.photo2drawing.model.Pt(1.0, 0.0),
                hu.stohlberg.photo2drawing.model.Pt(1.0, 1.0), hu.stohlberg.photo2drawing.model.Pt(0.0, 1.0)),
        )))
        return id
    }

    @Test
    fun recognitionNotTurned() {
        val vm = seed()
        vm.openDetect(seedCurvedPart(vm))
        Thread.sleep(300); ShadowLooper.idleMainLooper()
        shot("2-detect-not-turned", vm)
    }

    @Test
    fun recognitionFixOutline() {
        val vm = seed()
        vm.openDetect(seedCurvedPart(vm))
        Thread.sleep(300); ShadowLooper.idleMainLooper()
        vm.startOutlineEditing()
        vm.strokeStart(hu.stohlberg.photo2drawing.model.Pt(120.0, 330.0), 22.0)
        vm.strokeMove(hu.stohlberg.photo2drawing.model.Pt(170.0, 300.0))
        vm.strokeMove(hu.stohlberg.photo2drawing.model.Pt(220.0, 280.0))
        vm.strokeEnd()
        shot("2-detect-fix-outline", vm)
    }

    @Test
    fun curvedTubeDimensions() {
        val vm = seed()
        vm.openPart("ubend"); vm.openDimensions("ubend")
        shot("6-tube-dimensions", vm)
    }

    @Test
    fun curvedTubeDrawing() {
        val vm = seed()
        vm.openPart("ubend")
        shot("7-tube-drawing", vm)
    }
}
