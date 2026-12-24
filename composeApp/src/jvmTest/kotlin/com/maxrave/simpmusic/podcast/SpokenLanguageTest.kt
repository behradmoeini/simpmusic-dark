package com.maxrave.simpmusic.podcast

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

/** Names and titles as Apple's catalogue gives them; the Arabic ones were once suggested to a Persian listener. */
class SpokenLanguageTest {
    @Test
    fun arabicIsNotPersian() {
        listOf(
            "بعد أمس" to "أفريقيا في الصين.. تنمية أم مصيدة ديون؟",
            "ما بعد منتصف الليل" to "خطوات على السطح",
            "The Lovin Cairo Show - ذا لوفن كايرو شو" to "إنقاذ 28 شخص بعد انقلاب يخت سياحي في مرسى علم",
            "بودكاست ماذا بعد؟ - Podcast What's Next" to "",
            "حد فاصل" to "لماذا استنفرت دول كبرى بعد إنقلاب النيجر ؟",
            "سلسلة نهج البلاغة الكاملة | السيد سامي خضرا" to "Sahar | قناة سحر الدينية",
            "بوح الكتب الصوتية القارئ راشد الحليبة" to "البراء",
        ).forEach { (name, title) -> assertEquals(SpokenLanguage.ARABIC, SpokenLanguage.of(name, title), name) }
    }

    @Test
    fun persianIsPersianHoweverItIsTyped() {
        listOf(
            "ایران و انقلاب - تاریخ شفاهی انقلاب‌های ایران" to "",
            "پرگار پلاس (Pargar Plus)" to "«پوست در بازی داشتن» یعنی چه؟",
            "TANINE TARIKH- طنین تاریخ" to "Iran International -  ایران اینترنشنال",
            "داستان شب" to "DASTANESHAB",
            "داستان هاى شاهنامه براى نوجوانان" to "",
            "قاب تاریخ" to "چرا هویدا بعد از پیروزی انقلاب اعدام شد؟",
            "Channel B" to "قسمت چهلم: گروگان‌گیری",
        ).forEach { (name, title) -> assertEquals(SpokenLanguage.PERSIAN, SpokenLanguage.of(name, title), name) }
    }

    @Test
    fun aNameThatTellsNothingStaysUnknown() {
        assertNull(SpokenLanguage.of("انقلاب"))
        assertNull(SpokenLanguage.of("", null))
        assertEquals(SpokenLanguage.LATIN, SpokenLanguage.of("The Daily", "The New York Times"))
        assertNotEquals(SpokenLanguage.PERSIAN, SpokenLanguage.of("اردو کہانیاں", "یہ کہانی ہے"))
    }
}
