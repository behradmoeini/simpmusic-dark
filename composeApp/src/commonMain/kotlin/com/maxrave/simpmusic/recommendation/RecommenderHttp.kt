package com.maxrave.simpmusic.recommendation

import com.maxrave.ktorext.getEngine
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.compression.ContentEncoding

/**
 * The one client behind every open catalogue the recommender and the charts read, so their
 * connections are reused, and compressed: the daily playlists are 558 KB plain and 90 KB so.
 */
internal val recommenderHttp: HttpClient by lazy {
    HttpClient(getEngine()) {
        install(ContentEncoding) {
            gzip()
            deflate()
        }
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            requestTimeoutMillis = 30_000
        }
    }
}

/** A catalogue answered, but not with an answer (busy, over its limit): ask again later, and never keep it as "nothing found". */
class CatalogueUnavailable(
    message: String,
) : Exception(message)
