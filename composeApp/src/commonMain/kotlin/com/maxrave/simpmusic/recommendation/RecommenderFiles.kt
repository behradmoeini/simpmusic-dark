package com.maxrave.simpmusic.recommendation

import com.maxrave.data.io.fileDir
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.compat.ListenFiles
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

/** The recommender's own files: small JSON documents, each replaced whole and never left half written. */
class RecommenderFiles(
    dir: String? = null,
) {
    private val json =
        Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        }

    /** The folder's full path. */
    val dir: String by lazy { (dir ?: ListenFiles.path(fileDir(), FOLDER)).also { ListenFiles.mkdirs(it) } }

    fun <T> read(
        name: String,
        serializer: KSerializer<T>,
    ): T? = runCatching { ListenFiles.readText(ListenFiles.path(dir, name))?.let { json.decodeFromString(serializer, it) } }.getOrNull()

    fun <T> write(
        name: String,
        serializer: KSerializer<T>,
        value: T,
    ) {
        val saved =
            runCatching { ListenFiles.writeTextAtomically(ListenFiles.path(dir, name), json.encodeToString(serializer, value)) }
                .onFailure { Logger.w("Recommender", "Could not save $name: ${it.message}") }
                .getOrDefault(false)
        if (!saved) Logger.w("Recommender", "Could not save $name")
    }

    /** Removes the file called [name], if there is one. */
    fun delete(name: String) {
        ListenFiles.delete(ListenFiles.path(dir, name))
    }

    companion object {
        const val FOLDER = "recommender"

        /** The files of [dir] as a backup holds them: entry name (under [FOLDER]) and content. */
        fun backupEntries(dir: String = RecommenderFiles().dir): List<Pair<String, ByteArray>> =
            ListenFiles
                .list(dir)
                .filter { ListenFiles.isFile(it) && !it.endsWith(".tmp") }
                // Read whole: a file replaced while it is copied would leave half an entry.
                .mapNotNull { file -> ListenFiles.readBytes(file)?.let { "$FOLDER/${ListenFiles.name(file)}" to it } }

        /** Whether [entryName] of a backup is one of these files. */
        fun owns(entryName: String): Boolean = entryName.startsWith("$FOLDER/")

        /** Writes the backup's entry [entryName] back. Only ever inside [dir]. */
        fun restore(
            entryName: String,
            bytes: ByteArray,
            dir: String = RecommenderFiles().dir,
        ) {
            val name = entryName.removePrefix("$FOLDER/")
            if (name.isBlank() || name == ".." || name.any { it == '/' || it == '\\' }) return
            if (!ListenFiles.writeBytes(ListenFiles.path(dir, name), bytes)) Logger.w("Recommender", "Could not restore $name")
        }
    }
}
