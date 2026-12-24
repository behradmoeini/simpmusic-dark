package com.maxrave.simpmusic.recommendation

import com.maxrave.logger.Logger
import com.maxrave.simpmusic.viewModel.getFileDir
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File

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
    }
}
