package com.maxrave.simpmusic.recommendation.picks

import com.maxrave.simpmusic.compat.locked
import com.maxrave.simpmusic.extension.currentTimeMillisNow
import com.maxrave.simpmusic.extension.isoInstantMillis
import com.maxrave.simpmusic.extension.todayEpochDay
import com.maxrave.domain.data.model.searchResult.SearchKind
import com.maxrave.domain.data.model.searchResult.SearchPriority
import com.maxrave.domain.data.model.searchResult.playlists.PlaylistsResult
import com.maxrave.domain.repository.SearchRepository
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.chart.FarsiChart
import com.maxrave.simpmusic.chart.cover
import com.maxrave.simpmusic.library.link.FollowedPlaylists
import com.maxrave.simpmusic.library.link.LinkService
import com.maxrave.simpmusic.library.link.SourceReader
import com.maxrave.simpmusic.library.link.SourceSong
import com.maxrave.simpmusic.recommendation.DeezerCatalog
import com.maxrave.simpmusic.recommendation.RecommenderFiles
import com.maxrave.simpmusic.recommendation.SimilarMix
import com.maxrave.simpmusic.recommendation.SpotifyCatalog
import com.maxrave.simpmusic.recommendation.engine.Calibration
import com.maxrave.simpmusic.recommendation.engine.RecommendationEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

/** A playlist picked for this listener. */
@Serializable
data class PlaylistPick(
    val service: LinkService,
    val id: String,
    val name: String,
    val image: String? = null,
    /** The listener's own artists in it, most songs first. */
    val because: List<String> = emptyList(),
    /** Songs in it the listener has never played. */
    val newSongs: Int = 0,
    /** Every artist in it, to keep others like it away once it was turned down. */
    val artists: Set<String> = emptySet(),
) {
    val key: String get() = keyOf(service, id)

    companion object {
        fun keyOf(
            service: LinkService,
            id: String,
        ) = "pick_${service.name.lowercase()}_$id"
    }
}

/** Which playlists stood on the shelf, on which days, and whether they were ever opened. */
@Serializable
data class PickHistory(
    val shownOn: Set<Long> = emptySet(),
    val openedOn: Long? = null,
)

/**
 * Playlists for one listener, found through the people who made them rather than by a search for a word.
 *
 * Where they come from: the playlists each of the listener's artists is found on (Spotify's and Deezer's
 * artist pages), FarsiChart's daily ones, and YouTube's for the favourites. Then every candidate is
 * opened and judged song by song ([PickScoring]) against what the listener plays and against the map of
 * who is played with whom. A title is never evidence.
 *
 * Made once a day. A playlist shown for days without being opened rests; one turned down never comes
 * back and takes those like it down with it.
 */
