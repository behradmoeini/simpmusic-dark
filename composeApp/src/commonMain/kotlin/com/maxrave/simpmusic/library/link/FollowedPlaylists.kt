package com.maxrave.simpmusic.library.link

import com.maxrave.domain.data.entities.DownloadState
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.player.BackupAudio
import com.maxrave.domain.repository.ImportRepository
import com.maxrave.domain.repository.LocalPlaylistRepository
import com.maxrave.domain.utils.LocalResource
import com.maxrave.domain.utils.toSongEntity
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.compat.SyncSet
import com.maxrave.simpmusic.compat.locked
import com.maxrave.simpmusic.extension.currentTimeMillisNow
import com.maxrave.simpmusic.library.SpotifyImporter
import com.maxrave.simpmusic.recommendation.RecommenderFiles
import com.maxrave.simpmusic.recommendation.SongMatch
import com.maxrave.simpmusic.recommendation.YouTubeMatcher
import com.maxrave.simpmusic.soundcloud.SoundCloud
import com.maxrave.simpmusic.soundcloud.standIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/** A playlist of the library that keeps up with one on another service. */
@Serializable
data class FollowedPlaylist(
    /** The playlist in the library. */
    val localId: Long,
    val service: LinkService,
    val id: String,
    /** Name and picture as they were put here last: a different one in the library is the owner's own choice. */
    val name: String,
    val image: String? = null,
    /** When the original was last read. */
    val checkedAt: Long = 0,
    val songs: Int = 0,
    val notFound: Int = 0,
    /** The original can no longer be seen (deleted, or made private). What was brought stays. */
    val gone: Boolean = false,
)

/** What is happening to a followed playlist right now. */
data class FollowProgress(
    val step: Step = Step.IDLE,
    /** Songs looked up so far, of [total]. */
    val done: Int = 0,
    val total: Int = 0,
    /** The last try to read the original did not get through. */
    val failed: Boolean = false,
) {
    enum class Step { IDLE, READING, LOOKING, WAITING }
}

/**
 * Playlists brought from a link and kept equal to it: songs added, taken out or moved there are added,
 * taken out or moved here, and so are the name and the picture.
 *
 * One for the whole app, with a scope of its own. A playlist is in the library at once and fills as its
 * songs are found on YouTube; one that is not there is taken from SoundCloud, and so is every song while
 * YouTube refuses to be searched, until it can be found there after all. What is known is written
 * down as it goes, so a closed app carries on where it was. Every search goes through [YouTubeMatcher],
 * whose gate sends them one at a time and stops them when YouTube refuses.
 */
