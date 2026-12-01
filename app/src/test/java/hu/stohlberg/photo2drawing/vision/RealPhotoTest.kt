package hu.stohlberg.photo2drawing.vision

import hu.stohlberg.photo2drawing.model.ReferenceType
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.io.File

/**
 * Runs the pipeline on a real photo and writes every intermediate image, for diagnosing
 * recognition problems. Skipped unless P2D_PHOTO points at a photo:
 *
 *     P2D_PHOTO=/path/photo.jpg P2D_DEBUG_DIR=/tmp/out gradle testDebugUnitTest --tests '*RealPhotoTest*'
 */
class RealPhotoTest {

    companion object {
        @BeforeClass
        @JvmStatic
        fun loadOpenCv() = nu.pattern.OpenCV.loadLocally()
    }

    @Test
    fun analyseRealPhoto() {
        val path = System.getenv("P2D_PHOTO")
        assumeTrue("set P2D_PHOTO to run", path != null)
        val out = File(System.getenv("P2D_DEBUG_DIR") ?: "build/real-photo").apply { mkdirs() }
        val photo = Imgcodecs.imread(path)
        val ref = runCatching { ReferenceType.valueOf(System.getenv("P2D_REFERENCE") ?: "CARD") }.getOrDefault(ReferenceType.CARD)

        val corners = ReferenceDetector.detect(photo, ref)
        println("reference corners: $corners")
        val marked = photo.clone()
        corners?.let { c ->
            Imgproc.polylines(marked, listOf(MatOfPoint(*c.map { Point(it.x, it.y) }.toTypedArray())), true, Scalar(0.0, 255.0, 0.0), 4)
        }
        Imgcodecs.imwrite("${out.path}/1-reference.jpg", marked)
        if (corners == null) return

        ObjectSegmenter.debugSink = { name, m -> Imgcodecs.imwrite("${out.path}/$name.png", m) }
        val a = VisionPipeline.analyze(photo, ref, corners)
        ObjectSegmenter.debugSink = null
        println("notes: ${a.notes} notTurned=${a.notTurned}")
        a.rectified?.let { Imgcodecs.imwrite("${out.path}/2-rectified.jpg", it.image) }
        val sil = a.silhouette
        if (sil != null) {
            val m = Mat(sil.mask.height, sil.mask.width, CvType.CV_8UC1)
            m.put(0, 0, ByteArray(sil.mask.data.size) { if (sil.mask.data[it]) -1 else 0 })
            Imgcodecs.imwrite("${out.path}/3-mask.png", m)
            val over = a.rectified!!.image.clone()
            Imgproc.polylines(over, listOf(MatOfPoint(*sil.outline.map { Point(it.x, it.y) }.toTypedArray())), true, Scalar(0.0, 80.0, 255.0), 3)
            Imgcodecs.imwrite("${out.path}/4-outline.jpg", over)
        }
        println("profile: ${a.profile?.segments}")
        println("asymmetry: ${a.profile?.asymmetry}")
        println("sweep: ${a.sweep}")
    }
}
