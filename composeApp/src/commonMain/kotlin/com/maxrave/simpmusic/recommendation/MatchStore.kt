package com.maxrave.simpmusic.recommendation

import com.maxrave.domain.data.model.browse.album.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/**
 * Which YouTube Music song a named song turned out to be, kept for good, so each song is searched for
 * once ever. "Not there" is kept too, for [NOT_FOUND_MS]: a release can still arrive.
 */
class MatchStore(
    private val files: RecommenderFiles = RecommenderFiles(),
    private val now: () -> Long = System::currentTimeMillis,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    @Serializable
    data class Entry(
        /** Null: YouTube Music does not have it. */
        val track: Track? = null,
        val at: Long = 0,
    )

    @Serializable
    private data class Saved(
        val rules: Int = 0,
        val songs: Map<String, Entry> = emptyMap(),
    )

    // Least recently used first, which is the end the oldest are dropped from.
    private val songs = LinkedHashMap<String, Entry>(256, 0.75f, true)
    private var loaded = false
    private var saving: Job? = null

    fun get(key: String): Entry? =
        synchronized(songs) {
            load()
            songs[key]?.takeIf { it.track != null || now() - it.at < NOT_FOUND_MS }
        }

    fun put(
        key: String,
        track: Track?,
    ) = synchronized(songs) {
        load()
        songs[key] = Entry(track, now())
        while (songs.size > MAX_SONGS) songs.remove(songs.keys.first())
        saveSoon()
    }

    /** The song kept under [videoId], for a song that was offered but has never played. */
    fun trackOf(videoId: String): Track? =
        synchronized(songs) {
            load()
            songs.values.firstOrNull { it.track?.videoId == videoId }?.track
        }

    /** Drops an answer that turned out wrong (its video is gone, or it was another song). */
    fun forget(videoId: String) =
        synchronized(songs) {
            load()
            if (songs.values.removeAll { it.track?.videoId == videoId }) saveSoon()
        }

    private fun load() {
        if (loaded) return
        loaded = true
        val saved = files.read(FILE, Saved.serializer()) ?: return
        // Answers chosen by older, looser rules are not carried over.
        if (saved.rules == RULES) songs.putAll(saved.songs)
    }

    /** A shelf's worth of answers arrives one by one: they are written together. */
    private fun saveSoon() {
        if (saving?.isActive == true) return
        saving =
            scope.launch {
                delay(SAVE_DELAY_MS)
                val copy =
                    synchronized(songs) {
                        saving = null
                        LinkedHashMap(songs)
                    }
                files.write(FILE, Saved.serializer(), Saved(RULES, copy))
            }
    }

    companion object {
        const val FILE = "matches.json"
        private const val RULES = 1
        private const val MAX_SONGS = 4_000
        private const val SAVE_DELAY_MS = 3_000L
        private const val NOT_FOUND_MS = 14 * 86_400_000L
    }
}
