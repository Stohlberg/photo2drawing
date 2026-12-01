package hu.stohlberg.photo2drawing

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import hu.stohlberg.photo2drawing.data.ExportOptions
import hu.stohlberg.photo2drawing.data.Exporter
import hu.stohlberg.photo2drawing.data.PartRepository
import hu.stohlberg.photo2drawing.model.Dim
import hu.stohlberg.photo2drawing.model.Flange
import hu.stohlberg.photo2drawing.model.OutlineEdit
import hu.stohlberg.photo2drawing.model.Part
import hu.stohlberg.photo2drawing.model.PartKind
import hu.stohlberg.photo2drawing.model.PhotoInfo
import hu.stohlberg.photo2drawing.model.Pt
import hu.stohlberg.photo2drawing.model.ReferenceType
import hu.stohlberg.photo2drawing.model.Segment
import hu.stohlberg.photo2drawing.model.SweepSpec
import hu.stohlberg.photo2drawing.model.TubeShape
import hu.stohlberg.photo2drawing.vision.AndroidImages
import hu.stohlberg.photo2drawing.vision.MeasuredSweep
import hu.stohlberg.photo2drawing.vision.ReferenceDetector
import hu.stohlberg.photo2drawing.vision.VisionPipeline
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

sealed interface Screen {
    data object Home : Screen
    data class Detect(val id: String) : Screen
    data class Dimensions(val id: String) : Screen
    data class Drawing(val id: String) : Screen
    data object Settings : Screen
}

/** What the recognition screen shows. */
data class DetectUi(
    val busy: Boolean = false,
    val notes: List<String> = emptyList(),
    /** The straightened photo as saved (rectified.jpg). */
    val rectified: Bitmap? = null,
    /** A display copy of the original photo, for moving the reference corners. */
    val original: Bitmap? = null,
    /** Display pixels per analysis pixel of [original]. */
    val originalScale: Float = 1f,
    /** Reference corners in analysis pixels. */
    val corners: List<Pt>? = null,
    val editingCorners: Boolean = false,
    /** Brush mode for correcting the outline. */
    val editingOutline: Boolean = false,
    /** Strokes made in this brush session (saved photo pixels), committed on Measure. */
    val draftEdits: List<OutlineEdit> = emptyList(),
    /** The stroke the finger is drawing right now. */
    val currentStroke: OutlineEdit? = null,
    /** True: the brush adds to the part; false: it erases. */
    val brushAdds: Boolean = false,
)

class AppViewModel(app: Application) : AndroidViewModel(app) {

    val repo = PartRepository(File(app.filesDir, "projects"))
    val exporter = Exporter(app, repo)
    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _screen = MutableStateFlow<Screen>(Screen.Home)
    val screen: StateFlow<Screen> = _screen.asStateFlow()

    private val _parts = MutableStateFlow<List<Part>>(emptyList())
    val parts: StateFlow<List<Part>> = _parts.asStateFlow()

    private val _part = MutableStateFlow<Part?>(null)
    val part: StateFlow<Part?> = _part.asStateFlow()

    private val _detect = MutableStateFlow(DetectUi())
    val detect: StateFlow<DetectUi> = _detect.asStateFlow()

    private val _reference = MutableStateFlow(
        runCatching { ReferenceType.valueOf(prefs.getString("reference", null) ?: "") }.getOrDefault(ReferenceType.CARD),
    )
    val reference: StateFlow<ReferenceType> = _reference.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    init {
        refreshParts()
    }

    fun refreshParts() {
        viewModelScope.launch { _parts.value = withContext(Dispatchers.IO) { repo.list() } }
    }

    fun setReference(r: ReferenceType) {
        _reference.value = r
        prefs.edit().putString("reference", r.name).apply()
    }

    fun showMessage(text: String) { _message.value = text }
    fun messageShown() { _message.value = null }

    // ---------- navigation ----------

    fun goHome() {
        _screen.value = Screen.Home
        _part.value = null
        _detect.value = DetectUi()
        refreshParts()
    }

    fun back() {
        when (val s = _screen.value) {
            is Screen.Drawing -> _screen.value = Screen.Dimensions(s.id)
            is Screen.Dimensions -> {
                val p = _part.value
                if (p?.photo != null) openDetect(s.id) else goHome()
            }
            else -> goHome()
        }
    }

