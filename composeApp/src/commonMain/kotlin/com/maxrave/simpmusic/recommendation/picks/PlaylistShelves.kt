package com.maxrave.simpmusic.recommendation.picks

import com.maxrave.simpmusic.compat.locked
import com.maxrave.simpmusic.extension.currentTimeMillisNow
import com.maxrave.simpmusic.extension.todayEpochDay
import com.maxrave.domain.data.entities.LocalPlaylistEntity
import com.maxrave.domain.repository.LocalPlaylistRepository
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.library.link.FollowedPlaylists
import com.maxrave.simpmusic.library.link.LinkService
import com.maxrave.simpmusic.library.link.SourceSong
import com.maxrave.simpmusic.recommendation.DeezerCatalog
import com.maxrave.simpmusic.recommendation.RecommenderFiles
import com.maxrave.simpmusic.recommendation.SimilarMix
import com.maxrave.simpmusic.recommendation.SpotifyCatalog
import com.maxrave.simpmusic.recommendation.SpotifyListing
import com.maxrave.simpmusic.recommendation.engine.RecommendationEngine
import kotlin.math.pow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlin.math.sqrt
import kotlin.random.Random

/** "More like <playlist>": playlists of the same kind as one the listener uses. */
@Serializable
data class MoreLikePlaylist(
    val key: String,
    val name: String,
    val image: String? = null,
    val playlists: List<PlaylistPick> = emptyList(),
)

/** Playlists for one thing people do or feel, such as working out, of the music the listener listens to. */
@Serializable
data class MeaningShelf(
    val meaning: PlaylistMeaning,
    val playlists: List<PlaylistPick> = emptyList(),
)

@Serializable
data class HomePlaylists(
    /** The day [moreLike] and [meanings] are of; the artists' playlists change so little that a week does. */
    val day: Long = -1,
    val moreLike: List<MoreLikePlaylist> = emptyList(),
    val meanings: List<MeaningShelf> = emptyList(),
    val artistsDay: Long = -1,
    /** "This Is <artist>", for the artists the listener likes. */
    val bestOf: List<PlaylistPick> = emptyList(),
    /** "<artist> Radio". */
    val radios: List<PlaylistPick> = emptyList(),
)

/**
 * The rows of playlists on Home that start from something of the listener's: a playlist they use, a thing
 * they do, an artist they like. [PlaylistPicks] judges playlists by the listener as a whole; here a playlist
 * is judged by what the row is about, and by the listener only where the row is for them.
 *
 * Every candidate is opened and read, a search result proves nothing. Nothing here searches YouTube.
 */
