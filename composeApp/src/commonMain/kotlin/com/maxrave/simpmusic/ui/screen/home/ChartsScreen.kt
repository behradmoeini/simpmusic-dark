package com.maxrave.simpmusic.ui.screen.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.maxrave.simpmusic.chart.ChartCard
import com.maxrave.simpmusic.chart.ChartShelves
import com.maxrave.simpmusic.expect.ui.DesktopMiniPlayerClearance
import com.maxrave.simpmusic.expect.ui.VerticalScrollBar
import com.maxrave.simpmusic.ui.component.CenterLoadingBox
import com.maxrave.simpmusic.ui.component.EndOfPage
import com.maxrave.simpmusic.ui.component.NormalAppBar
import com.maxrave.simpmusic.ui.icon.ArrowBackIosNew
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.navigation.destination.list.PlaylistDestination
import com.maxrave.simpmusic.ui.theme.typo
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.charts
import simpmusic.composeapp.generated.resources.charts_none
import simpmusic.composeapp.generated.resources.charts_persian
import simpmusic.composeapp.generated.resources.charts_persian_kinds
import simpmusic.composeapp.generated.resources.charts_persian_singers
import simpmusic.composeapp.generated.resources.charts_world
import simpmusic.composeapp.generated.resources.search_see_all

/** Every chart on one page: the Persian ones, the world's, then Persian playlists by kind and by singer. */
@Composable
fun ChartsScreen(
    navController: NavController,
    shelves: ChartShelves = koinInject(),
) {
    val charts by shelves.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { shelves.load() }
    val state = rememberLazyGridState()
    Column {
        NormalAppBar(
            title = { Text(stringResource(Res.string.charts), style = typo().titleMedium) },
            leftIcon = {
                IconButton(onClick = { navController.navigateUp() }) { Icon(SimpIcons.ArrowBackIosNew, contentDescription = "Back") }
            },
        )
        when {
            charts.isEmpty && charts.loading -> CenterLoadingBox(Modifier.fillMaxSize())

            charts.isEmpty ->
                Text(
                    stringResource(Res.string.charts_none),
                    style = typo().bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )

            else -> {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(CHART_CARD),
                    state = state,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    section(Res.string.charts_persian, charts.persian, navController)
                    section(Res.string.charts_world, charts.world, navController)
                    section(Res.string.charts_persian_kinds, charts.persianKinds, navController)
                    section(Res.string.charts_persian_singers, charts.persianSingers, navController)
                    item(span = { GridItemSpan(maxLineSpan) }) { EndOfPage() }
                }
                VerticalScrollBar(scrollState = state, modifier = Modifier.padding(bottom = DesktopMiniPlayerClearance))
            }
        }
    }
}

private fun LazyGridScope.section(
    title: StringResource,
    cards: List<ChartCard>,
    navController: NavController,
) {
    if (cards.isEmpty()) return
    item(key = title.key, span = { GridItemSpan(maxLineSpan) }) { ChartsTitle(stringResource(title)) }
    items(cards, key = { "${title.key}/${it.id}" }) { ChartCoverCard(it, navController) }
}

/** A row of charts on the Search page. [onAll] opens the page with all of them. */
@Composable
internal fun ChartRow(
    title: String,
    cards: List<ChartCard>,
    navController: NavController,
    onAll: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ChartsTitle(title, Modifier.weight(1f))
            TextButton(onClick = onAll) { Text(stringResource(Res.string.search_see_all)) }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(cards, key = { it.id }) { ChartCoverCard(it, navController) }
        }
    }
}

@Composable
private fun ChartsTitle(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        style = typo().titleMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onBackground,
        maxLines = 1,
        modifier = modifier.padding(top = 8.dp),
    )
}

@Composable
private fun ChartCoverCard(
    card: ChartCard,
    navController: NavController,
) {
    ShelfCard(
        cover = card.image,
        title = card.name,
        subtitle = card.about,
        size = CHART_CARD,
        onClick = { navController.navigate(PlaylistDestination(card.id)) },
    )
}

private val CHART_CARD = 144.dp
