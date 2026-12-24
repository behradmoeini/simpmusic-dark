package com.maxrave.simpmusic.ui.component

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.maxrave.domain.data.entities.LocalPlaylistEntity
import com.maxrave.simpmusic.library.PlaylistAdd
import com.maxrave.simpmusic.library.PlaylistAdder
import com.maxrave.simpmusic.ui.icon.Add
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.viewModel.SharedViewModel
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.cancel
import simpmusic.composeapp.generated.resources.playlist_add_anyway
import simpmusic.composeapp.generated.resources.playlist_already_has
import simpmusic.composeapp.generated.resources.playlist_already_has_message
import simpmusic.composeapp.generated.resources.playlist_already_has_version
import simpmusic.composeapp.generated.resources.playlist_new

/**
 * The first row of the "Add to playlist" sheet: names a new playlist and puts [videoId] in it. With no
 * [videoId] (several songs picked) it only makes the playlist, which then shows up in the list.
 */
@Composable
fun NewPlaylistRow(
    videoId: String?,
    onDone: () -> Unit,
    adder: PlaylistAdder = koinInject(),
    sharedViewModel: SharedViewModel = koinInject(),
) {
    val scope = rememberCoroutineScope()
    var naming by remember { mutableStateOf(false) }
    SheetRow(text = stringResource(Res.string.playlist_new), icon = SimpIcons.Add, onClick = { naming = true })
    if (naming) {
        CreateLocalPlaylistSheet(
            onDismiss = { naming = false },
            onCreate = { title ->
                if (videoId == null) {
                    sharedViewModel.createLocalPlaylist(title)
                } else {
                    scope.launch {
                        sharedViewModel.makeToast(adder.create(title, videoId))
                        onDone()
                    }
                }
            },
        )
    }
}

/**
 * What a tap on a playlist does in the "Add to playlist" sheet: [onAdd] when [videoId] is not in it yet,
 * and otherwise the question whether to add it again. [onDone] closes the sheet.
 */
@Composable
fun rememberAddToPlaylist(
    videoId: String?,
    onAdd: (LocalPlaylistEntity) -> Unit,
    onDone: () -> Unit,
    adder: PlaylistAdder = koinInject(),
    sharedViewModel: SharedViewModel = koinInject(),
): (LocalPlaylistEntity) -> Unit {
    val scope = rememberCoroutineScope()
    var asking by remember { mutableStateOf<Pair<LocalPlaylistEntity, PlaylistAdd>?>(null) }
    asking?.let { (playlist, found) ->
        AlertDialog(
            onDismissRequest = { asking = null },
            title = { Text(stringResource(Res.string.playlist_already_has, playlist.title)) },
            text = {
                Text(
                    stringResource(
                        if (found == PlaylistAdd.OTHER_VERSION) Res.string.playlist_already_has_version else Res.string.playlist_already_has_message,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        asking = null
                        scope.launch {
                            if (videoId != null) sharedViewModel.makeToast(adder.add(playlist.id, videoId))
                            onDone()
                        }
                    },
                ) { Text(stringResource(Res.string.playlist_add_anyway)) }
            },
            dismissButton = { TextButton(onClick = { asking = null }) { Text(stringResource(Res.string.cancel)) } },
        )
    }
    return { playlist ->
        scope.launch {
            val found = if (videoId == null) PlaylistAdd.NEW else adder.check(playlist.id, videoId)
            if (found == PlaylistAdd.NEW) {
                onAdd(playlist)
                onDone()
            } else {
                asking = playlist to found
            }
        }
    }
}
