package com.maxrave.simpmusic.ui

import com.maxrave.simpmusic.extension.parseRichSyncWords
import kotlin.test.Test
import kotlin.test.assertEquals

class RichSyncWordsTest {
    private fun texts(line: String) = parseRichSyncWords(line, "0", "5000")?.words?.map { it.text }

    @Test
    fun syllablesBecomeOneWord() = assertEquals(listOf("Dracula", "calls"), texts("<00:01.00>Dracu<00:01.50>la <00:02.00>calls"))

    @Test
    fun spacesOnEitherSideKeepWordsApart() {
        assertEquals(listOf("I", "am"), texts("<00:01.00>I <00:01.50>am"))
        assertEquals(listOf("I", "am"), texts("<00:01.00> I<00:01.50> am"))
        assertEquals(listOf("I", "am"), texts("<00:01.00>I<00:01.20> <00:01.50>am"))
    }

    @Test
    fun chineseStaysPerCharacter() = assertEquals(listOf("\u4F60", "\u597D"), texts("<00:01.00>\u4F60<00:01.50>\u597D"))
}
