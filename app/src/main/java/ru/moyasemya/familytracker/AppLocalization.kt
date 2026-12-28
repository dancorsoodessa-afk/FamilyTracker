package ru.moyasemya.familytracker

import android.content.Context
import org.json.JSONObject

/**
 * Offline UI localization. All translated text is bundled in assets/localization.json;
 * user-generated chat messages, names, addresses and invite codes are never translated.
 */
internal object AppLocalization {
    data class Language(val code: String, val label: String)
    private data class Rule(val regex: Regex, val translatedTemplate: String)

    @Volatile
    private var currentLanguageCode: String = "ru"

    @Volatile
    private var exactTranslations: Map<String, Map<String, String>> = emptyMap()

    @Volatile
    private var patternTranslations: Map<String, List<Rule>> = emptyMap()

    @Volatile
    private var languages: List<Language> = listOf(
        Language("ru", "Русский"),
        Language("en", "English"),
        Language("uk", "Українська"),
        Language("de", "Deutsch"),
        Language("fr", "Français"),
        Language("es", "Español"),
        Language("it", "Italiano"),
        Language("pt", "Português"),
        Language("pl", "Polski"),
        Language("tr", "Türkçe"),
        Language("ar", "العربية"),
        Language("zh-CN", "简体中文"),
        Language("ja", "日本語"),
        Language("ko", "한국어"),
        Language("hi", "हिन्दी"),
        Language("id", "Bahasa Indonesia"),
        Language("vi", "Tiếng Việt"),
        Language("th", "ไทย"),
        Language("nl", "Nederlands"),
        Language("ro", "Română")
    )

    val availableLanguages: List<Language>
        get() = languages

    val languageCode: String
        get() = currentLanguageCode

    @Synchronized
    fun initialize(context: Context, selectedLanguage: String) {
        if (exactTranslations.isEmpty()) {
            runCatching {
                val raw = context.applicationContext.assets.open("localization.json")
                    .bufferedReader(Charsets.UTF_8).use { it.readText() }
                val root = JSONObject(raw)
                val languageRows = root.optJSONArray("languages")
                val loadedLanguages = mutableListOf<Language>()
                if (languageRows != null) {
                    for (index in 0 until languageRows.length()) {
                        val row = languageRows.optJSONObject(index) ?: continue
                        val code = row.optString("code")
                        val label = row.optString("label")
                        if (code.isNotBlank() && label.isNotBlank()) {
                            loadedLanguages += Language(code, label)
                        }
                    }
                }

                val exactByLanguage = mutableMapOf<String, Map<String, String>>()
                val patternsByLanguage = mutableMapOf<String, List<Rule>>()
                val all = root.optJSONObject("translations") ?: JSONObject()
                val languageKeys = all.keys()
                while (languageKeys.hasNext()) {
                    val code = languageKeys.next()
                    val table = all.optJSONObject(code) ?: continue
                    val exact = mutableMapOf<String, String>()
                    val rules = mutableListOf<Rule>()
                    val keys = table.keys()
                    while (keys.hasNext()) {
                        val sourceTemplate = keys.next()
                        val translated = table.optString(sourceTemplate, sourceTemplate)
                        val tokens = Regex("QZVAR(\\d+)QZ").findAll(sourceTemplate).toList()
                        if (tokens.isEmpty()) {
                            exact[sourceTemplate] = translated
                        } else {
                            val pattern = StringBuilder("^")
                            var cursor = 0
                            tokens.forEach { token ->
                                pattern.append(Regex.escape(sourceTemplate.substring(cursor, token.range.first)))
                                pattern.append("(.+?)")
                                cursor = token.range.last + 1
                            }
                            pattern.append(Regex.escape(sourceTemplate.substring(cursor)))
                            pattern.append("$")
                            rules += Rule(Regex(pattern.toString()), translated)
                        }
                    }
                    exactByLanguage[code] = exact
                    patternsByLanguage[code] = rules.sortedByDescending { it.regex.pattern.length }
                }
                exactTranslations = exactByLanguage
                patternTranslations = patternsByLanguage
                if (loadedLanguages.isNotEmpty()) languages = loadedLanguages
            }
        }
        setLanguage(selectedLanguage)
    }

    fun setLanguage(code: String) {
        currentLanguageCode = if (languages.any { it.code == code }) code else "ru"
    }

    fun languageName(code: String): String =
        languages.firstOrNull { it.code == code }?.label ?: languages.first().label

    fun text(source: String): String {
        val code = currentLanguageCode
        if (code == "ru" || source.isEmpty()) return source

        exactTranslations[code]?.get(source)?.let { return it }

        for (rule in patternTranslations[code].orEmpty()) {
            val match = rule.regex.matchEntire(source) ?: continue
            var translated = rule.translatedTemplate
            for (group in 1 until match.groupValues.size) {
                translated = translated.replace("QZVAR${group - 1}QZ", match.groupValues[group])
            }
            return translated
        }
        return source
    }
}
