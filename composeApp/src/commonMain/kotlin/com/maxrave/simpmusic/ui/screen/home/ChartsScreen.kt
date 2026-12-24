package com.maxrave.simpmusic.ui.screen.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.maxrave.simpmusic.chart.ChartCard
import com.maxrave.simpmusic.chart.ChartShelves
import com.maxrave.simpmusic.expect.ui.DesktopMiniPlayerClearance
import com.maxrave.simpmusic.expect.ui.VerticalScrollBar
import com.maxrave.simpmusic.ui.component.CenterLoadingBox
import com.maxrave.simpmusic.ui.component.ChartCoverArt
import com.maxrave.simpmusic.ui.component.EndOfPage
import com.maxrave.simpmusic.ui.component.NormalAppBar
import com.maxrave.simpmusic.ui.component.OpenPodcastCover
import com.maxrave.simpmusic.ui.component.TvHeroItem
import com.maxrave.simpmusic.ui.component.tvHero
import com.maxrave.simpmusic.ui.icon.ArrowBackIosNew
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.navigation.destination.list.playlistPageOf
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

/** The Charts page behind Search's tile, laid out as Spotify's: a row for each kind of chart, Iran's among them. */
@Composable
fun ChartsScreen(
    navController: NavController,
    shelves: ChartShelves = koinInject(),
) {
    val charts by shelves.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { shelves.load() }
    val state = rememberLazyListState()
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(TINT_HEIGHT)
                .graphicsLayer {
                    // The colour belongs to the top of the page and leaves with it.
                    alpha = if (state.firstVisibleItemIndex > 0) 0f else (1f - state.firstVisibleItemScrollOffset / size.height).coerceIn(0f, 1f)
                }.background(Brush.verticalGradient(listOf(TINT, Color.Transparent))),
        )
        Column {
            NormalAppBar(
                title = {},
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
                    // Iran's own row follows the first one that has the world's chart: "Featured Charts".
                    val featured = charts.shelves.indexOfFirst { shelf -> shelf.cards.any { it.name.endsWith("- Global") } && shelf.cards.size > 1 } + 1
                    LazyColumn(
                        state = state,
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        item(key = "title") {
                            Text(
                                stringResource(Res.string.charts),
                                style = typo().titleLarge.copy(fontSize = 32.sp),
                                modifier = Modifier.padding(horizontal = 16.dp).padding(top = 24.dp),
                            )
                        }
                        charts.shelves.take(featured).forEach { row(it.title, it.cards, navController) }
                        row(Res.string.charts_persian, charts.persian, navController)
                        charts.shelves.drop(featured).forEach { row(it.title, it.cards, navController) }
                        row(Res.string.charts_world, charts.world, navController)
                        row(Res.string.charts_persian_kinds, charts.persianKinds, navController)
                        row(Res.string.charts_persian_singers, charts.persianSingers, navController)
                        item(key = "end") { EndOfPage() }
                    }
                    VerticalScrollBar(scrollState = state, modifier = Modifier.padding(bottom = DesktopMiniPlayerClearance))
                }
            }
        }
    }
}

private fun LazyListScope.row(
    title: StringResource,
    cards: List<ChartCard>,
    navController: NavController,
) {
    if (cards.isNotEmpty()) item(key = title.key) { ChartRow(stringResource(title), cards, navController) }
}

private fun LazyListScope.row(
    title: String,
    cards: List<ChartCard>,
    navController: NavController,
) {
    item(key = "spotify/$title") { ChartRow(title, cards, navController) }
}

@Composable
private fun ChartRow(
    title: String,
    cards: List<ChartCard>,
    navController: NavController,
) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = typo().titleMedium.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(cards, key = { "${it.service}/${it.id}" }) { ChartCoverCard(it, navController) }
        }
    }
}

/** The covers carry the names, as on Spotify, so only what the chart is stands under them. */
@Composable
private fun ChartCoverCard(
    card: ChartCard,
    navController: NavController,
) {
    Column(
        Modifier
            .tvHero(TvHeroItem(title = card.name, subtitle = card.about, artwork = card.image))
            .width(CARD)
            .clickable(onClickLabel = card.name) { navController.navigate(playlistPageOf(card.service, card.id)) },
    ) {
        if (card.cover != null) {
            ChartCoverArt(card.cover, Modifier.size(CARD).clip(RoundedCornerShape(4.dp)))
        } else {
            OpenPodcastCover(card.image, CARD, corner = 4.dp, title = card.name)
        }
        Text(
            text = card.about.ifEmpty { card.name },
            style = typo().bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

/** The colour Spotify gives this page. */
private val TINT = Color(0xFF4B917D)
private val TINT_HEIGHT = 240.dp
