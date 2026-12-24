package com.maxrave.simpmusic.library

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LibraryListTest {
    private fun entry(
        key: String,
        kind: LibraryKind = LibraryKind.PLAYLIST,
        title: String = key,
        creator: String = "",
        addedAt: Long = 0,
        openedAt: Long = 0,
        downloaded: Boolean = false,
        special: LibrarySpecial? = null,
        onlyUnder: LibraryFilter? = null,
    ) = LibraryEntry(
        key = key,
        kind = kind,
        title = title,
        creator = creator,
        addedAt = addedAt,
        openedAt = openedAt,
        downloaded = downloaded,
        special = special,
        onlyUnder = onlyUnder,
        destination = key,
    )

    private fun List<LibraryEntry>.keys() = map { it.key }

    @Test
    fun pinsComeFirstInTheOrderTheyWerePinnedWhateverTheSort() {
        val entries = listOf(entry("a"), entry("b"), entry("c"), entry("liked"))
        LibrarySort.entries.forEach { sort ->
            assertEquals(listOf("liked", "c", "a", "b"), arrangeLibrary(entries, null, sort, "", listOf("liked", "c")).keys())
        }
    }

    @Test
    fun aPinThatIsNotUnderTheChipStaysAway() {
        val entries = listOf(entry("liked"), entry("album", LibraryKind.ALBUM))
        assertEquals(listOf("album"), arrangeLibrary(entries, LibraryFilter.ALBUMS, LibrarySort.RECENTS, "", listOf("liked", "gone")).keys())
    }

    @Test
    fun recentsCountsOpeningAndRecentlyAddedDoesNot() {
        val entries = listOf(entry("old", addedAt = 1, openedAt = 9), entry("new", addedAt = 5))
        assertEquals(listOf("old", "new"), arrangeLibrary(entries, null, LibrarySort.RECENTS, "", emptyList()).keys())
        assertEquals(listOf("new", "old"), arrangeLibrary(entries, null, LibrarySort.RECENTLY_ADDED, "", emptyList()).keys())
    }

    @Test
    fun persianLettersSortInPersianOrder() {
        val titles = listOf("یار", "گل", "پرواز", "بهار", "کوه", "لیلا", "تو", "هوا", "وطن", "چشم", "جان")
        val sorted = arrangeLibrary(titles.map { entry(it) }, null, LibrarySort.ALPHABETICAL, "", emptyList()).keys()
        assertEquals(listOf("بهار", "پرواز", "تو", "جان", "چشم", "کوه", "گل", "لیلا", "وطن", "هوا", "یار"), sorted)
    }

    @Test
    fun creatorSortPutsWhatHasNoCreatorLast() {
        val entries = listOf(entry("mine"), entry("z", creator = "Abba"), entry("a", creator = "Zed"))
        assertEquals(listOf("z", "a", "mine"), arrangeLibrary(entries, null, LibrarySort.CREATOR, "", emptyList()).keys())
    }

    @Test
    fun searchFindsBothKeyboardsAndHalfSpaces() {
        assertTrue(matchesFolded("علي", "علی زندوکیلی"))
        assertTrue(matchesFolded("می خوام", "می\u200Cخوام"))
        assertTrue(matchesFolded("میخوام", "می\u200Cخوام"))
        assertTrue(matchesFolded("beyonce halo", "Halo", "Beyoncé"))
        assertTrue(matchesFolded("  ", "anything"))
        assertFalse(matchesFolded("abba", "Halo", "Beyoncé"))
    }

    @Test
    fun downloadedShowsWhatIsDownloadedOfEveryKind() {
        val entries =
            listOf(
                entry("songs", special = LibrarySpecial.DOWNLOADED),
                entry("album", LibraryKind.ALBUM, downloaded = true),
                entry("playlist"),
            )
        assertEquals(setOf("songs", "album"), arrangeLibrary(entries, LibraryFilter.DOWNLOADED, LibrarySort.RECENTS, "", emptyList()).keys().toSet())
    }

    @Test
    fun aCollectionOfOneChipIsNotInTheWholeList() {
        val entries = listOf(entry("followed", LibraryKind.ARTIST, onlyUnder = LibraryFilter.ARTISTS), entry("p"))
        assertEquals(listOf("p"), arrangeLibrary(entries, null, LibrarySort.RECENTS, "", emptyList()).keys())
        assertEquals(listOf("followed"), arrangeLibrary(entries, LibraryFilter.ARTISTS, LibrarySort.RECENTS, "", emptyList()).keys())
    }

    @Test
    fun pinningTwiceUnpins() {
        assertEquals(listOf("a", "b"), toggledPins(listOf("a"), "b"))
        assertEquals(listOf("b"), toggledPins(listOf("a", "b"), "a"))
    }

    @Test
    fun onlyWhatArrivesAfterTheFirstLookIsNew() {
        val first = datesAdded(null, listOf("x", "y"), now = 1_000)
        assertTrue(first.getValue("x") > first.getValue("y"))
        assertTrue(first.values.all { it < 10 })
        val second = datesAdded(first, listOf("z", "x"), now = 1_000)
        assertEquals(1_000, second["z"])
        assertEquals(first["x"], second["x"])
        assertFalse("y" in second)
    }
}
