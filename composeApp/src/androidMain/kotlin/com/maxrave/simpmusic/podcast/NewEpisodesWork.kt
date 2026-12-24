package com.maxrave.simpmusic.podcast

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.logger.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.getString
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.open_podcasts_notify_channel
import simpmusic.composeapp.generated.resources.open_podcasts_notify_more
import java.util.concurrent.TimeUnit

/** Asks the followed shows for new episodes while the app is closed, and tells of them. */
class NewEpisodesWork(
    private val context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params),
    KoinComponent {
    private val dataStoreManager: DataStoreManager by inject()

    override suspend fun doWork(): Result {
        val store = NewEpisodes(dataStoreManager)
        // Off means no requests either.
        if (!store.notify.first()) return Result.success()
        try {
            store
                .check(System.currentTimeMillis())
                .groupBy { it.show.feedUrl }
                .values
                .forEach { notify(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The next round asks again; a retry now would download the same feeds twice.
            Logger.w("NewEpisodesWork", "Check failed: ${e.message}")
        }
        return Result.success()
    }

    /** One notification a show, however many episodes it put out. */
    private suspend fun notify(episodes: List<EpisodeSuggestion>) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val newest = episodes.first()
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(Res.string.open_podcasts_notify_channel), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val text =
            if (episodes.size == 1) {
                newest.episode.title
            } else {
                getString(Res.string.open_podcasts_notify_more, newest.episode.title, (episodes.size - 1).toString())
            }
        val open =
            context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
                PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE)
            }
        // The white app mark belongs to the app module, which this one cannot name.
        val icon = context.resources.getIdentifier("mono", "drawable", context.packageName).takeIf { it != 0 } ?: android.R.drawable.ic_media_play
        val notification =
            NotificationCompat
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(icon)
                .setContentTitle(newest.show.title)
                .setContentText(text)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        NotificationManagerCompat.from(context).notify(newest.show.feedUrl.hashCode(), notification)
    }

    internal companion object {
        const val CHANNEL_ID = "new_podcast_episodes"
        const val WORK_NAME = "New podcast episodes"
    }
}

/** Starts the check, every six hours on any network. Safe to call at each app start. */
fun scheduleNewEpisodeChecks(context: Context) {
    val request =
        PeriodicWorkRequestBuilder<NewEpisodesWork>(6L, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
    WorkManager.getInstance(context).enqueueUniquePeriodicWork(NewEpisodesWork.WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
}
