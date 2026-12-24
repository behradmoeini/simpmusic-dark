package com.maxrave.simpmusic.recommendation

import com.maxrave.domain.data.entities.ArtistEntity
import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.entities.analytics.PlaybackEventEntity
import com.maxrave.domain.extension.now
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.repository.AlbumRepository
import com.maxrave.domain.repository.AnalyticsRepository
import com.maxrave.domain.repository.ArtistRepository
import com.maxrave.domain.repository.LocalPlaylistRepository
import com.maxrave.domain.repository.SearchRepository
import com.maxrave.domain.repository.SongRepository
import com.maxrave.domain.utils.Resource
import com.maxrave.domain.utils.toTrack
import com.maxrave.simpmusic.library.link.LinkService
import com.maxrave.simpmusic.podcast.OpenPodcastHistory
import com.maxrave.simpmusic.podcast.OpenPodcastShow
import com.maxrave.simpmusic.recommendation.picks.PlaylistVisits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toInstant
import java.util.concurrent.ConcurrentHashMap

/** One tile of Home's "Jump back in" grid. */
sealed interface JumpTile {
    val title: String
    val picture: String?

    data class LikedSongs(
        override val title: String = "",
        override val picture: String? = null,
    ) : JumpTile

    data class Playlist(
        val id: Long,
        override val title: String,
        override val picture: String?,
    ) : JumpTile

    data class Album(
        val browseId: String,
        override val title: String,
        override val picture: String?,
    ) : JumpTile

    data class Artist(
        /** Null while only the name is known; the page is looked up when it is opened. */
        val channelId: String?,
        override val title: String,
        override val picture: String?,
    ) : JumpTile

    /** A playlist of another service, not in the library. */
    data class Linked(
        val service: LinkService,
        val id: String,
        override val title: String,
        override val picture: String?,
    ) : JumpTile

    data class Podcast(
        val show: OpenPodcastShow,
        override val title: String = show.title,
        override val picture: String? = show.imageUrl,
    ) : JumpTile
}

data class FavouriteArtist(
    /** Null while only the name is known, see [HomeHistoryLoader.artistPage]. */
    val channelId: String?,
    val name: String,
    val picture: String?,
)

/** What Home shows straight from the play history. All of it is on the device, so it is there offline too. */
data class HomeHistory(
    val tiles: List<JumpTile> = emptyList(),
    /** What was opened or played last besides the [tiles], for the "Jump back in" row. */
    val jumpBack: List<JumpTile> = emptyList(),
    val recent: List<Track> = emptyList(),
    val onRepeat: List<Track> = emptyList(),
    val artists: List<FavouriteArtist> = emptyList(),
)

