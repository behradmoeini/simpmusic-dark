package com.maxrave.simpmusic.library.link

import com.maxrave.logger.Logger
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Where adding from a link stands. */
sealed interface AddLinkState {
    data class Idle(
        val problem: Problem? = null,
        /** The service [Problem.UNSUPPORTED] is about. */
        val service: String = "",
    ) : AddLinkState

    data object Reading : AddLinkState

    /** The link was a person's: which of their playlists? */
    data class Choose(
        val profile: SourceProfile,
        /** Ids of those that are in the library already. */
        val known: Set<String>,
    ) : AddLinkState

    data class Adding(
        val done: Int,
        val total: Int,
    ) : AddLinkState

    /** The one playlist the link was of is in the library. */
    data class Added(
        val localId: Long,
    ) : AddLinkState

    data class AddedAll(
        val count: Int,
        /** Names of those that could not be read. */
        val failed: List<String>,
    ) : AddLinkState

    enum class Problem { NO_LINK, UNSUPPORTED, NOT_THERE, NO_PLAYLISTS, UNREACHABLE }
}

/**
 * Turns a pasted link into playlists of the library: one playlist at once, or a profile's after the
 * listener said which. One for the whole app, so a sheet that is closed while twenty are being added
 * does not stop them.
 */
class LinkAdder(
    private val reader: SourceReader,
    private val followed: FollowedPlaylists,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val _state = MutableStateFlow<AddLinkState>(AddLinkState.Idle())
    val state: StateFlow<AddLinkState> = _state.asStateFlow()

    /** An answer that belongs to a sheet closed since is not shown in the next one. */
    @Volatile
    private var round = 0

    fun read(text: String) {
        if (_state.value is AddLinkState.Adding || _state.value is AddLinkState.Reading) return
        val mine = ++round
        _state.value = AddLinkState.Reading
        scope.launch {
            val next =
                try {
                    when (val link = reader.find(text)) {
                        is PastedLink.Playlist -> followed.add(link.service, link.id)?.let { AddLinkState.Added(it) } ?: AddLinkState.Idle(AddLinkState.Problem.NOT_THERE)
                        is PastedLink.Profile -> profile(link)
                        is PastedLink.Unsupported -> AddLinkState.Idle(AddLinkState.Problem.UNSUPPORTED, link.name)
                        is PastedLink.Short, null -> AddLinkState.Idle(AddLinkState.Problem.NO_LINK)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.w(TAG, "The link could not be read: ${e.message}")
                    AddLinkState.Idle(AddLinkState.Problem.UNREACHABLE)
                }
            if (mine == round) _state.value = next
        }
    }

    private suspend fun profile(link: PastedLink.Profile): AddLinkState {
        val profile = reader.profile(link.service, link.id) ?: return AddLinkState.Idle(AddLinkState.Problem.NOT_THERE)
        if (profile.playlists.isEmpty()) return AddLinkState.Idle(AddLinkState.Problem.NO_PLAYLISTS)
        val known = profile.playlists.filterTo(ArrayList()) { followed.localIdOf(it.service, it.id) != null }
        return AddLinkState.Choose(profile, known.mapTo(HashSet()) { it.id })
    }

    /** Adds the chosen ones one after another, the order they are listed in. */
    fun add(chosen: List<SourceListing>) {
        if (chosen.isEmpty() || _state.value is AddLinkState.Adding) return
        ++round
        _state.value = AddLinkState.Adding(0, chosen.size)
        scope.launch {
            val failed = ArrayList<String>()
            // The library lists the newest first: added from the last to the first, they stand there as in the profile.
            chosen.asReversed().forEachIndexed { index, listing ->
                try {
                    if (followed.add(listing.service, listing.id) == null) failed += listing.name
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.w(TAG, "One of the playlists could not be read: ${e.message}")
                    failed += listing.name
                }
                _state.value = AddLinkState.Adding(index + 1, chosen.size)
            }
            _state.value = AddLinkState.AddedAll(chosen.size - failed.size, failed)
        }
    }

    /** The sheet is gone, or starts over. What is being added goes on. */
    fun reset() {
        if (_state.value is AddLinkState.Adding) return
        ++round
        _state.value = AddLinkState.Idle()
    }

    private companion object {
        const val TAG = "LinkAdder"
    }
}
