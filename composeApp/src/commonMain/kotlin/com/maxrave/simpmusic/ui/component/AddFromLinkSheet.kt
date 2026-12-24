package com.maxrave.simpmusic.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maxrave.simpmusic.library.link.AddLinkState
import com.maxrave.simpmusic.library.link.AddLinkState.Problem
import com.maxrave.simpmusic.library.link.LinkAdder
import com.maxrave.simpmusic.library.link.PastedLink
import com.maxrave.simpmusic.library.link.SourceListing
import com.maxrave.simpmusic.ui.theme.typo
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.add_link
import simpmusic.composeapp.generated.resources.add_link_added_all
import simpmusic.composeapp.generated.resources.add_link_adding
import simpmusic.composeapp.generated.resources.add_link_bad
import simpmusic.composeapp.generated.resources.add_link_choose
import simpmusic.composeapp.generated.resources.add_link_choose_none
import simpmusic.composeapp.generated.resources.add_link_failed_some
import simpmusic.composeapp.generated.resources.add_link_field
import simpmusic.composeapp.generated.resources.add_link_in_library
import simpmusic.composeapp.generated.resources.add_link_intro
import simpmusic.composeapp.generated.resources.add_link_leave
import simpmusic.composeapp.generated.resources.add_link_n
import simpmusic.composeapp.generated.resources.add_link_no_playlists
import simpmusic.composeapp.generated.resources.add_link_not_there
import simpmusic.composeapp.generated.resources.add_link_paste
import simpmusic.composeapp.generated.resources.add_link_reading
import simpmusic.composeapp.generated.resources.add_link_select_all
import simpmusic.composeapp.generated.resources.add_link_select_none
import simpmusic.composeapp.generated.resources.add_link_spotify_more
import simpmusic.composeapp.generated.resources.add_link_spotify_more_hint
import simpmusic.composeapp.generated.resources.add_link_start
import simpmusic.composeapp.generated.resources.add_link_unreachable
import simpmusic.composeapp.generated.resources.add_link_unsupported
import simpmusic.composeapp.generated.resources.icon_done

/**
 * Paste a link, get the playlist: from Spotify, YouTube, SoundCloud, Apple Music, Deezer or TIDAL. A link
 * to a person's profile lists their playlists to choose from. The work is [LinkAdder]'s.
 *
 * [shared] is a link that came from another app or the search field; it is read without asking again.
 */
@Composable
fun AddFromLinkSheet(
    shared: String,
    onDismiss: () -> Unit,
    onOpen: (localId: Long) -> Unit,
    adder: LinkAdder = koinInject(),
) {
    val state by adder.state.collectAsStateWithLifecycle()
    var spotifyImport by rememberSaveable { mutableStateOf(false) }
    val close = {
        adder.reset()
        onDismiss()
    }
    LaunchedEffect(shared) { if (shared.isNotBlank()) adder.read(shared) }
    LaunchedEffect(state) {
        (state as? AddLinkState.Added)?.let {
            close()
            onOpen(it.localId)
        }
    }
    if (spotifyImport) {
        SpotifyImportSheet(onDismiss = close)
        return
    }
    PlainSheet(stringResource(Res.string.add_link), close) {
        when (val now = state) {
            is AddLinkState.Idle ->
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Paste(shared, now, adder::read)
                    SheetTwoLines(
                        stringResource(Res.string.add_link_spotify_more),
                        stringResource(Res.string.add_link_spotify_more_hint),
                        Modifier.fillMaxWidth().clickable { spotifyImport = true }.padding(vertical = 10.dp),
                    )
                }

            AddLinkState.Reading, is AddLinkState.Added ->
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    SheetNote(stringResource(Res.string.add_link_reading))
                }

            is AddLinkState.Choose -> Choose(now, adder::add)

            is AddLinkState.Adding ->
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    LinearProgressIndicator(progress = { now.done.toFloat() / now.total }, modifier = Modifier.fillMaxWidth())
                    SheetNote(stringResource(Res.string.add_link_adding, now.done, now.total))
                    SheetNote(stringResource(Res.string.add_link_leave))
                }

            is AddLinkState.AddedAll ->
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SheetNote(pluralStringResource(Res.plurals.add_link_added_all, now.count, now.count))
                    if (now.failed.isNotEmpty()) SheetNote(stringResource(Res.string.add_link_failed_some, now.failed.joinToString()))
                    Button(onClick = close) { Text(stringResource(Res.string.icon_done), color = MaterialTheme.colorScheme.onPrimary) }
                }
        }
    }
}

