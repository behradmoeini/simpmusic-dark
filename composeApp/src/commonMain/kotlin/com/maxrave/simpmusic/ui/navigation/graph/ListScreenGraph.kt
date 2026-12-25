package com.maxrave.simpmusic.ui.navigation.graph

import com.maxrave.simpmusic.library.link.LinkService
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import com.maxrave.simpmusic.ui.navigation.destination.list.AlbumDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.ArtistDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.BrowseDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.LocalPlaylistDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.MoreAlbumsDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.AudiobookDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.AudiobookPersonDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.OpenPodcastDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.PlaylistDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.PodcastDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.SourcePlaylistDestination
import com.maxrave.simpmusic.ui.screen.other.SourcePlaylistScreen
import com.maxrave.simpmusic.ui.screen.library.LocalPlaylistScreen
import com.maxrave.simpmusic.ui.screen.other.AlbumScreen
import com.maxrave.simpmusic.ui.screen.other.ArtistScreen
import com.maxrave.simpmusic.ui.screen.other.BrowseScreen
import com.maxrave.simpmusic.ui.screen.other.MoreAlbumsScreen
import com.maxrave.simpmusic.ui.screen.other.AudiobookPersonScreen
import com.maxrave.simpmusic.ui.screen.other.AudiobookScreen
import com.maxrave.simpmusic.ui.screen.other.OpenPodcastScreen
import com.maxrave.simpmusic.ui.screen.other.PlaylistScreen
import com.maxrave.simpmusic.ui.screen.other.PodcastScreen
import com.maxrave.simpmusic.ui.theme.ForceDarkContent

@ExperimentalMaterial3Api
@ExperimentalFoundationApi
fun NavGraphBuilder.listScreenGraph(
    innerPadding: PaddingValues,
    navController: NavController,
) {
    composable<AlbumDestination> { entry ->
        val data = entry.toRoute<AlbumDestination>()
        ForceDarkContent {
            AlbumScreen(
                browseId = data.browseId,
                navController = navController,
            )
        }
    }
    composable<ArtistDestination> { entry ->
        val data = entry.toRoute<ArtistDestination>()
        ForceDarkContent {
            ArtistScreen(
                channelId = data.channelId,
                navController = navController,
            )
        }
    }
    composable<LocalPlaylistDestination> { entry ->
        val data = entry.toRoute<LocalPlaylistDestination>()
        ForceDarkContent {
            LocalPlaylistScreen(
                id = data.id,
                navController = navController,
            )
        }
    }
    composable<MoreAlbumsDestination> { entry ->
        val data = entry.toRoute<MoreAlbumsDestination>()
        MoreAlbumsScreen(
            innerPadding = innerPadding,
            navController = navController,
            type = data.type,
            id = data.id,
        )
    }
    composable<SourcePlaylistDestination> { entry ->
        val data = entry.toRoute<SourcePlaylistDestination>()
        ForceDarkContent {
            SourcePlaylistScreen(service = LinkService.valueOf(data.service), id = data.id, navController = navController)
        }
    }
    composable<BrowseDestination> { entry ->
        val data = entry.toRoute<BrowseDestination>()
        BrowseScreen(
            innerPadding = innerPadding,
            navController = navController,
            browseId = data.browseId,
            params = data.params,
            title = data.title,
        )
    }
    composable<PlaylistDestination> { entry ->
        val data = entry.toRoute<PlaylistDestination>()
        ForceDarkContent {
            PlaylistScreen(
                playlistId = data.playlistId,
                isYourYouTubePlaylist = data.isYourYouTubePlaylist,
                navController = navController,
            )
        }
    }
    composable<PodcastDestination> { entry ->
        val data = entry.toRoute<PodcastDestination>()
        ForceDarkContent {
            PodcastScreen(
                podcastId = data.podcastId,
                navController = navController,
            )
        }
    }
    composable<AudiobookDestination> { entry ->
        val data = entry.toRoute<AudiobookDestination>()
        ForceDarkContent {
            AudiobookScreen(
                initial =
                    com.maxrave.simpmusic.audiobook.Audiobook(
                        id = data.id,
                        source = data.source,
                        ref = data.ref,
                        title = data.title,
                        author = data.author,
                        narrator = data.narrator,
                        lang = data.lang,
                        cover = data.cover,
                        chapters = data.chapters,
                        seconds = data.seconds,
                        downloads = data.downloads,
                        month = data.month,
                    ),
                navController = navController,
            )
        }
    }
    composable<AudiobookPersonDestination> { entry ->
        val data = entry.toRoute<AudiobookPersonDestination>()
        ForceDarkContent {
            AudiobookPersonScreen(
                name = data.name,
                narrator = data.narrator,
                navController = navController,
            )
        }
    }
    composable<OpenPodcastDestination> { entry ->
        val data = entry.toRoute<OpenPodcastDestination>()
        ForceDarkContent {
            OpenPodcastScreen(
                feedUrl = data.feedUrl,
                title = data.title,
                author = data.author,
                imageUrl = data.imageUrl,
                navController = navController,
            )
        }
    }
}