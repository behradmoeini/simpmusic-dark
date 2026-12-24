package com.maxrave.simpmusic.podcast

import com.maxrave.data.io.fileDir
import com.maxrave.domain.data.player.DirectAudio
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.extension.currentTimeMillisNow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI

/** What a server answered. [bytes] is null when it said the copy already held is still good (304). */
internal class WebAnswer(
    val bytes: ByteArray?,
    val etag: String?,
    val lastModified: String?,
)

/**
 * Feeds and catalogues kept on disk. A copy is asked about rather than downloaded again (ETag,
 * Last-Modified), and is still there when the network is not.
 */
internal object WebCache {
    private const val TAG = "WebCache"
    private const val MAX_FILES = 120

    /** Reading stops here. A feed cut short still parses: see [OpenPodcastDirectory.parseFeed]. */
    const val MAX_BYTES = 12 * 1024 * 1024

    private val dir: File by lazy { File(fileDir(), "web_cache").apply { mkdirs() } }

    /** [url]'s content: the stored copy while it is younger than [maxAgeMs], else the server's answer. */
    suspend fun get(
        url: String,
        maxAgeMs: Long,
        userAgent: String,
    ): ByteArray =
        withContext(Dispatchers.IO) {
            val name = DirectAudio.stableKey(url)
            val body = File(dir, "$name.body")
            val meta = File(dir, "$name.meta")
            val now = currentTimeMillisNow()
            val held = body.isFile
            // meta: when it was last asked about, ETag, Last-Modified.
            val lines = if (held) runCatching { meta.readLines() }.getOrDefault(emptyList()) else emptyList()
            val checkedAt = lines.getOrNull(0)?.toLongOrNull() ?: 0L
            if (held && now - checkedAt in 0 until maxAgeMs) return@withContext body.readBytes()
            try {
                val answer =
                    fetch(
                        url = url,
                        userAgent = userAgent,
                        etag = lines.getOrNull(1)?.takeIf { it.isNotBlank() },
                        lastModified = lines.getOrNull(2)?.takeIf { it.isNotBlank() },
                    )
                val bytes = answer.bytes
                if (bytes == null) {
                    write(meta, listOf(now.toString(), lines.getOrElse(1) { "" }, lines.getOrElse(2) { "" }).joinToString("\n").encodeToByteArray())
                    return@withContext body.readBytes()
                }
                runCatching {
                    write(body, bytes)
                    write(meta, "$now\n${answer.etag.orEmpty()}\n${answer.lastModified.orEmpty()}".encodeToByteArray())
                    prune()
                }.onFailure { Logger.w(TAG, "Not stored: ${it.message}") }
                bytes
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!held) throw e
                Logger.w(TAG, "Using the stored copy of $url: ${e.message}")
                body.readBytes()
            }
        }

    /** One request, following redirects by hand: HttpURLConnection does not go from http to https. */
    fun fetch(
        url: String,
        userAgent: String,
        etag: String? = null,
        lastModified: String? = null,
    ): WebAnswer {
        var current = url
        repeat(6) {
            val conn = URI(current.trim().replace(" ", "%20")).toURL().openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("User-Agent", userAgent)
            etag?.let { conn.setRequestProperty("If-None-Match", it) }
            lastModified?.let { conn.setRequestProperty("If-Modified-Since", it) }
            try {
                val code = conn.responseCode
                if (code == HttpURLConnection.HTTP_NOT_MODIFIED && (etag != null || lastModified != null)) return WebAnswer(null, etag, lastModified)
                if (code in 300..399) {
                    val location = conn.getHeaderField("Location") ?: error("Redirect without Location")
                    current = URI(current.trim().replace(" ", "%20")).resolve(location.trim().replace(" ", "%20")).toString()
                    return@repeat
                }
                if (code != HttpURLConnection.HTTP_OK) error("HTTP $code for $current")
                val bytes = conn.inputStream.use { it.readUpTo(MAX_BYTES) }
                return WebAnswer(bytes, conn.getHeaderField("ETag"), conn.getHeaderField("Last-Modified"))
            } finally {
                conn.disconnect()
            }
        }
        error("Too many redirects for $url")
    }

    private fun InputStream.readUpTo(limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (out.size() < limit) {
            val read = read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (read < 0) break
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun prune() {
        val bodies = dir.listFiles { file -> file.name.endsWith(".body") } ?: return
        if (bodies.size <= MAX_FILES) return
        bodies.sortedByDescending { it.lastModified() }.drop(MAX_FILES).forEach { old ->
            old.delete()
            File(dir, old.name.removeSuffix(".body") + ".meta").delete()
        }
    }

    /** Whole or not at all: an app killed halfway must not leave half a file under the real name. */
    fun write(
        target: File,
        bytes: ByteArray,
    ) {
        target.parentFile?.mkdirs()
        val part = File.createTempFile(target.name, ".part", target.parentFile)
        part.writeBytes(bytes)
        if (!part.renameTo(target)) {
            // Windows does not rename over a file that exists.
            target.delete()
            if (!part.renameTo(target)) part.delete()
        }
    }
}

/**
 * One value in a file of its own. For what changes often or grows: DataStore rewrites the app's
 * whole settings file on every change.
 */
internal class JsonFile<T>(
    name: String,
    private val serializer: KSerializer<T>,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()
    private val file by lazy { File(fileDir(), name) }

    suspend fun read(): T? = lock.withLock { withContext(Dispatchers.IO) { readNow() } }

    suspend fun write(value: T) =
        lock.withLock {
            withContext(Dispatchers.IO) {
                runCatching { WebCache.write(file, json.encodeToString(serializer, value).encodeToByteArray()) }
                    .onFailure { Logger.w("JsonFile", "${file.name} not written: ${it.message}") }
                Unit
            }
        }

    private fun readNow(): T? =
        runCatching { if (file.isFile) json.decodeFromString(serializer, file.readText()) else null }.getOrNull()
}
