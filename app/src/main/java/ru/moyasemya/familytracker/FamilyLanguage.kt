package ru.moyasemya.familytracker

/**
 * Canonical language list shared by interface localization and message translation.
 * The Russian label is the default for newly installed devices.
 */
object FamilyLanguage {
    val labelsToCodes: Map<String, String> = linkedMapOf(
        "Русский (основной)" to "ru",
        "English" to "en",
        "Українська" to "uk",
        "Беларуская" to "be",
        "Қазақша" to "kk",
        "Oʻzbekcha" to "uz",
        "Deutsch" to "de",
        "Français" to "fr",
        "Español" to "es",
        "Italiano" to "it",
        "Português" to "pt",
        "Polski" to "pl",
        "Türkçe" to "tr",
        "العربية" to "ar",
        "हिन्दी" to "hi",
        "中文" to "zh",
        "日本語" to "ja",
        "한국어" to "ko",
        "Tiếng Việt" to "vi",
        "Indonesia" to "id"
    )

    val supportedCodes: Set<String> = labelsToCodes.values.toSet()

    fun codeFor(label: String): String = labelsToCodes[label] ?: "ru"
}
