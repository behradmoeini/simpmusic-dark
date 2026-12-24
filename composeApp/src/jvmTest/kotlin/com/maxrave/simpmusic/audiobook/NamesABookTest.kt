package com.maxrave.simpmusic.audiobook

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NamesABookTest {
    @Test
    fun `a title that names the book stays`() {
        assertTrue(namesABook("کتاب صوتی بوف کور", "بوف کور"))
        assertTrue(namesABook("کتاب صوتی شازده کوچولو - صادق هدایت", "صادق هدایت"))
        assertTrue(namesABook("Atomic Habits full audiobook", "atomic habits"))
    }

    @Test
    fun `a title that says nothing goes`() {
        assertFalse(namesABook("کتاب صوتی کامل", "رمان"))
        assertFalse(namesABook("کتاب‌های صوتی فارسی", "رمان"))
        assertFalse(namesABook("Audio Books 2", "novel"))
    }

    @Test
    fun `an Arabic book only for an Arabic search`() {
        assertFalse(namesABook("كتاب صوتي قصة الحضارة الإسلامية", "کتاب تاریخ"))
        assertTrue(namesABook("كتاب صوتي قصة الحضارة الإسلامية", "قصة الحضارة"))
    }
}
