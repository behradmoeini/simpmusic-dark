package com.maxrave.simpmusic.chart

import com.maxrave.common.CHART_SUPPORTED_COUNTRY
import com.maxrave.domain.data.model.browse.artist.ResultPlaylist
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.repository.HomeRepository
import com.maxrave.domain.utils.Resource
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.compat.locked
import com.maxrave.simpmusic.extension.currentTimeMillisNow
import com.maxrave.simpmusic.library.link.LinkService
import com.maxrave.simpmusic.recommendation.SpotifyCatalog
import com.maxrave.simpmusic.recommendation.SpotifyShelf
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.launch

/** A playlist on the charts page; [id] is the one [service] gave it. */
data class ChartCard(
    val id: String,
    val name: String,
    /** One line on what it is, or where the chart is of. */
    val about: String,
    val image: String?,
    val service: LinkService = LinkService.YOUTUBE,
    /** Drawn here instead of [image], so that Iran's charts look like every other country's. */
    val cover: ChartCover? = null,
)

/** What stands on a chart's cover: "Top Songs", "Iran", in the look Spotify gives the weekly or the [daily] ones. */
data class ChartCover(
    val title: String,
    val country: String,
    val color: Long,
    val daily: Boolean = false,
    /** The small line at the foot; the daily look has none. */
    val label: String = "",
)

/** One row of Spotify's own Charts page. */
data class ChartShelf(
    val title: String,
    val cards: List<ChartCard>,
)

data class Charts(
    /** Spotify's Charts page row by row, with Iran, which Spotify has no chart of, put beside the other countries. */
    val shelves: List<ChartShelf> = emptyList(),
    /** This week's and this year's charts of Iran. */
    val persian: List<ChartCard> = emptyList(),
    /** Persian songs by mood, kind and decade. */
    val persianKinds: List<ChartCard> = emptyList(),
    /** The best songs of one Persian singer each. */
    val persianSingers: List<ChartCard> = emptyList(),
    /** YouTube Music's own charts, the world's and the listener's country's: only while Spotify's cannot be read. */
    val world: List<ChartCard> = emptyList(),
    val loading: Boolean = true,
) {
    /** For the tile that opens the page: the world's songs, or whatever there is. */
    val picture: String?
        get() {
            val cards = shelves.flatMap { it.cards } + persian + world
            return (cards.firstOrNull { it.name == WORLD_WEEKLY } ?: cards.firstOrNull())?.image
        }
    val isEmpty: Boolean get() = shelves.isEmpty() && persian.isEmpty() && persianKinds.isEmpty() && persianSingers.isEmpty() && world.isEmpty()
}

