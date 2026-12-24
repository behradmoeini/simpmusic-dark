package com.maxrave.simpmusic.chart

import com.maxrave.common.CHART_SUPPORTED_COUNTRY
import com.maxrave.domain.data.model.browse.artist.ResultPlaylist
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.repository.HomeRepository
import com.maxrave.domain.utils.Resource
import com.maxrave.logger.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.launch

/** A playlist on the charts page; [id] is YouTube's. */
data class ChartCard(
    val id: String,
    val name: String,
    /** The other language's name, or where the chart is of. */
    val about: String,
    val image: String?,
)

data class Charts(
    /** This week's and this year's Persian charts. */
    val persian: List<ChartCard> = emptyList(),
    /** Persian songs by mood, kind and decade. */
    val persianKinds: List<ChartCard> = emptyList(),
    /** The best songs of one Persian singer each. */
    val persianSingers: List<ChartCard> = emptyList(),
    /** YouTube Music's own charts: the world's, and the listener's country's. */
    val world: List<ChartCard> = emptyList(),
    val loading: Boolean = true,
) {
    val isEmpty: Boolean get() = persian.isEmpty() && persianKinds.isEmpty() && persianSingers.isEmpty() && world.isEmpty()
}

/** The charts for the Search page: FarsiChart's, refilled daily, and YouTube Music's. One for the whole app. */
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

    /** Costs nothing while both are fresh, so it is called each time the page opens. */
    fun load() {
        if (job?.isActive == true) return
        job =
            scope.launch {
                show(FarsiChart.last())
                val persian = launch { show(FarsiChart.get()) }
                val world = launch { if (System.currentTimeMillis() - worldReadAt > WORLD_FRESH_MS) readWorld() }
                persian.join()
                world.join()
                _state.value = _state.value.copy(loading = false)
            }
    }

    private fun show(playlists: List<FarsiChartPlaylist>) {
        if (playlists.isEmpty()) return
        val groups = playlists.groupBy { it.group }
        synchronized(this) {
            _state.value =
                _state.value.copy(
                    persian = groups[FarsiChartGroup.CHART].orEmpty().map { it.asCard() },
                    persianKinds = groups[FarsiChartGroup.KIND].orEmpty().map { it.asCard() },
                    persianSingers = groups[FarsiChartGroup.SINGER].orEmpty().map { it.asCard() },
                )
        }
    }

    private suspend fun readWorld() {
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
        if (cards.isEmpty()) return
        worldReadAt = System.currentTimeMillis()
        synchronized(this) { _state.value = _state.value.copy(world = cards) }
    }

    private fun FarsiChartPlaylist.asCard() = ChartCard(youtube, name, persianName, cover)

    private fun ResultPlaylist.asCard(place: String) = ChartCard(id, title, place, thumbnails.maxByOrNull { it.width }?.url)

    private companion object {
        const val GLOBAL = "ZZ"
        const val WORLD_FRESH_MS = 6 * 3_600_000L
        const val TAG = "ChartShelves"
    }
}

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