class PlaylistShelves(
    private val engine: RecommendationEngine,
    private val picks: PlaylistPicks,
    private val followed: FollowedPlaylists,
    private val library: LocalPlaylistRepository,
    private val visits: PlaylistVisits,
    private val files: RecommenderFiles = RecommenderFiles(),
) {
    /** A playlist of the listener's that others can be found like. */
    private class Source(
        val key: String,
        val name: String,
        val image: String?,
        /** How much it is used, for the day's draw. */
        val weight: Double,
        val read: suspend () -> List<SourceSong>?,
    )

    private data class Lead(
        val service: LinkService,
        val listing: SpotifyListing,
        var led: Int = 1,
    )

    private val _state = MutableStateFlow(HomePlaylists())
    val state: StateFlow<HomePlaylists> = _state.asStateFlow()
    private val making = Mutex()

    suspend fun showLast() =
        withContext(Dispatchers.IO) {
            if (_state.value.day < 0) files.read(FILE, HomePlaylists.serializer())?.let { _state.value = it }
        }

    /** Makes the rows that are not of today (of this week for the artists' ones). Each is shown as soon as it is there. */
    suspend fun refresh() =
        withContext(Dispatchers.IO) {
            making.withLock {
                showLast()
                val today = todayEpochDay()
                val last = _state.value
                if (last.day == today && today - last.artistsDay < ARTISTS_DAYS) return@withLock
                val random = Random(today)
                if (last.day != today) {
                    val own = sources()
                    val moreLike = moreLike(own, random)
                    // Found nothing is a bad connection more often than a bad day; the last ones stay until there are others.
                    if (moreLike.isNotEmpty()) keep { it.copy(moreLike = moreLike) }
                    val taste = engine.listenerTaste()
                    if (taste != null && !taste.isEmpty) {
                        val meanings = meanings(taste, own, last.meanings.map { it.meaning }, random)
                        if (meanings.isNotEmpty()) keep { it.copy(meanings = meanings) }
                        if (moreLike.isNotEmpty() || meanings.isNotEmpty()) keep { it.copy(day = today) }
                    }
                }
                if (today - last.artistsDay >= ARTISTS_DAYS) {
                    val taste = engine.listenerTaste() ?: return@withLock
                    val artists = taste.liked.take(ARTISTS)
                    val radios = each(artists) { radio(it) }
                    val bestOf = each(artists) { bestOf(it) }
                    if (radios.isNotEmpty() || bestOf.isNotEmpty()) keep { it.copy(artistsDay = today, bestOf = bestOf.ifEmpty { it.bestOf }, radios = radios.ifEmpty { it.radios }) }
                }
            }
        }

    /* ------------------------------------------------------------ more like */

    /** The listener's playlists: those of the library, and those of other services they came back to or played. */
    private suspend fun sources(): List<Source> {
        val now = currentTimeMillisNow()
        val links = followed.all.value
        val added = links.values.mapTo(HashSet()) { PlaylistPick.keyOf(it.service, it.id) }
        val opened =
            visits.all().filter { (it.played || it.times > 1) && PlaylistPick.keyOf(it.service, it.id) !in added }.map { visit ->
                val days = (now - visit.at) / DAY_MS
                Source(PlaylistPick.keyOf(visit.service, visit.id), visit.name, visit.image, 2.0 / (1 + days / 7.0)) {
                    picks.open(visit.service, visit.id, visit.name, visit.image)?.songs
                }
            }
        val own =
            library.getAllLocalPlaylists().first().map { playlist: LocalPlaylistEntity ->
                Source(links[playlist.id]?.let { PlaylistPick.keyOf(it.service, it.id) } ?: "own_${playlist.id}", playlist.title, playlist.thumbnail, 1.0) {
                    library.getFullPlaylistTracks(playlist.id).map { SourceSong(it.title, it.artistName.orEmpty(), it.durationSeconds) }
                }
            }
        return opened + own
    }

    private suspend fun moreLike(
        sources: List<Source>,
        random: Random,
    ): List<MoreLikePlaylist> {
        val mine = sources.mapTo(HashSet()) { it.key }
        val out = ArrayList<MoreLikePlaylist>()
        // Another draw every day, those used most drawn most.
        val order = sources.sortedByDescending { random.nextDouble().pow(1 / it.weight.coerceAtLeast(0.05)) }
        for (source in order.take(TRIED)) {
            if (out.size == MORE_LIKE) break
            val songs = quietly("songs of a playlist") { source.read() }?.filter { it.artist.isNotBlank() }.orEmpty()
            if (songs.size < SOURCE_SONGS || songs.distinctBy { SimilarMix.key(it.artist) }.size < SOURCE_ARTISTS) continue
            val shown = out.flatMap { it.playlists }.mapTo(HashSet()) { it.key }
            val found = like(OpenedPlaylist(LinkService.SPOTIFY, source.key, source.name, source.image, songs.take(READ))) { it !in mine && it !in shown }
            Logger.i(TAG, "More like \"${source.name}\": ${found.size}")
            if (found.size >= SHELF_LEAST) {
                out += MoreLikePlaylist(source.key, source.name, source.image, found)
                keep { it.copy(moreLike = out.toList()) }
            }
        }
        return out
    }

    private suspend fun like(
        source: OpenedPlaylist,
        wanted: (String) -> Boolean,
    ): List<PlaylistPick> {
        // The playlist as if it were a listener: whom it holds most of, and from there who is near them.
        val near = engine.tasteOf(source.songs.map { it.artists to it.title }) ?: return emptyList()
        val leads = LinkedHashMap<String, Lead>()

        fun add(
            service: LinkService,
            listing: SpotifyListing,
        ) = locked(leads) {
            val key = PlaylistPick.keyOf(service, listing.id)
            if (wanted(key) && !listing.id.startsWith(ONE_ARTIST_LISTS)) leads[key]?.let { it.led++ } ?: leads.put(key, Lead(service, listing))
        }
        val limit = Semaphore(AT_ONCE)
        coroutineScope {
            // By what its name means, in the words it was given ...
            val byName =
                PlaylistMeaning.query(source.name).takeIf { it.isNotEmpty() }?.let { query ->
                    async { quietly("playlists called alike") { SpotifyCatalog.searchPlaylists(query, SEARCHED) } }
                }
            // ... and by the company its artists keep.
            val byArtists =
                near.liked.take(LED_BY).map { artist ->
                    async {
                        limit.withPermit {
                            val spotify = quietly("Spotify around an artist") { picks.spotifyId(artist)?.let { SpotifyCatalog.playlistsAround(it) } }.orEmpty()
                            val deezer = quietly("Deezer around an artist") { artist.deezerId?.let { DeezerCatalog.artistPlaylists(it) } }.orEmpty()
                            spotify to deezer.map { SpotifyListing(it.id, it.name, it.image, null) }
                        }
                    }
                }
            byName?.await()?.forEach { add(LinkService.SPOTIFY, it) }
            byArtists.awaitAll().forEach { (spotify, deezer) ->
                spotify.forEach { add(LinkService.SPOTIFY, it) }
                deezer.forEach { add(LinkService.DEEZER, it) }
            }
        }
        val meaning = PlaylistMeaning.of(source.name)
        val toOpen =
            leads.values
                .sortedByDescending { it.led + 2 * PlaylistMeaning.closeness(meaning, PlaylistMeaning.of(it.listing.name, it.listing.about)) }
                .take(OPENED)
        val judged =
            each(toOpen) { lead ->
                picks.open(lead.service, lead.listing.id, lead.listing.name, lead.listing.imageUrl)?.let { PlaylistKinship.judge(near, source, it, lead.listing.about) }
            }
        return PlaylistKinship.choose(judged, SHELF).map { PlaylistPick(it.playlist.service, it.playlist.id, it.playlist.name, it.playlist.image, it.artists, artists = it.artistKeys) }
    }

    /* ------------------------------------------------------------- meanings */

    /** Two rows a day, other ones than [yesterday]'s; what the listener's own playlists are called after comes up most. */
    private suspend fun meanings(
        taste: ListenerTaste,
        sources: List<Source>,
        yesterday: List<PlaylistMeaning>,
        random: Random,
    ): List<MeaningShelf> {
        val used = sources.flatMap { PlaylistMeaning.of(it.name) }.groupingBy { it }.eachCount()
        val order =
            MEANINGS.sortedByDescending { meaning ->
                val weight = (1.0 + (used[meaning] ?: 0).coerceAtMost(4)) * if (meaning in yesterday) 0.2 else 1.0
                random.nextDouble().pow(1 / weight)
            }
        val scenes = scenes(taste)
        val out = ArrayList<MeaningShelf>()
        for (meaning in order.take(MEANINGS_TRIED)) {
            if (out.size == MEANING_SHELVES) break
            val shown = out.flatMap { it.playlists }.mapTo(HashSet()) { it.key }
            val found = meaning(meaning, taste, scenes).filter { it.key !in shown }
            if (found.size >= SHELF_LEAST) out += MeaningShelf(meaning, found)
        }
        return out
    }

    /** What the listener's kinds of music are called, read off the playlists other people keep their artists in. */
    private suspend fun scenes(taste: ListenerTaste): List<String> {
        val around =
            each(taste.liked.take(SCENE_ARTISTS)) { artist ->
                picks.spotifyId(artist)?.let { SpotifyCatalog.playlistsAround(it) }?.map { it.name }
            }
        return PlaylistMeaning.sceneWords(around, taste.liked.map { it.name })
    }

    private suspend fun meaning(
        meaning: PlaylistMeaning,
        taste: ListenerTaste,
        scenes: List<String>,
    ): List<PlaylistPick> {
        val word = meaning.words.first()
        val persian = meaning.words.first { it.first() in '\u0600'..'\u06FF' }
        val beside = taste.groups.take(ASKED_BESIDE).mapNotNull { group -> taste.liked.firstOrNull { it.key in group.artists }?.name }
        // In the words of the listener's own scene: "persian sad", "ایرانی غمگین". The bare word finds what
        // the whole world is sad to, so it is asked only when the scene has no name.
        val queries = scenes.map { scene -> if (scene.first() in '\u0600'..'\u06FF') "$persian $scene" else "$scene $word" }.ifEmpty { listOf(word) } + beside.map { "$it $word" }
        val found = each(queries) { SpotifyCatalog.searchPlaylists(it, SEARCHED) }
        val toOpen =
            // From every search in turn: the plain word alone would fill the round with what everybody hears.
            (0 until SEARCHED).flatMap { rank -> found.mapNotNull { it.getOrNull(rank) } }
                .distinctBy { it.id }
                .filter { meaning in PlaylistMeaning.of(it.name, it.about) && !it.id.startsWith(ONE_ARTIST_LISTS) }
                .take(OPENED)
        val now = currentTimeMillisNow()
        val judged = each(toOpen) { listing -> picks.open(LinkService.SPOTIFY, listing.id, listing.name, listing.imageUrl)?.let { PickScoring.judge(taste, it, now) } }
        Logger.i(TAG, "$meaning as $queries: ${toOpen.size} read, ${judged.size} fit")
        return PickScoring.choose(judged, taste, SHELF).map { PlaylistPick(LinkService.SPOTIFY, it.playlist.id, it.playlist.name, it.playlist.image, PlaylistKinship.prominent(it.playlist.songs), it.newSongs, it.artistKeys) }
    }

    /* -------------------------------------------------------------- artists */

    private suspend fun radio(artist: LikedArtist): PlaylistPick? {
        val id = picks.spotifyId(artist)?.let { SpotifyCatalog.artistRadio(it) } ?: return null
        val start = SpotifyCatalog.playlistStart(id) ?: return null
        val others = PlaylistKinship.prominent(start.songs.map { SourceSong(it.title, it.artists) }, 6).filter { SimilarMix.key(it) != SimilarMix.key(artist.name) }
        return PlaylistPick(LinkService.SPOTIFY, id, start.name, start.imageUrl, others.take(4))
    }

    /** Spotify's "This Is <artist>", or else the best list somebody made of them. */
    private suspend fun bestOf(artist: LikedArtist): PlaylistPick? {
        val found = SpotifyCatalog.searchPlaylists("This Is ${artist.name}", BEST_OF_SEARCHED)
        val called = found.filter { names(it.name, artist.name) }
        val own = called.firstOrNull { it.id.startsWith(ONE_ARTIST_LISTS) }
        if (own != null) return PlaylistPick(LinkService.SPOTIFY, own.id, own.name, own.imageUrl)
        for (listing in called.take(BEST_OF_OPENED)) {
            val songs = SpotifyCatalog.playlistStart(listing.id)?.songs.orEmpty()
            val theirs = songs.count { song -> song.artists.any { SimilarMix.key(it) == SimilarMix.key(artist.name) || SimilarMix.skeleton(it) == SimilarMix.skeleton(artist.name) } }
            if (songs.size >= BEST_OF_SONGS && theirs >= songs.size * BEST_OF_THEIRS) return PlaylistPick(LinkService.SPOTIFY, listing.id, listing.name, listing.imageUrl)
        }
        return null
    }

    private fun names(
        title: String,
        artist: String,
    ) = " ${PlaylistMeaning.plain(title)} ".contains(" ${PlaylistMeaning.plain(artist)} ")

    /* -------------------------------------------------------------- helpers */

    private suspend fun <A, B : Any> each(
        all: List<A>,
        block: suspend (A) -> B?,
    ): List<B> {
        val limit = Semaphore(AT_ONCE)
        return coroutineScope { all.map { one -> async { limit.withPermit { quietly("a playlist") { block(one) } } } }.awaitAll() }.filterNotNull()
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

    private fun keep(how: (HomePlaylists) -> HomePlaylists) {
        val next = how(_state.value)
        _state.value = next
        files.write(FILE, HomePlaylists.serializer(), next)
    }

    private companion object {
        const val TAG = "PlaylistShelves"
        const val FILE = "home-playlists.json"
        const val DAY_MS = 86_400_000L

        /** Spotify's "This Is …": one artist each. */
        const val ONE_ARTIST_LISTS = "37i9dQZF1DZ06ev"
        const val AT_ONCE = 4
        const val STEP_MS = 25_000L
        const val SHELF = 12
        const val SHELF_LEAST = 5

        const val MORE_LIKE = 2
        const val TRIED = 5
        const val SOURCE_SONGS = 8
        const val SOURCE_ARTISTS = 3
        const val READ = 200
        const val LED_BY = 6
        const val SEARCHED = 20
        const val OPENED = 28

        const val MEANING_SHELVES = 2
        const val MEANINGS_TRIED = 4
        const val ASKED_BESIDE = 2
        const val SCENE_ARTISTS = 10
        val MEANINGS =
            listOf(
                PlaylistMeaning.WORKOUT, PlaylistMeaning.PARTY, PlaylistMeaning.CHILL, PlaylistMeaning.LOVE, PlaylistMeaning.SAD,
                PlaylistMeaning.DRIVE, PlaylistMeaning.FOCUS, PlaylistMeaning.SLEEP, PlaylistMeaning.OLD,
            )

        const val ARTISTS_DAYS = 7
        const val ARTISTS = 14
        const val BEST_OF_SEARCHED = 6
        const val BEST_OF_OPENED = 2
        const val BEST_OF_SONGS = 10
        const val BEST_OF_THEIRS = 0.7
    }
}
