package com.maxrave.simpmusic.podcast

import com.maxrave.data.io.fileDir
import com.maxrave.domain.data.player.DirectAudio
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.compat.ListenFiles
import com.maxrave.simpmusic.compat.ListenHttp
import com.maxrave.simpmusic.extension.currentTimeMillisNow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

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

    private val dir: String by lazy { ListenFiles.path(fileDir(), "web_cache").also { ListenFiles.mkdirs(it) } }

    /** [url]'s content: the stored copy while it is younger than [maxAgeMs], else the server's answer. */
    suspend fun get(
        url: String,
        maxAgeMs: Long,
        userAgent: String,
    ): ByteArray =
        withContext(Dispatchers.IO) {
            val name = DirectAudio.stableKey(url)
            val body = ListenFiles.path(dir, "$name.body")
            val meta = ListenFiles.path(dir, "$name.meta")
            val now = currentTimeMillisNow()
            val held = ListenFiles.isFile(body)

            fun stored(): ByteArray = ListenFiles.readBytes(body) ?: error("Stored copy of $url cannot be read")
            // meta: when it was last asked about, ETag, Last-Modified.
            val lines = if (held) ListenFiles.readLines(meta) else emptyList()
            val checkedAt = lines.getOrNull(0)?.toLongOrNull() ?: 0L
            if (held && now - checkedAt in 0 until maxAgeMs) return@withContext stored()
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
                    return@withContext stored()
                }
                if (write(body, bytes) && write(meta, "$now\n${answer.etag.orEmpty()}\n${answer.lastModified.orEmpty()}".encodeToByteArray())) {
                    prune()
                } else {
                    Logger.w(TAG, "Not stored: $url")
                }
                bytes
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!held) throw e
                Logger.w(TAG, "Using the stored copy of $url: ${e.message}")
                stored()
            }
        }

    /** One request, redirects followed. Throws when the server does not say yes. */
    suspend fun fetch(
        url: String,
        userAgent: String,
        etag: String? = null,
        lastModified: String? = null,
    ): WebAnswer {
        val address = url.trim().replace(" ", "%20")
        val headers = LinkedHashMap<String, String>()
        headers["User-Agent"] = userAgent
        etag?.let { headers["If-None-Match"] = it }
        lastModified?.let { headers["If-Modified-Since"] = it }
        val answer = ListenHttp.request(address, headers = headers, maxBytes = MAX_BYTES)
        if (answer.status == 304 && (etag != null || lastModified != null)) return WebAnswer(null, etag, lastModified)
        if (answer.status != 200) error("HTTP ${answer.status} for ${answer.url}")
        return WebAnswer(answer.bytes, answer.header("ETag"), answer.header("Last-Modified"))
    }

    private fun prune() {
        val bodies = ListenFiles.list(dir).filter { it.endsWith(".body") }
        if (bodies.size <= MAX_FILES) return
        bodies.sortedByDescending { ListenFiles.lastModified(it) }.drop(MAX_FILES).forEach { old ->
            ListenFiles.delete(old)
            ListenFiles.delete(old.removeSuffix(".body") + ".meta")
        }
    }

    /** Whole or not at all: an app killed halfway must not leave half a file under the real name. */
    fun write(
        target: String,
        bytes: ByteArray,
    ): Boolean = ListenFiles.writeBytesAtomically(target, bytes)
}

/**
 * One value in a file of its own. For what changes often or grows: DataStore rewrites the app's
 * whole settings file on every change.
 */
internal class JsonFile<T>(
    private val name: String,
    private val serializer: KSerializer<T>,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()
    private val file by lazy { ListenFiles.path(fileDir(), name) }

    suspend fun read(): T? = lock.withLock { withContext(Dispatchers.IO) { readNow() } }

    suspend fun write(value: T) =
        lock.withLock {
            withContext(Dispatchers.IO) {
                if (!WebCache.write(file, json.encodeToString(serializer, value).encodeToByteArray())) Logger.w("JsonFile", "$name not written")
                Unit
            }
        }

    private fun readNow(): T? = runCatching { ListenFiles.readText(file)?.let { json.decodeFromString(serializer, it) } }.getOrNull()
}
