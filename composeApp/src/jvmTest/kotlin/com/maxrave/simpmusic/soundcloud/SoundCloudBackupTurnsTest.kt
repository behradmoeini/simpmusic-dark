package com.maxrave.simpmusic.soundcloud

import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.repository.SongRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertNull

class SoundCloudBackupTurnsTest {
    /** A song somebody tapped used to wait until the ones being got ready were done. */
    @Test
    fun aSongDoesNotWaitForAnotherOne() =
        runBlocking(Dispatchers.Default) {
            val started = CompletableDeferred<Unit>()
            val songs =
                Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SongRepository::class.java)) { _, method, args ->
                    check(method.name == "getSongById")
                    if (args[0] == "slowslowslo") {
                        flow<SongEntity?> {
                            started.complete(Unit)
                            awaitCancellation()
                        }
                    } else {
                        flowOf<SongEntity?>(null)
                    }
                } as SongRepository
            val backup = SoundCloudBackup(songs, File(System.getProperty("java.io.tmpdir"), "listen-backup-turns").path)
            val slow = launch { backup.fileFor("slowslowslo") }
            started.await()
            assertNull(withTimeout(3_000) { backup.fileFor("tappedtappe") })
            slow.cancel()
        }
}
