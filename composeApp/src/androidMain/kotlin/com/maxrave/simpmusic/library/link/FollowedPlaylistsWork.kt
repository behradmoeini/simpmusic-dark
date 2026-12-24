package com.maxrave.simpmusic.library.link

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.maxrave.logger.Logger
import kotlinx.coroutines.CancellationException
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.util.concurrent.TimeUnit

/** Reads the originals of the playlists that follow one elsewhere while the app is closed. */
class FollowedPlaylistsWork(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params),
    KoinComponent {
    private val followed: FollowedPlaylists by inject()

    override suspend fun doWork(): Result {
        try {
            followed.checkAllAndFinish()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The next round, or opening the app, reads them again.
            Logger.w(NAME, "Check failed: ${e.message}")
        }
        return Result.success()
    }

    internal companion object {
        const val NAME = "Followed playlists"
    }
}

/** Starts the check, every six hours on any network. Safe to call at each app start. */
fun scheduleFollowedPlaylistChecks(context: Context) {
    val request =
        PeriodicWorkRequestBuilder<FollowedPlaylistsWork>(6L, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
    WorkManager.getInstance(context).enqueueUniquePeriodicWork(FollowedPlaylistsWork.NAME, ExistingPeriodicWorkPolicy.KEEP, request)
}
