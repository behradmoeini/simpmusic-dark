package com.maxrave.simpmusic.ui.navigation.destination.list

import kotlinx.serialization.Serializable

/** A book of the Audiobooks page: an archive.org item or a podcast feed. Not a YouTube page. */
@Serializable
data class AudiobookDestination(
    val id: String,
    val source: String,
    val ref: String,
    val title: String,
    val author: String = "",
    val narrator: String = "",
    val lang: String = "",
    val cover: String = "",
    val chapters: Int = 0,
    val seconds: Long = 0,
    val downloads: Long = 0,
    val month: Long = 0,
)
