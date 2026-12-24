package com.maxrave.simpmusic.ui.screen.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maxrave.simpmusic.recommendation.DeezerArtist
import com.maxrave.simpmusic.ui.component.OpenPodcastCover
import com.maxrave.simpmusic.ui.icon.Done
import com.maxrave.simpmusic.ui.icon.Search
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.theme.typo
import com.maxrave.simpmusic.viewModel.ArtistPickerViewModel
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.picker_continue
import simpmusic.composeapp.generated.resources.picker_failed
import simpmusic.composeapp.generated.resources.picker_more
import simpmusic.composeapp.generated.resources.picker_nobody
import simpmusic.composeapp.generated.resources.picker_search
import simpmusic.composeapp.generated.resources.picker_skip
import simpmusic.composeapp.generated.resources.picker_title
import simpmusic.composeapp.generated.resources.retry

/** True while the first screen is up (or while it is being decided), so nothing else is drawn under it. */
@Composable
fun ArtistPickerIfNeeded(viewModel: ArtistPickerViewModel = koinViewModel()): Boolean {
    val state by viewModel.state.collectAsStateWithLifecycle()
    when (state.needed) {
        false -> return false
        null -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        true -> ArtistPicker(state, viewModel)
    }
    return true
}

@Composable
private fun ArtistPicker(
    state: ArtistPickerViewModel.State,
    viewModel: ArtistPickerViewModel,
) {
    val colors = MaterialTheme.colorScheme
    val missing = ArtistPickerViewModel.ENOUGH - state.chosen.size
    Column(Modifier.fillMaxSize().background(colors.background).systemBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(Res.string.picker_title),
                style = typo().titleLarge.copy(fontSize = 24.sp),
                color = colors.onBackground,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = viewModel::finish) {
                Text(stringResource(Res.string.picker_skip), color = colors.onSurfaceVariant)
            }
        }
        TextField(
            value = state.query,
            onValueChange = viewModel::search,
            singleLine = true,
            leadingIcon = { Icon(SimpIcons.Search, contentDescription = null) },
            placeholder = { Text(stringResource(Res.string.picker_search)) },
            shape = RoundedCornerShape(8.dp),
            colors =
                TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedContainerColor = colors.surfaceContainerHigh,
                    unfocusedContainerColor = colors.surfaceContainerHigh,
                ),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        )
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val shown = state.found ?: state.artists
            when {
                shown.isNotEmpty() ->
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(104.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(shown, key = { it.id }) { artist ->
                            ArtistChoice(artist, chosen = state.chosen.any { it.id == artist.id }) { viewModel.toggle(artist) }
                        }
                    }

                state.found != null -> Text(stringResource(Res.string.picker_nobody), style = typo().bodyMedium, color = colors.onSurfaceVariant)

                state.failed ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(stringResource(Res.string.picker_failed), style = typo().bodyMedium, color = colors.onSurfaceVariant)
                        TextButton(onClick = viewModel::loadArtists) { Text(stringResource(Res.string.retry)) }
                    }

                else -> CircularProgressIndicator()
            }
        }
        Button(
            onClick = viewModel::finish,
            enabled = missing <= 0,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(16.dp).heightIn(min = 48.dp),
        ) {
            Text(
                if (missing > 0) {
                    stringResource(Res.string.picker_more, missing.toString())
                } else {
                    stringResource(Res.string.picker_continue)
                },
                color = LocalContentColor.current,
            )
        }
    }
}

@Composable
private fun ArtistChoice(
    artist: DeezerArtist,
    chosen: Boolean,
    onToggle: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier =
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .toggleable(value = chosen, onValueChange = { onToggle() })
                .padding(4.dp),
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            OpenPodcastCover(artist.picture, 92.dp, corner = 46.dp)
            if (chosen) {
                Box(Modifier.size(92.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)))
                Box(Modifier.size(28.dp).clip(CircleShape).background(colors.primary), contentAlignment = Alignment.Center) {
                    Icon(SimpIcons.Done, contentDescription = null, tint = colors.onPrimary, modifier = Modifier.size(18.dp))
                }
            }
        }
        Text(
            text = artist.name,
            style = typo().bodyMedium,
            color = if (chosen) colors.onBackground else colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}
