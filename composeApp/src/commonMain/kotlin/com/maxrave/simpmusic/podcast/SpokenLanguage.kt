package com.maxrave.simpmusic.podcast

/*
 * The language of a show, told from its name, its author and its episodes' titles.
 *
 * Apple's catalogue names no language, and Persian, Arabic, Urdu and Kurdish share one alphabet, so
 * the letters alone do not answer. Each language does have letters and small words the others do not
 * use; those are counted here. A name with none of them ("انقلاب") stays unknown: the caller then
 * looks at more titles instead of guessing.
 */
enum class SpokenLanguage {
    PERSIAN,
    ARABIC,

    /** Another language in the Arabic alphabet: Urdu, Kurdish. */
    OTHER_ARABIC_SCRIPT,

    /** Latin letters: one group, since a title is too short to tell English from German. */
    LATIN,

    /** Any other alphabet. */
    OTHER,
    ;

    companion object {
        /** The language [texts] are in, or null when they do not say. */
        fun of(vararg texts: String?): SpokenLanguage? = of(texts.toList())

        fun of(texts: List<String?>): SpokenLanguage? {
            val text = texts.filterNotNull().joinToString(" \n ")
            val letters = text.filter { it.isLetter() }
            if (letters.isEmpty()) return null
            // One name is often written twice, "Zangetarikh | زنگ تاریخ": the original script decides.
            if (letters.none { it in ARABIC_BLOCK }) return if (letters.all { it.code < 0x250 || it.code in 0x1E00..0x1EFF }) LATIN else OTHER

            var persian = 0
            var arabic = 0
            var other = 0
            for (c in text) {
                when (c) {
                    'پ', 'چ', 'ژ', 'گ' -> persian += 3
                    'ک', 'ی' -> persian += 1
                    in '۰'..'۹' -> persian += 1
                    'ة' -> arabic += 3
                    // Weak: Persian typed on an Arabic keyboard has these two as well.
                    'ي', 'ك', 'ى' -> arabic += 1
                    'ٹ', 'ڈ', 'ڑ', 'ے', 'ں', 'ہ', 'ێ', 'ۆ', 'ڕ', 'ڵ', 'ڤ', 'ە' -> other += 4
                }
            }
            for (raw in text.split(NOT_LETTERS)) {
                if (raw.length < 2) continue
                val word = raw.replace('ي', 'ی').replace('ك', 'ک').replace('ى', 'ی')
                when {
                    word in PERSIAN_WORDS -> persian += 3
                    word in ARABIC_WORDS -> arabic += 3
                    raw[0] == 'أ' || raw[0] == 'إ' -> arabic += 3
                    word.length >= 5 && word.startsWith("ال") -> arabic += 2
                }
            }
            return when {
                other > persian && other > arabic -> OTHER_ARABIC_SCRIPT
                persian > arabic -> PERSIAN
                arabic > persian -> ARABIC
                else -> null
            }
        }

        private val ARABIC_BLOCK = '\u0600'..'\u06FF'
        private val NOT_LETTERS = Regex("[^\\p{L}]+")

        // Written with Persian ی and ک; a word both languages use ("ما", "من", "بعد", "تاریخ") is in neither.
        private val PERSIAN_WORDS =
            setOf(
                "از", "به", "در", "را", "که", "این", "آن", "با", "است", "های", "ها", "می", "برای", "یک", "هم", "چه",
                "چرا", "چگونه", "چطور", "یا", "تا", "هر", "شد", "بود", "شده", "نیست", "باید", "دو", "سه", "پادکست",
                "رادیو", "قسمت", "اپیزود", "فصل", "داستان", "قصه", "ایران", "ایرانی", "فارسی", "تهران", "گفتگو",
                "گفت", "زبان", "زندگی", "خود", "دیگر", "کتاب‌خوانی", "آموزش", "روانشناسی", "شناسی", "نامه", "شب",
            )
        private val ARABIC_WORDS =
            setOf(
                "فی", "علی", "إلی", "عن", "هذا", "هذه", "التی", "الذی", "مع", "لا", "کیف", "لماذا", "ماذا", "هل", "بین",
                "بودکاست", "بودکست", "حلقة", "الحلقة", "قصة", "أن", "کل", "ثم", "حول", "أمس", "عند", "لم", "لن", "هو", "هی",
            ) - setOf("علی", "بین")
    }
}