    fun openSettings() { _screen.value = Screen.Settings }

    fun openPart(id: String) {
        val p = repo.load(id) ?: return
        _part.value = p
        _screen.value = if (!p.hasShape && p.photo != null) Screen.Detect(id) else Screen.Drawing(id)
        if (_screen.value is Screen.Detect) openDetect(id)
    }

    fun openDetect(id: String) {
        _screen.value = Screen.Detect(id)
        val p = repo.load(id) ?: return
        _part.value = p
        viewModelScope.launch {
            val rect = withContext(Dispatchers.IO) {
                p.photo?.rectifiedFile?.let { repo.file(id, it) }?.takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path) }
            }
            _detect.update { it.copy(rectified = rect, corners = p.photo?.referenceCorners?.takeIf { c -> c.size == 4 }) }
        }
    }

    fun openDimensions(id: String) { _screen.value = Screen.Dimensions(id) }
    fun openDrawing(id: String) { _screen.value = Screen.Drawing(id) }

    // ---------- creating parts ----------

    /** Makes a folder for a new part and returns where the camera should save the photo. */
    fun prepareCapture(): Pair<String, File> {
        val id = repo.newId()
        return id to repo.file(id, PartRepository.PHOTO)
    }

    fun onPhotoReady(id: String) {
        val p = Part(id = id, name = "Part ${_parts.value.size + 1}", photo = PhotoInfo(PartRepository.PHOTO, reference = _reference.value))
        repo.save(p)
        _part.value = p
        _detect.value = DetectUi(busy = true)
        _screen.value = Screen.Detect(id)
        analyze()
    }

    fun onPhotoPicked(uri: Uri) {
        val (id, file) = prepareCapture()
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    getApplication<Application>().contentResolver.openInputStream(uri)?.use { input ->
                        file.outputStream().use { input.copyTo(it) }
                    } != null
                }.getOrDefault(false)
            }
            if (ok) onPhotoReady(id) else {
                repo.delete(id); showMessage("That photo couldn't be opened.")
            }
        }
    }

    fun discardCapture(id: String) = repo.delete(id)

    /** A part typed in by hand, with no photo. */
    fun newManualPart() {
        val id = repo.newId()
        val p = Part(id = id, name = "Part ${_parts.value.size + 1}", segments = listOf(Segment(Dim(20.0), Dim(20.0))))
        repo.save(p)
        _part.value = p
        _screen.value = Screen.Dimensions(id)
    }

    // ---------- analysis ----------

    fun startCornerEditing() {
        _detect.update { it.copy(editingCorners = true) }
        ensureOriginalPreview()
    }

    fun moveCorner(index: Int, to: Pt) {
        _detect.update { s -> s.corners?.let { c -> s.copy(corners = c.toMutableList().also { it[index] = to }) } ?: s }
    }

    fun applyCorners() {
        val corners = _detect.value.corners ?: return
        _detect.update { it.copy(editingCorners = false) }
        // New corners straighten the photo differently, so earlier brush strokes no longer fit.
        _part.value?.let { p -> p.photo?.let { ph -> save(p.copy(photo = ph.copy(edits = emptyList()))) } }
        analyze(manualCorners = corners)
    }

    // ---------- outline brush ----------

    fun startOutlineEditing() {
        val edits = _part.value?.photo?.edits.orEmpty()
        _detect.update { it.copy(editingOutline = true, draftEdits = edits, currentStroke = null) }
    }

    fun setBrushAdds(add: Boolean) = _detect.update { it.copy(brushAdds = add) }

    /** A finger went down on the photo at [at] (saved photo pixels) with a brush of [radius]. */
    fun strokeStart(at: Pt, radius: Double) =
        _detect.update { it.copy(currentStroke = OutlineEdit(it.brushAdds, radius, listOf(at))) }

    fun strokeMove(to: Pt) = _detect.update { s ->
        val c = s.currentStroke ?: return@update s
        val last = c.points.last()
        // Thin the samples out to about a third of the brush radius.
        if (hypot(to.x - last.x, to.y - last.y) < c.radius / 3) s else s.copy(currentStroke = c.copy(points = c.points + to))
    }

    fun strokeEnd() = _detect.update { s ->
        val c = s.currentStroke ?: return@update s
        s.copy(draftEdits = s.draftEdits + c, currentStroke = null)
    }

    fun undoStroke() = _detect.update { it.copy(draftEdits = it.draftEdits.dropLast(1)) }
    fun clearStrokes() = _detect.update { it.copy(draftEdits = emptyList()) }
    fun cancelOutlineEditing() = _detect.update { it.copy(editingOutline = false, draftEdits = emptyList(), currentStroke = null) }

    fun applyOutlineEdits() {
        val p = _part.value ?: return
        val ph = p.photo ?: return
        val edits = _detect.value.draftEdits
        _detect.update { it.copy(editingOutline = false, draftEdits = emptyList(), currentStroke = null) }
        save(p.copy(photo = ph.copy(edits = edits)))
        analyze(manualCorners = ph.referenceCorners.takeIf { it.size == 4 })
    }

    fun cancelCornerEditing() {
        val p = _part.value
        _detect.update { it.copy(editingCorners = false, corners = p?.photo?.referenceCorners?.takeIf { c -> c.size == 4 } ?: it.corners) }
    }

    /** The user tapped the straightened photo: measure the object there instead. */
    fun pickObjectAt(savedRectPoint: Pt) {
        val p = _part.value ?: return
        val scale = p.photo?.rectifiedScale ?: 1.0
        analyze(manualCorners = p.photo?.referenceCorners?.takeIf { it.size == 4 },
            seed = Pt(savedRectPoint.x / scale, savedRectPoint.y / scale))
    }

    fun rotateAxis() {
        val p = _part.value ?: return
        analyze(manualCorners = p.photo?.referenceCorners?.takeIf { it.size == 4 }, swapAxis = !(p.photo?.swapAxis ?: false))
    }

    fun setPartReference(r: ReferenceType) {
        val p = _part.value ?: return
        val updated = p.copy(photo = p.photo?.copy(reference = r, referenceCorners = emptyList(), edits = emptyList()))
        save(updated)
        setReference(r)
        analyze()
    }

    private fun ensureOriginalPreview() {
        if (_detect.value.original != null) return
        val p = _part.value ?: return
        viewModelScope.launch {
            val (bmp, scale, defaultCorners) = withContext(Dispatchers.Default) {
                val full = AndroidImages.loadUpright(repo.file(p.id, PartRepository.PHOTO), AndroidImages.ANALYSIS_SIZE)
                    ?: return@withContext Triple(null, 1f, null)
                val s = 1600f / max(full.width, full.height)
                val small = Bitmap.createScaledBitmap(full, (full.width * s).roundToInt(), (full.height * s).roundToInt(), true)
                val w = full.width.toDouble()
                val h = full.height.toDouble()
                val guess = listOf(Pt(w * 0.3, h * 0.6), Pt(w * 0.6, h * 0.6), Pt(w * 0.6, h * 0.8), Pt(w * 0.3, h * 0.8))
                full.recycle()
                Triple(small, s, guess)
            }
            _detect.update { it.copy(original = bmp, originalScale = scale, corners = it.corners ?: defaultCorners) }
        }
    }

    fun analyze(manualCorners: List<Pt>? = null, seed: Pt? = null, swapAxis: Boolean? = null) {
        val p = _part.value ?: return
        _detect.update { it.copy(busy = true) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.Default) {
                runCatching { runAnalysis(p, manualCorners, seed, swapAxis ?: p.photo?.swapAxis ?: false) }
            }
            result.onSuccess { (updated, ui) ->
                save(updated)
                _detect.value = ui
                if (ui.editingCorners) ensureOriginalPreview()
            }.onFailure {
                _detect.update { s -> s.copy(busy = false, notes = listOf("Analysis failed: ${it.message ?: it.javaClass.simpleName}")) }
            }
        }
    }

    private fun runAnalysis(p: Part, manualCorners: List<Pt>?, seed: Pt?, swapAxis: Boolean): Pair<Part, DetectUi> {
        val photoFile = repo.file(p.id, PartRepository.PHOTO)
        val ref = p.photo?.reference ?: _reference.value
        val bmp = AndroidImages.loadUpright(photoFile, AndroidImages.ANALYSIS_SIZE)
            ?: return p to DetectUi(notes = listOf("The photo couldn't be read."))
        val mat = AndroidImages.toBgr(bmp)
        try {
            val corners = manualCorners ?: ReferenceDetector.detect(mat, ref)
            if (corners == null) {
                val ui = DetectUi(
                    notes = listOf("The ${ref.label.lowercase()} wasn't found. Drag the four handles onto its corners, then tap Measure."),
                    editingCorners = true,
                )
                return p.copy(photo = p.photo?.copy(referenceCorners = emptyList())) to ui
            }

            // Camera distance from the reference's size and the lens, for the height correction.
            val longPx = listOf(0, 1, 2, 3).map { i ->
                val a = corners[i]; val b = corners[(i + 1) % 4]; hypot(b.x - a.x, b.y - a.y)
            }.let { s -> max((s[0] + s[2]) / 2, (s[1] + s[3]) / 2) }
            val focal = AndroidImages.focalLength35mm(photoFile)
            val distance = focal?.let {
                VisionPipeline.cameraDistance(longPx, ref.longMm, it, hypot(bmp.width.toDouble(), bmp.height.toDouble()))
            }?.takeIf { it in 80.0..2000.0 }
            val assumed = distance == null

            // Brush strokes are stored in saved-photo pixels; the analysis works at full resolution.
            val oldScale = p.photo?.rectifiedScale ?: 1.0
            val edits = p.photo?.edits.orEmpty().map { e ->
                e.copy(radius = e.radius / oldScale, points = e.points.map { Pt(it.x / oldScale, it.y / oldScale) })
            }
            val requested = if (p.photo?.kindChosen == true) p.kind else null
            val a = VisionPipeline.analyze(mat, ref, corners, seed, swapAxis, distance ?: ASSUMED_DISTANCE_MM, edits, requested)
            val notes = a.notes.toMutableList()
            if (assumed) notes += "The photo has no lens data, so a camera height of about 32 cm was assumed. Check the sizes."

            val rect = a.rectified!!
            val rectBmp = AndroidImages.toBitmap(rect.image)
            val r = minOf(1.0, 2000.0 / max(rectBmp.width, rectBmp.height))
            val saved = if (r < 1.0) Bitmap.createScaledBitmap(rectBmp, (rectBmp.width * r).roundToInt(), (rectBmp.height * r).roundToInt(), true) else rectBmp
            AndroidImages.saveJpeg(saved, repo.file(p.id, PartRepository.RECTIFIED))

            val profile = a.profile
            val bend = a.sweep
            val asSweep = bend != null && (requested == PartKind.SWEEP || requested == null)
            val k = if (asSweep) bend!!.scale else profile?.scaleFactor ?: 1.0
            val photo = PhotoInfo(
                originalFile = PartRepository.PHOTO,
                rectifiedFile = PartRepository.RECTIFIED,
                reference = ref,
                referenceCorners = corners,
                pxPerMm = rect.pxPerMm * r / k,
                outline = a.silhouette?.outline?.map { Pt(it.x * r, it.y * r) }.orEmpty(),
                axisOrigin = a.axisOriginRectified?.let { Pt(it.x * r, it.y * r) },
                axisDir = profile?.axisDir,
                uncertaintyMm = profile?.uncertaintyMm?.times(k) ?: 0.5,
                cameraDistanceMm = distance ?: ASSUMED_DISTANCE_MM,
                distanceAssumed = assumed,
                swapAxis = swapAxis,
                notTurned = a.notTurned,
                rectifiedScale = r,
                sweepCenter = if (asSweep) a.sweepCenterRectified?.let { Pt(it.x * r, it.y * r) } else null,
                sweepStartAngle = bend?.startAngle ?: 0.0,
                sweepDir = bend?.dir ?: 1,
                kindChosen = p.photo?.kindChosen ?: false,
                // Kept in saved-photo pixels, rescaled if the saved photo's size changed.
                edits = p.photo?.edits.orEmpty().map { e ->
                    val f = r / oldScale
                    e.copy(radius = e.radius * f, points = e.points.map { Pt(it.x * f, it.y * f) })
                },
            )
            val segments = profile?.takeIf { !a.notTurned || requested == PartKind.REVOLVE }?.segments?.map { s ->
                Segment(
                    length = Dim(round1(s.lengthMm), measured = s.lengthMm),
                    dStart = Dim(round1(s.dStartMm), measured = s.dStartMm),
                    dEnd = if (s.isCone) Dim(round1(s.dEndMm), measured = s.dEndMm) else null,
                )
            }
            val updated = if (asSweep) p.copy(
                kind = PartKind.SWEEP,
                photo = photo,
                sweep = sweepSpecFrom(bend!!, p.sweep),
                updatedAt = System.currentTimeMillis(),
            ) else p.copy(
                kind = PartKind.REVOLVE,
                photo = photo,
                segments = if (a.notTurned && requested != PartKind.REVOLVE) emptyList() else segments ?: p.segments,
                updatedAt = System.currentTimeMillis(),
            )
            a.release()
            if (saved !== rectBmp) rectBmp.recycle()
            return updated to DetectUi(notes = notes, rectified = saved, corners = corners)
        } finally {
            mat.release()
            bmp.recycle()
        }
    }

    /** Sizes of a measured bend; the cross-section's shape and wall are kept from before (the top photo can't see them). */
    private fun sweepSpecFrom(m: MeasuredSweep, old: SweepSpec?): SweepSpec {
        val start = m.start
        val finish = m.end
        return SweepSpec(
            radius = Dim(round1(m.radiusMm), measured = m.radiusMm),
            angle = Dim(Math.round(m.angleDeg * 2) / 2.0, measured = m.angleDeg),
            tubeDia = Dim(round1(m.tubeDiaMm), measured = m.tubeDiaMm),
            wall = old?.wall ?: Dim(2.0),
            shape = old?.shape ?: TubeShape.FULL,
            straightStart = start?.takeIf { !it.isFlange }?.let { Dim(round1(it.lengthMm), measured = it.lengthMm) },
            straightEnd = finish?.takeIf { !it.isFlange }?.let { Dim(round1(it.lengthMm), measured = it.lengthMm) },
            flangeStart = start?.takeIf { it.isFlange }?.let { Flange(Dim(round1(it.widthMm), measured = it.widthMm), Dim(round1(it.lengthMm), measured = it.lengthMm)) },
            flangeEnd = finish?.takeIf { it.isFlange }?.let { Flange(Dim(round1(it.widthMm), measured = it.widthMm), Dim(round1(it.lengthMm), measured = it.lengthMm)) },
        )
    }

    /** The user picked Revolve or Sweep: read the outline again as that kind of part. */
    fun setKind(kind: PartKind) {
        val p = _part.value ?: return
        val ph = p.photo
        if (ph == null) {
            // Typed-in part: switch the model; a new tube starts from sensible sizes.
            update { it.copy(kind = kind, sweep = it.sweep ?: if (kind == PartKind.SWEEP) SweepSpec(Dim(40.0), Dim(90.0), Dim(20.0)) else null) }
            return
        }
        save(p.copy(kind = kind, photo = ph.copy(kindChosen = true)))
        analyze(manualCorners = ph.referenceCorners.takeIf { it.size == 4 })
    }

    // ---------- editing ----------

    fun update(transform: (Part) -> Part) {
        val p = _part.value ?: return
        save(transform(p).copy(updatedAt = System.currentTimeMillis()))
    }

    private fun save(p: Part) {
        _part.value = p
        viewModelScope.launch(Dispatchers.IO) { repo.save(p) }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repo.delete(id) }
            refreshParts()
        }
    }

    // ---------- export ----------

    fun export(options: ExportOptions, onReady: (List<File>) -> Unit) {
        val p = _part.value ?: return
        if (p.problems().isNotEmpty()) {
            showMessage(p.problems().first()); return
        }
        viewModelScope.launch {
            val files = withContext(Dispatchers.IO) { runCatching { exporter.export(p, options) } }
            files.onSuccess(onReady).onFailure { showMessage("Export failed: ${it.message}") }
        }
    }

    fun saveToFolder(tree: Uri, files: List<File>) {
        viewModelScope.launch {
            val n = withContext(Dispatchers.IO) {
                runCatching { exporter.saveToTree(getApplication<Application>().contentResolver, tree, files) }.getOrDefault(0)
            }
            showMessage(if (n == files.size) "Saved $n file${if (n == 1) "" else "s"}." else "Saved $n of ${files.size} files.")
        }
    }

    private fun round1(v: Double) = Math.round(v * 10) / 10.0

    companion object {
        const val ASSUMED_DISTANCE_MM = 320.0
    }
}
