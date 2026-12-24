package com.maxrave.simpmusic.compat

import com.maxrave.data.io.fileSystem
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.buffer
import okio.use

// Fork: files for Listen's own code on every platform (java.io.File does not exist on iOS).
// Paths are plain strings; every function answers null, false or an empty list instead of throwing.

object ListenFiles {
    private val fs: FileSystem get() = fileSystem()

    fun path(
        dir: String,
        name: String,
    ): String = (dir.toPath() / name).toString()

    fun name(path: String): String = path.toPath().name

    fun parent(path: String): String? = path.toPath().parent?.toString()

    fun exists(path: String): Boolean = runCatching { fs.exists(path.toPath()) }.getOrDefault(false)

    fun isFile(path: String): Boolean = runCatching { fs.metadataOrNull(path.toPath())?.isRegularFile == true }.getOrDefault(false)

    fun isDirectory(path: String): Boolean = runCatching { fs.metadataOrNull(path.toPath())?.isDirectory == true }.getOrDefault(false)

    /** Bytes in the file, or 0 when there is none. */
    fun size(path: String): Long = runCatching { fs.metadataOrNull(path.toPath())?.size }.getOrNull() ?: 0L

    /** When the file was last written, in milliseconds since 1970, or 0 when unknown. */
    fun lastModified(path: String): Long = runCatching { fs.metadataOrNull(path.toPath())?.lastModifiedAtMillis }.getOrNull() ?: 0L

    /** Makes the folder and any missing parents. */
    fun mkdirs(path: String): Boolean = runCatching { fs.createDirectories(path.toPath()) }.isSuccess

    /** Full paths of what is directly inside [dir]. */
    fun list(dir: String): List<String> = runCatching { fs.listOrNull(dir.toPath()).orEmpty().map { it.toString() } }.getOrDefault(emptyList())

    fun readBytes(path: String): ByteArray? = runCatching { fs.read(path.toPath()) { readByteArray() } }.getOrNull()

    fun readText(path: String): String? = runCatching { fs.read(path.toPath()) { readUtf8() } }.getOrNull()

    fun readLines(path: String): List<String> = readText(path)?.lines().orEmpty()

    fun writeBytes(
        path: String,
        bytes: ByteArray,
    ): Boolean =
        runCatching {
            path.toPath().parent?.let { fs.createDirectories(it) }
            fs.write(path.toPath()) { write(bytes) }
        }.isSuccess

    fun writeText(
        path: String,
        text: String,
    ): Boolean = writeBytes(path, text.encodeToByteArray())

    fun appendText(
        path: String,
        text: String,
    ): Boolean =
        runCatching {
            path.toPath().parent?.let { fs.createDirectories(it) }
            fs.appendingSink(path.toPath()).buffer().use { it.writeUtf8(text) }
        }.isSuccess

    /** Writes beside the file first and then swaps it in, so a reader never meets half a file. */
    fun writeTextAtomically(
        path: String,
        text: String,
    ): Boolean = writeBytesAtomically(path, text.encodeToByteArray())

    fun writeBytesAtomically(
        path: String,
        bytes: ByteArray,
    ): Boolean =
        runCatching {
            val target = path.toPath()
            val temp = "$path.tmp".toPath()
            target.parent?.let { fs.createDirectories(it) }
            fs.write(temp) { write(bytes) }
            fs.atomicMove(temp, target)
        }.isSuccess

    fun delete(path: String): Boolean = runCatching { fs.delete(path.toPath(), mustExist = false) }.isSuccess

    fun deleteRecursively(path: String): Boolean = runCatching { fs.deleteRecursively(path.toPath(), mustExist = false) }.isSuccess

    fun move(
        from: String,
        to: String,
    ): Boolean = runCatching { fs.atomicMove(from.toPath(), to.toPath()) }.isSuccess

    fun copy(
        from: String,
        to: String,
    ): Boolean =
        runCatching {
            to.toPath().parent?.let { fs.createDirectories(it) }
            fs.copy(from.toPath(), to.toPath())
        }.isSuccess

    internal fun okioPath(path: String): Path = path.toPath()
}
