package com.maxrave.simpmusic.ui.navigation.destination.list

import com.maxrave.simpmusic.library.link.LinkService
import kotlinx.serialization.Serializable

/** A playlist that is kept on another service, shown as it is there now. [service] is a [LinkService] by name. */
@Serializable
data class SourcePlaylistDestination(
    val service: String,
    val id: String,
)

/** The page of a playlist of [service]. YouTube's own have the playlist page, with its download and like. */
fun playlistPageOf(
    service: LinkService,
    id: String,
): Any = if (service == LinkService.YOUTUBE) PlaylistDestination(playlistId = id) else SourcePlaylistDestination(service.name, id)
