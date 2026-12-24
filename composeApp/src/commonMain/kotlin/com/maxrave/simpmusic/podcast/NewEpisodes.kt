package com.maxrave.simpmusic.podcast

import com.maxrave.domain.manager.DataStoreManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/** Which episodes of followed shows the listener has not been told about yet. */
class NewEpisodes(
    private val dataStoreManager: DataStoreManager,
) {
    /** Whether to notify; on until switched off on the Podcasts page. */
    val notify: Flow<Boolean> = dataStoreManager.getString(KEY).map { it != OFF }

    suspend fun setNotify(on: Boolean) = dataStoreManager.putString(KEY, if (on) ON else OFF)

    /**
     * Asks every followed show's feed and returns what came out since the last time. A show seen
     * for the first time returns nothing: its latest episode is not news to who just followed it.
     */
    suspend fun check(now: Long): List<EpisodeSuggestion> {
        if (OpenPodcastSubscriptions(dataStoreManager).shows.first().isEmpty()) return emptyList()
        return markSeen(PodcastRecommender(dataStoreManager).newFromFollowed(now))
    }

    /** Remembers [episodes] as known; returns those that were not. */
    suspend fun markSeen(episodes: List<EpisodeSuggestion>): List<EpisodeSuggestion> =
        LOCK.withLock {
            val seen = FILE.read().orEmpty()
            val unseen = unseen(episodes, seen)
            val latest = episodes.groupBy { it.show.feedUrl }.mapValues { (_, own) -> own.maxOf { it.episode.pubDateMillis ?: 0L } }
            val next = seen + latest.mapValues { (feed, at) -> maxOf(at, seen[feed] ?: 0L) }
            if (next != seen) FILE.write(next)
            unseen
        }

    internal companion object {
        const val KEY = "podcast_notifications"
        const val ON = "on"
        const val OFF = "off"
        val LOCK = Mutex()

        /** Feed address to the date of its newest known episode. */
        val FILE = JsonFile("podcast_seen.json", MapSerializer(String.serializer(), Long.serializer()))

        fun unseen(
            episodes: List<EpisodeSuggestion>,
            seen: Map<String, Long>,
        ): List<EpisodeSuggestion> =
            episodes.filter { suggestion ->
                val last = seen[suggestion.show.feedUrl] ?: return@filter false
                (suggestion.episode.pubDateMillis ?: 0L) > last
            }
    }
}