@Composable
private fun Paste(
    shared: String,
    state: AddLinkState.Idle,
    onRead: (String) -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(shared) }
    val clipboard = LocalClipboardManager.current
    SheetNote(stringResource(Res.string.add_link_intro))
    OutlinedTextField(
        value = text,
        onValueChange = { new ->
            // A whole link arriving at once was pasted: there is nothing left to press.
            val pasted = new.length - text.length > 8 && PastedLink.of(new) != null
            text = new
            if (pasted) onRead(new)
        },
        label = { Text(stringResource(Res.string.add_link_field)) },
        singleLine = true,
        isError = state.problem != null,
        supportingText =
            state.problem?.let { problem ->
                {
                    Text(
                        when (problem) {
                            Problem.NO_LINK -> stringResource(Res.string.add_link_bad)
                            Problem.UNSUPPORTED -> stringResource(Res.string.add_link_unsupported, state.service)
                            Problem.NOT_THERE -> stringResource(Res.string.add_link_not_there)
                            Problem.NO_PLAYLISTS -> stringResource(Res.string.add_link_no_playlists)
                            Problem.UNREACHABLE -> stringResource(Res.string.add_link_unreachable)
                        },
                    )
                }
            },
        trailingIcon = {
            TextButton(
                onClick = {
                    clipboard.getText()?.text?.trim()?.takeIf { it.isNotEmpty() }?.let {
                        text = it
                        onRead(it)
                    }
                },
            ) { Text(stringResource(Res.string.add_link_paste)) }
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { if (text.isNotBlank()) onRead(text) }),
        modifier = Modifier.fillMaxWidth(),
    )
    Button(
        onClick = { onRead(text) },
        enabled = text.isNotBlank(),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) {
        Text(stringResource(Res.string.add_link_start), color = MaterialTheme.colorScheme.onPrimary)
    }
}

@Composable
private fun ColumnScope.Choose(
    state: AddLinkState.Choose,
    onAdd: (List<SourceListing>) -> Unit,
) {
    val open = remember(state) { state.profile.playlists.filter { it.id !in state.known } }
    var chosen by remember(state) { mutableStateOf(emptySet<String>()) }
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SheetTwoLines(state.profile.name, stringResource(Res.string.add_link_choose), Modifier.weight(1f))
        if (open.isNotEmpty()) {
            TextButton(onClick = { chosen = if (chosen.size == open.size) emptySet() else open.mapTo(HashSet()) { it.id } }) {
                Text(stringResource(if (chosen.size == open.size) Res.string.add_link_select_none else Res.string.add_link_select_all))
            }
        }
    }
    LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth()) {
        items(state.profile.playlists, key = { it.id }) { listing ->
            val known = listing.id in state.known
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .toggleable(value = known || listing.id in chosen, enabled = !known, role = Role.Checkbox) { on ->
                            chosen = if (on) chosen + listing.id else chosen - listing.id
                        }.padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OpenPodcastCover(listing.image, 48.dp, title = listing.name)
                SheetTwoLines(
                    listing.name,
                    if (known) stringResource(Res.string.add_link_in_library) else listing.songs?.let { songListLength(it) }.orEmpty(),
                    Modifier.weight(1f),
                    lines = 1,
                )
                Checkbox(checked = known || listing.id in chosen, onCheckedChange = null, enabled = !known)
            }
        }
    }
    Button(
        onClick = { onAdd(state.profile.playlists.filter { it.id in chosen }) },
        enabled = chosen.isNotEmpty(),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).heightIn(min = 48.dp),
    ) {
        Text(
            if (chosen.isEmpty()) stringResource(Res.string.add_link_choose_none) else pluralStringResource(Res.plurals.add_link_n, chosen.size, chosen.size),
            color = MaterialTheme.colorScheme.onPrimary,
        )
    }
}

@Composable
internal fun SheetNote(text: String) {
    Text(text, style = typo().bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun SheetTwoLines(
    title: String,
    text: String,
    modifier: Modifier,
    lines: Int = Int.MAX_VALUE,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = typo().titleSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = lines, overflow = TextOverflow.Ellipsis)
        if (text.isNotEmpty()) Text(text, style = typo().bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = lines, overflow = TextOverflow.Ellipsis)
    }
}
