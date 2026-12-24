package com.maxrave.simpmusic.utils

import com.maxrave.domain.data.model.searchResult.albums.AlbumsResult
import com.maxrave.domain.data.model.searchResult.artists.ArtistsResult
import com.maxrave.domain.data.model.searchResult.playlists.PlaylistsResult
import com.maxrave.domain.data.model.searchResult.songs.SongsResult
import com.maxrave.domain.data.model.searchResult.videos.VideosResult
import com.maxrave.domain.data.type.SearchResultType
import com.maxrave.simpmusic.recommendation.SimilarMix
import java.text.Normalizer

/**
 * How closely something answers the query: 4 its title is the query, 3 the title starts with it, 2 the
 * title contains it, 1 every word of the query is in the title or in [by] (an artist, an author), or
 * the two are one name written in two scripts; 0 otherwise. Compared by [foldForSearch].
 */
fun searchRelevance(
    query: String,
    title: String,
    by: String = "",
): Int {
    val q = foldForSearch(query)
    val t = foldForSearch(title)
    if (q.isEmpty() || t.isEmpty()) return 0
    val joined = t.replace(" ", "")
    val all = "$t ${foldForSearch(by)}"
    val words = all.split(' ')
    return when {
        t == q || joined == q.replace(" ", "") -> 4
        t.startsWith("$q ") || (q.length >= 3 && t.startsWith(q)) -> 3
        " $t ".contains(" $q ") -> 2
        q.split(' ').all { word -> words.any { it.startsWith(word) } } -> 1
        else -> {
            // "shadmehr" and "شادمهر": only names long enough that the consonants say something.
            val sound = SimilarMix.skeleton(q)
            if (sound.length >= 3 && isArabic(q) != isArabic(all) && SimilarMix.skeleton(all).contains(sound)) 1 else 0
        }
    }
}

/**
 * A text as it is compared in a search: lower case, no accents or vowel marks, one spelling for the
 * letters that Persian and Arabic keyboards write differently, ordinary digits, and a space for
 * everything that is not a letter or a digit, the half space of "بازنده‌ها" included.
 */
fun foldForSearch(text: String): String {
    val plain = Normalizer.normalize(text, Normalizer.Form.NFKD)
    val out = StringBuilder(plain.length)
    for (ch in plain.lowercase()) {
        when {
            Character.getType(ch) == Character.NON_SPACING_MARK.toInt() || ch in DROPPED -> Unit
            ch == 'ي' || ch == 'ى' -> out.append('ی')
            ch == 'ك' -> out.append('ک')
            ch == 'ة' || ch == '\u06D5' -> out.append('ه')
            ch.isDigit() -> out.append(Character.getNumericValue(ch))
            ch.isLetter() -> out.append(ch)
            else -> out.append(' ')
        }
    }
    return out.trim().replace(SPACES, " ")
}

/** What a result is called: the artist's name for an artist, the title for everything else. */
fun SearchResultType.relevanceTitle(): String =
    when (this) {
        is SongsResult -> title.orEmpty()
        is VideosResult -> title
        is AlbumsResult -> title
        is ArtistsResult -> artist
        is PlaylistsResult -> title
        else -> ""
    }

private fun isArabic(text: String): Boolean = text.any { it in '\u0600'..'\u06FF' }

/** Tatweel, the zero width joiner, the direction marks and the apostrophes: they part no words. */
private val DROPPED = setOf('\u0640', '\u200D', '\u200E', '\u200F', '\'', '\u2019')
private val SPACES = Regex("\\s+")
