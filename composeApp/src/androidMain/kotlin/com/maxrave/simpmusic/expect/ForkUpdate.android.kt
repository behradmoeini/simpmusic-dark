package com.maxrave.simpmusic.expect

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.maxrave.simpmusic.ui.icon.Close
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.icon.Update
import com.maxrave.simpmusic.ui.theme.typo
import com.maxrave.simpmusic.update.ForkUpdateNeed
import com.maxrave.simpmusic.update.ForkUpdatePhase
import com.maxrave.simpmusic.update.ForkUpdateState
import com.maxrave.simpmusic.update.ForkUpdater
import org.jetbrains.compose.resources.stringResource
import org.koin.mp.KoinPlatform
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.fork_update_available
import simpmusic.composeapp.generated.resources.fork_update_button
import simpmusic.composeapp.generated.resources.fork_update_cannot_install
import simpmusic.composeapp.generated.resources.fork_update_continue
import simpmusic.composeapp.generated.resources.fork_update_download_anyway
import simpmusic.composeapp.generated.resources.fork_update_downloading
import simpmusic.composeapp.generated.resources.fork_update_failed
import simpmusic.composeapp.generated.resources.fork_update_install
import simpmusic.composeapp.generated.resources.fork_update_install_permission
import simpmusic.composeapp.generated.resources.fork_update_later
import simpmusic.composeapp.generated.resources.fork_update_message
import simpmusic.composeapp.generated.resources.fork_update_metered
import simpmusic.composeapp.generated.resources.fork_update_no_space
import simpmusic.composeapp.generated.resources.fork_update_ready
import simpmusic.composeapp.generated.resources.fork_update_size
import simpmusic.composeapp.generated.resources.fork_update_title
import simpmusic.composeapp.generated.resources.fork_update_try_again

/** Set when the listener goes on without the update; the wall then stays away until the next start. */
private var wallPassed by mutableStateOf(false)

private val ForkUpdateState.megabytes: String
    get() = ((size + 999_999) / 1_000_000).toString()

/** What the row and the wall say about where the update stands; null while there is nothing to say. */
@Composable
private fun ForkUpdateState.statusText(): String? =
    when (phase) {
        ForkUpdatePhase.IDLE -> null
        ForkUpdatePhase.ASK_METERED -> stringResource(Res.string.fork_update_metered, megabytes)
        ForkUpdatePhase.DOWNLOADING -> stringResource(Res.string.fork_update_downloading)
        ForkUpdatePhase.READY -> stringResource(Res.string.fork_update_ready)
        ForkUpdatePhase.NEEDS_PERMISSION -> stringResource(Res.string.fork_update_install_permission)
        ForkUpdatePhase.NO_SPACE -> stringResource(Res.string.fork_update_no_space)
        ForkUpdatePhase.FAILED -> stringResource(Res.string.fork_update_failed)
        ForkUpdatePhase.CANNOT_INSTALL -> stringResource(Res.string.fork_update_cannot_install)
    }

@Composable
private fun ForkUpdateState.buttonText(): String =
    stringResource(
        when (phase) {
            ForkUpdatePhase.IDLE, ForkUpdatePhase.DOWNLOADING -> Res.string.fork_update_button
            ForkUpdatePhase.ASK_METERED -> Res.string.fork_update_download_anyway
            ForkUpdatePhase.READY, ForkUpdatePhase.NEEDS_PERMISSION -> Res.string.fork_update_install
            ForkUpdatePhase.NO_SPACE, ForkUpdatePhase.FAILED, ForkUpdatePhase.CANNOT_INSTALL -> Res.string.fork_update_try_again
        },
    )

@Composable
actual fun ForkUpdateScreenIfRequired(): Boolean {
    // Local and branch builds carry no commit and never update themselves.
    if (ForkUpdater.currentCommit.isBlank()) return false

    val context = LocalContext.current
    remember {
        ForkUpdater.open(context.applicationContext)
        true
    }
    val state by ForkUpdater.state.collectAsState()

    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        ForkUpdater.checkIfDue(context.applicationContext)
        // Back from the "install unknown apps" screen with the permission granted: carry on.
        ForkUpdater.resume(context.applicationContext)
    }

    // Only for a build that was already too old when the app started: one found out later shows in
    // the row, and the wall waits for the next start rather than cutting into a song.
    if (wallPassed || !ForkUpdater.wallAtStart || state.need != ForkUpdateNeed.REQUIRED) return false

    var tried by remember { mutableStateOf(false) }
    val downloading = state.phase == ForkUpdatePhase.DOWNLOADING
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .safeDrawingPadding()
                .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(Res.string.fork_update_title),
            style = typo().titleLarge,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(Res.string.fork_update_message),
            style = typo().bodyMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 480.dp),
        )
        Text(
            text = state.statusText() ?: stringResource(Res.string.fork_update_size, state.megabytes),
            style = typo().bodySmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 480.dp),
        )
        if (downloading) {
            LinearProgressIndicator(
                progress = { state.progress },
                modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
            )
        }
        Button(
            onClick = {
                tried = true
                ForkUpdater.advance(
                    context,
                    allowMetered = state.phase == ForkUpdatePhase.ASK_METERED,
                    installWhenDone = true,
                )
            },
            enabled = !downloading,
            modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
        ) {
            // typo() bakes a body colour into its styles; the label must take the button's own.
            Text(
                text = state.buttonText(),
                style = typo().labelSmall,
                color = MaterialTheme.colorScheme.onPrimary,
            )
        }
        // The way past, from the first attempt on, whatever became of it: a download that crawls, an
        // installer that was closed or a device that has none must never lock someone out of the app.
        if (tried || state.phase != ForkUpdatePhase.IDLE) {
            TextButton(onClick = { wallPassed = true }) {
                Text(
                    text = stringResource(Res.string.fork_update_continue),
                    style = typo().labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
    return true
}

@Composable
actual fun ForkUpdateBanner(modifier: Modifier) {
    if (ForkUpdater.currentCommit.isBlank()) return
    val context = LocalContext.current
    val state by ForkUpdater.state.collectAsState()
    if (state.need == ForkUpdateNeed.NONE || state.dismissed) return

    val downloading = state.phase == ForkUpdatePhase.DOWNLOADING
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column {
            Row(
                modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = SimpIcons.Update,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp),
                )
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(
                        text = stringResource(Res.string.fork_update_available),
                        style = typo().labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = state.statusText() ?: stringResource(Res.string.fork_update_size, state.megabytes),
                        style = typo().bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (!downloading) {
                    TextButton(
                        onClick = {
                            ForkUpdater.advance(context, allowMetered = state.phase == ForkUpdatePhase.ASK_METERED)
                        },
                    ) {
                        Text(
                            text = state.buttonText(),
                            style = typo().labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                IconButton(onClick = { ForkUpdater.dismiss(context.applicationContext) }) {
                    Icon(
                        imageVector = SimpIcons.Close,
                        contentDescription = stringResource(Res.string.fork_update_later),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (downloading) {
                LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

actual suspend fun checkForkUpdateNow(): Boolean? = ForkUpdater.checkNow(KoinPlatform.getKoin().get<Context>())

actual fun forkBuildCommit(): String = ForkUpdater.currentCommit.take(7)