class FollowedPlaylists(
    private val reader: SourceReader,
    private val matcher: YouTubeMatcher,
    private val importRepository: ImportRepository,
    private val localPlaylistRepository: LocalPlaylistRepository,
    private val importer: SpotifyImporter,
    private val files: RecommenderFiles = RecommenderFiles(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    /** What is known of one followed playlist's songs, by [SourceSong.key]. */
    @Serializable
    private data class Songs(
        val songs: List<SourceSong> = emptyList(),
        val found: Map<String, String> = emptyMap(),
        /** Songs in [found] that only stand in from SoundCloud, and when YouTube was last asked for them. */
        val standIns: Map<String, Long> = emptyMap(),
        /** When a song that is nowhere was last looked for. */
        val nowhere: Map<String, Long> = emptyMap(),
        /** What was put in the library's playlist last. */
        val written: List<String> = emptyList(),
        /** Taken out here by hand. */
        val removed: Set<String> = emptySet(),
    )

    private val _all = MutableStateFlow<Map<Long, FollowedPlaylist>>(emptyMap())

    /** Every followed playlist, by its id in the library. */
    val all: StateFlow<Map<Long, FollowedPlaylist>> = _all.asStateFlow()

    private val _progress = MutableStateFlow<Map<Long, FollowProgress>>(emptyMap())
    val progress: StateFlow<Map<Long, FollowProgress>> = _progress.asStateFlow()

    private val _changed = MutableSharedFlow<Long>(extraBufferCapacity = 64)

    /** The library's playlists as their songs change here. */
    val changed: SharedFlow<Long> = _changed.asSharedFlow()

    /** Reading, writing and forgetting happen one at a time; looking songs up does not hold it. */
    private val turn = Mutex()

    /** Playlists with songs still to be looked up, the next one first. */
    private val waiting = MutableStateFlow<List<Long>>(emptyList())
    private var worker: Job? = null

    /** Songs SoundCloud has no stand-in for, since the app started. */
    private val noStandIn = SyncSet<String>()

    private val restored =
        scope.launch {
            _all.value = files.read(INDEX_FILE, ListSerializer(FollowedPlaylist.serializer())).orEmpty().associateBy { it.localId }
        }

    /** The library's playlist that follows this one, if there is any. */
    suspend fun localIdOf(
        service: LinkService,
        id: String,
    ): Long? {
        restored.join()
        return _all.value.values.firstOrNull { it.service == service && it.id == id }?.localId?.takeIf { exists(it) }
    }

    /**
     * Puts the playlist in the library and follows it from now on. Returns its id there, at once: songs that
     * have to be looked up arrive after. Null when a visitor cannot see the playlist; throws when its
     * service could not be asked.
     */
    suspend fun add(
        service: LinkService,
        id: String,
    ): Long? =
        withContext(Dispatchers.IO) {
            restored.join()
            localIdOf(service, id)?.let { known ->
                scope.launch { check(known) }
                return@withContext known
            }
            val read = reader.playlist(service, id)?.takeIf { it.songs.isNotEmpty() } ?: return@withContext null
            turn.withLock {
                // Twice at once (a double tap): the first one made it.
                localIdOf(service, id)?.let { return@withLock it }
                val name = read.name.ifBlank { service.label }
                val before = if (service == LinkService.SPOTIFY) importer.playlistOf("spotify:$id")?.takeIf { exists(it) } else null
                val localId = before ?: importRepository.addToImportedPlaylist(null, name, read.image, emptyList()) ?: throw IllegalStateException("the playlist could not be written")
                _all.update { it + (localId to FollowedPlaylist(localId, service, id, name, read.image)) }
                take(localId, read)
                localId
            }
        }

    /** Brings [localId] up to date with its original now. */
    suspend fun check(localId: Long) {
        restored.join()
        val followed = _all.value[localId] ?: return
        if (_progress.value[localId]?.step == FollowProgress.Step.READING) return
        withContext(Dispatchers.IO) {
            show(localId) { it.copy(step = FollowProgress.Step.READING, failed = false) }
            var failed = false
            try {
                if (!exists(localId)) {
                    forget(localId)
                    return@withContext
                }
                val read = reader.playlist(followed.service, followed.id)
                turn.withLock {
                    if (read == null) {
                        change(localId) { it.copy(gone = true, checkedAt = currentTimeMillisNow()) }
                    } else {
                        take(localId, read)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(TAG, "${followed.service.label} playlist could not be read: ${e.message}")
                failed = true
            } finally {
                show(localId) { it.copy(step = if (localId in waiting.value) FollowProgress.Step.LOOKING else FollowProgress.Step.IDLE, failed = failed) }
            }
        }
    }

    /** Someone opened its page: it is filled before the others, and read again unless that was just done. */
    fun opened(localId: Long) {
        scope.launch {
            restored.join()
            val followed = _all.value[localId] ?: return@launch
            waiting.update { all -> if (localId in all) listOf(localId) + (all - localId) else all }
            if (currentTimeMillisNow() - followed.checkedAt > OPENED_FRESH_MS) check(localId)
        }
    }

    /** Reads every original not read within [olderThanMs] again, the longest ago first, and carries on with unfinished ones. */
    fun checkAll(olderThanMs: Long = FRESH_MS): Job =
        scope.launch {
            restored.join()
            val now = currentTimeMillisNow()
            _all.value.values.sortedBy { it.checkedAt }.forEach { followed ->
                if (now - followed.checkedAt > olderThanMs) {
                    check(followed.localId)
                    delay(BETWEEN_MS)
                } else {
                    lookUp(followed.localId)
                }
            }
        }

    /** [checkAll], returning once every song has been looked up, for a job in the background. */
    suspend fun checkAllAndFinish() {
        checkAll().join()
        // Songs YouTube refuses to look for are left for the next time.
        withTimeoutOrNull(FINISH_MS) { waiting.first { it.isEmpty() } }
    }

    /** Leaves the playlist as it is from now on. */
    fun stopFollowing(localId: Long) {
        scope.launch { turn.withLock { forget(localId) } }
    }

    /* ---------------------------------------------------------------- inside */

    /** Keeps a new reading of the original. Holds [turn]. */
    private suspend fun take(
        localId: Long,
        read: SourcePlaylist,
    ) {
        val old = songsOf(localId)
        val songs = FollowRules.merge(old.songs, read.songs, read.complete)
        val keys = songs.mapTo(HashSet()) { it.key }
        val found = old.found.filterKeys { it in keys }.toMutableMap()
        val standIns = old.standIns.filterKeys { it in keys }.toMutableMap()
        for (song in songs) {
            if (song.key in found) continue
            val id = song.videoId ?: matcher.foundBefore(song.named())?.videoId
            if (id != null) {
                found[song.key] = id
            } else if (song.soundCloudId != null) {
                // A playlist of SoundCloud's own is whole at once: its songs play from there until they are found.
                found[song.key] = BackupAudio.idFor(song.soundCloudId)
                standIns[song.key] = 0
            }
        }
        val next = write(localId, old.copy(songs = songs, found = found, standIns = standIns, nowhere = old.nowhere.filterKeys { it in keys }), read) ?: return
        change(localId) { it.copy(checkedAt = currentTimeMillisNow(), gone = false, songs = next.songs.size, notFound = next.songs.count { s -> s.key in next.nowhere }) }
        lookUp(localId)
    }

    /** Makes the library's playlist what [songs] says; null when it is no longer there. Holds [turn]. */
    private suspend fun write(
        localId: Long,
        songs: Songs,
        read: SourcePlaylist? = null,
    ): Songs? {
        val followed = _all.value[localId] ?: return null
        val playlist = playlistOf(localId)
        if (playlist == null) {
            forget(localId)
            return null
        }
        val current = localPlaylistRepository.getFullPlaylistTracks(localId).map { it.videoId }
        val removed = FollowRules.removedByHand(songs.removed, songs.written, current)
        val original = songs.songs.mapNotNull { songs.found[it.key] }.distinct()
        val wanted = FollowRules.order(original, removed, songs.written, current)
        val lacking = wanted.toSet() - current.toSet()
        val named = songs.songs.associateBy { songs.found[it.key] }
        val fresh =
            lacking.mapNotNull { id -> read?.tracks?.get(id) ?: matcher.known(id) ?: named[id]?.asTrack(id) }
                .map { track -> track.withPicture().toSongEntity() }
        // A name or a picture given here by hand stays.
        val name = read?.name?.takeIf { it.isNotBlank() && playlist.title == followed.name }
        val image = read?.image?.takeIf { playlist.thumbnail == followed.image }
        val change = importRepository.makePlaylistEqual(localId, name, image, wanted, fresh) ?: return null
        val now = localPlaylistRepository.getFullPlaylistTracks(localId).mapTo(HashSet()) { it.videoId }
        val next = songs.copy(written = original.filter { it in now }, removed = removed)
        files.write(fileOf(localId), Songs.serializer(), next)
        change(localId) { it.copy(name = name ?: it.name, image = image ?: it.image) }
        if (change.added.isNotEmpty() || change.removed.isNotEmpty() || change.moved || name != null && name != followed.name) {
            Logger.i(TAG, "${followed.service.label} playlist: ${change.added.size} songs in, ${change.removed.size} out")
            _changed.tryEmit(localId)
        }
        return next
    }

    /** Has the songs of [localId] that are not found yet looked up, after the playlists already waiting. */
    private suspend fun lookUp(localId: Long) {
        if (toFind(localId, songsOf(localId)).isEmpty()) return
        waiting.update { if (localId in it) it else it + localId }
        locked(this) {
            if (worker?.isActive != true) worker = scope.launch { work() }
        }
    }

    private suspend fun work() {
        // Playlists nothing more can be found for right now. They step aside for the others.
        val stuck = HashSet<Long>()
        while (true) {
            val queue = waiting.first { it.isNotEmpty() }
            stuck.retainAll(queue.toSet())
            val localId = queue.firstOrNull { it !in stuck }
            if (localId == null) {
                // Everything waits: looked at again after a while, or as soon as another playlist comes.
                withTimeoutOrNull(REFUSED_WAIT_MS) { waiting.first { all -> all.any { it !in stuck } } } ?: stuck.clear()
                continue
            }
            val step =
                try {
                    lookUpSome(localId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.e(TAG, "Looking up songs stopped: ${e.message}")
                    Step.DONE
                }
            when (step) {
                Step.MORE -> Unit
                Step.STUCK -> stuck += localId
                Step.DONE -> {
                    waiting.update { it - localId }
                    show(localId) { FollowProgress(failed = it.failed) }
                }
            }
        }
    }

    private enum class Step { MORE, STUCK, DONE }

    /** Songs without any version yet, then those a stand-in may give way for. */
    private suspend fun toFind(
        localId: Long,
        songs: Songs,
    ): List<SourceSong> {
        val now = currentTimeMillisNow()
        val lacking = songs.songs.filter { song -> song.key !in songs.found && now - (songs.nowhere[song.key] ?: 0) > NOWHERE_AGAIN_MS }
        val due = songs.songs.filter { song -> songs.standIns[song.key]?.let { now - it > STAND_IN_AGAIN_MS } == true }
        // One that was liked, downloaded or taken out here by hand stays as it is.
        val free =
            if (due.isEmpty()) {
                emptySet()
            } else {
                localPlaylistRepository
                    .getFullPlaylistTracks(localId)
                    .filter { !it.liked && it.downloadState == DownloadState.STATE_NOT_DOWNLOADED }
                    .mapTo(HashSet()) { it.videoId }
            }
        return (lacking.sortedBy { it.key in noStandIn } + due.filter { songs.found[it.key] in free }).distinctBy { it.key }
    }

    /** Looks up the next few songs of [localId]. */
    private suspend fun lookUpSome(localId: Long): Step {
        val before = songsOf(localId)
        val all = toFind(localId, before)
        if (localId !in _all.value || all.isEmpty()) return Step.DONE
        val known = before.songs.distinctBy { it.key }.size
        show(localId) { it.copy(step = FollowProgress.Step.LOOKING, done = known - all.size, total = known) }
        // The first songs show at once, the later ones in larger handfuls: every handful rewrites the playlist.
        val some = all.take(if (before.found.size < FEW) FEW else CHUNK)
        val atOnce = Semaphore(PARALLEL)
        val answers = coroutineScope { some.map { song -> async { atOnce.withPermit { song to find(song, before) } } }.awaitAll() }
        turn.withLock {
            if (localId !in _all.value) return Step.DONE
            // Read again: the original may have been read in the meantime.
            val now = songsOf(localId)
            val found = answers.mapNotNull { (song, answer) -> (answer as? Answer.Found)?.let { song.key to it.id } }
            val standIns = answers.filter { (it.second as? Answer.Found)?.standIn == true }.associate { it.first.key to currentTimeMillisNow() }
            val nowhere = answers.filter { it.second is Answer.Nowhere }.associate { it.first.key to currentTimeMillisNow() }
            val next = write(localId, now.copy(found = now.found + found, standIns = now.standIns - found.map { it.first }.toSet() + standIns, nowhere = now.nowhere - found.map { it.first }.toSet() + nowhere)) ?: return Step.DONE
            change(localId) { it.copy(notFound = next.songs.count { song -> song.key in next.nowhere }) }
        }
        val later = answers.mapNotNull { it.second as? Answer.Later }
        // While YouTube refuses, the rest may still be on SoundCloud: it goes on until every song was asked for there.
        val hopeful = later.all { it.refused } && all.drop(some.size).any { it.key !in noStandIn }
        if (later.size < answers.size || hopeful) return Step.MORE
        show(localId) { it.copy(step = FollowProgress.Step.WAITING) }
        return Step.STUCK
    }

    private sealed interface Answer {
        data class Found(
            val id: String,
            /** From SoundCloud because YouTube refuses to be searched: looked for there again later. */
            val standIn: Boolean = false,
        ) : Answer

        data object Nowhere : Answer

        data class Later(
            val refused: Boolean,
        ) : Answer
    }

    /** On YouTube, or else on SoundCloud. */
    private suspend fun find(
        song: SourceSong,
        known: Songs,
    ): Answer {
        val named = song.named()
        when (val match = matcher.find(named, again = song.key in known.nowhere)) {
            is SongMatch.Found -> return Answer.Found(match.track.videoId)
            is SongMatch.Unavailable -> {
                known.found[song.key]?.let { return Answer.Found(it, standIn = true) }
                if (!match.refused || song.key in noStandIn) return Answer.Later(match.refused)
                SoundCloud.standIn(named)?.let { return Answer.Found(it.videoId, standIn = true) }
                noStandIn += song.key
                return Answer.Later(refused = true)
            }
            is SongMatch.NotThere -> Unit
        }
        song.soundCloudId?.let { return Answer.Found(BackupAudio.idFor(it)) }
        if (named.artists.isEmpty()) return Answer.Nowhere
        return try {
            SoundCloud.find(named.title, named.artists, named.durationSeconds)?.let { Answer.Found(BackupAudio.idFor(it.id)) } ?: Answer.Nowhere
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Answer.Nowhere
        }
    }

    private fun Track.withPicture(): Track = if (thumbnails?.isEmpty() == true) copy(thumbnails = null) else this

    private fun songsOf(localId: Long): Songs = files.read(fileOf(localId), Songs.serializer()) ?: Songs()

    private suspend fun playlistOf(localId: Long) = localPlaylistRepository.getLocalPlaylist(localId).first { it !is LocalResource.Loading }.data

    private suspend fun exists(localId: Long): Boolean = playlistOf(localId) != null

    private fun change(
        localId: Long,
        how: (FollowedPlaylist) -> FollowedPlaylist,
    ) {
        _all.update { all -> all[localId]?.let { all + (localId to how(it)) } ?: all }
        saveIndex()
    }

    private fun forget(localId: Long) {
        _all.update { it - localId }
        _progress.update { it - localId }
        waiting.update { it - localId }
        files.delete(fileOf(localId))
        saveIndex()
    }

    private fun saveIndex() = files.write(INDEX_FILE, ListSerializer(FollowedPlaylist.serializer()), _all.value.values.toList())

    private fun show(
        localId: Long,
        how: (FollowProgress) -> FollowProgress,
    ) = _progress.update { all -> if (localId in _all.value) all + (localId to how(all[localId] ?: FollowProgress())) else all - localId }

    private fun fileOf(localId: Long) = "followed-$localId.json"

    private companion object {
        const val TAG = "FollowedPlaylists"
        const val INDEX_FILE = "followed-playlists.json"

        /** An original is read again after this long while the app is in use. */
        const val FRESH_MS = 30 * 60_000L
        const val OPENED_FRESH_MS = 2 * 60_000L
        const val BETWEEN_MS = 500L

        /** A song that was nowhere is looked for again after a day: new songs reach YouTube late. */
        const val NOWHERE_AGAIN_MS = 24 * 3_600_000L

        /** A song playing from SoundCloud in the meantime is looked for on YouTube again after this. */
        const val STAND_IN_AGAIN_MS = 30 * 60_000L
        const val FINISH_MS = 5 * 60_000L
        const val FEW = 6
        const val CHUNK = 18
        const val PARALLEL = 3
        const val REFUSED_WAIT_MS = 60_000L
    }
}
