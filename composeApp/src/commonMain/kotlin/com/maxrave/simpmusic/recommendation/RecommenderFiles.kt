package com.maxrave.simpmusic.recommendation

import com.maxrave.logger.Logger
import com.maxrave.simpmusic.viewModel.getFileDir
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** The recommender's own files: small JSON documents, each replaced whole and never left half written. */
class RecommenderFiles(
    dir: File? = null,
) {
    private val json =
        Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        }

    val dir: File by lazy {
        (dir ?: File(getFileDir().ifBlank { System.getProperty("user.home").orEmpty() + "/.simpmusic" }, FOLDER)).also { it.mkdirs() }
    }

    fun <T> read(
        name: String,
        serializer: KSerializer<T>,
    ): T? = runCatching { File(dir, name).takeIf { it.exists() }?.readText()?.let { json.decodeFromString(serializer, it) } }.getOrNull()

    fun <T> write(
        name: String,
        serializer: KSerializer<T>,
        value: T,
    ) {
        runCatching {
            val temp = File(dir, "$name.tmp")
            temp.writeText(json.encodeToString(serializer, value))
            if (!temp.renameTo(File(dir, name))) {
                File(dir, name).delete()
                temp.renameTo(File(dir, name))
            }
        }.onFailure { Logger.w("Recommender", "Could not save $name: ${it.message}") }
    }

    companion object {
        const val FOLDER = "recommender"

        /** Puts the files of [dir] into a backup, under [FOLDER]. */
        fun addTo(
            zip: ZipOutputStream,
            dir: File = RecommenderFiles().dir,
        ) {
            dir.listFiles().orEmpty().filter { it.isFile && !it.name.endsWith(".tmp") }.forEach { file ->
                // Read whole first: a file replaced while it is copied would leave half an entry.
                val bytes = runCatching { file.readBytes() }.getOrNull() ?: return@forEach
                zip.putNextEntry(ZipEntry("$FOLDER/${file.name}"))
                zip.write(bytes)
                zip.closeEntry()
            }
        }

        /** Whether [entryName] of a backup is one of these files. */
        fun owns(entryName: String): Boolean = entryName.startsWith("$FOLDER/")

        /** Writes the backup's entry [entryName] back, from [zip] standing on it. Only ever inside [dir]. */
        fun restore(
            entryName: String,
            zip: ZipInputStream,
            dir: File = RecommenderFiles().dir,
        ) {
            val name = entryName.removePrefix("$FOLDER/")
            if (name.isBlank() || name == ".." || name.any { it == '/' || it == '\\' }) return
            runCatching { File(dir, name).outputStream().use { zip.copyTo(it) } }
                .onFailure { Logger.w("Recommender", "Could not restore $name: ${it.message}") }
        }
    }
}
