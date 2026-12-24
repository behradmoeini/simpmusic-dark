package com.maxrave.simpmusic.soundcloud

import com.maxrave.data.io.fileDir
import com.maxrave.domain.data.player.BackupAudio
import com.maxrave.domain.data.player.BackupAudioSource
import com.maxrave.domain.data.player.DirectAudio
import com.maxrave.domain.repository.SongRepository
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.compat.ListenFiles
import com.maxrave.simpmusic.compat.SyncMap
import com.maxrave.simpmusic.extension.currentTimeMillisNow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Fetches from SoundCloud a song YouTube does not hand over, and keeps it on the device for a while.
 * Registered as [BackupAudio.source] when the app starts, which is where the players and the downloaders
 * ask.
 */
class SoundCloudBackup(
    private val songs: SongRepository,
    /** The path of the folder the songs are kept in. */
    private val folder: String = ListenFiles.path(fileDir(), "backup-audio"),
    private val now: () -> Long = { currentTimeMillisNow() },
) : BackupAudioSource {
    /**
     * Whoever asks second for a song waits for the first; different songs do not wait for each other.
     * One lock for all of them kept a song somebody tapped waiting for the ones being got ready.
     */
    private val turns = SyncMap<String, Mutex>()

    /** Songs SoundCloud does not have either, and when it was asked. */
    private val notThere = SyncMap<String, Long>()

    override fun fileReady(videoId: String): String? = kept(videoId)

    override suspend fun fileFor(videoId: String): String? {
        if (DirectAudio.isDirect(videoId)) return null
        kept(videoId)?.let { return it }
        if (now() - (notThere[videoId] ?: 0L) < ASK_AGAIN_MS) return null
        return turns.getOrPut(videoId) { Mutex() }.withLock {
            kept(videoId) ?: try {
                fetch(videoId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Nobody could look (offline, or SoundCloud is busy): asked again next time.
                Logger.w(TAG, "$videoId: ${e.message}")
                null
            }
        }
    }

    /** The path of the file the song was written to. */
    private suspend fun fetch(videoId: String): String? {
        val song =
            BackupAudio.trackIdOf(videoId)?.let { SoundCloud.songs(listOf(it)).firstOrNull() }
                ?: songs.getSongById(videoId).firstOrNull()?.takeUnless { BackupAudio.isOwn(videoId) }?.let {
                    SoundCloud.find(it.title, it.artistName.orEmpty(), it.durationSeconds)
                }
        val audio = song?.let { SoundCloud.audio(it) }
        if (audio == null) {
            Logger.i(TAG, "$videoId is not on SoundCloud")
            notThere[videoId] = now()
            return null
        }
        ListenFiles.mkdirs(folder)
        clean()
        val name = "${stem(videoId)}${song.id}-${now()}.m4a"
        val part = ListenFiles.path(folder, "$name.part")
        if (!ListenFiles.writeBytes(part, audio)) {
            Logger.w(TAG, "$videoId: could not be written to the device")
            return null
        }
        val file = ListenFiles.path(folder, name)
        if (!ListenFiles.move(part, file)) return null
        Logger.i(TAG, "$videoId is \"${song.title}\" by ${song.artist} on SoundCloud, ${audio.size / 1024} KB")
        return file
    }

    private fun stem(videoId: String) = "$videoId~"

    private fun kept(videoId: String): String? =
        ListenFiles.list(folder).firstOrNull {
            val name = ListenFiles.name(it)
            name.startsWith(stem(videoId)) && name.endsWith(".m4a") && ListenFiles.size(it) > 0
        }

    /** The newest [KEEP] files stay: enough for a queue, and never a second library. */
    private fun clean() {
        val files = ListenFiles.list(folder).sortedByDescending { ListenFiles.lastModified(it) }
        files.drop(KEEP - 1).forEach { ListenFiles.delete(it) }
    }

    private companion object {
        const val TAG = "SoundCloudBackup"
        const val ASK_AGAIN_MS = 60 * 60_000L
        const val KEEP = 40
    }
}
