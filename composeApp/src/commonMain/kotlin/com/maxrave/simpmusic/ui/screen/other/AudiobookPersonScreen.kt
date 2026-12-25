package com.maxrave.simpmusic.ui.screen.other

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.maxrave.simpmusic.audiobook.Audiobook
import com.maxrave.simpmusic.audiobook.AudiobookCatalog
import com.maxrave.simpmusic.audiobook.AudiobookLibrary
import com.maxrave.simpmusic.ui.component.EndOfPage
import com.maxrave.simpmusic.ui.icon.ArrowBackIosNew
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.screen.home.AudiobookLoading
import com.maxrave.simpmusic.ui.screen.home.AudiobookRow
import com.maxrave.simpmusic.ui.screen.home.ErrorRow
import com.maxrave.simpmusic.ui.screen.home.openAudiobook
import com.maxrave.simpmusic.ui.theme.typo
import com.maxrave.simpmusic.viewModel.AudiobookViewModel
import com.maxrave.simpmusic.viewModel.OpenPodcastLoad
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.audiobooks_books_by
import simpmusic.composeapp.generated.resources.audiobooks_narrated_by
import simpmusic.composeapp.generated.resources.audiobooks_no_books_person

/** The catalogue's books by one writer, or read by one narrator, most known first. */
@Composable
fun AudiobookPersonScreen(
    name: String,
    narrator: Boolean,
    navController: NavController,
    viewModel: AudiobookViewModel = koinViewModel(),
) {
    val catalog by viewModel.catalog.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) { viewModel.loadCatalog() }

    val ready = catalog as? OpenPodcastLoad.Ready
    val books = remember(ready?.value, name, narrator) { ready?.value?.let { booksOfPerson(it, name, narrator) }.orEmpty() }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(bottom = 120.dp),
    ) {
        item {
            Row(Modifier.statusBarsPadding().fillMaxWidth().padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { navController.navigateUp() }, modifier = Modifier.padding(4.dp)) {
                    Icon(SimpIcons.ArrowBackIosNew, contentDescription = null, tint = MaterialTheme.colorScheme.onBackground)
                }
                Text(
                    text = stringResource(if (narrator) Res.string.audiobooks_narrated_by else Res.string.audiobooks_books_by, name),
                    style = typo().titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        when (catalog) {
            is OpenPodcastLoad.Ready ->
                if (books.isEmpty()) {
                    item {
                        Text(
                            text = stringResource(Res.string.audiobooks_no_books_person),
                            style = typo().bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                } else {
                    items(books, key = { it.id }) { book ->
                        AudiobookRow(book) { navController.openAudiobook(book) }
                    }
                }
            OpenPodcastLoad.Failed -> item { ErrorRow { viewModel.loadCatalog(force = true) } }
            else -> item { AudiobookLoading() }
        }
        item { EndOfPage() }
    }
}

/** Catalogue books whose writer ([narrator] false) or narrator ([narrator] true) is [name], best first. */
internal fun booksOfPerson(
    catalog: AudiobookCatalog,
    name: String,
    narrator: Boolean,
): List<Audiobook> {
    val target = AudiobookLibrary.normalize(name)
    if (target.isBlank()) return emptyList()
    return catalog.books
        .filter { book ->
            val field = if (narrator) book.narrator else book.author
            if (field.isBlank()) return@filter false
            val whole = AudiobookLibrary.normalize(field)
            whole == target || whole.split(Regex("[,،/&؛;]| و | and | & ")).any { it.trim() == target }
        }.sortedWith(compareByDescending<Audiobook> { it.known }.thenByDescending { it.downloads })
}
