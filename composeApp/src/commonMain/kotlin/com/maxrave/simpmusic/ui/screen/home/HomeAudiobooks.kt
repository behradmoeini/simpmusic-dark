package com.maxrave.simpmusic.ui.screen.home

import com.maxrave.simpmusic.utils.withoutService
import com.maxrave.simpmusic.ui.component.TvTypeOnOk
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.maxrave.domain.data.model.searchResult.playlists.PlaylistsResult
import com.maxrave.simpmusic.audiobook.Audiobook
import com.maxrave.simpmusic.audiobook.AudiobookLibrary
import com.maxrave.simpmusic.audiobook.AudiobookProgress
import com.maxrave.simpmusic.ui.component.EndOfPage
import com.maxrave.simpmusic.ui.component.OpenPodcastCover
import com.maxrave.simpmusic.ui.component.SpokenProgressLine
import com.maxrave.simpmusic.ui.component.SquareCover
import com.maxrave.simpmusic.ui.component.rememberSpokenProgress
import com.maxrave.simpmusic.ui.component.spokenLength
import com.maxrave.simpmusic.ui.icon.Close
import com.maxrave.simpmusic.ui.icon.MoreVert
import com.maxrave.simpmusic.ui.icon.Search
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.navigation.destination.list.AudiobookDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.AudiobookPersonDestination
import com.maxrave.simpmusic.ui.theme.typo
import com.maxrave.simpmusic.viewModel.AudiobookViewModel
import com.maxrave.simpmusic.viewModel.OpenPodcastLoad
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.audiobooks_continue
import simpmusic.composeapp.generated.resources.audiobooks_downloads
import simpmusic.composeapp.generated.resources.audiobooks_finished
import simpmusic.composeapp.generated.resources.audiobooks_no_results
import simpmusic.composeapp.generated.resources.audiobooks_part_of
import simpmusic.composeapp.generated.resources.audiobooks_saved
import simpmusic.composeapp.generated.resources.audiobooks_search_hint
import simpmusic.composeapp.generated.resources.spoken_downloaded
import simpmusic.composeapp.generated.resources.spoken_remove_continue
import simpmusic.composeapp.generated.resources.spoken_time_left

internal fun NavController.openAudiobook(book: Audiobook) =
    navigate(
        AudiobookDestination(
            id = book.id,
            source = book.source,
            ref = book.ref,
            title = book.title,
            author = book.author,
            narrator = book.narrator,
            lang = book.lang,
            cover = book.cover,
            chapters = book.chapters,
            seconds = book.seconds,
            downloads = book.downloads,
            month = book.month,
        ),
    )

internal fun NavController.openAudiobookPerson(
    name: String,
    narrator: Boolean,
) = navigate(AudiobookPersonDestination(name = name, narrator = narrator))

/** Group names that are not one person, so they get no page of their own. */
private val GENERIC_PEOPLE =
    setOf(
        "volunteer readers", "various", "various readers", "various authors", "various artists", "anonymous", "unknown",
        "گروه خوانندگان", "گروه گویندگان", "جمعی از گویندگان", "جمعی از نویسندگان", "ناشناس", "نامشخص",
    )

/** Whether a writer or narrator name is one real person a page can be opened for. */
internal fun audiobookPersonLinkable(name: String): Boolean =
    name.isNotBlank() && AudiobookLibrary.normalize(name) !in GENERIC_PEOPLE

/** 111008 -> "111K", 24487991 -> "24.5M". */
internal fun compactCount(value: Long): String =
    when {
        value >= 10_000_000 -> "${value / 1_000_000}M"
        value >= 1_000_000 -> "${value / 1_000_000}.${(value % 1_000_000) / 100_000}M"
        value >= 10_000 -> "${value / 1_000}K"
        value >= 1_000 -> "${value / 1_000}.${(value % 1_000) / 100}K"
        else -> value.toString()
    }

/**
 * Home's Audiobooks filter: the books being listened to, saved books, a search, and the
 * catalogue's shelves (Persian and English, most downloaded first). Books play from archive.org,
 * a feed or a YouTube playlist; the search also asks YouTube itself.
 */
