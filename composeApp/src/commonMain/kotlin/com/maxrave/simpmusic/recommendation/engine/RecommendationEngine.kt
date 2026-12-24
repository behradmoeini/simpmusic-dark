package com.maxrave.simpmusic.recommendation.engine

import com.maxrave.simpmusic.compat.locked
import com.maxrave.simpmusic.compat.putIfMissing
import com.maxrave.simpmusic.extension.currentTimeMillisNow
import com.maxrave.simpmusic.extension.mondayOfEpochDay
import com.maxrave.simpmusic.extension.todayEpochDay
import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.recommendation.OwnRadioSource
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.repository.PlaylistRepository
import com.maxrave.domain.repository.SongRepository
import com.maxrave.domain.utils.toTrack
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.recommendation.DeezerArtist
import com.maxrave.simpmusic.recommendation.DeezerCatalog
import com.maxrave.simpmusic.recommendation.DeezerTrack
import com.maxrave.simpmusic.recommendation.DiscoverMix
import com.maxrave.simpmusic.recommendation.ListenBrainzCatalog
import com.maxrave.simpmusic.recommendation.NamedSong
import com.maxrave.simpmusic.recommendation.RecommenderFiles
import com.maxrave.simpmusic.recommendation.SimilarArtist
import com.maxrave.simpmusic.recommendation.SimilarMix
import com.maxrave.simpmusic.recommendation.SongMatch
import com.maxrave.simpmusic.recommendation.SpotifyCatalog
import com.maxrave.simpmusic.recommendation.SpotifySong
import com.maxrave.simpmusic.recommendation.YouTubeMatcher
import com.maxrave.simpmusic.recommendation.picks.LikedArtist
import com.maxrave.simpmusic.recommendation.picks.ListenerTaste
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlin.math.sqrt
import kotlin.random.Random

/** A taste group as Home shows it: a mix card named after its leading artists. */
@Serializable
data class TasteMix(
    /** Key of the group's leading artist; [RecommendationEngine.mix] takes it. */
    val key: String,
    val name: String,
    val others: List<String> = emptyList(),
    val picture: String? = null,
    val deezerId: Long = 0,
    /** Every artist key of the group. */
    val artists: List<String> = emptyList(),
)

/** A song or an artist the listener asked never to be recommended. */
@Serializable
data class HiddenItem(
    /** [SimilarMix.trackKey] for a song, [SimilarMix.key] of the name for an artist. */
    val key: String,
    /** What to call it in the list of hidden things. */
    val label: String,
    val artist: Boolean,
    val videoId: String? = null,
)

/** The hidden songs and artists, shaped for the checks the builds make. */
private class Hidden(
    items: List<HiddenItem>,
) {
    val artists: Set<String> = items.filter { it.artist }.map { it.key }.toSet()
    val songs: Set<String> = items.filter { !it.artist }.map { it.key }.toSet()
    val ids: Set<String> = items.mapNotNull { it.videoId }.toSet()

    fun covers(track: Track): Boolean =
        track.videoId in ids ||
            SimilarMix.trackKey(track.artists?.firstOrNull()?.name.orEmpty(), track.title) in songs ||
            track.artists.orEmpty().any { SimilarMix.key(it.name) in artists }
}

/** What Home shows of the recommender: one day's lists, built together. */
@Serializable
data class DailyLists(
    val day: Long = 0,
    val variant: Int = 0,
    val discover: List<Track> = emptyList(),
    val newArtists: List<Track> = emptyList(),
    val mixes: List<TasteMix> = emptyList(),
    /** Built with no taste to go on (the chart). Never kept: the next build may know the listener. */
    val coldStart: Boolean = false,
    /** The artists whose songs [discover] was built from, for the line under its title. */
    val because: List<String> = emptyList(),
)

/** An artist chosen on the first screen: taste to start from, before there is any history. */
@Serializable
data class PickedArtist(
    val name: String,
    val deezerId: Long = 0,
    val picture: String? = null,
)

/** One list a week, the same all week: [songs] are named here and found when they are played. */
@Serializable
data class WeeklyList(
    /** Monday of its week, as an epoch day. */
    val week: Long = 0,
    val songs: List<NamedSong> = emptyList(),
    val covers: List<String> = emptyList(),
)

/**
 * The I/O side of the own recommender (the method is in TasteEngine.kt): reads the play history,
 * grows the artist map from Deezer and ListenBrainz, picks songs, finds them on YouTube Music, and
 * remembers what it offered. It is also the player's radio ([OwnRadioSource]).
 *
 * YouTube is used for two things only: playing a song, and finding the song a catalogue named.
 * Its recommendations, radios and Home are not asked.
 */
