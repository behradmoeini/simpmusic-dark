package com.maxrave.simpmusic.podcast

import com.maxrave.logger.Logger
import com.maxrave.simpmusic.audiobook.Audiobook
import com.maxrave.simpmusic.audiobook.AudiobookLibrary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

data class SpokenEpisodeHit(
    val show: OpenPodcastShow,
    val episode: OpenPodcastEpisode,
)

/** Episodes and books for the app's main search. */
data class SpokenResults(
    val episodes: List<SpokenEpisodeHit> = emptyList(),
    val books: List<Audiobook> = emptyList(),
) {
    val isEmpty: Boolean get() = episodes.isEmpty() && books.isEmpty()
}

/** Podcast episodes and audiobooks matching [query]. A source that fails is left out; this never throws. */
suspend fun searchSpoken(query: String): SpokenResults {
    if (query.isBlank()) return SpokenResults()
    return coroutineScope {
        val episodes = async { orEmpty("Episodes") { searchEpisodes(query) } }
        val books =
            async {
                val own = orEmpty("Catalogue") { AudiobookLibrary.filter(AudiobookLibrary.catalog(), query) }
                // archive.org's own search is loose: it is only asked when the catalogue has little.
                if (own.size >= 5) own else (own + orEmpty("archive.org") { AudiobookLibrary.searchArchive(query) }).distinctBy { it.id }
            }
        SpokenResults(episodes.await(), books.await().take(20))
    }
}

internal suspend fun searchEpisodes(query: String): List<SpokenEpisodeHit> =
    OpenPodcastDirectory
        .appleEpisodes(query)
        .map { (info, episode) -> SpokenEpisodeHit(info.show, episode) }
        .distinctBy { it.episode.audioId }

private suspend fun <T> orEmpty(
    what: String,
    call: suspend () -> List<T>,
): List<T> =
    try {
        call()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.w("SpokenSearch", "$what failed: ${e.message}")
        emptyList()
    }
