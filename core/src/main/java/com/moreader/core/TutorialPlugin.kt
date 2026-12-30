package com.moreader.core

/**
 * Идентификаторы шагов интерактивного туториала.
 */
enum class TutorialStepId {
    CONNECT_FOLDERS,
    BOOK_MANAGEMENT,
    MENU_CONTROLS,
    THEMES_OVERVIEW,
    APPEARANCE_TOGGLES,
    LIBRARY_TOGGLES,
    OPDS_CATALOG,
    TUTORIAL_RESTART,
    GOODBYE
}

/**
 * Целевой экран/раздел приложения для шага туториала.
 */
enum class TutorialDestination {
    BOOKSHELF,
    SETTINGS_ROOT,
    SETTINGS_LIBRARY,
    SETTINGS_APPEARANCE,
    SETTINGS_PLUGINS,
    OPDS_CATALOGS
}

/**
 * Описание одного шага интерактивного тура.
 */
data class TutorialStep(
    val id: TutorialStepId,
    val destination: TutorialDestination,
    val targetId: String?,
    val titleKey: String,
    val descriptionKey: String,
    val requiresSampleBook: Boolean = false,
    val requiresAction: Boolean = false
)

/**
 * Контракт плагина интерактивного туториала (:plugin:tutorial:{impl}).
 */
interface TutorialPlugin : ReaderPlugin {
    val steps: List<TutorialStep>
    val dismissedSettingKey: String get() = "dismissed"

    fun shouldShowOnStartup(pluginSettings: Map<String, String>): Boolean =
        pluginSettings[dismissedSettingKey] != "true"

    fun markDismissed(pluginSettings: Map<String, String>): Map<String, String> =
        pluginSettings + (dismissedSettingKey to "true")

    /**
     * Генерирует короткую тестовую FB2-книгу (имя файла + байты) на пару страниц
     * для демонстрации управления книгой (чтение, инфо, отзыв).
     */
    fun buildSampleBookFb2(languageTag: String): Pair<String, ByteArray>
}
