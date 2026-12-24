package com.maxrave.simpmusic.podcast

import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.logger.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.net.HttpURLConnection
import java.net.URI

/*
 * The AI source of "For you": the provider set in Settings › AI reads what the listener follows
 * and plays and answers with catalogue searches worth trying, some close to that taste and some a
 * step beside it. The searches are then run against Apple's catalogue like the others, so the AI
 * never names a show that does not exist.
 *
 * Every provider the app offers speaks OpenAI's chat completions, so this is one plain POST. Asked
 * at most once a day; nothing is sent when no key is set.
 */
class PodcastAi(
    private val dataStoreManager: DataStoreManager,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Up to [count] search phrases, or none when no AI is set up or the request fails. */
    suspend fun searches(
        shows: List<PodcastInfo>,
        recentEpisodes: List<String>,
        count: Int = 8,
        languages: Set<SpokenLanguage> = emptySet(),
    ): List<String> {
        if (dataStoreManager.podcastAiEnabled.first() != DataStoreManager.TRUE) return emptyList()
        val key = dataStoreManager.aiApiKey.first().trim()
        if (key.isEmpty() || shows.isEmpty()) return emptyList()
        val provider = dataStoreManager.aiProvider.first().lowercase()
        val base = baseUrl(provider, dataStoreManager.customOpenAIBaseUrl.first()) ?: return emptyList()
        val model =
            dataStoreManager.customModelId.first().trim().ifEmpty { defaultModel(provider) }
        val prompt = prompt(shows, recentEpisodes, count, languages)
        return try {
            val reply = chat(base, key, model, prompt)
            parseSearches(reply).take(count).also { Logger.i(TAG, "AI searches: ${it.size}") }
        } catch (e: Exception) {
            Logger.w(TAG, "AI searches failed: ${e.message}")
            emptyList()
        }
    }

    private suspend fun chat(
        base: String,
        key: String,
        model: String,
        prompt: String,
    ): String =
        withContext(Dispatchers.IO) {
            val body =
                buildJsonObject {
                    put("model", model)
                    // Above the usual default on purpose: the same listener should get other ideas tomorrow.
                    put("temperature", 1.0)
                    put(
                        "messages",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("role", "user")
                                    put("content", prompt)
                                },
                            )
                        },
                    )
                }.toString()
            val conn = URI(base.trimEnd('/') + "/chat/completions").toURL().openConnection() as HttpURLConnection
            try {
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.connectTimeout = 15_000
                conn.readTimeout = 60_000
                conn.setRequestProperty("Content-Type", "application/json")
                conn.setRequestProperty("Authorization", "Bearer $key")
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                if (code != HttpURLConnection.HTTP_OK) error("HTTP $code")
                val text = conn.inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
                val choice = (json.parseToJsonElement(text).jsonObject["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
                ((choice?.get("message") as? JsonObject)?.get("content") as? JsonPrimitive)?.contentOrNull.orEmpty()
            } finally {
                conn.disconnect()
            }
        }

    companion object {
        private const val TAG = "PodcastAi"

        /** The chat endpoint's base for a stored provider setting; null for an unknown one. */
        internal fun baseUrl(
            provider: String,
            custom: String,
        ): String? =
            when (provider) {
                "gemini" -> "https://generativelanguage.googleapis.com/v1beta/openai/"
                "openai" -> "https://api.openai.com/v1/"
                "openrouter" -> "https://openrouter.ai/api/v1/"
                "groq" -> "https://api.groq.com/openai/v1/"
                "deepseek" -> "https://api.deepseek.com/"
                "mistral" -> "https://api.mistral.ai/v1/"
                "xai" -> "https://api.x.ai/v1/"
                "together" -> "https://api.together.xyz/v1/"
                "fireworks" -> "https://api.fireworks.ai/inference/v1/"
                "cerebras" -> "https://api.cerebras.ai/v1/"
                "anthropic" -> "https://api.anthropic.com/v1/"
                "custom_openai" -> custom.trim().takeIf { it.startsWith("http") }
                else -> null
            }

        /** A small, cheap model of each provider, for when Settings names none. */
        internal fun defaultModel(provider: String): String =
            when (provider) {
                "gemini" -> "gemini-2.0-flash"
                "openrouter" -> "openai/gpt-4o-mini"
                "groq" -> "llama-3.3-70b-versatile"
                "deepseek" -> "deepseek-chat"
                "mistral" -> "mistral-small-latest"
                "xai" -> "grok-3-mini"
                "together" -> "meta-llama/Llama-3.3-70B-Instruct-Turbo"
                "fireworks" -> "accounts/fireworks/models/llama-v3p3-70b-instruct"
                "cerebras" -> "llama-3.3-70b"
                "anthropic" -> "claude-haiku-5-5"
                else -> "gpt-4o-mini"
            }

        internal fun prompt(
            shows: List<PodcastInfo>,
            recentEpisodes: List<String>,
            count: Int,
            languages: Set<SpokenLanguage> = emptySet(),
        ): String =
            buildString {
                appendLine("You suggest podcast searches for one listener.")
                appendLine()
                appendLine("Shows they follow or play (genres in brackets):")
                shows.take(12).forEach { appendLine("- ${it.show.title} [${it.genres.joinToString(", ")}]") }
                if (recentEpisodes.isNotEmpty()) {
                    appendLine()
                    appendLine("Episodes they played lately, newest first:")
                    recentEpisodes.take(15).forEach { appendLine("- $it") }
                }
                appendLine()
                appendLine("Give $count short searches (2 to 4 words each) for Apple Podcasts that would find shows or episodes this listener has not heard but would want.")
                appendLine("About two thirds close to their taste, the rest a step beside it: a neighbouring subject, not a random one.")
                appendLine("Write each search in the language of the shows it is meant to find: Persian words for Persian shows.")
                if (languages == setOf(SpokenLanguage.PERSIAN)) appendLine("This listener listens in Persian only: every search in Persian, for Persian (not Arabic) shows.")
                appendLine("Do not repeat the names of the shows above.")
                appendLine()
                append("Answer with JSON only: {\"searches\": [\"...\", \"...\"]}")
            }

        /** The searches in a reply, read from its outermost JSON object; any prose around it is ignored. */
        internal fun parseSearches(reply: String): List<String> {
            val start = reply.indexOf('{')
            val end = reply.lastIndexOf('}')
            if (start < 0 || end <= start) return emptyList()
            val obj = runCatching { Json.parseToJsonElement(reply.substring(start, end + 1)).jsonObject }.getOrNull() ?: return emptyList()
            return (obj["searches"] as? JsonArray)
                .orEmpty()
                .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
                .filter { it.length in 2..60 }
                .distinct()
        }
    }
}
