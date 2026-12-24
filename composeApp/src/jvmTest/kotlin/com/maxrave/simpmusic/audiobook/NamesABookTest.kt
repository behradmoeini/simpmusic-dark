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

    @Test
    fun `YouTube's answer has to be the book that was asked for`() {
        assertTrue(isTheBook("کتاب صوتی بوف کور اثر صادق هدایت", "بوف کور"))
        assertTrue(isTheBook("كتاب صوتی کتاب‌خوان", "کتابخوان"))
        assertTrue(isTheBook("Atomic Habits - full audiobook", "atomic habits james clear"))
        assertTrue(isTheBook("کتاب صوتی کلیدر", "رمان فارسی"))
        assertFalse(isTheBook("Naghma All Songs", "Mind Over Magic"))
        assertFalse(isTheBook("گلچین بهترین اهنگ های بیکلام", "Mind Over Magic"))
        assertFalse(isTheBook("Mind Over Magic (songs)", "Mind Over Magic"))
        assertFalse(isTheBook("کتاب صوتی کیمیاگر", "بوف کور"))
    }
}