@Composable
internal fun HomeAudiobooksView(
    navController: NavController,
    topPadding: Dp,
    viewModel: AudiobookViewModel = koinViewModel(),
) {
    val catalog by viewModel.catalog.collectAsStateWithLifecycle()
    val saved by viewModel.saved.collectAsStateWithLifecycle()
    val progress by viewModel.continuing.collectAsStateWithLifecycle()
    val results by viewModel.search.collectAsStateWithLifecycle()
    val downloaded by viewModel.downloadedBooks.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(Unit) { viewModel.loadCatalog() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = topPadding + 8.dp, bottom = 24.dp),
    ) {
        item {
            TvTypeOnOk(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) { field ->
            TextField(
                value = query,
                onValueChange = {
                    query = it
                    viewModel.search(it)
                },
                singleLine = true,
                placeholder = { Text(stringResource(Res.string.audiobooks_search_hint)) },
                leadingIcon = { Icon(SimpIcons.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = {
                            query = ""
                            viewModel.search("")
                        }) { Icon(SimpIcons.Close, contentDescription = null) }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                shape = RoundedCornerShape(8.dp),
                colors =
                    TextFieldDefaults.colors(
                        focusedIndicatorColor = MaterialTheme.colorScheme.background.copy(alpha = 0f),
                        unfocusedIndicatorColor = MaterialTheme.colorScheme.background.copy(alpha = 0f),
                    ),
                modifier = field.fillMaxWidth(),
            )
            }
        }

        if (query.isNotBlank()) {
            when (val r = results) {
                is OpenPodcastLoad.Ready -> {
                    if (r.value.books.isEmpty() && r.value.youtube.isEmpty()) {
                        item { AudiobookHint(stringResource(Res.string.audiobooks_no_results)) }
                    }
                    items(r.value.books, key = { "b" + it.id }) { book ->
                        AudiobookRow(book) { navController.openAudiobook(book) }
                    }
                    items(r.value.youtube, key = { "y" + it.browseId }) { playlist ->
                        YouTubePlaylistRow(playlist) { navController.openAudiobook(AudiobookViewModel.bookOf(playlist)) }
                    }
                }

                else -> item { AudiobookLoading() }
            }
            item { EndOfPage() }
            return@LazyColumn
        }

        if (progress.isNotEmpty()) {
            item { AudiobookSectionTitle(stringResource(Res.string.audiobooks_continue)) }
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(progress, key = { it.book.id }) { entry ->
                        ProgressCard(entry, onRemove = { viewModel.dropFromContinue(entry.book.id) }) { navController.openAudiobook(entry.book) }
                    }
                }
            }
        }
        if (saved.isNotEmpty()) {
            item { AudiobookSectionTitle(stringResource(Res.string.audiobooks_saved)) }
            item { BookRow(saved) { navController.openAudiobook(it) } }
        }
        if (downloaded.isNotEmpty()) {
            item { AudiobookSectionTitle(stringResource(Res.string.spoken_downloaded)) }
            item { BookRow(downloaded) { navController.openAudiobook(it) } }
        }

        when (val c = catalog) {
            is OpenPodcastLoad.Ready -> {
                val byId = c.value.books.associateBy { it.id }
                c.value.shelves.forEach { shelf ->
                    val books = shelf.books.mapNotNull { byId[it] }
                    if (books.isEmpty()) return@forEach
                    item(key = "shelf" + shelf.id) { AudiobookSectionTitle(shelf.title) }
                    // A row of voices says who reads each book; every other row says who wrote it.
                    item(key = "row" + shelf.id) { BookRow(books, byReader = shelf.id.endsWith("_voices")) { navController.openAudiobook(it) } }
                }
            }

            OpenPodcastLoad.Failed -> item { ErrorRow { viewModel.loadCatalog(force = true) } }
            else -> item { AudiobookLoading() }
        }
        item { EndOfPage() }
    }
}

