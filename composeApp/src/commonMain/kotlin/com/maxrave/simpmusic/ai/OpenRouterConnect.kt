package com.maxrave.simpmusic.ai

import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.compat.ListenHttp
import com.maxrave.simpmusic.compat.base64Url
import com.maxrave.simpmusic.compat.secureRandomBytes
import com.maxrave.simpmusic.compat.sha256
import com.maxrave.simpmusic.compat.urlDecode
import com.maxrave.simpmusic.compat.urlEncode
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
        val fresh = base64Url(secureRandomBytes(48))
        verifier = fresh
        return AUTH_URL +
            "?callback_url=" + urlEncode(CALLBACK_URL) +
            "&code_challenge=" + challengeOf(fresh) +
            "&code_challenge_method=S256"
    }

    // The verifier is base64url text, so its UTF-8 bytes are its ASCII bytes.
    internal fun challengeOf(verifier: String): String = base64Url(sha256(verifier.encodeToByteArray()))

    /** The code out of what came back: the whole callback link, a `code=…` fragment, or the bare code. */
    internal fun codeFrom(input: String): String? {
        val text = input.trim()
        if (text.isEmpty()) return null
        val marker = Regex("(?:^|[?&#])code=([^&#\\s]+)").find(text)
        if (marker != null) return urlDecode(marker.groupValues[1]).ifBlank { null }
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
            val body =
                """{"code":${quote(code)},"code_verifier":${quote(verifier)},"code_challenge_method":"S256"}"""
            val answer =
                ListenHttp.request(
                    KEYS_URL,
                    method = "POST",
                    body = body.encodeToByteArray(),
                    contentType = "application/json",
                    connectTimeoutMs = 15_000,
                    readTimeoutMs = 30_000,
                )
            if (!answer.ok) error("HTTP ${answer.status}")
            Json.parseToJsonElement(answer.text).jsonObject["key"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                ?: error("no key in the answer")
        }

    private suspend fun modelIds(): List<String> =
        withContext(Dispatchers.IO) {
            val answer = ListenHttp.request(MODELS_URL, connectTimeoutMs = 15_000, readTimeoutMs = 30_000)
            if (answer.status != 200) error("HTTP ${answer.status}")
            Json.parseToJsonElement(answer.text).jsonObject["data"]?.jsonArray.orEmpty().mapNotNull {
                it.jsonObject["id"]?.jsonPrimitive?.content
            }
        }

    private fun quote(value: String): String = JsonPrimitive(value).toString()
}
