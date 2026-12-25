package com.maxrave.simpmusic.ui.navigation.destination.list

import kotlinx.serialization.Serializable

/**
 * All audiobooks of one person from the catalogue: the books a writer wrote, or the books a
 * narrator read. [narrator] tells the two apart; [name] is the person as the catalogue spells them.
 */
@Serializable
data class AudiobookPersonDestination(
    val name: String,
    val narrator: Boolean = false,
)
