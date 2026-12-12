package org.iosclone.keyboard.layout

enum class LanguageLayout(val displayName: String, val localeCode: String) {
    QWERTY("English (US)", "en_US"),
    ENGLISH_IN("English (India)", "en_IN"),
    SPANISH("Spanish (Español)", "es_ES"),
    AZERTY("French (Français) – AZERTY", "fr_FR"),
    QWERTZ("German (Deutsch) – QWERTZ", "de_DE"),
    CYRILLIC("Russian (Русский)", "ru_RU"),
    ARABIC("Arabic (العربية)", "ar"),
    HINDI("Hindi (हिन्दी)", "hi_IN"),
    CHINESE_PINYIN("Chinese (Pinyin)", "zh_CN"),
    JAPANESE("Japanese (Romaji)", "ja_JP"),
    KOREAN("Korean (한국어)", "ko_KR"),
    THAI("Thai (ไทย)", "th_TH"),
    ITALIAN("Italian (Italiano)", "it_IT"),
    PORTUGUESE("Portuguese (Português)", "pt_BR"),
    DUTCH("Dutch (Nederlands)", "nl_NL"),
    POLISH("Polish (Polski)", "pl_PL"),
    SWEDISH("Swedish (Svenska)", "sv_SE"),
    NORWEGIAN("Norwegian (Norsk)", "nb_NO"),
    DANISH("Danish (Dansk)", "da_DK"),
    TURKISH("Turkish (Türkçe)", "tr_TR"),
    INDONESIAN("Indonesian (Bahasa Indonesia)", "id_ID"),
    UKRAINIAN("Ukrainian (Українська)", "uk_UA");

    val localName: String get() {
        val app = org.iosclone.keyboard.i18n.I18n.current
        if (app == "en") return displayName
        val appLocale = java.util.Locale.forLanguageTag(if (app == "nb") "no" else app)
        val loc = java.util.Locale.forLanguageTag(localeCode.replace('_', '-'))
        fun cap(x: String, l: java.util.Locale) = x.replaceFirstChar { if (it.isLowerCase()) it.titlecase(l) else it.toString() }
        val name = cap(loc.getDisplayLanguage(appLocale), appLocale)
        val native = cap(loc.getDisplayLanguage(loc), loc)
        return when (this) {
            ENGLISH_IN -> "$name (India)"
            CHINESE_PINYIN -> "$name (Pinyin)"
            JAPANESE -> "$name (Romaji)"
            AZERTY -> (if (name.equals(native, true)) name else "$name ($native)") + " – AZERTY"
            QWERTZ -> (if (name.equals(native, true)) name else "$name ($native)") + " – QWERTZ"
            else -> if (name.equals(native, true)) name else "$name ($native)"
        }
    }

    val shortName: String get() = localName.substringBefore(" – ")

    val isEnglish: Boolean get() = this == QWERTY || this == ENGLISH_IN

    val isLatin: Boolean get() = this !in setOf(CYRILLIC, UKRAINIAN, ARABIC, HINDI, CHINESE_PINYIN, JAPANESE, KOREAN, THAI)

    fun upper(c: Char): String = if (this == TURKISH) c.toString().uppercase(java.util.Locale("tr")) else c.uppercase()

    companion object {
        fun fromLocale(code: String): LanguageLayout {
            val normalized = code.replace('-', '_')
            val language = normalized.substringBefore('_').lowercase()
            return entries.firstOrNull { it.localeCode.equals(normalized, ignoreCase = true) }
                ?: entries.firstOrNull {
                    it.localeCode.substringBefore('_').equals(language, ignoreCase = true)
                }
                ?: QWERTY
        }
    }
}
