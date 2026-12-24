package com.maxrave.simpmusic.viewModel

import androidx.lifecycle.viewModelScope
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.chart.SnapshotStore
import com.maxrave.simpmusic.recommendation.DeezerArtist
import com.maxrave.simpmusic.recommendation.DeezerCatalog
import com.maxrave.simpmusic.recommendation.SimilarMix
import com.maxrave.simpmusic.recommendation.engine.PickedArtist
import com.maxrave.simpmusic.recommendation.engine.RecommendationEngine
import com.maxrave.simpmusic.viewModel.base.BaseViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.koin.core.component.get

/**
 * The first screen of a new install: "Which artists do you like?". Shown only while the app knows
 * nothing about its listener, and once; what is chosen is the taste the first Home is built from.
 */
class ArtistPickerViewModel(
    private val dataStoreManager: DataStoreManager,
) : BaseViewModel() {
    data class State(
        /** Null until it is known whether the screen is needed. */
        val needed: Boolean? = null,
        val artists: List<DeezerArtist> = emptyList(),
        val chosen: List<DeezerArtist> = emptyList(),
        val query: String = "",
        val found: List<DeezerArtist>? = null,
        val loading: Boolean = true,
        /** The catalogue did not answer, so there is nobody to show. */
        val failed: Boolean = false,
    )

    private val engine: RecommendationEngine by lazy { get() }
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private var searchJob: Job? = null

    init {
        viewModelScope.launch {
            val needed = dataStoreManager.getString(DONE_KEY).first() != DONE && engine.knowsNobody()
            _state.update { it.copy(needed = needed) }
            if (needed) loadArtists()
        }
    }

    fun loadArtists() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, failed = false) }
            val popular = quietly { DeezerCatalog.chartArtists(POPULAR) }.orEmpty()
            _state.update { it.copy(artists = popular, loading = popular.isEmpty()) }
            // The daily playlists name the artists people here listen to; the world chart has none of them.
            val names = quietly { playlistArtists() }.orEmpty()
            val local =
                coroutineScope {
                    names.map { name -> async { quietly { DeezerCatalog.artist(name) }?.takeIf { SimilarMix.key(it.name) == SimilarMix.key(name) } } }.awaitAll()
                }.filterNotNull()
            _state.update { state ->
                // Whoever was chosen meanwhile stays where they are.
                val all = (state.chosen + mixed(local, popular) + state.artists).distinctBy { it.id }
                state.copy(artists = all, loading = false, failed = all.isEmpty())
            }
        }
    }

    private suspend fun playlistArtists(): List<String> =
        SnapshotStore
            .get()
            ?.playlists
            .orEmpty()
            .flatMap { it.tracks }
            .mapNotNull { it.artists.firstOrNull()?.trim()?.takeIf(String::isNotEmpty) }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(FROM_PLAYLISTS)
            .map { it.key }

    fun search(query: String) {
        _state.update { it.copy(query = query, found = if (query.isBlank()) null else it.found) }
        searchJob?.cancel()
        if (query.isBlank()) return
        searchJob =
            viewModelScope.launch {
                delay(300)
                val found = quietly { DeezerCatalog.searchArtists(query.trim()) }.orEmpty()
                _state.update { it.copy(found = found) }
            }
    }

    /** Choosing someone brings the artists closest to them in right behind, as Spotify's first screen does. */
    fun toggle(artist: DeezerArtist) {
        val chosenNow = _state.value.chosen.none { it.id == artist.id }
        _state.update { state ->
            state.copy(
                chosen = if (chosenNow) state.chosen + artist else state.chosen.filterNot { it.id == artist.id },
                artists = if (state.artists.any { it.id == artist.id }) state.artists else listOf(artist) + state.artists,
                // A search is answered by the tap: back to the whole list, with the artist in it.
                query = if (chosenNow) "" else state.query,
                found = if (chosenNow) null else state.found,
            )
        }
        if (!chosenNow) return
        viewModelScope.launch {
            val related = quietly { DeezerCatalog.relatedArtists(artist.id, RELATED) }.orEmpty()
            _state.update { state ->
                val known = state.artists.mapTo(HashSet()) { it.id }
                val fresh = related.filter { it.id !in known }
                val at = state.artists.indexOfFirst { it.id == artist.id } + 1
                state.copy(artists = state.artists.take(at) + fresh + state.artists.drop(at))
            }
        }
    }

    fun finish() {
        val chosen = _state.value.chosen
        _state.update { it.copy(needed = false) }
        // The screen, and this with it, is gone by the time the first Home is built.
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            quietly {
                dataStoreManager.putString(DONE_KEY, DONE)
                if (chosen.isNotEmpty()) engine.pick(chosen.map { PickedArtist(it.name, it.id, it.picture) })
            }
        }
    }

    private suspend fun <T> quietly(block: suspend () -> T): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w("ArtistPicker", "Failed: ${e.message}")
            null
        }

    companion object {
        const val ENOUGH = 3
        private const val DONE_KEY = "artist_picker"
        private const val DONE = "done"
        private const val POPULAR = 40
        private const val FROM_PLAYLISTS = 24
        private const val RELATED = 5

        fun mixed(
            a: List<DeezerArtist>,
            b: List<DeezerArtist>,
        ): List<DeezerArtist> =
            (0 until maxOf(a.size, b.size)).flatMap { listOfNotNull(a.getOrNull(it), b.getOrNull(it)) }.distinctBy { it.id }
    }
}
