package com.maxrave.simpmusic.ai

import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.logger.Logger
import kotlin.concurrent.Volatile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * "Connect OpenRouter account": the listener signs in to OpenRouter in their browser and the app
 * is handed an API key for that account, so no key is ever copied or typed. This is OpenRouter's
 * PKCE flow: the browser is sent to /auth with a challenge, OpenRouter comes back to
 * `simpmusic://openrouter-auth?code=…`, and the code plus the verifier buy the key.
 *
 * The verifier lives in memory only: a sign-in the process does not survive just fails and is
 * started again.
 */
object OpenRouterConnect {
    const val CALLBACK_HOST = "openrouter-auth"
    const val PROVIDER = "openrouter"
    private const val CALLBACK_URL = "simpmusic://$CALLBACK_HOST"
    private const val AUTH_URL = "https://openrouter.ai/auth"
    private const val KEYS_URL = "https://openrouter.ai/api/v1/auth/keys"
    private const val MODELS_URL = "https://openrouter.ai/api/v1/models"
    private const val TAG = "Auth"

    /** Free models are tried in this order of name; the first free model listed otherwise. */
    private val PREFERRED_FREE = listOf("gemini", "llama-3.3-70b", "deepseek", "qwen", "mistral")

    @Volatile
    private var verifier: String? = null

    /** Starts a sign-in and returns the page to open in the browser. */
    fun begin(): String {
        val bytes = ByteArray(48).also { SecureRandom().nextBytes(it) }
        val fresh = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        verifier = fresh
        return AUTH_URL +
            "?callback_url=" + URLEncoder.encode(CALLBACK_URL, "UTF-8") +
            "&code_challenge=" + challengeOf(fresh) +
            "&code_challenge_method=S256"
    }

    internal fun challengeOf(verifier: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)),
        )

    /** The code out of what came back: the whole callback link, a `code=…` fragment, or the bare code. */
    internal fun codeFrom(input: String): String? {
        val text = input.trim()
        if (text.isEmpty()) return null
        val marker = Regex("(?:^|[?&#])code=([^&#\\s]+)").find(text)
        if (marker != null) return URLDecoder.decode(marker.groupValues[1], "UTF-8").ifBlank { null }
        return text.takeIf { !it.contains("://") && !it.contains(' ') && !it.contains('=') }
    }

    /** The free model to start with, out of the ids OpenRouter lists. Null when it lists none. */
    internal fun pickFreeModel(ids: List<String>): String? {
        val free = ids.filter { it.endsWith(":free") }
        for (name in PREFERRED_FREE) free.firstOrNull { it.contains(name) }?.let { return it }
        return free.firstOrNull()
    }

    /**
     * Finishes the sign-in [begin] started, from the callback link (or a code pasted by hand):
     * stores the key, switches the AI provider to OpenRouter and, when no model was chosen for it,
     * picks a free one. False when the sign-in could not be finished.
     */
    suspend fun complete(
        callback: String,
        dataStoreManager: DataStoreManager,
    ): Boolean {
        val code = codeFrom(callback)
        val pending = verifier
        if (code == null || pending == null) {
            Logger.w(TAG, "OpenRouter sign-in not finished: code present ${code != null}, started here ${pending != null}")
            return false
        }
        val key =
            try {
                exchange(code, pending)
            } catch (e: Exception) {
                Logger.w(TAG, "OpenRouter key exchange failed: ${e.message}")
                return false
            }
        verifier = null
        val wasOpenRouter = dataStoreManager.aiProvider.first() == PROVIDER
        dataStoreManager.setAIApiKey(key)
        dataStoreManager.setAIProvider(PROVIDER)
        if (!wasOpenRouter || dataStoreManager.customModelId.first().isBlank()) {
            val model = runCatching { pickFreeModel(modelIds()) }.getOrNull()
            if (model != null) dataStoreManager.setCustomModelId(model)
            Logger.i(TAG, "OpenRouter connected, model ${model ?: "not picked"}")
        } else {
            Logger.i(TAG, "OpenRouter connected, model kept")
        }
        return true
    }

    private suspend fun exchange(
        code: String,
        verifier: String,
    ): String =
        withContext(Dispatchers.IO) {
            val conn = URI(KEYS_URL).toURL().openConnection() as HttpURLConnection
            try {
                conn.requestMethod = "POST"
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                val body =
                    """{"code":${quote(code)},"code_verifier":${quote(verifier)},"code_challenge_method":"S256"}"""
                conn.outputStream.use { it.write(body.toByteArray()) }
                val status = conn.responseCode
                if (status !in 200..299) error("HTTP $status")
                val text = conn.inputStream.use { it.readBytes().decodeToString() }
                Json.parseToJsonElement(text).jsonObject["key"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                    ?: error("no key in the answer")
            } finally {
                conn.disconnect()
            }
        }

    private suspend fun modelIds(): List<String> =
        withContext(Dispatchers.IO) {
            val conn = URI(MODELS_URL).toURL().openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                if (conn.responseCode != HttpURLConnection.HTTP_OK) error("HTTP ${conn.responseCode}")
                val text = conn.inputStream.use { it.readBytes().decodeToString() }
                Json.parseToJsonElement(text).jsonObject["data"]?.jsonArray.orEmpty().mapNotNull {
                    it.jsonObject["id"]?.jsonPrimitive?.content
                }
            } finally {
                conn.disconnect()
            }
        }

    private fun quote(value: String): String = JsonPrimitive(value).toString()
}
