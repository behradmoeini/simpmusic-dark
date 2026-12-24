package com.maxrave.simpmusic.ui.component

import simpmusic.composeapp.generated.resources.icon_subtitles
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.add_to_a_playlist
import simpmusic.composeapp.generated.resources.credits
import simpmusic.composeapp.generated.resources.hide_song
import simpmusic.composeapp.generated.resources.icon_add
import simpmusic.composeapp.generated.resources.icon_back
import simpmusic.composeapp.generated.resources.icon_close
import simpmusic.composeapp.generated.resources.icon_collapse
import simpmusic.composeapp.generated.resources.icon_delete
import simpmusic.composeapp.generated.resources.icon_done
import simpmusic.composeapp.generated.resources.icon_download
import simpmusic.composeapp.generated.resources.icon_edit
import simpmusic.composeapp.generated.resources.icon_forward
import simpmusic.composeapp.generated.resources.icon_fullscreen
import simpmusic.composeapp.generated.resources.icon_like
import simpmusic.composeapp.generated.resources.icon_liked
import simpmusic.composeapp.generated.resources.icon_more
import simpmusic.composeapp.generated.resources.icon_next
import simpmusic.composeapp.generated.resources.icon_open
import simpmusic.composeapp.generated.resources.icon_pause
import simpmusic.composeapp.generated.resources.icon_play
import simpmusic.composeapp.generated.resources.icon_previous
import simpmusic.composeapp.generated.resources.icon_refresh
import simpmusic.composeapp.generated.resources.icon_remove
import simpmusic.composeapp.generated.resources.icon_reorder
import simpmusic.composeapp.generated.resources.icon_repeat
import simpmusic.composeapp.generated.resources.icon_rewind
import simpmusic.composeapp.generated.resources.icon_shuffle
import simpmusic.composeapp.generated.resources.icon_sync
import simpmusic.composeapp.generated.resources.icon_volume
import simpmusic.composeapp.generated.resources.lyrics
import simpmusic.composeapp.generated.resources.queue
import simpmusic.composeapp.generated.resources.search
import simpmusic.composeapp.generated.resources.settings
import simpmusic.composeapp.generated.resources.share
import simpmusic.composeapp.generated.resources.sort_by

/** What a screen reader says for each icon that stands alone on a button, by the icon's own name. */
private val spokenNames: Map<String, StringResource> =
    mapOf(
        "Add" to Res.string.icon_add,
        "ArrowBackIosNew" to Res.string.icon_back,
        "Check" to Res.string.icon_done,
        "Close" to Res.string.icon_close,
        "Delete" to Res.string.icon_delete,
        "Download" to Res.string.icon_download,
        "DownloadForOffline" to Res.string.icon_download,
        "DownloadForOfflineOutlined" to Res.string.icon_download,
        "Downloading" to Res.string.icon_download,
        "DragHandle" to Res.string.icon_reorder,
        "Edit" to Res.string.icon_edit,
        "Favorite" to Res.string.icon_liked,
        "FavoriteBorder" to Res.string.icon_like,
        "Forward5" to Res.string.icon_forward,
        "Fullscreen" to Res.string.icon_fullscreen,
        "FullscreenExit" to Res.string.icon_fullscreen,
        "Info" to Res.string.credits,
        "KeyboardArrowDown" to Res.string.icon_collapse,
        "Lyrics" to Res.string.lyrics,
        "MoreVert" to Res.string.icon_more,
        "OpenInNew" to Res.string.icon_open,
        "Pause" to Res.string.icon_pause,
        "PlayArrow" to Res.string.icon_play,
        "PlayCircle" to Res.string.icon_play,
        "PlaylistAdd" to Res.string.add_to_a_playlist,
        "QueueMusic" to Res.string.queue,
        "Refresh" to Res.string.icon_refresh,
        "Remove" to Res.string.icon_remove,
        "Repeat" to Res.string.icon_repeat,
        "RepeatOne" to Res.string.icon_repeat,
        "Replay5" to Res.string.icon_rewind,
        "Search" to Res.string.search,
        "Settings" to Res.string.settings,
        "Share" to Res.string.share,
        "Shuffle" to Res.string.icon_shuffle,
        "SkipNext" to Res.string.icon_next,
        "SkipPrevious" to Res.string.icon_previous,
        "Sort" to Res.string.sort_by,
        "Star" to Res.string.icon_liked,
        "StarBorder" to Res.string.icon_like,
        "Subtitles" to Res.string.icon_subtitles,
        "SubtitlesOff" to Res.string.icon_subtitles,
        "ThumbDown" to Res.string.hide_song,
        "Sync" to Res.string.icon_sync,
        "ThumbDownOutline" to Res.string.hide_song,
        "VolumeOff" to Res.string.icon_volume,
        "VolumeUp" to Res.string.icon_volume,
    )

/** The spoken name of a button that shows only this icon, or null for an icon that is decoration. */
@Composable
fun ImageVector.spokenName(): String? = spokenNames[name.substringAfterLast('.')]?.let { stringResource(it) }
