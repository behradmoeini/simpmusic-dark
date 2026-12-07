package com.maxrave.simpmusic.ui.component

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewModelScope
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maxrave.simpmusic.recommendation.engine.RecommendationEngine
import com.maxrave.simpmusic.ui.theme.typo
import com.maxrave.simpmusic.viewModel.SharedViewModel
import com.maxrave.simpmusic.viewModel.UIEvent
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.cancel
import simpmusic.composeapp.generated.resources.hide_artist
import simpmusic.composeapp.generated.resources.hide_song

/**
 * The thumbs-down on the players: hide this song, or everything by its artist, from the mixes and
 * radios, and move on. Shared by the TV and phone players.
 */
@Composable
fun DislikeDialog(
    onDismiss: () -> Unit,
    sharedViewModel: SharedViewModel = koinInject(),
    engine: RecommendationEngine = koinInject(),
) {
    // The work runs in the view model's scope, not the dialog's: the dialog leaves the moment a
    // choice is made, and stepping past an artist's songs takes seconds.
    val data by sharedViewModel.nowPlayingScreenData.collectAsStateWithLifecycle()
    val nowPlaying by sharedViewModel.nowPlayingState.collectAsStateWithLifecycle()
    val song = nowPlaying?.songEntity
    val title = song?.title ?: data.nowPlayingTitle
    val artist = song?.artistName?.firstOrNull() ?: data.artistName
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = typo().titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                TextButton(onClick = {
                    onDismiss()
                    sharedViewModel.viewModelScope.launch {
                        engine.hideSong(song?.videoId.orEmpty(), title, artist)
                        sharedViewModel.onUIEvent(UIEvent.Next)
                    }
                }) { Text(stringResource(Res.string.hide_song)) }
                if (artist.isNotBlank()) {
                    TextButton(onClick = {
                        onDismiss()
                        sharedViewModel.viewModelScope.launch {
                            engine.hideArtist(artist)
                            // The queue was made before this and may hold more of theirs (the next
                            // song was the same artist's, seen 2026-11-23): step past each one.
                            var steps = 0
                            do {
                                val before = sharedViewModel.nowPlayingState.value?.songEntity?.videoId
                                sharedViewModel.onUIEvent(UIEvent.Next)
                                withTimeoutOrNull(4_000) {
                                    while (sharedViewModel.nowPlayingState.value?.songEntity?.videoId == before) delay(100)
                                }
                                val now = sharedViewModel.nowPlayingState.value?.songEntity
                                val theirs =
                                    now?.videoId != before &&
                                        now?.artistName.orEmpty().any { it.trim().equals(artist.trim(), ignoreCase = true) }
                            } while (++steps < 20 && theirs)
                        }
                    }) { Text(stringResource(Res.string.hide_artist, artist)) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) } },
    )
}
