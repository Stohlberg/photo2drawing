package hu.stohlberg.photo2drawing.data

import hu.stohlberg.photo2drawing.model.Part
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** Each part lives in its own folder: part.json, photo.jpg and rectified.jpg. */
class PartRepository(private val root: File) {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    init {
        root.mkdirs()
    }

    fun newId(): String = UUID.randomUUID().toString().substring(0, 8)

    fun dir(id: String): File = File(root, id).also { it.mkdirs() }

    fun file(id: String, name: String): File = File(dir(id), name)

    fun list(): List<Part> = root.listFiles().orEmpty()
        .mapNotNull { d -> File(d, PART_FILE).takeIf { it.isFile }?.let { runCatching { json.decodeFromString<Part>(it.readText()) }.getOrNull() } }
        .sortedByDescending { it.updatedAt }

    fun load(id: String): Part? = File(File(root, id), PART_FILE).takeIf { it.isFile }
        ?.let { runCatching { json.decodeFromString<Part>(it.readText()) }.getOrNull() }

    fun save(part: Part) {
        val target = file(part.id, PART_FILE)
        val tmp = File(target.parentFile, "$PART_FILE.tmp")
        tmp.writeText(json.encodeToString(Part.serializer(), part))
        tmp.renameTo(target)
    }

    fun delete(id: String) {
        File(root, id).deleteRecursively()
    }

    companion object {
        const val PART_FILE = "part.json"
        const val PHOTO = "photo.jpg"
        const val RECTIFIED = "rectified.jpg"
    }
}
