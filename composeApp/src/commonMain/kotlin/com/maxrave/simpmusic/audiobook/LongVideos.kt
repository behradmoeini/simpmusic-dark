package com.maxrave.simpmusic.audiobook

/*
 * A whole book is often one YouTube video of many hours. Its parts are places in that video: the ones
 * the uploader named, which the weekly audiobook job writes down, or else equal pieces.
 */

/** Longer than this a video is shown in parts. */
const val LONG_VIDEO_SECONDS = 60 * 60L
private const val PIECE_SECONDS = 30 * 60L

/** [chapters] with every long video that is still in one piece cut into pieces of about half an hour. */
fun cutLongVideos(
    chapters: List<AudiobookChapter>,
    persian: Boolean,
): List<AudiobookChapter> {
    if (chapters.none { it.isUncutLongVideo() }) return chapters
    val alone = chapters.size == 1
    return chapters.flatMap { chapter ->
        if (!chapter.isUncutLongVideo()) return@flatMap listOf(chapter)
        val length = chapter.durationSeconds ?: return@flatMap listOf(chapter)
        val count = ((length + PIECE_SECONDS / 2) / PIECE_SECONDS).toInt().coerceAtLeast(2)
        (0 until count).map { n ->
            val from = length * n / count
            val name = if (persian) "بخش ${n + 1}" else "Part ${n + 1}"
            chapter.copy(
                title = if (alone) name else "${chapter.title} · ${n + 1}/$count",
                startSeconds = from,
                durationSeconds = length * (n + 1) / count - from,
            )
        }
    }
}

private fun AudiobookChapter.isUncutLongVideo(): Boolean = videoId != null && startSeconds == null && (durationSeconds ?: 0L) > LONG_VIDEO_SECONDS

/** The part of the video [videoId] that lies at [positionMs]; null when that video is not in parts. */
fun partAt(
    chapters: List<AudiobookChapter>,
    videoId: String,
    positionMs: Long,
): AudiobookChapter? {
    val parts = chapters.filter { it.videoId == videoId && it.startSeconds != null }
    return parts.lastOrNull { it.startMs <= positionMs } ?: parts.firstOrNull()
}