class HomeHistoryLoader(
    private val analytics: AnalyticsRepository,
    private val songs: SongRepository,
    private val albums: AlbumRepository,
    private val artists: ArtistRepository,
    private val playlists: LocalPlaylistRepository,
    private val search: SearchRepository,
    private val visits: PlaylistVisits,
    dataStore: DataStoreManager,
) {
    private val podcasts = OpenPodcastHistory(dataStore)

    /** Pictures of artists known by name alone; null for one Deezer does not list. */
    private val pictures = ConcurrentHashMap<String, String>()

    suspend fun load(): HomeHistory {
        val events = analytics.getPlaybackEventsByOffset(0, EVENTS).firstOrNull().orEmpty()
        val recentIds = events.map { it.videoId }.filter { it.isNotBlank() }.distinct()
        val known = songsOf(recentIds)
        val recent = recentIds.mapNotNull { known[it] }

        val repeated =
            analytics
                .queryTopPlayedSongsLastXDays(REPEAT_DAYS)
                .firstOrNull()
                .orEmpty()
                .filter { it.playCount >= REPEAT_PLAYS }
                .map { it.videoId }
                .take(ROW)
        val repeatedSongs = songsOf(repeated)

        val favourites =
            mostPlayed().filter { it.name.isNotBlank() }.map {
                FavouriteArtist(it.id, it.name, it.saved?.thumbnails ?: pictures[nameKey(it.name)]?.ifEmpty { null } ?: it.cover)
            }

        val tiles = tiles(events.mapNotNull { it.albumBrowseId }.distinct(), favourites)
        return HomeHistory(
            tiles = tiles,
            jumpBack = jumpBack(events, known, favourites, tiles),
            recent = recent.take(ROW).map { it.toTrack() },
            onRepeat = repeated.mapNotNull { repeatedSongs[it]?.toTrack() },
            artists = favourites,
        )
    }

    /**
     * Completes the most played artists: one known only by its id is saved with its name and picture (without this,
     * somebody who never opens artist pages has no favourites), one known only by name gets Deezer's picture.
     * YouTube is not searched for them. True when anything was added.
     */
    suspend fun completeArtists(): Boolean {
        var added = false
        for (played in mostPlayed().filter { it.saved == null }) {
            val key = nameKey(played.name)
            if (played.id != null) {
                val page = (artists.getArtistData(played.id).lastOrNull() as? Resource.Success)?.data ?: continue
                save(played.id, page.name, page.thumbnails?.lastOrNull()?.url)
            } else {
                if (pictures.containsKey(key)) continue
                val found =
                    try {
                        DeezerCatalog.searchArtists(played.name, limit = 5)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        break
                    }
                pictures[key] = found.firstOrNull { nameKey(it.name) == key }?.picture.orEmpty()
            }
            added = true
        }
        return added
    }

    /**
     * The page of an artist known by [name], from YouTube Music, saved so it is asked for once. Empty when there is
     * no such artist, null when YouTube could not be asked.
     */
    suspend fun artistPage(name: String): String? {
        val answer = search.getSearchDataArtist(name).firstOrNull { it is Resource.Success || it is Resource.Error }
        val found = (answer as? Resource.Success)?.data ?: return null
        val artist = found.firstOrNull { nameKey(it.artist) == nameKey(name) && it.browseId.isNotBlank() } ?: return ""
        save(artist.browseId, artist.artist, artist.thumbnails.lastOrNull()?.url)
        return artist.browseId
    }

    private suspend fun save(
        id: String,
        name: String,
        picture: String?,
    ) = artists.insertArtist(ArtistEntity(channelId = id, name = name, thumbnails = picture, followed = false, followedAt = null))

    /** An artist of the last [ARTIST_DAYS] days: [id] is null when the plays only had the name. */
    private data class Played(
        val id: String?,
        val name: String,
        val plays: Int,
        val saved: ArtistEntity?,
        /** The cover of one of the songs, for an artist without a picture. */
        val cover: String? = null,
    )

    /**
     * The artists played most. A song from a playlist that was read by name (Spotify's, the charts, the app's own
     * suggestions) is stored with its artists' names and empty ids, so those plays are counted by name.
     */
    private suspend fun mostPlayed(): List<Played> {
        val byId =
            analytics.queryTopArtistsLastXDays(ARTIST_DAYS).firstOrNull().orEmpty().filter { it.channelId.isNotBlank() }.map {
                val saved = artists.getArtistById(it.channelId).firstOrNull()
                Played(it.channelId, saved?.name.orEmpty(), it.playCount, saved)
            }
        val since = now().date.minus(ARTIST_DAYS, DateTimeUnit.DAY)
        val events = analytics.getPlaybackEventsByOffset(0, NAMED_EVENTS).firstOrNull().orEmpty().filter { it.timestamp.date >= since }
        val songs = songsOf(events.map { it.videoId }.distinct())
        val named = countNames(events.mapNotNull { songs[it.videoId] }.map { namesWithoutId(it.artistName, it.artistId) })
        val known = artists.getAllArtists(SAVED).firstOrNull().orEmpty().associateBy { nameKey(it.name) }
        val covers = songs.values.flatMap { song -> song.artistName.orEmpty().map { nameKey(it) to song.thumbnails } }.toMap()
        val rest = named.toMutableMap()
        val merged = byId.map { played -> rest.remove(nameKey(played.name))?.let { played.copy(plays = played.plays + it.second) } ?: played }
        return (merged + rest.map { (key, name) -> Played(known[key]?.channelId, name.first, name.second, known[key], covers[key]) })
            .distinctBy { it.id ?: nameKey(it.name) }
            .sortedByDescending { it.plays }
            .take(ARTISTS)
    }

    private suspend fun songsOf(ids: List<String>): Map<String, SongEntity> =
        ids.chunked(QUERY_IDS).flatMap { songs.getSongsByListVideoId(it).firstOrNull().orEmpty() }.associateBy { it.videoId }

    /** Podcasts, playlists, albums and artists in the order they were last used, without those the grid above has. */
    private suspend fun jumpBack(
        events: List<PlaybackEventEntity>,
        songs: Map<String, SongEntity>,
        favourites: List<FavouriteArtist>,
        tiles: List<JumpTile>,
    ): List<JumpTile> {
        fun LocalDateTime.millis() = toInstant(TimeZone.currentSystemDefault()).toEpochMilliseconds()
        val shows = podcasts.plays.first().distinctBy { it.show.feedUrl }.take(ROW).map { it.at to JumpTile.Podcast(it.show) }
        val lists = visits.all().take(ROW).map { it.at to JumpTile.Linked(it.service, it.id, it.name, it.image) }
        val heard =
            events.filter { !it.albumBrowseId.isNullOrBlank() }.distinctBy { it.albumBrowseId }.take(ROW).mapNotNull { event ->
                val album = albums.getAlbum(event.albumBrowseId.orEmpty()).firstOrNull() ?: return@mapNotNull null
                event.timestamp.millis() to JumpTile.Album(album.browseId, album.title, album.thumbnails)
            }
        val people =
            favourites.mapNotNull { artist ->
                val key = nameKey(artist.name)
                val last = events.firstOrNull { songs[it.videoId]?.artistName.orEmpty().any { name -> nameKey(name) == key } } ?: return@mapNotNull null
                last.timestamp.millis() to JumpTile.Artist(artist.channelId, artist.name, artist.picture)
            }
        return lastUsed(shows + lists + heard + people, tiles)
    }

    /** Liked songs first, then the listener's own playlists, the albums played last and the artists played most, in turn. */
    private suspend fun tiles(
        albumIds: List<String>,
        favourites: List<FavouriteArtist>,
    ): List<JumpTile> {
        val liked = if (songs.getLikedSongs().first().isEmpty()) emptyList() else listOf(JumpTile.LikedSongs())
        val own =
            playlists.getAllLocalPlaylists().first().sortedByDescending { it.inLibrary }.take(TILES / 2).map {
                JumpTile.Playlist(it.id, it.title, it.thumbnail)
            }
        val heard =
            albumIds.take(TILES).mapNotNull { id ->
                val album = albums.getAlbum(id).firstOrNull() ?: return@mapNotNull null
                JumpTile.Album(album.browseId, album.title, album.thumbnails)
            }
        val people = favourites.map { JumpTile.Artist(it.channelId, it.name, it.picture) }
        return interleaved(liked, listOf(own, heard, people), TILES)
    }

    companion object {
        private const val EVENTS = 150
        private const val ROW = 20
        private const val REPEAT_DAYS = 30
        private const val REPEAT_PLAYS = 3
        private const val ARTIST_DAYS = 90
        private const val ARTISTS = 12
        private const val NAMED_EVENTS = 1000
        private const val SAVED = 5000

        /** SQLite takes no more than 999 values in one question on older phones. */
        private const val QUERY_IDS = 500
        const val TILES = 8

        fun nameKey(name: String): String = name.lowercase().filter { it.isLetterOrDigit() }

        /** The artists of a song whose id was not known when it was played. */
        fun namesWithoutId(
            names: List<String>?,
            ids: List<String>?,
        ): List<String> = names.orEmpty().filterIndexed { i, name -> nameKey(name).isNotEmpty() && ids?.getOrNull(i).isNullOrBlank() }

        /** By [nameKey]: the name as written first and how many of the [plays] it is in. */
        fun countNames(plays: List<List<String>>): Map<String, Pair<String, Int>> =
            plays.flatMap { it.distinctBy(::nameKey) }.groupBy(::nameKey).mapValues { (_, names) -> names.first() to names.size }

        /** The last used first, each once, without what [above] shows already. */
        fun lastUsed(
            used: List<Pair<Long, JumpTile>>,
            above: List<JumpTile>,
        ): List<JumpTile> = used.sortedByDescending { it.first }.map { it.second }.distinct().filter { it !in above }.take(ROW)

        /** [first], then one from each of [rest] in turn, up to [limit], cut to an even number so the grid has no hole. */
        fun <T> interleaved(
            first: List<T>,
            rest: List<List<T>>,
            limit: Int,
        ): List<T> {
            val out = first.toMutableList()
            for (row in 0 until (rest.maxOfOrNull { it.size } ?: 0)) for (list in rest) list.getOrNull(row)?.let { out += it }
            val most = out.take(limit)
            return if (most.size % 2 == 0) most else most.dropLast(1)
        }
    }
}
