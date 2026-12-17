package com.pistacium.modcheck.util

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale
import javax.swing.UIManager

object Localization {
    enum class Language(val code: String) {
        ENGLISH("en"),
        CHINESE("zh");

        companion object {
            fun fromCode(code: String?): Language? = values().firstOrNull { it.code == code }
        }
    }

    private data class TextPair(val en: String, val zh: String) {
        fun value(language: Language): String = if (language == Language.CHINESE) zh else en
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val ui: Map<String, TextPair>
    private val mods: Map<String, TextPair>
    private val system: Map<String, TextPair>

    var language: Language = defaultLanguage()
        private set

    init {
        val resource = Localization::class.java.classLoader
            .getResourceAsStream("i18n/localization.json")
            ?: error("Missing localization resource: i18n/localization.json")
        val root = resource.bufferedReader(Charsets.UTF_8).use { reader ->
            json.parseToJsonElement(reader.readText()).jsonObject
        }
        ui = readEntries(root["ui"]?.jsonObject)
        mods = readEntries(root["mods"]?.jsonObject)
        system = readEntries(root["system"]?.jsonObject)
        applyRuntimeLanguageSettings()
    }

    fun defaultLanguage(): Language {
        return if (Locale.getDefault().language.lowercase(Locale.ROOT).startsWith("zh")) {
            Language.CHINESE
        } else {
            Language.ENGLISH
        }
    }

    fun setLanguage(language: Language) {
        this.language = language
        applyRuntimeLanguageSettings()
    }

    fun applyRuntimeLanguageSettings() {
        Locale.setDefault(
            if (language == Language.CHINESE) Locale.SIMPLIFIED_CHINESE else Locale.ENGLISH
        )
        for ((key, pair) in system) {
            UIManager.put(key, pair.value(language))
        }
    }

    fun text(key: String): String {
        val pair = ui[key] ?: return key
        return pair.value(language).ifEmpty { pair.value(Language.ENGLISH) }
    }

    fun format(key: String, vararg replacements: Pair<String, String>): String {
        val values = replacements.toMap()
        return Regex("\\{(\\w+)\\}").replace(text(key)) { match ->
            values[match.groupValues[1]] ?: match.value
        }
    }

    fun modDescription(modId: String, original: String): String {
        val pair = mods[modId] ?: return original
        return pair.value(language).ifBlank { original }
    }

    private fun readEntries(obj: JsonObject?): Map<String, TextPair> {
        if (obj == null) return emptyMap()
        val entries = LinkedHashMap<String, TextPair>()
        for ((key, value) in obj) {
            val pair = value.jsonObject
            val en = pair["en"]?.jsonPrimitive?.contentOrNull ?: ""
            val zh = pair["zh"]?.jsonPrimitive?.contentOrNull ?: ""
            entries[key] = TextPair(en, zh)
        }
        return entries
    }
}
