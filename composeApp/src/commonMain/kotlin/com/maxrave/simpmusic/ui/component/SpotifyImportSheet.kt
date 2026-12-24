package com.maxrave.simpmusic.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.eygraber.uri.toKmpUri
import com.maxrave.simpmusic.expect.ui.filePickerResult
import com.maxrave.simpmusic.library.SpotifyImportState
import com.maxrave.simpmusic.library.SpotifyImportState.Failure
import com.maxrave.simpmusic.library.SpotifyImportState.Step
import com.maxrave.simpmusic.library.SpotifyImporter
import com.maxrave.simpmusic.ui.theme.typo
import com.maxrave.simpmusic.viewModel.readPickedFile
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.icon_done
import simpmusic.composeapp.generated.resources.import_progress_songs
import simpmusic.composeapp.generated.resources.liked_songs
import simpmusic.composeapp.generated.resources.spotify_import
import simpmusic.composeapp.generated.resources.spotify_import_as_liked
import simpmusic.composeapp.generated.resources.spotify_import_as_liked_hint
import simpmusic.composeapp.generated.resources.spotify_import_bad_file
import simpmusic.composeapp.generated.resources.spotify_import_bad_link
import simpmusic.composeapp.generated.resources.spotify_import_continue
import simpmusic.composeapp.generated.resources.spotify_import_discard
import simpmusic.composeapp.generated.resources.spotify_import_done
import simpmusic.composeapp.generated.resources.spotify_import_file
import simpmusic.composeapp.generated.resources.spotify_import_file_hint
import simpmusic.composeapp.generated.resources.spotify_import_intro
import simpmusic.composeapp.generated.resources.spotify_import_leave
import simpmusic.composeapp.generated.resources.spotify_import_liked_link
import simpmusic.composeapp.generated.resources.spotify_import_liked_steps
import simpmusic.composeapp.generated.resources.spotify_import_liked_title
import simpmusic.composeapp.generated.resources.spotify_import_link
import simpmusic.composeapp.generated.resources.spotify_import_look_again
import simpmusic.composeapp.generated.resources.spotify_import_matching
import simpmusic.composeapp.generated.resources.spotify_import_not_found
import simpmusic.composeapp.generated.resources.spotify_import_not_public
import simpmusic.composeapp.generated.resources.spotify_import_partial
import simpmusic.composeapp.generated.resources.spotify_import_reading
import simpmusic.composeapp.generated.resources.spotify_import_start
import simpmusic.composeapp.generated.resources.spotify_import_stop
import simpmusic.composeapp.generated.resources.spotify_import_stopped
import simpmusic.composeapp.generated.resources.spotify_import_stopped_error
import simpmusic.composeapp.generated.resources.spotify_import_unreachable
import simpmusic.composeapp.generated.resources.spotify_import_wait_network
import simpmusic.composeapp.generated.resources.spotify_import_wait_youtube
import java.net.URLDecoder

/**
 * Bringing a Spotify playlist, or Liked Songs, across. The work is [SpotifyImporter]'s: this sheet only
 * starts it and shows how far it is, so it can be closed and opened again at any time.
 */
@Composable
fun SpotifyImportSheet(
    onDismiss: () -> Unit,
    importer: SpotifyImporter = koinInject(),
) {
    val state by importer.state.collectAsStateWithLifecycle()
    PlainSheet(stringResource(Res.string.spotify_import), onDismiss) {
        Column(
            modifier =
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (state.step) {
                Step.IDLE, Step.FAILED -> Start(state.failure, importer)

                Step.READING, Step.MATCHING, Step.WAITING_FOR_YOUTUBE, Step.WAITING_FOR_NETWORK -> {
                    Name(state)
                    Counted(state)
                    Quiet(
                        stringResource(
                            when (state.step) {
                                Step.READING -> Res.string.spotify_import_reading
                                Step.WAITING_FOR_YOUTUBE -> Res.string.spotify_import_wait_youtube
                                Step.WAITING_FOR_NETWORK -> Res.string.spotify_import_wait_network
                                else -> Res.string.spotify_import_matching
                            },
                        ),
                    )
                    Quiet(stringResource(Res.string.spotify_import_leave))
                    TextButton(onClick = importer::stop) { Text(stringResource(Res.string.spotify_import_stop)) }
                }

                Step.STOPPED -> {
                    Name(state)
                    Counted(state)
                    Quiet(stringResource(if (state.failure != null) Res.string.spotify_import_stopped_error else Res.string.spotify_import_stopped))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = importer::resume) { Text(stringResource(Res.string.spotify_import_continue), color = MaterialTheme.colorScheme.onPrimary) }
                        TextButton(onClick = importer::dismiss) { Text(stringResource(Res.string.spotify_import_discard)) }
                    }
                }

                Step.DONE -> Result(state, importer, onDismiss)
            }
        }
    }
}

