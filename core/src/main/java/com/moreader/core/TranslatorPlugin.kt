package com.moreader.core

data class TranslationResult(
    val originalText: String,
    val translatedText: String,
    val detectedSourceLang: String? = null,
    val sourceLang: String,
    val targetLang: String,
    val engineName: String
)

data class TranslatorLanguage(
    val code: String,
    val name: String
)

/**
 * Контракт плагина-переводчика (:plugin:translator:{engine}).
 * Реализует взаимодействие с конкретным движком перевода или словарём.
 */
interface TranslatorPlugin {
    val engineId: String
    val engineName: String
    val supportsAutoDetect: Boolean get() = true
    val supportedLanguages: List<TranslatorLanguage>

    suspend fun translate(
        text: String,
        sourceLang: String = "auto",
        targetLang: String = "ru"
    ): TranslationResult
}