class RecommendationEngine(
    private val songRepository: SongRepository,
    private val matcher: YouTubeMatcher,
    private val playlistRepository: PlaylistRepository,
    private val dataStoreManager: DataStoreManager,
) : OwnRadioSource {
    private val files = RecommenderFiles()
    private val network = Semaphore(PARALLEL)

    /** One radio batch or mix at a time. Home's build is not behind it: that one takes a while, and a tapped song does not wait. */
    private val lock = Mutex()
    private val dailyLock = Mutex()
    private var graph: ArtistGraph? = null
    private var served: List<Served>? = null
    @Volatile
    private var snapshot: Snapshot? = null
    private val topTracks = HashMap<String, List<DeezerTrack>>()
    private val radios = HashMap<String, RadioSession>()

    private class Snapshot(
        val taste: TasteProfile,
        /** Every song the listener is known to have played or liked, ready to queue. */
        val songs: Map<String, Track>,
        val facts: Map<String, SongFacts>,
        val plays: Map<String, List<Play>>,
        val builtAt: Long,
    )

    @Serializable
    private data class AccountLikes(
        val day: Long = 0,
        val tracks: List<Track> = emptyList(),
    )

    private class RadioSession(
        val emittedKeys: HashSet<String> = HashSet(),
        val emittedIds: HashSet<String> = HashSet(),
        val lastArtists: ArrayList<String> = ArrayList(),
        var batches: Int = 0,
        /** What this radio played, in order, to pick where Spotify's next radio starts from. */
        val played: ArrayList<Track> = ArrayList(),
        /** Spotify's songs not served yet, best first. */
        val spotifyPending: ArrayList<BlendedSong> = ArrayList(),
        /** Video ids Spotify's radios were started from. */
        val spotifySeeds: HashSet<String> = HashSet(),
    )

    @Serializable
    private data class SpotifyIdEntry(
        /** Null: Spotify has no such song. */
        val id: String? = null,
        val day: Long = 0,
    )

    @Serializable
    private data class SpotifyRadioEntry(
        val day: Long = 0,
        val songs: List<SpotifySong> = emptyList(),
    )

    @Serializable
    private data class SpotifyCache(
        val ids: Map<String, SpotifyIdEntry> = emptyMap(),
        val radios: Map<String, SpotifyRadioEntry> = emptyMap(),
    )

    private class Picked(
        val track: Track,
        val artistKey: String,
        val fresh: Boolean,
    )

    /* ---------------------------------------------------------- hidden */

    private val hiddenLock = Any()
    private var hiddenItems: List<HiddenItem>? = null

    /** Everything the listener asked not to be recommended, newest first. */
    fun hidden(): List<HiddenItem> =
        locked(hiddenLock) {
            hiddenItems ?: (read(HIDDEN_FILE, ListSerializer(HiddenItem.serializer())) ?: emptyList()).also { hiddenItems = it }
        }

    /** Never recommend this song again. It is also taken out of today's lists. */
    suspend fun hideSong(track: Track) =
        hide(HiddenItem(SimilarMix.trackKey(track.artists?.firstOrNull()?.name.orEmpty(), track.title), track.title, artist = false, videoId = track.videoId))

    /** The same for a song known only by its id and names (the one playing). */
    suspend fun hideSong(
        videoId: String,
        title: String,
        artist: String,
    ) = hide(HiddenItem(SimilarMix.trackKey(artist, title), title, artist = false, videoId = videoId.takeIf { it.isNotBlank() }))

    /**
     * Never recommend this artist again, alone or as a guest. Artists close to them on the map are
     * rated down too, the way artists the listener skips are: it is the clearest "not this" there is.
     */
    suspend fun hideArtist(name: String) {
        val key = SimilarMix.key(name)
        if (key.isNotEmpty()) hide(HiddenItem(key, name.trim(), artist = true))
    }

    suspend fun showAgain(item: HiddenItem) =
        withContext(Dispatchers.IO) {
            locked(hiddenLock) {
                val next = hidden().filterNot { it.key == item.key && it.artist == item.artist }
                hiddenItems = next
                write(HIDDEN_FILE, ListSerializer(HiddenItem.serializer()), next)
            }
        }

    private suspend fun hide(item: HiddenItem) =
        withContext(Dispatchers.IO) {
            locked(hiddenLock) {
                val next = listOf(item) + hidden().filterNot { it.key == item.key && it.artist == item.artist }
                hiddenItems = next
                write(HIDDEN_FILE, ListSerializer(HiddenItem.serializer()), next)
                // Today's lists are already built: take it out of them as well.
                (_daily.value ?: read(DAILY_FILE, DailyLists.serializer()))?.let { lists ->
                    val now = Hidden(next)
                    val left = lists.copy(discover = lists.discover.filterNot { now.covers(it) }, newArtists = lists.newArtists.filterNot { now.covers(it) })
                    _daily.value = left
                    write(DAILY_FILE, DailyLists.serializer(), left)
                }
            }
        }

    /** Whether [track] is hidden, for a list already on screen. */
    fun isHidden(track: Track): Boolean = Hidden(hidden()).covers(track)

    /* ------------------------------------------------------------ Home */

    private val _daily = MutableStateFlow<DailyLists?>(null)

    /** Home's lists, null until the first are read or built. Everything on Home reads this one build. */
    val daily: StateFlow<DailyLists?> = _daily

    /**
     * Makes sure [daily] is today's. The last lists kept are published first, so Home opens with
     * them while today's are made. [newVariant] makes another set for the same day.
     */
    suspend fun refreshDaily(newVariant: Boolean = false) =
        dailyLock.withLock {
            withContext(Dispatchers.IO) {
                val today = todayEpochDay()
                val last =
                    _daily.value ?: read(DAILY_FILE, DailyLists.serializer())?.let { saved ->
                        val hide = Hidden(hidden())
                        saved.copy(discover = saved.discover.filterNot { hide.covers(it) }, newArtists = saved.newArtists.filterNot { hide.covers(it) })
                    }
                if (last != null && _daily.value == null) _daily.value = last
                readWeekly()
                // The chart stands in until there is something to learn from; then it makes way at once.
                val stillCold = last?.coldStart == true && snapshot().taste.isEmpty
                if (!newVariant && last != null && last.day == today && last.discover.isNotEmpty() && (!last.coldStart || stillCold)) return@withContext
                val built = buildDaily(today, if (last?.day == today) last.variant + 1 else 0)
                // A day with no network must not pin empty shelves until tomorrow, nor take the last ones away.
                if (built.discover.isEmpty()) return@withContext
                _daily.value = built
                write(DAILY_FILE, DailyLists.serializer(), built)
            }
        }

    private suspend fun buildDaily(
        today: Long,
        variant: Int,
    ): DailyLists {
        val random = Random(today * 1_000 + variant)
        val snap = snapshot(force = true)
        if (snap.taste.isEmpty) {
            // No history yet: what is played most on Deezer today, until there is something to learn from.
            val chart = guarded("chart") { DeezerCatalog.chart() }.orEmpty()
            return DailyLists(day = today, variant = variant, discover = match(chart.map { it.wanted() }, emptySet(), COLD_START_SONGS).map { it.first }, coldStart = true)
        }
        val g = graph()
        val hide = Hidden(hidden())
        val records = Feedback.records(served(), snap.plays, today)
        val cooling = Feedback.cooling(served(), snap.plays.keys, today)
        // Spotify's radios of the listener's favourite songs first: they need nothing from the artist
        // map, which takes far longer to grow, so their shelves are on screen while it does.
        val spotify = spotifyShelves(snap, today, random, hide, records, cooling)
        val spotifyDiscover = spotify?.discover?.takeIf { it.size >= MIN_SPOTIFY_SHELF }
        if (spotifyDiscover != null) {
            _daily.value =
                DailyLists(
                    today,
                    variant,
                    spotifyDiscover,
                    spotify.newArtists.filter { t -> spotifyDiscover.none { it.videoId == t.videoId } },
                    _daily.value?.mixes.orEmpty(),
                    because = spotify.because,
                )
        }
        val dislikes = snap.taste.disliked() + hide.artists.associateWith { 1.0 }
        val liked = snap.taste.liked().filter { it.first !in hide.artists }.take(TASTE_ARTISTS)
        liked.forEach { (key, _) -> g.upsert(GraphNode(key, snap.taste.names[key] ?: key)) }
        // The listener's own artists get both sources; what the walk reaches after that, Deezer only.
        expand(g, liked.map { it.first }, today, listenBrainz = true, budget = TASTE_ARTISTS)
        var adjacency = g.adjacency()
        var scores = Walk.score(adjacency, liked.toMap(), dislikes)
        val frontier = scores.entries.sortedByDescending { it.value }.map { it.key }.filter { !g.isExpanded(it, today) }.take(FRONTIER)
        if (expand(g, frontier, today, listenBrainz = false, budget = FRONTIER) > 0) {
            adjacency = g.adjacency()
            scores = Walk.score(adjacency, liked.toMap(), dislikes)
        }
        saveGraph(g)

        val groups = Clusters.groups(liked, adjacency).let { all -> if (all.size <= MAX_GROUPS) all else all.take(MAX_GROUPS - 1) + TasteGroup(all.drop(MAX_GROUPS - 1).flatMap { it.artists }, all.drop(MAX_GROUPS - 1).sumOf { it.weight }) }
        val known = snap.taste.artist.keys
        val scenes = Scenes.of(adjacency)

        suspend fun shelf(newOnly: Boolean): List<Track> {
            val slots = Calibration.allocate(SHELF_ARTISTS, groups.map { it.weight })
            val chosen = ArrayList<ScoredArtist>()
            groups.forEachIndexed { index, group ->
                if (slots[index] == 0) return@forEachIndexed
                val restart = group.artists.associateWith { snap.taste.artist[it] ?: 0.0 }
                val groupScores = Walk.score(adjacency, restart, dislikes)
                val homeScene = Scenes.home(scenes, restart)
                val candidates =
                    groupScores
                        .filter { it.key !in chosen.map { c -> c.key } && it.value > 0 }
                        .mapNotNull { (key, value) ->
                            val familiar = key in known
                            if (newOnly && familiar) return@mapNotNull null
                            // An artist already played stays in, behind new ones; the listener's own
                            // favourites are what the shelf is built FROM, so they are left out.
                            if ((snap.taste.artist[key] ?: 0.0) > FAVOURITE || key in hide.artists) return@mapNotNull null
                            val sameScene = homeScene == null || scenes[key] == homeScene
                            ScoredArtist(
                                key,
                                value * (if (familiar) SimilarMix.KNOWN_ARTIST_PENALTY else 1.0) * (if (sameScene) 1.0 else OTHER_SCENE) * Feedback.chance(records[key], random),
                            )
                        }
                chosen += Selection.diverse(candidates, adjacency, slots[index])
            }
            val picked = pickFresh(g, chosen.sortedByDescending { it.score }, SONGS_PER_ARTIST, snap.taste.playedKeys + cooling + hide.songs, random, hide.artists)
            val matched =
                match(DiscoverMix.interleave(picked.groupBy { it.second }.values.map { it.toList() }).map { it.first.wanted() }, snap.songs.keys + hide.ids, SHELF_SONGS)
                    .filterNot { hide.covers(it.first) }
            remember(matched, today)
            return Sequencer.spread(matched, 2) { it.second }.map { it.first }
        }

        // The artist map makes the shelves only when Spotify could not.
        val discover = spotifyDiscover ?: shelf(newOnly = false)
        val newArtists =
            (spotify?.newArtists?.takeIf { it.size >= MIN_SPOTIFY_SHELF } ?: shelf(newOnly = true))
                .filter { t -> discover.none { it.videoId == t.videoId } }
        val mixes =
            groups.take(MAX_MIXES).mapNotNull { group ->
                // The card shows one artist and the mix opens with them, so it has to be one the
                // catalogue knows and the map can walk out from. A group with no such artist would
                // make a mix of one or two songs: it gets no card.
                val lead =
                    group.artists.firstOrNull { it !in hide.artists && g.node(it)?.deezerId != null && adjacency[it].orEmpty().size >= MIN_MIX_LINKS }
                        ?: return@mapNotNull null
                val node = g.node(lead)
                TasteMix(
                    key = lead,
                    name = snap.taste.names[lead] ?: node?.name ?: lead,
                    others = group.artists.filter { it != lead }.take(3).map { snap.taste.names[it] ?: it },
                    picture = node?.picture,
                    deezerId = node?.deezerId ?: 0,
                    artists = group.artists,
                )
                // Two spellings of one artist can lead two groups: one card.
            }.distinctBy { mix -> mix.deezerId.takeIf { it != 0L }?.toString() ?: mix.key }
        // Their radios are asked for now and kept, so a tapped mix opens at once.
        mixes.forEach { spotifyRadios(mixSeeds(it, snap, today), today) }
        Logger.i(TAG, "Daily: artists ${liked.size}, map ${g.size}, groups ${groups.size}, discover ${discover.size}, new artists ${newArtists.size}, from Spotify ${spotify != null}")
        return DailyLists(
            today,
            variant,
            discover,
            newArtists,
            mixes,
            because = if (spotifyDiscover != null) spotify.because else liked.take(BECAUSE).map { (key, _) -> snap.taste.names[key] ?: key },
        )
    }

    /**
     * The songs of a taste group's mix, in order. It opens with the artist on its card (up to three of
     * their songs), then new songs from around the group. Most are only named here: the player looks
     * them up as it goes, so the mix starts at once.
     */
    suspend fun mix(mix: TasteMix): List<NamedSong> =
        lock.withLock {
            withContext(Dispatchers.IO) {
                val snap = snapshot()
                spotifyMix(mix, snap)?.let { return@withContext it }
                val restart = mix.artists.ifEmpty { listOf(mix.key) }.associateWith { (snap.taste.artist[it] ?: 0.0).coerceAtLeast(0.05) } + (mix.key to 1.0)
                val built = build(restart, snap, RadioSession(), Random(todayEpochDay() + mix.key.hashCode()), freshArtists = 10, knownSongs = 12, allowHome = true)
                val (theirs, others) = built.partition { track -> track.artists.orEmpty().any { SimilarMix.key(it.name) == mix.key } }
                val opening =
                    theirs.ifEmpty {
                        // Nothing of theirs made the cut (all played lately): their best-known songs then.
                        match(topTracks(graph(), mix.key).map { it.wanted() }, emptySet(), MIX_OPENING).map { it.first }
                    }
                (opening.take(MIX_OPENING) + others + opening.drop(MIX_OPENING)).distinctBy { it.videoId }.map { it.named() }
            }
        }

    /** A mix's song was found and queued: it counts as offered, like the shelves' songs. */
    suspend fun offered(
        song: NamedSong,
        track: Track,
    ) = withContext(Dispatchers.IO) {
        if (song.track == null) remember(listOf(track to SimilarMix.key(song.artists.firstOrNull().orEmpty())), todayEpochDay(), queued = true)
    }

    private fun Track.named() = NamedSong(title, artists.orEmpty().map { it.name }, durationSeconds, track = this)

    /* ----------------------------------------------------------- radio */

    override suspend fun radio(
        seedVideoId: String,
        more: Boolean,
    ): List<Track>? =
        lock.withLock {
            withContext(Dispatchers.IO) {
                val seed = seedSong(seedVideoId) ?: return@withContext null
                val seedArtists = seed.artists.orEmpty().map { SimilarMix.key(it.name) to it.name }.filter { it.first.isNotEmpty() }
                if (seedArtists.isEmpty()) return@withContext null
                val snap = snapshot()
                val session = if (more) radios.getOrPut(seedVideoId) { RadioSession() } else RadioSession().also { radios[seedVideoId] = it }
                if (radios.size > MAX_RADIOS) radios.keys.filter { it != seedVideoId }.take(radios.size - MAX_RADIOS).forEach { radios.remove(it) }
                session.emittedIds += seedVideoId
                session.emittedKeys += SimilarMix.trackKey(seed.artists?.firstOrNull()?.name.orEmpty(), seed.title)
                if (session.played.none { it.videoId == seedVideoId }) session.played += seed

                spotifyRadioBatch(seed.videoId, snap, session)?.let { return@withContext it }

                val g = graph()
                seedArtists.forEach { (key, name) -> g.upsert(GraphNode(key, name)) }
                val today = todayEpochDay()
                // The seed's own artist gets both sources at once: its neighbourhood is the radio.
                expand(g, seedArtists.take(1).map { it.first }, today, listenBrainz = true, budget = 1)
                expand(g, seedArtists.drop(1).map { it.first }, today, listenBrainz = false, budget = 3)

                // Where the radio starts from: mostly the song's artist, a little of the listener's
                // taste where it is CLOSE to that artist (so a radio of a rap song is not pulled
                // towards the listener's pop), and, in later batches, where the radio has got to.
                val home = HashMap<String, Double>()
                seedArtists.forEachIndexed { index, (key, _) -> home[key] = if (index == 0) 1.0 else 0.4 }
                val near = Walk.personalizedPageRank(g.adjacency(), home)
                val restart = HashMap<String, Double>()
                val homeTotal = home.values.sum()
                home.forEach { (key, value) -> restart[key] = (if (more) SEED_SHARE_LATER else SEED_SHARE) * value / homeTotal }
                val taste = snap.taste.liked().mapNotNull { (key, value) -> near[key]?.let { key to value * it } }.filter { it.second > 0 }
                val tasteTotal = taste.sumOf { it.second }
                if (tasteTotal > 0) taste.forEach { (key, value) -> restart[key] = (restart[key] ?: 0.0) + TASTE_SHARE * value / tasteTotal }
                if (more && session.lastArtists.isNotEmpty()) {
                    val drift = session.lastArtists.takeLast(6)
                    drift.forEach { key -> restart[key] = (restart[key] ?: 0.0) + DRIFT_SHARE / drift.size }
                }
                build(restart, snap, session, Random(Random.nextLong()), freshArtists = RADIO_ARTISTS, knownSongs = RADIO_KNOWN, allowHome = true)
                    .takeIf { it.isNotEmpty() }
            }
        }

    /**
     * The song a radio starts from. A song that has never played is not in the database, but one that
     * was offered is known all the same: from Home's lists, or from having been found by name.
     */
    private suspend fun seedSong(videoId: String): Track? {
        songRepository.getSongById(videoId).first()?.let { return it.toTrack() }
        _daily.value?.let { it.discover + it.newArtists }?.firstOrNull { it.videoId == videoId }?.let { return it }
        matcher.known(videoId)?.let { return it }
        // A song tapped a moment ago may not be stored yet.
        kotlinx.coroutines.delay(1_500)
        return songRepository.getSongById(videoId).first()?.toTrack()
    }

    /**
     * Songs around [restart]: new ones by the artists the walk reaches, woven with songs from the
     * history by artists in the same neighbourhood, nearest first.
     */
    private suspend fun build(
        restart: Map<String, Double>,
        snap: Snapshot,
        session: RadioSession,
        random: Random,
        freshArtists: Int,
        knownSongs: Int,
        allowHome: Boolean,
    ): List<Track> {
        val today = todayEpochDay()
        val g = graph()
        restart.keys.forEach { key -> if (g.node(key) == null) g.upsert(GraphNode(key, snap.taste.names[key] ?: key)) }
        expand(g, restart.entries.sortedByDescending { it.value }.map { it.key }, today, listenBrainz = false, budget = 6)
        var adjacency = g.adjacency()
        val hide = Hidden(hidden())
        val dislikes = snap.taste.disliked() + hide.artists.associateWith { 1.0 }
        // A radio and a mix stay nearer their start than Home's shelves do.
        var scores = Walk.score(adjacency, restart, dislikes, follow = NEAR_FOLLOW)
        val frontier = scores.entries.sortedByDescending { it.value }.map { it.key }.filter { !g.isExpanded(it, today) }.take(RADIO_FRONTIER)
        if (expand(g, frontier, today, listenBrainz = false, budget = RADIO_FRONTIER) > 0) {
            adjacency = g.adjacency()
            scores = Walk.score(adjacency, restart, dislikes, follow = NEAR_FOLLOW)
        }
        saveGraph(g)

        val records = Feedback.records(served(), snap.plays, today)
        val cooling = Feedback.cooling(served(), snap.plays.keys, today)
        // Artists whose songs this radio played and the listener skipped in the last hours.
        val skippedNow =
            session.emittedIds
                .flatMap { id -> snap.plays[id].orEmpty().filter { it.ageDays < 0.25 && Taste.signal(it.listenedSec, it.durationSec) < 0 }.map { id } }
                .mapNotNull { snap.facts[it]?.artists?.firstOrNull()?.let { name -> SimilarMix.key(name) } }
                .toSet()
        val recentArtists = session.lastArtists.takeLast(8).toSet()
        // The scene the radio starts in (see Scenes): a Persian song's radio stays Persian. An
        // artist from another scene is not banned, only far behind.
        val scenes = Scenes.of(adjacency)
        val homeScene = Scenes.home(scenes, restart)

        fun sceneFactor(key: String) = if (homeScene == null || scenes[key] == homeScene) 1.0 else OTHER_SCENE
        val candidates =
            scores
                .filter { it.value > 0 && (allowHome || it.key !in restart) && it.key !in hide.artists }
                .map { (key, value) ->
                    var s = value * sceneFactor(key) * Feedback.chance(records[key], random)
                    if (key in skippedNow) s *= 0.15
                    if (key in recentArtists) s *= 0.5
                    ScoredArtist(key, s)
                }
        val chosen = Selection.diverse(candidates, adjacency, freshArtists)
        val exclude = snap.taste.playedKeys + cooling + session.emittedKeys + hide.songs
        val fresh =
            match(
                pickFresh(g, chosen, 2, exclude, random, hide.artists).let { picks -> DiscoverMix.interleave(picks.groupBy { it.second }.values.map { it.toList() }) }.map { it.first.wanted() },
                snap.songs.keys + session.emittedIds + hide.ids,
            ).filterNot { hide.covers(it.first) }

        // Songs the listener already loves, by artists the walk rates: weighted by both.
        val rated = scores.entries.sortedByDescending { it.value }.take(40).associate { it.key to it.value }
        val top = rated.values.maxOrNull() ?: 0.0
        val familiar =
            if (top <= 0) {
                emptyList()
            } else {
                val pool =
                    snap.taste.tracks.values
                        .filter { it.score > 0.3 && it.lastAgeDays > 0.5 && it.skips <= it.plays / 2 && it.videoId !in session.emittedIds }
                        .mapNotNull { t ->
                            val song = snap.songs[t.videoId] ?: return@mapNotNull null
                            val key = SimilarMix.key(snap.facts[t.videoId]?.artists?.firstOrNull().orEmpty())
                            val closeness = (rated[key] ?: return@mapNotNull null) / top
                            if (key in skippedNow || hide.covers(song)) return@mapNotNull null
                            Triple(song, key, closeness * sceneFactor(key) * kotlin.math.sqrt(t.score))
                        }
                DiscoverMix.weightedSample(pool, knownSongs, random) { it.third }.sortedByDescending { it.third }
            }

        remember(fresh, today, queued = true)
        val picked = Sequencer.weave(fresh.map { Picked(it.first, it.second, true) }, familiar.map { Picked(it.first, it.second, false) })
        val ordered = Sequencer.spread(picked.distinctBy { it.track.videoId }, 3) { it.artistKey }
        ordered.forEach {
            session.played += it.track
            session.emittedIds += it.track.videoId
            session.emittedKeys += SimilarMix.trackKey(it.track.artists?.firstOrNull()?.name.orEmpty(), it.track.title)
            session.lastArtists += it.artistKey
        }
        session.batches++
        Logger.i(TAG, "Radio batch ${session.batches}: ${fresh.size} new + ${familiar.size} known from ${chosen.size} artists, map ${g.size}")
        // Named in the log, so a report of "this radio played something odd" can be checked.
        Logger.i(TAG, "Radio songs: " + ordered.joinToString(" | ") { (if (it.fresh) "" else "*") + it.track.title + " - " + it.track.artists?.firstOrNull()?.name.orEmpty() }.take(1500))
        return ordered.map { it.track }
    }


    /* --------------------------------------------------------- Spotify */

    private val spotifyLock = Any()
    private var spotifyCache: SpotifyCache? = null

    /** Spotify's radios are asked from here; their songs are judged by the listener's own record. */
    private fun cache(): SpotifyCache = locked(spotifyLock) { spotifyCache ?: (read(SPOTIFY_FILE, SpotifyCache.serializer()) ?: SpotifyCache()).also { spotifyCache = it } }

    private fun saveSpotify(today: Long) =
        locked(spotifyLock) {
            val c = cache()
            val pruned =
                SpotifyCache(
                    ids = c.ids.filter { today - it.value.day <= ID_DAYS }.entries.sortedByDescending { it.value.day }.take(MAX_SPOTIFY_IDS).associate { it.key to it.value },
                    radios = c.radios.filter { today - it.value.day <= RADIO_DAYS }.entries.sortedByDescending { it.value.day }.take(MAX_SPOTIFY_RADIOS).associate { it.key to it.value },
                )
            spotifyCache = pruned
            write(SPOTIFY_FILE, SpotifyCache.serializer(), pruned)
        }

    /**
     * Spotify's radio of one of the listener's songs, cached for [RADIO_DAYS] days. Null when the song
     * is not on Spotify or Spotify could not be asked (a failure is not cached, so it is asked again).
     */
    private suspend fun spotifyRadioOf(
        track: Track,
        today: Long,
    ): List<SpotifySong>? {
        val artist = track.artists?.firstOrNull()?.name.orEmpty()
        if (track.title.isBlank() || com.maxrave.domain.data.player.DirectAudio.isDirect(track.videoId)) return null
        val known = cache().ids[track.videoId]?.takeIf { today - it.day <= ID_DAYS }
        val spotifyId =
            (
                if (known != null) {
                known.id
            } else {
                val found =
                    try {
                        withTimeout(REQUEST_TIMEOUT_MS) { SpotifyCatalog.findSong(artist, track.title, track.durationSeconds ?: 0) }
                    } catch (e: TimeoutCancellationException) {
                        Logger.w(TAG, "Spotify search took too long for ${track.title}")
                        return null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Logger.w(TAG, "Spotify search failed for ${track.title}: ${e.message}")
                        return null
                    }
                // Only the song itself: the radio of another song by the same artist is another radio.
                val id = found?.id
                locked(spotifyLock) { spotifyCache = cache().copy(ids = cache().ids + (track.videoId to SpotifyIdEntry(id, today))) }
                id
            }
            ) ?: return null
        cache().radios[spotifyId]?.takeIf { today - it.day <= RADIO_DAYS && it.songs.isNotEmpty() }?.let { return it.songs }
        val songs =
            try {
                withTimeoutOrNull(REQUEST_TIMEOUT_MS) { SpotifyCatalog.radio(spotifyId) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(TAG, "Spotify radio failed for ${track.title}: ${e.message}")
                null
            } ?: return null
        locked(spotifyLock) { spotifyCache = cache().copy(radios = cache().radios + (spotifyId to SpotifyRadioEntry(today, songs))) }
        return songs
    }

    /** Radios of several songs at once, as (weight, songs); the ones that fail are left out. */
    private suspend fun spotifyRadios(
        seeds: List<Pair<Track, Double>>,
        today: Long,
    ): List<Pair<Double, List<SpotifySong>>> =
        coroutineScope {
            seeds.map { (track, weight) -> async { spotifySemaphore.withPermit { spotifyRadioOf(track, today) }?.let { weight to it } } }.awaitAll().filterNotNull()
        }.also { saveSpotify(today) }

    private val spotifySemaphore = Semaphore(SPOTIFY_PARALLEL)

    /**
     * The listener's favourite songs, drawn by how much they like them (so each build starts from a
     * different handful), as (song, weight). [artists], when given, keeps only songs by those artists.
     */
    private fun favouriteSeeds(
        snap: Snapshot,
        random: Random,
        count: Int,
        artists: Set<String>? = null,
    ): List<Pair<Track, Double>> {
        val pool =
            snap.taste.tracks.values
                .filter { it.score > SEED_MIN_SCORE && it.skips <= it.plays / 2 }
                .mapNotNull { t ->
                    val song = snap.songs[t.videoId] ?: return@mapNotNull null
                    val key = SimilarMix.key(snap.facts[t.videoId]?.artists?.firstOrNull().orEmpty())
                    if (artists != null && key !in artists) return@mapNotNull null
                    Triple(song, key, t.score)
                }.sortedByDescending { it.third }
                .take(SEED_POOL)
        // One song per artist where possible, so one favourite artist does not supply every radio.
        val sampled = DiscoverMix.weightedSample(pool, pool.size, random) { it.third }
        val oneEach = sampled.distinctBy { it.second }.take(count)
        val rest = sampled.filter { it !in oneEach }.take(count - oneEach.size)
        return (oneEach + rest).map { it.first to it.third }
    }

    /** The listener's record for an artist, as a factor for Spotify's songs (0 removes them). */
    private fun artistFactor(
        snap: Snapshot,
        hide: Hidden,
        records: Map<String, ArtistRecord>,
        random: Random,
    ): (String) -> Double {
        val disliked = snap.taste.disliked()
        return { key ->
            when {
                key in hide.artists -> 0.0
                else -> {
                    val dislike = (disliked[key] ?: 0.0).coerceAtMost(1.0)
                    // Thompson sampling on what this artist's recommendations did before; softened, because
                    // Spotify's ranking is already the main evidence here.
                    (1.0 - DISLIKE_WEIGHT * dislike) * kotlin.math.sqrt(Feedback.chance(records[key], random))
                }
            }
        }
    }

    private class SpotifyShelves(
        val discover: List<Track>,
        val newArtists: List<Track>,
        val because: List<String>,
    )

    /** Spotify's songs for Home: "Like what you play" and "Same vibe, new artists", or null to fall back. */
    private suspend fun spotifyShelves(
        snap: Snapshot,
        today: Long,
        random: Random,
        hide: Hidden,
        records: Map<String, ArtistRecord>,
        cooling: Set<String>,
    ): SpotifyShelves? {
        val seeds = favouriteSeeds(snap, random, HOME_SEEDS).ifEmpty { pickedSeeds() }
        if (seeds.isEmpty()) return null
        val radios = spotifyRadios(seeds, today)
        if (radios.isEmpty()) return null
        val played = snap.taste.playedKeys
        val ranked =
            SpotifyBlend.rank(
                radios,
                exclude = { key, artist -> key in played || key in cooling || key in hide.songs || artist in hide.artists },
                artistFactor = artistFactor(snap, hide, records, random),
            )
        val known = snap.taste.artist.keys
        val discoverPicks = SpotifyBlend.capPerArtist(ranked, 2).take(SHELF_SONGS + SPARE)
        val taken = discoverPicks.map { it.trackKey }.toSet()
        val newPicks = SpotifyBlend.capPerArtist(ranked.filter { it.artistKey !in known && it.trackKey !in taken }, 1).take(SHELF_SONGS + SPARE)
        val exclude = snap.songs.keys + hide.ids
        val discover = match(discoverPicks.map { it.wanted() }, exclude, SHELF_SONGS).filterNot { hide.covers(it.first) }
        val newArtists = match(newPicks.map { it.wanted() }, exclude, SHELF_SONGS).filterNot { hide.covers(it.first) }
        remember(discover + newArtists, today)
        Logger.i(TAG, "Spotify shelves: ${radios.size} radios of ${seeds.size} favourites, ${ranked.size} candidates, discover ${discover.size}, new artists ${newArtists.size}")
        // What the shelves did not take is the week's list, when a new week has started.
        val offered = (discoverPicks + newPicks).map { it.trackKey }.toSet()
        saveWeekly(SpotifyBlend.capPerArtist(ranked.filter { it.trackKey !in offered }, 1).take(WEEKLY_SONGS), today)
        return SpotifyShelves(
            Sequencer.spread(discover, 2) { it.second }.map { it.first },
            Sequencer.spread(newArtists, 2) { it.second }.map { it.first },
            seeds.sortedByDescending { it.second }.mapNotNull { it.first.artists?.firstOrNull()?.name }.distinct().take(BECAUSE),
        )
    }

    /** The songs a mix's radios start from: the same all day, so the radios asked for in the morning serve the tap. */
    private suspend fun mixSeeds(
        mix: TasteMix,
        snap: Snapshot,
        today: Long,
    ): List<Pair<Track, Double>> {
        val group = mix.artists.ifEmpty { listOf(mix.key) }.toSet()
        return favouriteSeeds(snap, Random(today + mix.key.hashCode()), MIX_SEEDS, group).ifEmpty { pickedSeeds(group) }
    }

    /** Songs to start from by the artists chosen on the first screen: their best known, before any has been played. */
    private suspend fun pickedSeeds(artists: Set<String>? = null): List<Pair<Track, Double>> {
        val picks = picked().filter { artists == null || SimilarMix.key(it.name) in artists }
        val g = graph()
        return coroutineScope {
            picks.take(HOME_SEEDS).map { pick -> async { topTracks(g, SimilarMix.key(pick.name)).firstOrNull() } }.awaitAll()
        }.filterNotNull().map { song -> seedTrack(song.artist, song.title, song.seconds) to 1.0 }
    }

    /** A song known by name only, shaped as a track: Spotify is asked by name, so the id is just a key. */
    private fun seedTrack(
        artist: String,
        title: String,
        seconds: Int?,
    ) = Track(
        album = null,
        artists = listOf(com.maxrave.domain.data.model.searchResult.songs.Artist(id = null, name = artist)),
        duration = null,
        durationSeconds = seconds,
        isAvailable = true,
        isExplicit = false,
        likeStatus = null,
        thumbnails = null,
        title = title,
        videoId = PICK_PREFIX + SimilarMix.trackKey(artist, title),
        videoType = null,
        category = null,
        feedbackTokens = null,
        resultType = null,
    )

    /** A taste group's mix from Spotify's radios of the group's favourite songs, or null to fall back. */
    private suspend fun spotifyMix(
        mix: TasteMix,
        snap: Snapshot,
    ): List<NamedSong>? {
        val today = todayEpochDay()
        val random = Random(today + mix.key.hashCode())
        val radios = spotifyRadios(mixSeeds(mix, snap, today), today)
        if (radios.isEmpty()) return null
        val hide = Hidden(hidden())
        val recent = recentlyPlayedKeys(snap, RECENT_DAYS)
        val ranked =
            SpotifyBlend.rank(
                radios,
                exclude = { key, artist -> key in recent || key in hide.songs || artist in hide.artists },
                artistFactor = artistFactor(snap, hide, Feedback.records(served(), snap.plays, today), random),
            )
        val picks = SpotifyBlend.capPerArtist(ranked, 2).take(MIX_SONGS)
        if (picks.size < MIN_SPOTIFY_SHELF) return null
        // The mix opens with the artist on its card, as before: their songs the listener loves most.
        val opening =
            snap.taste.tracks.values
                .filter { SimilarMix.key(snap.facts[it.videoId]?.artists?.firstOrNull().orEmpty()) == mix.key && it.score > 0 }
                .sortedByDescending { it.score }
                .mapNotNull { snap.songs[it.videoId] }
                .filterNot { hide.covers(it) }
                .take(MIX_OPENING)
        Logger.i(TAG, "Spotify mix ${mix.name}: ${radios.size} radios, ${picks.size} songs")
        val opened = opening.map { SimilarMix.trackKey(it.artists?.firstOrNull()?.name.orEmpty(), it.title) }.toSet()
        return opening.map { it.named() } + Sequencer.spread(picks.filter { it.trackKey !in opened }, 2) { it.artistKey }.map { it.song.named() }
    }

    private val _weekly = MutableStateFlow<WeeklyList?>(null)

    /** This week's list of songs new to the listener; null until there is one. */
    val weekly: StateFlow<WeeklyList?> = _weekly

    private fun mondayOf(day: Long): Long = mondayOfEpochDay(day)

    private fun readWeekly(): WeeklyList? = _weekly.value ?: read(WEEKLY_FILE, WeeklyList.serializer())?.also { _weekly.value = it }

    private fun saveWeekly(
        songs: List<BlendedSong>,
        today: Long,
    ) {
        val week = mondayOf(today)
        if (readWeekly()?.week == week || songs.size < MIN_SPOTIFY_SHELF) return
        val list = WeeklyList(week, songs.map { it.song.named() })
        _weekly.value = list
        write(WEEKLY_FILE, WeeklyList.serializer(), list)
    }

    /* ----------------------------------------------------- first screen */

    private var pickedArtists: List<PickedArtist>? = null

    /** The artists chosen on the first screen. */
    fun picked(): List<PickedArtist> =
        locked(hiddenLock) {
            pickedArtists ?: (read(PICKED_FILE, ListSerializer(PickedArtist.serializer())) ?: emptyList()).also { pickedArtists = it }
        }

    /** Whether the listener has neither played, liked nor chosen anything yet. */
    suspend fun knowsNobody(): Boolean = withContext(Dispatchers.IO) { snapshot(force = true).taste.isEmpty }

    suspend fun pick(artists: List<PickedArtist>) {
        withContext(Dispatchers.IO) {
            locked(hiddenLock) {
                pickedArtists = artists
                write(PICKED_FILE, ListSerializer(PickedArtist.serializer()), artists)
            }
            val g = graph()
            artists.forEach { pick ->
                val key = SimilarMix.key(pick.name)
                if (key.isNotEmpty()) g.upsert(GraphNode(key, pick.name, deezerId = pick.deezerId.takeIf { it != 0L }, picture = pick.picture))
            }
            snapshot = null
        }
        refreshDaily(newVariant = true)
    }

    /** Track keys of songs played in the last [days] days. */
    private fun recentlyPlayedKeys(
        snap: Snapshot,
        days: Double,
    ): Set<String> =
        snap.plays
            .filter { (_, plays) -> plays.any { it.ageDays < days } }
            .keys
            .mapNotNull { id -> snap.facts[id]?.let { SimilarMix.trackKey(it.artists.firstOrNull().orEmpty(), it.title) } }
            .toSet()

    /**
     * The next batch of a radio from Spotify: the radio of the seed song first, then, when that is
     * used up, the radio of the latest song this radio played that the listener heard through. Null
     * when Spotify has nothing, and the artist-map radio takes over.
     */
    private suspend fun spotifyRadioBatch(
        seedVideoId: String,
        snap: Snapshot,
        session: RadioSession,
    ): List<Track>? {
        val today = todayEpochDay()
        val hide = Hidden(hidden())
        val skippedNow =
            session.played
                .filter { t -> snap.plays[t.videoId].orEmpty().any { it.ageDays < 0.25 && Taste.signal(it.listenedSec, it.durationSec) < 0 } }
                .mapNotNull { t -> t.artists?.firstOrNull()?.name?.let { SimilarMix.key(it) } }
                .toSet()
        if (session.spotifyPending.size < RADIO_BATCH) {
            val heard =
                session.played.asReversed().firstOrNull { t ->
                    t.videoId !in session.spotifySeeds &&
                        snap.plays[t.videoId].orEmpty().any { it.ageDays < 0.5 && Taste.signal(it.listenedSec, it.durationSec) >= 0.5 }
                }
            val next =
                if (session.spotifySeeds.isEmpty()) {
                    session.played.firstOrNull { it.videoId == seedVideoId }
                } else {
                    heard ?: session.played.asReversed().firstOrNull { it.videoId !in session.spotifySeeds }
                }
            if (next != null) {
                session.spotifySeeds += next.videoId
                val radio = spotifyRadioOf(next, today)
                saveSpotify(today)
                if (radio != null) {
                    val recent = recentlyPlayedKeys(snap, RECENT_DAYS)
                    val cooling = Feedback.cooling(served(), snap.plays.keys, today)
                    val pending = session.spotifyPending.map { it.trackKey }.toSet()
                    val base = artistFactor(snap, hide, Feedback.records(served(), snap.plays, today), Random(Random.nextLong()))
                    session.spotifyPending +=
                        SpotifyBlend.rank(
                            listOf(1.0 to radio),
                            exclude = { key, artist ->
                                key in session.emittedKeys || key in pending || key in recent || key in cooling || key in hide.songs || artist in hide.artists
                            },
                            artistFactor = { key -> base(key) * (if (key in skippedNow) 0.15 else 1.0) },
                        )
                }
            }
        }
        if (session.spotifyPending.isEmpty()) return null
        // Artists skipped in this radio in the last hours go to the back.
        session.spotifyPending.sortWith(compareBy { if (it.artistKey in skippedNow) 1 else 0 })
        val take = session.spotifyPending.take(RADIO_BATCH + 4)
        session.spotifyPending.removeAll(take.toSet())
        val matched = match(take.map { it.wanted() }, session.emittedIds + hide.ids, RADIO_BATCH).filterNot { hide.covers(it.first) }
        if (matched.isEmpty()) return null
        remember(matched.filter { it.first.videoId !in snap.songs }, today, queued = true)
        val ordered = Sequencer.spread(matched, 2) { it.second }
        ordered.forEach { (track, artistKey) ->
            session.played += track
            session.emittedIds += track.videoId
            session.emittedKeys += SimilarMix.trackKey(track.artists?.firstOrNull()?.name.orEmpty(), track.title)
            session.lastArtists += artistKey
        }
        session.batches++
        Logger.i(TAG, "Radio batch ${session.batches} from Spotify: ${ordered.size} songs, ${session.spotifyPending.size} waiting")
        Logger.i(TAG, "Radio songs: " + ordered.joinToString(" | ") { it.first.title + " - " + it.first.artists?.firstOrNull()?.name.orEmpty() }.take(1500))
        return ordered.map { it.first }
    }

    /* ------------------------------------------------------- song picking */

    /** Up to [perArtist] of each artist's top songs that are not in [exclude], as (song, artist key). */
    private suspend fun pickFresh(
        g: ArtistGraph,
        artists: List<ScoredArtist>,
        perArtist: Int,
        exclude: Set<String>,
        random: Random,
        hiddenArtists: Set<String> = emptySet(),
    ): List<Pair<DeezerTrack, String>> =
        coroutineScope {
            artists
                .map { artist ->
                    async {
                        val top =
                            topTracks(g, artist.key)
                                .distinctBy { SimilarMix.trackKey(it.artist, it.title) }
                                .filter { SimilarMix.trackKey(it.artist, it.title) !in exclude && SimilarMix.key(it.artist) !in hiddenArtists }
                        DiscoverMix.pickSongs(top, perArtist, random).map { it to artist.key }
                    }
                }.awaitAll()
                .flatten()
        }

    private suspend fun topTracks(
        g: ArtistGraph,
        key: String,
    ): List<DeezerTrack> {
        locked(topTracks) { topTracks[key] }?.let { return it }
        val node = g.node(key) ?: return emptyList()
        val tracks =
            network.withPermit {
                guarded("top of ${node.name}") {
                    val id = node.deezerId ?: DeezerCatalog.artistId(node.name) ?: return@guarded emptyList()
                    DeezerCatalog.topTracks(id, TOP_PER_ARTIST)
                }
            } ?: return emptyList()
        locked(topTracks) { topTracks[key] = tracks }
        return tracks
    }

    /** A song to find, and the key of the artist it was picked for. */
    private class Wanted(
        val song: NamedSong,
        val artistKey: String,
    )

    private fun DeezerTrack.wanted() = Wanted(NamedSong(title, listOf(artist), seconds), SimilarMix.key(artist))

    private fun SpotifySong.named() = NamedSong(title, artists, (durationMs / 1000).toInt().takeIf { it > 0 })

    private fun BlendedSong.wanted() = Wanted(song.named(), artistKey)

    /**
     * Finds the songs on YouTube Music, in order, until [enough] are found; (track, key of the artist
     * it was picked for). Stops when YouTube refuses to be searched: asking for the rest would only
     * make it refuse for longer.
     */
    private suspend fun match(
        songs: List<Wanted>,
        excludeIds: Set<String>,
        enough: Int = Int.MAX_VALUE,
    ): List<Pair<Track, String>> {
        val found = LinkedHashMap<String, Pair<Track, String>>()
        for (some in songs.chunked(PARALLEL)) {
            val answers = coroutineScope { some.map { wanted -> async { wanted to matcher.find(wanted.song) } }.awaitAll() }
            for ((wanted, answer) in answers) {
                val track = (answer as? SongMatch.Found)?.track ?: continue
                if (track.videoId !in excludeIds && found.size < enough) found.getOrPut(track.videoId) { track to wanted.artistKey }
            }
            if (found.size >= enough) break
            if (answers.any { (_, answer) -> answer is SongMatch.Unavailable }) {
                Logger.w(TAG, "YouTube Music cannot be searched now: ${found.size} of ${songs.size} songs found")
                break
            }
        }
        return found.values.toList()
    }

    /**
     * The listener as whole playlists are judged by, or null while nothing is known of them. The artist map
     * is grown first where it lacks their artists, which on a new device takes some seconds.
     */
    suspend fun listenerTaste(): ListenerTaste? =
        withContext(Dispatchers.IO) {
            val snap = snapshot()
            if (snap.taste.isEmpty) return@withContext null
            val today = todayEpochDay()
            val g = graph()
            val hide = Hidden(hidden())
            val best = snap.taste.liked().filter { it.first !in hide.artists }.take(TASTE_ARTISTS)
            best.forEach { (key, _) -> g.upsert(GraphNode(key, snap.taste.names[key] ?: key)) }
            var read = expand(g, best.map { it.first }, today, listenBrainz = false, budget = TASTE_ARTISTS)
            // Those around them too: a playlist is judged by every artist in it, and most of them are one step further.
            val around = Walk.score(g.adjacency(), best.associate { (key, liking) -> g.canonical(key) to liking }, emptyMap())
            read += expand(g, around.entries.sortedByDescending { it.value }.take(TASTE_RING).map { it.key }, today, listenBrainz = false, budget = TASTE_RING)
            if (read > 0) saveGraph(g)
            val bySong =
                snap.facts.values
                    .filter { it.title.isNotBlank() }
                    .groupBy { SimilarMix.key(it.artists.firstOrNull().orEmpty()) }
                    .mapValues { (_, songs) -> songs.maxBy { snap.taste.tracks[it.videoId]?.score ?: if (it.liked) 0.5 else 0.0 } }
            // Two spellings of one artist are one artist.
            val liked =
                best.groupBy { g.canonical(it.first) }.map { (key, spellings) ->
                    val song = spellings.firstNotNullOfOrNull { bySong[it.first] }
                    LikedArtist(
                        key = key,
                        name = snap.taste.names[spellings.first().first] ?: g.node(key)?.name ?: key,
                        weight = spellings.maxOf { it.second },
                        song = song?.title,
                        songSeconds = song?.let { snap.songs[it.videoId]?.durationSeconds },
                        deezerId = g.node(key)?.deezerId,
                    )
                }
            ListenerTaste.of(
                liked = liked,
                adjacency = g.adjacency(),
                refused = (snap.taste.disliked().keys + hide.artists).map { g.canonical(it) }.toSet() - liked.map { it.key }.toSet(),
                playedKeys = snap.taste.playedKeys + hide.songs,
                titles = snap.facts.values.filter { it.title.isNotBlank() }.map { it.title + " " + it.artists.firstOrNull().orEmpty() },
                canonical = { g.canonical(it) },
            )
        }

    /**
     * A list of songs (their artists and titles) as if it were a listener: whom it holds most of, and through the
     * artist map who is near them. What "More like <playlist>" judges other playlists by. Null when it names nobody.
     */
    suspend fun tasteOf(songs: List<Pair<List<String>, String>>): ListenerTaste? =
        withContext(Dispatchers.IO) {
            val today = todayEpochDay()
            val g = graph()
            val count = HashMap<String, Double>()
            val names = HashMap<String, String>()
            val song = HashMap<String, String>()
            for ((artists, title) in songs) {
                artists.forEachIndexed { index, name ->
                    val key = SimilarMix.key(name)
                    if (key.isEmpty()) return@forEachIndexed
                    count[key] = (count[key] ?: 0.0) + if (index == 0) 1.0 else 0.3
                    names.putIfMissing(key, name)
                    if (index == 0) song.putIfMissing(key, title)
                }
            }
            val best = count.entries.sortedByDescending { it.value }.take(TASTE_ARTISTS)
            if (best.isEmpty()) return@withContext null
            best.forEach { (key, _) -> g.upsert(GraphNode(key, names.getValue(key))) }
            var read = expand(g, best.map { it.key }, today, listenBrainz = false, budget = TASTE_ARTISTS)
            val around = Walk.score(g.adjacency(), best.associate { g.canonical(it.key) to it.value }, emptyMap())
            read += expand(g, around.entries.sortedByDescending { it.value }.take(LIST_RING).map { it.key }, today, listenBrainz = false, budget = LIST_RING)
            if (read > 0) saveGraph(g)
            val most = best.first().value
            ListenerTaste.of(
                liked =
                    best.groupBy { g.canonical(it.key) }.map { (key, spellings) ->
                        val first = spellings.first().key
                        LikedArtist(key, names.getValue(first), sqrt(spellings.sumOf { it.value } / most).coerceAtMost(1.0), song = song[first], deezerId = g.node(key)?.deezerId)
                    },
                adjacency = g.adjacency(),
                refused = emptySet(),
                playedKeys = emptySet(),
                titles = songs.map { (artists, title) -> title + " " + artists.firstOrNull().orEmpty() },
                canonical = { g.canonical(it) },
            )
        }

    /* ------------------------------------------------------------ the map */

    /**
     * Fetches the links of up to [budget] of [keys] that lack them. Returns how many were fetched.
     * Requests run side by side; the map itself is only touched here, one result at a time.
     */
    private suspend fun expand(
        g: ArtistGraph,
        keys: List<String>,
        today: Long,
        listenBrainz: Boolean,
        budget: Int,
    ): Int {
        val wanted = keys.distinct().filter { g.node(it) != null && (!g.isExpanded(it, today) || (listenBrainz && !g.hasListenBrainz(it, today))) }.take(budget)
        if (wanted.isEmpty()) return 0
        // Deezer, side by side. A null answer is a failed request and is asked again next time; an
        // artist Deezer does not list comes back as (null, nothing) and counts as asked.
        val deezer: Map<String, Pair<DeezerArtist?, List<DeezerArtist>>?> =
            coroutineScope {
                wanted
                    .filter { !g.isExpanded(it, today) }
                    .map { key ->
                        val node = g.node(key)!!
                        async {
                            key to
                                network.withPermit {
                                    guarded<Pair<DeezerArtist?, List<DeezerArtist>>>("related of ${node.name}") {
                                        val artist = node.deezerId?.let { DeezerArtist(it, node.name, node.picture) } ?: DeezerCatalog.artist(node.name)
                                        if (artist == null) null to emptyList() else artist to DeezerCatalog.relatedAll(artist.id)
                                    }
                                }
                        }
                    }.awaitAll()
                    .toMap()
            }
        // ListenBrainz, one after another: MusicBrainz, which turns a name into the id it needs,
        // allows one request a second. Capped per build; the rest are picked up by later builds.
        val similar = HashMap<String, Pair<String?, List<SimilarArtist>>?>()
        if (listenBrainz) {
            for (key in wanted.filter { !g.hasListenBrainz(it, today) }.take(LISTENBRAINZ_PER_BUILD)) {
                val node = g.node(key) ?: continue
                similar[key] =
                    guarded<Pair<String?, List<SimilarArtist>>>("similar to ${node.name}") {
                        val mbid = node.mbid ?: ListenBrainzCatalog.mbid(node.name)
                        if (mbid == null) null to emptyList() else mbid to ListenBrainzCatalog.similar(mbid).take(ArtistGraph.MAX_EDGES)
                    }
            }
        }
        // First the spellings: an artist the history writes one way and Deezer another is one artist.
        for (key in wanted) deezer[key]?.first?.let { g.alias(SimilarMix.key(it.name), key) }
        var fetched = 0
        for (key in wanted) {
            val node = g.node(key) ?: continue
            val d = deezer[key]
            val l = similar[key]
            if (d == null && l == null) continue
            d?.first?.let { g.upsert(node.copy(deezerId = it.id, picture = it.picture)) }
            l?.first?.let { g.upsert(node.copy(mbid = it)) }
            val deezerLinks =
                d?.second?.mapIndexedNotNull { index, related ->
                    val k = SimilarMix.key(related.name).takeIf { it.isNotEmpty() }?.let { g.canonical(it) } ?: return@mapIndexedNotNull null
                    g.upsert(GraphNode(k, related.name, deezerId = related.id, picture = related.picture))
                    k to ArtistGraph.deezerStrength(index)
                }
            val best = l?.second?.maxOfOrNull { it.score } ?: 0.0
            val similarLinks =
                l?.second?.mapNotNull { other ->
                    val k = SimilarMix.key(other.name).takeIf { it.isNotEmpty() }?.let { g.canonical(it) } ?: return@mapNotNull null
                    g.upsert(GraphNode(k, other.name, mbid = other.mbid))
                    k to ArtistGraph.listenBrainzStrength(other.score, best)
                }
            g.setLinks(key, deezer = deezerLinks, listenBrainz = similarLinks, today = today)
            fetched++
        }
        return fetched
    }

    private fun graph(): ArtistGraph = locked(this) { graph ?: ArtistGraph(read(GRAPH_FILE, ArtistGraphData.serializer()) ?: ArtistGraphData()).also { graph = it } }

    private fun saveGraph(g: ArtistGraph) {
        locked(this) {
            g.prune()
            write(GRAPH_FILE, ArtistGraphData.serializer(), g.snapshot())
        }
    }

    /* ------------------------------------------------------- history, log */

    private suspend fun snapshot(force: Boolean = false): Snapshot {
        snapshot?.takeIf { !force && currentTimeMillisNow() - it.builtAt < SNAPSHOT_MS }?.let { return it }
        val history = songRepository.getPlayHistory(HISTORY_DAYS)
        val liked = songRepository.getLikedSongs().first()
        val ids = (history.map { it.videoId } + liked.map { it.videoId }).distinct()
        val local = HashMap<String, SongEntity>()
        // SQLite takes at most 999 values in one IN list.
        for (chunk in ids.chunked(400)) songRepository.getSongsByListVideoId(chunk).first().forEach { local[it.videoId] = it }
        liked.forEach { local[it.videoId] = it }
        val songs = HashMap<String, Track>()
        val facts = HashMap<String, SongFacts>()
        for (song in local.values) {
            songs[song.videoId] = song.toTrack()
            facts[song.videoId] = SongFacts(song.videoId, song.title, song.artistName.orEmpty(), song.liked)
        }
        // The account's liked songs are the listener's own statement of taste, and the only one a
        // device with little history of its own has (a TV signed in an hour ago). Not YouTube's
        // suggestions: the list of what this person pressed Like on.
        for (track in accountLikes()) {
            if (track.videoId in facts) continue
            songs[track.videoId] = track
            facts[track.videoId] = SongFacts(track.videoId, track.title, track.artists.orEmpty().map { it.name }, liked = true)
        }
        // The artists chosen on the first screen count as liked, with no song of theirs in the history.
        picked().forEach { pick ->
            val id = PICK_PREFIX + SimilarMix.key(pick.name)
            facts[id] = SongFacts(id, "", listOf(pick.name), liked = true)
        }
        var plays = history.map { Play(it.videoId, it.ageDays, it.listenedSecond, it.durationSecond) }
        // The account's listening history stands in while this device has little of its own (a
        // TV signed in an hour ago knows nothing; the account knows months). Each row counts as a
        // song heard through, the list's order as its age. A device with a real history of its own
        // has these plays already and with better detail, so it is left alone there.
        if (plays.size < THIN_HISTORY) {
            val account = accountHistory()
            account.forEachIndexed { index, track ->
                if (track.videoId !in facts) {
                    songs[track.videoId] = track
                    facts[track.videoId] = SongFacts(track.videoId, track.title, track.artists.orEmpty().map { it.name })
                }
            }
            plays = plays + account.mapIndexed { index, track -> Play(track.videoId, index * ACCOUNT_HISTORY_DAYS / account.size.coerceAtLeast(1), 200, 200) }
        }
        return Snapshot(Taste.build(plays, facts), songs, facts, plays.groupBy { it.videoId }, currentTimeMillisNow()).also { snapshot = it }
    }

    /** The signed-in account's liked songs, read once a day; nothing when signed out. */
    private suspend fun accountLikes(): List<Track> =
        accountList(LIKES_FILE, "likes") { playlistRepository.getFullPlaylistData("LM", "").lastOrNull()?.data?.tracks }

    /** The signed-in account's listening history, most recent first, read once a day. */
    private suspend fun accountHistory(): List<Track> = accountList(HISTORY_FILE, "history") { songRepository.getAccountHistory() }

    private suspend fun accountList(
        file: String,
        what: String,
        fetch: suspend () -> List<Track>?,
    ): List<Track> {
        if (dataStoreManager.cookie.first().isBlank()) return emptyList()
        val today = todayEpochDay()
        val cached = read(file, AccountLikes.serializer())
        if (cached != null && cached.day == today) return cached.tracks
        val fetched =
            try {
                withTimeoutOrNull(LIKES_TIMEOUT_MS) { fetch() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(TAG, "Account $what failed: ${e.message}")
                null
            }
        Logger.i(TAG, "Account $what: ${fetched?.size ?: "no answer"}")
        // An empty answer is not kept: the account may simply not have been read properly.
        if (fetched.isNullOrEmpty()) return cached?.tracks.orEmpty()
        write(file, AccountLikes.serializer(), AccountLikes(today, fetched))
        return fetched
    }

    private val servedLock = Any()

    private fun served(): List<Served> = locked(servedLock) { served ?: (read(SERVED_FILE, ListSerializer(Served.serializer())) ?: emptyList()).also { served = it } }

    private fun remember(
        offered: List<Pair<Track, String>>,
        today: Long,
        queued: Boolean = false,
    ) {
        if (offered.isEmpty()) return
        val added = offered.map { (track, artistKey) -> Served(track.videoId, artistKey, today, SimilarMix.trackKey(track.artists?.firstOrNull()?.name.orEmpty(), track.title), queued) }
        locked(servedLock) {
            val log = Feedback.append(served(), added)
            served = log
            write(SERVED_FILE, ListSerializer(Served.serializer()), log)
        }
    }

    /* -------------------------------------------------------------- files */

    private fun <T> read(
        name: String,
        serializer: kotlinx.serialization.KSerializer<T>,
    ): T? = files.read(name, serializer)

    private fun <T> write(
        name: String,
        serializer: kotlinx.serialization.KSerializer<T>,
        value: T,
    ) = files.write(name, serializer, value)

    /** One slow or failing request costs its own result, not the whole list. */
    private suspend fun <T> guarded(
        what: String,
        block: suspend () -> T,
    ): T? =
        try {
            withTimeoutOrNull(REQUEST_TIMEOUT_MS) { block() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(TAG, "Failed: $what: ${e.message}")
            null
        }

    private companion object {
        const val TAG = "Recommender"
        const val GRAPH_FILE = "artist-map.json"
        const val SERVED_FILE = "offered.json"
        const val DAILY_FILE = "daily.json"
        const val HIDDEN_FILE = "hidden.json"
        const val PICKED_FILE = "picked-artists.json"
        const val WEEKLY_FILE = "weekly.json"
        const val PICK_PREFIX = "pick:"
        const val WEEKLY_SONGS = 30
        const val BECAUSE = 3
        const val LIKES_FILE = "account-likes.json"
        const val HISTORY_FILE = "account-history.json"
        const val SPOTIFY_FILE = "spotify.json"
        const val ID_DAYS = 60L
        const val RADIO_DAYS = 7L
        const val MAX_SPOTIFY_IDS = 3_000
        const val MAX_SPOTIFY_RADIOS = 300
        const val SPOTIFY_PARALLEL = 3
        const val SEED_MIN_SCORE = 0.2
        const val SEED_POOL = 60
        const val HOME_SEEDS = 8
        const val MIX_SEEDS = 4
        const val MIX_SONGS = 30
        const val MIN_SPOTIFY_SHELF = 8
        const val SPARE = 8
        const val RADIO_BATCH = 12
        const val RECENT_DAYS = 1.0
        const val DISLIKE_WEIGHT = 0.7
        const val THIN_HISTORY = 150
        const val ACCOUNT_HISTORY_DAYS = 45.0
        const val LIKES_TIMEOUT_MS = 30_000L
        const val HISTORY_DAYS = 730
        const val SNAPSHOT_MS = 120_000L
        const val TASTE_ARTISTS = 30
        const val TASTE_RING = 110
        const val LIST_RING = 40
        const val FRONTIER = 24
        const val MAX_GROUPS = 5
        const val MAX_MIXES = 6
        const val SHELF_ARTISTS = 16
        const val SONGS_PER_ARTIST = 2
        const val SHELF_SONGS = 24
        const val COLD_START_SONGS = 20
        const val TOP_PER_ARTIST = 12
        const val FAVOURITE = 0.35
        const val RADIO_ARTISTS = 9
        const val RADIO_KNOWN = 7
        const val RADIO_FRONTIER = 8
        const val SEED_SHARE = 0.7
        const val SEED_SHARE_LATER = 0.45
        const val TASTE_SHARE = 0.3
        const val DRIFT_SHARE = 0.25
        const val MAX_RADIOS = 12
        const val LISTENBRAINZ_PER_BUILD = 10
        const val OTHER_SCENE = 0.15
        const val NEAR_FOLLOW = 0.55
        const val MIN_MIX_LINKS = 3
        const val MIX_OPENING = 3
        const val PARALLEL = 4
        const val REQUEST_TIMEOUT_MS = 15_000L
    }
}