@Composable
private fun Start(
    failure: Failure?,
    importer: SpotifyImporter,
) {
    var link by rememberSaveable { mutableStateOf("") }
    var liked by rememberSaveable { mutableStateOf(false) }
    val picker =
        filePickerResult { file ->
            if (file != null) importer.importFile(nameOf(file), liked) { readPickedFile(file.toKmpUri()) }
        }
    if (failure != null) {
        Text(
            text =
                stringResource(
                    when (failure) {
                        Failure.BAD_LINK -> Res.string.spotify_import_bad_link
                        Failure.LIKED_LINK -> Res.string.spotify_import_liked_link
                        Failure.NOT_PUBLIC -> Res.string.spotify_import_not_public
                        Failure.BAD_FILE -> Res.string.spotify_import_bad_file
                        Failure.UNREACHABLE, Failure.OTHER -> Res.string.spotify_import_unreachable
                    },
                ),
            style = typo().bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
    }
    Quiet(stringResource(Res.string.spotify_import_intro))
    OutlinedTextField(
        value = link,
        onValueChange = { link = it },
        label = { Text(stringResource(Res.string.spotify_import_link)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .toggleable(value = liked, role = Role.Switch, onValueChange = { liked = it })
                .heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TwoLines(stringResource(Res.string.spotify_import_as_liked), stringResource(Res.string.spotify_import_as_liked_hint), Modifier.weight(1f))
        Switch(checked = liked, onCheckedChange = null)
    }
    Button(
        onClick = { importer.importLink(link.trim(), liked) },
        enabled = link.isNotBlank(),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) {
        Text(stringResource(Res.string.spotify_import_start), color = MaterialTheme.colorScheme.onPrimary)
    }
    TwoLines(
        stringResource(Res.string.spotify_import_file),
        stringResource(Res.string.spotify_import_file_hint),
        Modifier.fillMaxWidth().clickable { picker.launch() }.padding(vertical = 10.dp),
    )
    TwoLines(stringResource(Res.string.spotify_import_liked_title), stringResource(Res.string.spotify_import_liked_steps), Modifier.fillMaxWidth())
}

@Composable
private fun Result(
    state: SpotifyImportState,
    importer: SpotifyImporter,
    onDismiss: () -> Unit,
) {
    Name(state)
    Quiet(stringResource(Res.string.spotify_import_done, state.found, state.total))
    if (state.partial) Quiet(stringResource(Res.string.spotify_import_partial))
    if (state.notFound.isNotEmpty()) {
        Text(
            stringResource(Res.string.spotify_import_not_found, state.notFound.size),
            style = typo().titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 240.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.notFound) { song -> TwoLines(song.title, song.artists.joinToString(), Modifier.fillMaxWidth(), lines = 1) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = {
                importer.dismiss()
                onDismiss()
            },
        ) { Text(stringResource(Res.string.icon_done), color = MaterialTheme.colorScheme.onPrimary) }
        if (state.notFound.isNotEmpty()) {
            TextButton(onClick = importer::retryNotFound) { Text(stringResource(Res.string.spotify_import_look_again)) }
        }
    }
}

/** Which playlist it is; nothing while that is not known yet, or when there are several. */
@Composable
private fun Name(state: SpotifyImportState) {
    val name = if (state.liked) stringResource(Res.string.liked_songs) else state.name
    if (name.isBlank()) return
    Text(name, style = typo().titleSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Counted(state: SpotifyImportState) {
    if (state.total <= 0) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    LinearProgressIndicator(progress = { state.done.toFloat() / state.total }, modifier = Modifier.fillMaxWidth())
    Quiet(stringResource(Res.string.import_progress_songs, state.done, state.total))
}

@Composable
private fun Quiet(text: String) {
    Text(text, style = typo().bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun TwoLines(
    title: String,
    text: String,
    modifier: Modifier,
    lines: Int = Int.MAX_VALUE,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = typo().titleSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = lines, overflow = TextOverflow.Ellipsis)
        Text(text, style = typo().bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = lines, overflow = TextOverflow.Ellipsis)
    }
}

/** The file's own name, from a path (Desktop) or a content address that carries one (Android); else null. */
private fun nameOf(file: String): String? =
    (if (file.startsWith("content:")) runCatching { URLDecoder.decode(file, "UTF-8") }.getOrDefault(file) else file)
        .substringAfterLast('/')
        .substringAfterLast('\\')
        .takeIf { '.' in it }
