package com.maxrave.simpmusic.library

import com.maxrave.domain.manager.DataStoreManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** How the listener keeps Your library: its order and shape, its pins, and the dates nothing else keeps. */
class LibraryPrefs(
    private val dataStoreManager: DataStoreManager,
) {
    /** Rows when false. */
    val grid: Flow<Boolean> = stored(GRID_KEY).map { it == DataStoreManager.TRUE }

    val sort: Flow<LibrarySort> = stored(SORT_KEY).map { LibrarySort.of(it) }

    /** The order of one song page ([page] names it); null until the listener picks one. */
    fun songSort(page: String): Flow<SongSort?> = stored(SONG_SORT_KEY + page).map { SongSort.of(it) }

    suspend fun setSongSort(
        page: String,
        sort: SongSort,
    ) = dataStoreManager.putString(SONG_SORT_KEY + page, sort.key)

    /** Keys of the pinned entries, first pinned first. Liked songs is pinned until the listener unpins it. */
    val pins: Flow<List<String>> = stored(PINS_KEY).map { decode(it, KEYS) ?: listOf(LIKED_KEY) }

    /** Keys of the ready-made playlists the listener hid. */
    val hidden: Flow<List<String>> = stored(HIDDEN_KEY).map { decode(it, KEYS).orEmpty() }

    /** When each entry was last opened from the library, by key. */
    val opened: Flow<Map<String, Long>> = stored(OPENED_KEY).map { decode(it, DATES).orEmpty() }

    /** When shows and books were first seen in the library, by key; null before the first look. */
    val added: Flow<Map<String, Long>?> = stored(ADDED_KEY).map { decode(it, DATES) }

    suspend fun setGrid(grid: Boolean) = dataStoreManager.putString(GRID_KEY, if (grid) DataStoreManager.TRUE else DataStoreManager.FALSE)

    suspend fun setSort(sort: LibrarySort) = dataStoreManager.putString(SORT_KEY, sort.key)

    suspend fun togglePin(key: String) = change(PINS_KEY, KEYS) { toggledPins(it ?: listOf(LIKED_KEY), key) }

    suspend fun setHidden(
        key: String,
        hide: Boolean,
    ) = change(HIDDEN_KEY, KEYS) { hidden -> if (hide) (hidden.orEmpty() + key).distinct() else hidden.orEmpty() - key }

    suspend fun showAllHidden() = dataStoreManager.putString(HIDDEN_KEY, "")

    suspend fun markOpened(
        key: String,
        at: Long,
    ) = change(OPENED_KEY, DATES) { dates ->
        (dates.orEmpty() + (key to at)).entries.sortedByDescending { it.value }.take(MAX_OPENED).associate { it.key to it.value }
    }

    suspend fun setAdded(dates: Map<String, Long>) = dataStoreManager.putString(ADDED_KEY, json.encodeToString(DATES, dates))

    // Every setting of the app lives in one store that emits for each write, so repeats are dropped.
    private fun stored(key: String): Flow<String?> = dataStoreManager.getString(key).distinctUntilChanged()

    private suspend fun <T> change(
        key: String,
        serializer: KSerializer<T>,
        edit: (T?) -> T,
    ) = lock.withLock {
        dataStoreManager.putString(key, json.encodeToString(serializer, edit(decode(dataStoreManager.getString(key).first(), serializer))))
    }

    private fun <T> decode(
        raw: String?,
        serializer: KSerializer<T>,
    ): T? = raw?.takeIf { it.isNotBlank() }?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }

    companion object {
        const val LIKED_KEY = "liked"
        private const val GRID_KEY = "library_grid"
        private const val SORT_KEY = "library_sort"
        private const val SONG_SORT_KEY = "library_song_sort_"
        private const val PINS_KEY = "library_pins"
        private const val HIDDEN_KEY = "library_hidden"
        private const val OPENED_KEY = "library_opened"
        private const val ADDED_KEY = "library_added"
        private const val MAX_OPENED = 300
        private val KEYS = ListSerializer(String.serializer())
        private val DATES = MapSerializer(String.serializer(), Long.serializer())
        private val json = Json { ignoreUnknownKeys = true }
        private val lock = Mutex()
    }
}
