package com.maxrave.simpmusic.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.icon.Sort
import com.maxrave.simpmusic.ui.theme.typo
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.recommended_songs
import simpmusic.composeapp.generated.resources.recommended_songs_based_on
import simpmusic.composeapp.generated.resources.sort_artist
import simpmusic.composeapp.generated.resources.sort_by
import simpmusic.composeapp.generated.resources.sort_playlist_order
import simpmusic.composeapp.generated.resources.sort_title

/** The orders an online playlist can be read in; the playlist itself is never changed. */
enum class TrackSort(
    val label: StringResource,
) {
    PLAYLIST(Res.string.sort_playlist_order),
    TITLE(Res.string.sort_title),
    ARTIST(Res.string.sort_artist),
    ;

    fun apply(tracks: List<Track>): List<Track> =
        when (this) {
            PLAYLIST -> tracks
            TITLE -> tracks.sortedBy { it.title.lowercase() }
            ARTIST -> tracks.sortedWith(compareBy({ it.artists?.firstOrNull()?.name.orEmpty().lowercase() }, { it.title.lowercase() }))
        }
}

@Composable
fun TrackSortButton(
    current: TrackSort,
    onPick: (TrackSort) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) {
            Icon(SimpIcons.Sort, contentDescription = stringResource(Res.string.sort_by), tint = Color.White, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(current.label), style = typo().bodyMedium, color = Color.White)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            TrackSort.entries.forEach { order ->
                DropdownMenuItem(
                    text = { Text(stringResource(order.label), style = typo().bodyMedium) },
                    onClick = {
                        open = false
                        onPick(order)
                    },
                )
            }
        }
    }
}

/** Opens the suggestions under a playlist. */
@Composable
fun RecommendedHeading() {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 28.dp, bottom = 8.dp)) {
        Text(stringResource(Res.string.recommended_songs), style = typo().titleMedium, color = Color.White)
        Text(stringResource(Res.string.recommended_songs_based_on), style = typo().bodySmall, color = Color.White.copy(alpha = 0.7f))
    }
}