class PlaylistPicks(
    private val engine: RecommendationEngine,
    private val searchRepository: SearchRepository,
    private val reader: SourceReader,
    private val followed: FollowedPlaylists,
    private val files: RecommenderFiles = RecommenderFiles(),
) {
    @Serializable
    private data class Saved(
        val day: Long = -1,
        val picks: List<PlaylistPick> = emptyList(),
        val refused: List<PlaylistPick> = emptyList(),
        val history: Map<String, PickHistory> = emptyMap(),
        /** An artist's id on Spotify, by the engine's key; empty when Spotify has none. */
        val spotifyArtists: Map<String, String> = emptyMap(),
    )

    private data class Candidate(
        val service: LinkService,
        val id: String,
        val name: String,
        val image: String?,
        /** The liked artists that led to it, with their weight. */
        val from: MutableMap<String, Double> = HashMap(),
    )

    data class State(
        /** Null until they were read or made once. */
        val picks: List<PlaylistPick>? = null,
        val refused: Int = 0,
        val making: Boolean = false,
        /** Nothing was played or liked yet: there is no one to pick for. */
        val unknownListener: Boolean = false,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** The picks still to be shown: one that was added is in the library now. */
    val open: Flow<List<PlaylistPick>?> =
        combine(_state, followed.all) { state, all ->
            val added = all.values.mapTo(HashSet()) { PlaylistPick.keyOf(it.service, it.id) }
            state.picks?.filterNot { it.key in added }
        }.distinctUntilChanged()

    private val making = Mutex()
    private val writing = Mutex()
    private var saved: Saved? = null

    /** Shows the ones made last, without asking anyone. */
    suspend fun showLast() = withContext(Dispatchers.IO) { writing.withLock { show(kept()) } }

    /** Shows the last ones at once, and makes new ones when those are not today's. */
    suspend fun refresh(force: Boolean = false) =
        withContext(Dispatchers.IO) {
            making.withLock {
                val last = kept()
                show(last)
                val today = todayEpochDay()
                if (last.day == today && !force) return@withLock
                _state.value = _state.value.copy(making = true)
                try {
                    val taste = engine.listenerTaste()
                    if (taste == null || taste.isEmpty) {
                        _state.value = State(picks = emptyList(), refused = last.refused.size, unknownListener = true)
                        return@withLock
                    }
                    _state.value = _state.value.copy(unknownListener = false)
                    val picks = make(taste, last, today)
                    // Nothing found is a bad connection more often than a bad day: the last ones stay, and it is tried again.
                    if (picks.isNotEmpty()) change { it.copy(day = today, picks = picks) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.w(TAG, "No new playlists: ${e.message}")
                } finally {
                    _state.value = _state.value.copy(making = false, picks = _state.value.picks ?: emptyList())
                }
            }
        }

    /** They were on screen. */
    suspend fun shown(picks: List<PlaylistPick>) {
        val today = todayEpochDay()
        change { all ->
            val fresh = picks.filter { today !in all.history[it.key]?.shownOn.orEmpty() }
            if (fresh.isEmpty()) all else all.copy(history = all.history + fresh.associate { p -> p.key to (all.history[p.key] ?: PickHistory()).let { it.copy(shownOn = it.shownOn + today) } })
        }
    }

    suspend fun opened(pick: PlaylistPick) =
        change { all -> all.copy(history = all.history + (pick.key to (all.history[pick.key] ?: PickHistory()).copy(openedOn = todayEpochDay()))) }

    /** "Not for me": it goes, and playlists of the same artists go down. */
    suspend fun refuse(pick: PlaylistPick) =
        change { all -> all.copy(picks = all.picks.filterNot { it.key == pick.key }, refused = (listOf(pick) + all.refused).distinctBy { it.key }.take(MAX_REFUSED)) }

    suspend fun forgetRefused() = change { all -> all.copy(refused = emptyList(), picks = (all.picks + all.refused).distinctBy { it.key }) }

    /* ---------------------------------------------------------------- making */

    private suspend fun make(
        taste: ListenerTaste,
        last: Saved,
        today: Long,
    ): List<PlaylistPick> {
        val refused = last.refused.mapTo(HashSet()) { it.key }
        val resting = last.history.filterValues { PickRest.rests(it, today) }.keys
        val added = followed.all.value.values.map { PlaylistPick.keyOf(it.service, it.id) }
        val away = refused + resting + added
        val named = candidates(taste).filter { PlaylistPick.keyOf(it.service, it.id) !in away && !it.id.startsWith(ONE_ARTIST_LISTS) }

        // Whom several of the listener's artists lead to is opened first; and no artist's own list fills the whole round.
        val toOpen = openingOrder(named, taste).take(OPEN)
        val limit = Semaphore(AT_ONCE)
        val opened =
            coroutineScope {
                toOpen.map { c -> async { limit.withPermit { quietly("playlist ${c.service.label}") { open(c) } } } }.awaitAll()
            }.filterNotNull()
        val charts =
            // Already on the device with their songs, so nothing has to be opened; judged like all the others.
            FarsiChart.get().filter { it.spotify != null }.map { chart ->
            OpenedPlaylist(
                LinkService.SPOTIFY,
                chart.spotify.orEmpty(),
                chart.name,
                chart.cover,
                chart.songs.map { SourceSong(it.title, it.artist.split(" & ", ", ").map(String::trim), videoId = it.youtube) },
            )
        }.filter { PlaylistPick.keyOf(it.service, it.id) !in away }

        val now = currentTimeMillisNow()
        val judged =
            (opened + charts).distinctBy { it.service to it.id }.mapNotNull { playlist ->
                val newest = playlist.songs.mapNotNull { it.addedAt }.maxOrNull()?.let { isoInstantMillis(it) }
                PickScoring.judge(taste, playlist, now, newest)
            }.map { it.copy(score = it.score * PickRest.likeness(it.artistKeys, last.refused.map { r -> r.artists })) }
        val chosen = PickScoring.choose(judged, taste, COUNT)
        Logger.i(TAG, "${named.size} playlists around ${taste.liked.size} artists, ${opened.size} opened, ${judged.size} suit, ${chosen.size} chosen")
        return chosen.map { PlaylistPick(it.playlist.service, it.playlist.id, it.playlist.name, it.playlist.image, it.because, it.newSongs, it.artistKeys) }
    }

    private suspend fun candidates(taste: ListenerTaste): List<Candidate> {
        val seeds = seeds(taste)
        val found = LinkedHashMap<String, Candidate>()

        fun add(
            seed: LikedArtist,
            service: LinkService,
            id: String,
            name: String,
            image: String?,
        ) = locked(found) {
            found.getOrPut(PlaylistPick.keyOf(service, id)) { Candidate(service, id, name, image) }.from[seed.key] = seed.weight
        }
        val limit = Semaphore(AT_ONCE)
        coroutineScope {
            seeds.map { seed ->
                async {
                    limit.withPermit {
                        quietly("Spotify around an artist") { spotifyId(seed)?.let { SpotifyCatalog.playlistsAround(it) } }
                            ?.forEach { add(seed, LinkService.SPOTIFY, it.id, it.name, it.imageUrl) }
                        quietly("Deezer around an artist") { seed.deezerId?.let { DeezerCatalog.artistPlaylists(it) } }
                            ?.forEach { add(seed, LinkService.DEEZER, it.id, it.name, it.image) }
                    }
                }
            }.awaitAll()
        }
        // YouTube has no such page for an artist; its playlist search is asked for a few favourites, each day for others.
        val day = todayEpochDay()
        val asked = seeds.take(YOUTUBE_FROM).let { s -> List(minOf(YOUTUBE_SEARCHES, s.size)) { s[((day * YOUTUBE_SEARCHES + it) % s.size).toInt()] } }.distinct()
        for (seed in asked) {
            quietly("YouTube playlists") { searchRepository.searchPage(SearchKind.PLAYLIST, seed.name, priority = SearchPriority.BACKGROUND).valueOrNull() }
                ?.items.orEmpty().filterIsInstance<PlaylistsResult>().take(YOUTUBE_PER_SEARCH)
                .forEach { add(seed, LinkService.YOUTUBE, it.browseId.removePrefix("VL"), it.title, it.thumbnails.maxByOrNull { t -> t.width }?.url) }
        }
        return found.values.toList()
    }

    /** The favourites every group of the listener's taste is represented by, best liked first. */
    private fun seeds(taste: ListenerTaste): List<LikedArtist> {
        val byKey = taste.liked.associateBy { it.key }
        val places = Calibration.allocate(SEEDS, taste.groups.map { it.weight })
        val fromGroups = taste.groups.flatMapIndexed { i, group -> group.artists.mapNotNull(byKey::get).take(places[i]) }
        return (fromGroups + taste.liked).distinctBy { it.key }.take(SEEDS).sortedByDescending { it.weight }
    }

    /** Spotify's id of the artist, told apart from their namesakes by a song of theirs the listener played. */
    suspend fun spotifyId(artist: LikedArtist): String? {
        kept().spotifyArtists[artist.key]?.let { return it.takeIf(String::isNotEmpty) }
        val song = artist.song ?: return null
        val match = SpotifyCatalog.findSong(artist.name, song, artist.songSeconds ?: 0)
        val at = match?.artists?.indexOfFirst { SimilarMix.key(it) == SimilarMix.key(artist.name) || SimilarMix.skeleton(it) == SimilarMix.skeleton(artist.name) } ?: -1
        val id = match?.artistIds?.getOrNull(at.coerceAtLeast(0))
        change { it.copy(spotifyArtists = it.spotifyArtists + (artist.key to id.orEmpty())) }
        return id
    }

    private fun openingOrder(
        all: List<Candidate>,
        taste: ListenerTaste,
    ): List<Candidate> {
        val several = all.filter { it.from.size > 1 }.sortedByDescending { c -> c.from.values.sum() }
        val bySeed = taste.liked.mapNotNull { seed -> all.filter { it.from.size == 1 && seed.key in it.from }.takeIf { it.isNotEmpty() } }
        val inTurn = (0 until (bySeed.maxOfOrNull { it.size } ?: 0)).flatMap { place -> bySeed.mapNotNull { it.getOrNull(place) } }
        return several + inTurn
    }

    private suspend fun open(candidate: Candidate): OpenedPlaylist? = open(candidate.service, candidate.id, candidate.name, candidate.image)

    /** The playlist with its songs, enough of them to tell what it is; null when there is none. */
    suspend fun open(
        service: LinkService,
        id: String,
        name: String,
        image: String?,
    ): OpenedPlaylist? {
        // A hundred songs say what a playlist is; its other pages are not asked for.
        if (service == LinkService.SPOTIFY) {
            val start = SpotifyCatalog.playlistStart(id) ?: return null
            return OpenedPlaylist(
                LinkService.SPOTIFY,
                id,
                start.name,
                start.imageUrl ?: image,
                start.songs.map { SourceSong(it.title, it.artists, (it.durationMs / 1000).toInt(), it.image, addedAt = it.addedAt) },
                start.total,
            )
        }
        val read = reader.playlist(service, id) ?: return null
        return OpenedPlaylist(read.service, read.id, read.name.ifBlank { name }, read.image ?: image, read.songs)
    }

    private suspend fun <T> quietly(
        what: String,
        block: suspend () -> T?,
    ): T? =
        try {
            withTimeoutOrNull(STEP_MS) { block() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(TAG, "$what: ${e.message}")
            null
        }

    /* --------------------------------------------------------------- keeping */

    private fun kept(): Saved = saved ?: (files.read(FILE, Saved.serializer()) ?: Saved()).also { saved = it }

    private suspend fun change(how: (Saved) -> Saved) =
        withContext(Dispatchers.IO) {
            writing.withLock {
                val before = kept()
                val next = how(before)
                if (next == before) return@withLock
                saved = next.copy(history = PickRest.pruned(next.history, todayEpochDay()))
                files.write(FILE, Saved.serializer(), saved!!)
                show(saved!!)
            }
        }

    private fun show(what: Saved) {
        _state.value = _state.value.copy(picks = what.picks.takeIf { what.day >= 0 } ?: _state.value.picks, refused = what.refused.size)
    }

    private companion object {
        const val TAG = "PlaylistPicks"
        const val FILE = "playlist-picks.json"
        const val COUNT = 20
        const val SEEDS = 14
        const val OPEN = 56

        /** Spotify's "This Is …": made by machine, one artist each. Not worth opening. */
        const val ONE_ARTIST_LISTS = "37i9dQZF1DZ06ev"
        const val AT_ONCE = 4
        const val STEP_MS = 25_000L
        const val YOUTUBE_FROM = 8
        const val YOUTUBE_SEARCHES = 3
        const val YOUTUBE_PER_SEARCH = 4
        const val MAX_REFUSED = 60
    }
}

/** When a playlist that stood on the shelf gives its place to another. Pure. */
internal object PickRest {
    /** Shown on this many days and never opened: enough was asked. */
    private const val IGNORED_DAYS = 4
    private const val REST_DAYS = 21
    private const val KEEP_DAYS = 90
    private const val LIKE_REFUSED = 0.6

    fun rests(
        history: PickHistory,
        today: Long,
    ): Boolean {
        val since = history.shownOn.filter { it > (history.openedOn ?: -1) }
        val last = since.maxOrNull() ?: return false
        return since.size >= IGNORED_DAYS && today - last <= REST_DAYS && today !in since
    }

    /** What is left of a playlist's score when its artists are those of playlists that were turned down. */
    fun likeness(
        artists: Set<String>,
        refused: List<Set<String>>,
    ): Double = 1 - LIKE_REFUSED * (refused.maxOfOrNull { PickScoring.overlap(artists, it) } ?: 0.0)

    fun pruned(
        history: Map<String, PickHistory>,
        today: Long,
    ): Map<String, PickHistory> =
        history.mapValues { (_, h) -> h.copy(shownOn = h.shownOn.filterTo(HashSet()) { today - it <= KEEP_DAYS }) }
            .filterValues { it.shownOn.isNotEmpty() || it.openedOn?.let { day -> today - day <= KEEP_DAYS } == true }
}
