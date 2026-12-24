package com.maxrave.simpmusic.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maxrave.simpmusic.expect.ui.syncedAgo
import com.maxrave.simpmusic.library.link.FollowProgress
import com.maxrave.simpmusic.library.link.FollowedPlaylists
import com.maxrave.simpmusic.library.link.playlistUrl
import com.maxrave.simpmusic.ui.icon.OpenInNew
import com.maxrave.simpmusic.ui.icon.Refresh
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.icon.Sync
import com.maxrave.simpmusic.ui.icon.SyncDisabled
import com.maxrave.simpmusic.ui.theme.typo
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.follow_failed
import simpmusic.composeapp.generated.resources.follow_finding
import simpmusic.composeapp.generated.resources.follow_gone
import simpmusic.composeapp.generated.resources.follow_not_found
import simpmusic.composeapp.generated.resources.follow_now
import simpmusic.composeapp.generated.resources.follow_open
import simpmusic.composeapp.generated.resources.follow_reading
import simpmusic.composeapp.generated.resources.follow_same_as
import simpmusic.composeapp.generated.resources.follow_stop
import simpmusic.composeapp.generated.resources.follow_updated
import simpmusic.composeapp.generated.resources.follow_waiting

/** Under a playlist that keeps up with one elsewhere: which, and how fresh it is. Nothing for any other playlist. */
@Composable
fun FollowedPlaylistLine(
    localId: Long,
    followed: FollowedPlaylists = koinInject(),
) {
    val all by followed.all.collectAsStateWithLifecycle()
    val doing by followed.progress.collectAsStateWithLifecycle()
    val playlist = all[localId] ?: return
    val progress = doing[localId] ?: FollowProgress()
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    var menu by remember { mutableStateOf(false) }
    val service = playlist.service.label

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable { menu = true }
                .heightIn(min = 48.dp)
                .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (progress.step == FollowProgress.Step.READING || progress.step == FollowProgress.Step.LOOKING) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
        } else {
            Icon(SimpIcons.Sync, contentDescription = null, tint = Color.White.copy(alpha = 0.8f), modifier = Modifier.size(18.dp))
        }
        Column {
            Text(stringResource(Res.string.follow_same_as, service), style = typo().bodySmall, color = Color.White, maxLines = 1)
            Text(
                text =
                    when {
                        progress.step == FollowProgress.Step.LOOKING -> stringResource(Res.string.follow_finding, progress.done, progress.total)
                        progress.step == FollowProgress.Step.WAITING -> stringResource(Res.string.follow_waiting)
                        progress.step == FollowProgress.Step.READING -> stringResource(Res.string.follow_reading)
                        playlist.gone -> stringResource(Res.string.follow_gone, service)
                        progress.failed -> stringResource(Res.string.follow_failed, service)
                        else -> stringResource(Res.string.follow_updated, syncedAgo(playlist.checkedAt))
                    },
                style = typo().bodySmall,
                color = Color.White.copy(alpha = 0.7f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    if (menu) {
        PlainSheet(playlist.name, onDismiss = { menu = false }) {
            if (playlist.notFound > 0) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) { SheetNote(stringResource(Res.string.follow_not_found, playlist.notFound, playlist.songs)) }
            }
            SheetRow(
                text = stringResource(Res.string.follow_now),
                icon = SimpIcons.Refresh,
                onClick = {
                    menu = false
                    scope.launch { followed.check(localId) }
                },
            )
            SheetRow(
                text = stringResource(Res.string.follow_open, service),
                icon = SimpIcons.OpenInNew,
                onClick = {
                    menu = false
                    uriHandler.openUri(playlist.service.playlistUrl(playlist.id))
                },
            )
            SheetRow(
                text = stringResource(Res.string.follow_stop),
                icon = SimpIcons.SyncDisabled,
                onClick = {
                    menu = false
                    followed.stopFollowing(localId)
                },
            )
        }
    }
}
