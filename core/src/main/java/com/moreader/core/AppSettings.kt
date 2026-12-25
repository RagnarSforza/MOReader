package com.moreader.core

// --- 1. Внешний вид ---
data class AppearanceSettings(
    val languageTag: String = "",
    val themeId: String = "dark",
    val useSystemTheme: Boolean = true,
    val showStatusBar: Boolean = true,
    val showActionBar: Boolean = true,
    val brightnessSwipeEnabled: Boolean = true,
    val customBrightness: Float? = null,
    val keepScreenOn: Boolean = true
)

// --- 2. Библиотека ---
enum class LibraryViewMode { GRID, LIST }

enum class LibrarySortBy { TITLE, DATE_ADDED, AUTHOR, GENRE, PUBLISHED_DATE, PERSONAL_RATING }

data class OpdsCatalog(
    val id: String,
    val name: String,
    val url: String
)

data class LibrarySettings(
    val scanOnStartup: Boolean = true,
    val scanDirectories: List<String> = listOf("Download/MOReader"),
    val showProgress: Boolean = true,
    val showReaderProgress: Boolean = true,
    val showReaderPercent: Boolean = true,
    val showReaderTotalPages: Boolean = true,
    val showReaderChapterPages: Boolean = true,
    val viewMode: LibraryViewMode = LibraryViewMode.GRID,
    val gridColumns: Int = 3,
    val defaultSort: LibrarySortBy = LibrarySortBy.DATE_ADDED,
    val opdsCatalogs: List<OpdsCatalog> = emptyList()
) {
    val canShowReaderProgress: Boolean get() = showProgress && showReaderProgress
}

// --- 3. Уведомления ---
data class NotificationSettings(
    val hideAll: Boolean = false,
    val showSyncMessages: Boolean = false,
    val showDownloadMessages: Boolean = false,
    val showErrorMessages: Boolean = true,
    val showPermissionPrompts: Boolean = true
) {
    val canShowSync: Boolean get() = !hideAll && showSyncMessages
    val canShowDownloadInfo: Boolean get() = !hideAll && showDownloadMessages
    val canShowErrors: Boolean get() = !hideAll && showErrorMessages
    val canShowPermissions: Boolean get() = !hideAll && showPermissionPrompts
}

// --- 4. Настройки плагинов (декларативная схема) ---
sealed interface PluginSettingSpec {
    val key: String
    val title: String

    data class Toggle(
        override val key: String,
        override val title: String,
        val default: Boolean
    ) : PluginSettingSpec

    data class Choice(
        override val key: String,
        override val title: String,
        val options: List<String>,
        val default: String
    ) : PluginSettingSpec

    data class Text(
        override val key: String,
        override val title: String,
        val default: String = ""
    ) : PluginSettingSpec
}

// Любой плагин, которому нужны свои настройки, просто реализует этот интерфейс
interface ConfigurablePlugin {
    fun getSettingsSchema(): List<PluginSettingSpec>
}

// --- Общий контейнер ---
data class AppSettings(
    val appearance: AppearanceSettings = AppearanceSettings(),
    val library: LibrarySettings = LibrarySettings(),
    val notifications: NotificationSettings = NotificationSettings(),
    // pluginId -> (settingKey -> rawValue)
    val pluginValues: Map<String, Map<String, String>> = emptyMap()
)

interface SettingsStore {
    fun load(): AppSettings
    fun save(settings: AppSettings)
    fun exportJson(): String
    fun importJson(json: String): AppSettings
}
