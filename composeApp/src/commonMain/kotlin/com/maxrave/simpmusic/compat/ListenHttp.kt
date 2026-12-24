package com.maxrave.simpmusic.compat

import com.maxrave.ktorext.getEngine
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpMethod
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException

// Fork: plain web requests for Listen's own code on every platform (java.net.HttpURLConnection
// does not exist on iOS). One client, the platform's own engine, redirects followed.

/** What a server answered. [bytes] is what was read, at most the limit asked for. */
class HttpAnswer(
    val status: Int,
    val bytes: ByteArray,
    private val headers: Map<String, String>,
    /** The address that answered, after any redirects. */
    val url: String,
) {
    val ok: Boolean get() = status in 200..299

    val text: String get() = bytes.decodeToString()

    /** A response header by name, any letter case. */
    fun header(name: String): String? = headers[name.lowercase()]
}

object ListenHttp {
    private val client: HttpClient by lazy {
        HttpClient(getEngine()) {
            expectSuccess = false
            followRedirects = true
            install(HttpTimeout)
        }
    }

    /**
     * Asks [url] and reads the answer, whatever its status. Throws when the server cannot be
     * reached or does not answer in time, as the old connection did.
     *
     * @param maxBytes reading stops here; the rest of a longer body is left unread
     */
    suspend fun request(
        url: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
        contentType: String? = null,
        connectTimeoutMs: Long = 15_000,
        readTimeoutMs: Long = 30_000,
        maxBytes: Int = Int.MAX_VALUE,
    ): HttpAnswer {
        val response =
            client.request(url) {
                this.method = HttpMethod.parse(method)
                headers.forEach { (name, value) -> header(name, value) }
                if (contentType != null) header("Content-Type", contentType)
                if (body != null) setBody(body)
                timeout {
                    connectTimeoutMillis = connectTimeoutMs
                    socketTimeoutMillis = readTimeoutMs
                }
            }
        val channel = response.bodyAsChannel()
        val buffer = ByteArray(16 * 1024)
        var out = ByteArray(0)
        while (out.size < maxBytes) {
            val read = channel.readAvailable(buffer, 0, minOf(buffer.size, maxBytes - out.size))
            if (read < 0) break
            if (read > 0) out += buffer.copyOf(read)
        }
        val seen = HashMap<String, String>()
        response.headers.forEach { name, values -> values.firstOrNull()?.let { seen[name.lowercase()] = it } }
        return HttpAnswer(response.status.value, out, seen, response.call.request.url.toString())
    }

    /** The body of [url] as text when the server said yes, else null. Never throws, except to stop. */
    suspend fun getText(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 20_000,
    ): String? =
        try {
            request(url, headers = headers, connectTimeoutMs = timeoutMs, readTimeoutMs = timeoutMs).takeIf { it.ok }?.text
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
}