@Composable
internal fun BookRow(
    books: List<Audiobook>,
    byReader: Boolean = false,
    onOpen: (Audiobook) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(books, key = { it.id }) { book ->
            Column(
                Modifier
                    .width(140.dp)
                    .clickable { onOpen(book) },
            ) {
                SquareCover(book.cover, 140.dp, title = book.title)
                Spacer(Modifier.height(8.dp))
                Text(
                    text = book.title,
                    style = typo().titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val by = if (byReader) book.narrator.ifBlank { book.author } else book.author.ifBlank { book.narrator }
                if (by.isNotBlank()) {
                    Text(
                        text = by,
                        style = typo().bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (book.downloads > 0) {
                    Text(
                        text = stringResource(Res.string.audiobooks_downloads, compactCount(book.downloads)),
                        style = typo().bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ProgressCard(
    entry: AudiobookProgress,
    onRemove: () -> Unit,
    onOpen: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val position = rememberSpokenProgress(entry.chapterId)?.takeIf { !it.finished }?.positionMs ?: entry.positionMs
    val left = entry.secondsLeft(position)
    Column(
        Modifier
            .width(140.dp)
            .combinedClickable(onClick = onOpen, onLongClick = { menu = true }),
    ) {
        SquareCover(entry.book.cover, 140.dp, title = entry.book.title)
        if (entry.chapterCount > 0) {
            Spacer(Modifier.height(6.dp))
            SpokenProgressLine(entry.fraction(position), Modifier.fillMaxWidth())
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = entry.book.title,
                style = typo().titleSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.size(32.dp)) {
                    Icon(
                        SimpIcons.MoreVert,
                        contentDescription = stringResource(Res.string.spoken_remove_continue),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
                // Built anew each time it opens, so that the OK press that opened it is the one ignored.
                if (menu) DropdownMenu(expanded = true, onDismissRequest = { menu = false }, modifier = Modifier.ignoreHeldOk()) {
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.spoken_remove_continue)) },
                        leadingIcon = { Icon(SimpIcons.Close, contentDescription = null) },
                        onClick = {
                            menu = false
                            onRemove()
                        },
                    )
                }
            }
        }
        Text(
            text =
                when {
                    entry.finished -> stringResource(Res.string.audiobooks_finished)
                    left != null -> stringResource(Res.string.spoken_time_left, spokenLength(left))
                    else -> stringResource(Res.string.audiobooks_part_of, (entry.chapterIndex + 1).toString(), entry.chapterCount.toString())
                },
            style = typo().bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

/** One book in a list: cover, title, who wrote it and how often it was downloaded. */
@Composable
internal fun AudiobookRow(
    book: Audiobook,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SquareCover(book.cover, 56.dp, corner = 6.dp, title = book.title)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = book.title,
                style = typo().titleSmall,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val downloads = if (book.downloads > 0) stringResource(Res.string.audiobooks_downloads, compactCount(book.downloads)) else null
            val line = listOfNotNull(book.author.ifBlank { book.narrator }.takeIf { it.isNotBlank() }, downloads).joinToString(" · ")
            if (line.isNotBlank()) {
                Text(
                    text = line,
                    style = typo().bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun PlaylistsResult.cover(): String? = thumbnails.maxByOrNull { it.width }?.url

@Composable
private fun YouTubePlaylistRow(
    playlist: PlaylistsResult,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OpenPodcastCover(playlist.cover(), 56.dp, corner = 6.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = playlist.title,
                style = typo().titleSmall,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = listOf(playlist.author.withoutService(), playlist.itemCount).filter { it.isNotBlank() }.joinToString(" · "),
                style = typo().bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun AudiobookSectionTitle(text: String) {
    Text(
        text = text,
        style = typo().titleLarge.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold),
        color = MaterialTheme.colorScheme.onBackground,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 10.dp),
    )
}

@Composable
private fun AudiobookHint(text: String) {
    Text(
        text = text,
        style = typo().bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
internal fun AudiobookLoading() {
    Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
    }
}