/** The Charts page behind Search's tile: Spotify's charts of the world and of every country, and FarsiChart's of Iran. One for the whole app. */
class ChartShelves(
    private val homeRepository: HomeRepository,
    private val dataStoreManager: DataStoreManager,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val _state = MutableStateFlow(Charts())
    val state: StateFlow<Charts> = _state.asStateFlow()

    private var job: Job? = null

    @Volatile
    private var worldReadAt = 0L
    private var spotify = emptyList<SpotifyShelf>()
    private var iran = emptyList<FarsiChartPlaylist>()

    /** Costs nothing while both are fresh, so it is called each time the page opens. */
    fun load() {
        if (job?.isActive == true) return
        job =
            scope.launch {
                show(FarsiChart.last())
                val persian = launch { show(FarsiChart.get()) }
                val world = launch { if (currentTimeMillisNow() - worldReadAt > WORLD_FRESH_MS) readWorld() }
                persian.join()
                world.join()
                _state.value = _state.value.copy(loading = false)
            }
    }

    private fun show(playlists: List<FarsiChartPlaylist>) {
        if (playlists.isEmpty()) return
        val groups = playlists.groupBy { it.group }
        locked(this) {
            iran = playlists
            _state.value =
                _state.value.copy(
                    shelves = shelvesWith(spotify, iran),
                    persian = groups[FarsiChartGroup.CHART].orEmpty().map { it.asChart() },
                    persianKinds = groups[FarsiChartGroup.KIND].orEmpty().map { it.asCard() },
                    persianSingers = groups[FarsiChartGroup.SINGER].orEmpty().map { it.asCard() },
                )
        }
    }

    private suspend fun readWorld() {
        val shelves =
            try {
                SpotifyCatalog.charts()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(TAG, "Spotify's charts could not be read: ${e.message}")
                emptyList()
            }
        if (shelves.isEmpty()) return readYouTube()
        worldReadAt = currentTimeMillisNow()
        locked(this) {
            spotify = shelves
            _state.value = _state.value.copy(shelves = shelvesWith(spotify, iran), world = emptyList())
        }
    }

    private suspend fun readYouTube() {
        val own = dataStoreManager.location.first().uppercase()
        val countries = listOf(GLOBAL) + listOf(own).filter { it != GLOBAL && it in CHART_SUPPORTED_COUNTRY.items }
        val cards =
            countries.flatMap { country ->
                val place = CHART_SUPPORTED_COUNTRY.itemsData.getOrNull(CHART_SUPPORTED_COUNTRY.items.indexOf(country)).orEmpty()
                try {
                    (homeRepository.getChartData(country).lastOrNull() as? Resource.Success)
                        ?.data
                        ?.listChartItem
                        .orEmpty()
                        .flatMap { it.playlists }
                        .map { it.asCard(place) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.w(TAG, "$country has no charts now: ${e.message}")
                    emptyList()
                }
            }.distinctBy { it.id }
        // Not marked as read: Spotify is asked again the next time the page opens.
        if (cards.isNotEmpty()) locked(this) { if (spotify.isEmpty()) _state.value = _state.value.copy(world = cards) }
    }

    private fun ResultPlaylist.asCard(place: String) = ChartCard(id, title, place, thumbnails.maxByOrNull { it.width }?.url)

    private companion object {
        const val GLOBAL = "ZZ"
        const val WORLD_FRESH_MS = 6 * 3_600_000L
        const val TAG = "ChartShelves"
    }
}

/** The copy on Spotify is the one refilled every day; the one on YouTube runs days behind (seen 2026-12-24). */
internal fun FarsiChartPlaylist.asCard() =
    ChartCard(
        id = spotify ?: youtube,
        name = name,
        about = about.ifEmpty { persianName },
        image = cover,
        service = if (spotify != null) LinkService.SPOTIFY else LinkService.YOUTUBE,
    )

/** One of the charts, as opposed to the lists by mood and singer, which keep the covers the site gave them. */
internal fun FarsiChartPlaylist.asChart(daily: Boolean = false): ChartCard {
    val week = id == "top50"
    val title = if (week) "Top Songs" else shortName()
    return asCard().copy(
        about = if (week) "Your weekly update of the most played tracks right now - $IRAN." else about.ifEmpty { persianName },
        cover =
            ChartCover(
                title = if (daily) title.substringBefore(' ') else title,
                country = IRAN,
                color = if (week) COLORS[0] else COLORS[1 + id.sumOf { it.code } % (COLORS.size - 1)],
                daily = daily,
                label = if (week) "Weekly Music Charts" else "Daily Music Charts",
            ),
    )
}

/** "New Persian Songs 2026" beside the word Iran: "New Songs". The year stays only where it is what the chart is of. */
internal fun FarsiChartPlaylist.shortName(): String {
    val words = name.substringBefore(':').split(' ').filter { it.isNotBlank() && it != "Persian" && it != "Farsi" }
    return (if (words.size > 2 || words.firstOrNull() == "Trending") words.filterNot { YEAR.matches(it) } else words).joinToString(" ")
}

private const val IRAN = "Iran"
private val YEAR = Regex("20[0-9]{2}")
private val COLORS = listOf(0xFF1E8A5A, 0xFFB62810, 0xFF7A3795, 0xFF2D6FD2, 0xFFE0701A, 0xFF0D7C86, 0xFFC2286B)

/** Iran's chart goes right after the world's in every row of country charts: the week's in the weekly ones, today's in the daily one. */
internal fun shelvesWith(
    spotify: List<SpotifyShelf>,
    iran: List<FarsiChartPlaylist>,
): List<ChartShelf> {
    val week = iran.firstOrNull { it.id == "top50" }?.asChart()
    val today = iran.firstOrNull { it.id == "trending" }?.asChart(daily = true)
    return spotify.map { shelf ->
        val cards = shelf.playlists.map { ChartCard(it.id, it.name, it.about.orEmpty(), it.imageUrl, LinkService.SPOTIFY) }
        val weekly = cards.indexOfFirst { it.name == WORLD_WEEKLY }
        val daily = cards.indexOfFirst { it.name == "Top 50 - Global" }
        val (at, own) = if (weekly >= 0) weekly to week else daily to today
        ChartShelf(shelf.title, if (at < 0 || own == null) cards else cards.take(at + 1) + own + cards.drop(at + 1))
    }
}

private const val WORLD_WEEKLY = "Top Songs - Global"

enum class FarsiChartGroup { CHART, KIND, SINGER }

/** FarsiChart names its lists by what they are: "top50", "newrap", "art_ebi", "wedding". */
internal val FarsiChartPlaylist.group: FarsiChartGroup
    get() =
        when {
            id.startsWith("art_") -> FarsiChartGroup.SINGER
            CHART_IDS.any { id.startsWith(it) } || id.endsWith("top50") -> FarsiChartGroup.CHART
            else -> FarsiChartGroup.KIND
        }

private val CHART_IDS = listOf("top", "hits", "new", "trend", "rapyear")
