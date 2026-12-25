package com.moreader

import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.moreader.core.AppSettings
import com.moreader.core.LibraryViewMode
import com.moreader.core.PluginHost
import com.moreader.core.ThemeTokens
import com.moreader.plugin.theme.defaultdark.DefaultDarkThemePlugin
import com.moreader.plugin.theme.defaultlight.DefaultLightThemePlugin
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SettingsFunctionalTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var isolatedDir: File
    private lateinit var themeStore: ThemeStore
    private lateinit var host: PluginHost

    @Before
    fun setUp() {
        val base = composeRule.activity.applicationContext
        isolatedDir = File(base.cacheDir, "settings_ui_test_${UUID.randomUUID()}").apply { mkdirs() }
        val wrapped = object : ContextWrapper(base) {
            override fun getFilesDir(): File = isolatedDir
        }
        themeStore = ThemeStore(wrapped)
        host = PluginHost().apply {
            loadPlugin(DefaultDarkThemePlugin())
            loadPlugin(DefaultLightThemePlugin())
        }
    }

    @After
    fun tearDown() {
        isolatedDir.deleteRecursively()
    }

    @Test
    fun appearanceSymlinksAndPluginsSectionOpenThemeEditorWithRawCssApply() {
        val res = composeRule.activity
        val themes = themeStore.listAllThemes(host)
        val darkTokens = themes.first { it.id == "dark" }
        var editedTheme: ThemeTokens? = null

        composeRule.setContent {
            SettingsScreen(
                settings = AppSettings(),
                tokens = darkTokens,
                availableThemes = themes,
                themeStore = themeStore,
                host = host,
                registry = PluginScreenRegistry(),
                currentRoute = AppRoute.Settings,
                onSettingsChange = {},
                onThemeEdited = { editedTheme = it },
                onThemeImported = {},
                onThemeReset = {},
                onLanguageChange = {},
                onNavigate = {},
                onBack = {}
            )
        }

        // Root shows 4 categories
        composeRule.onNodeWithText(res.getString(R.string.settings_appearance)).assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.settings_library)).assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.settings_notifications)).assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.settings_plugins)).assertIsDisplayed()

        // Open Appearance -> verify default theme symlinks exist -> open Default Dark editor
        composeRule.onNodeWithText(res.getString(R.string.settings_appearance)).performClick()
        composeRule.onNodeWithText(res.getString(R.string.settings_default_themes_links)).performScrollTo().assertIsDisplayed()

        // Tap the Default Dark symlink row (second occurrence after the theme selector chip)
        composeRule.onAllNodesWithText(darkTokens.name)[1].performScrollTo().performClick()

        // Switch to Reader (CSS) -> Raw CSS -> Apply CSS
        composeRule.onNodeWithText(res.getString(R.string.theme_tab_reader)).performClick()
        composeRule.onNodeWithText(res.getString(R.string.theme_mode_css)).performClick()
        composeRule.onNodeWithText(res.getString(R.string.theme_apply_css)).performScrollTo().performClick()

        assertNotNull(editedTheme)
        assertEquals("dark", editedTheme!!.id)

        // Navigate back to Appearance -> root -> Plugins -> open Default Light theme plugin
        composeRule.onNodeWithText("←").performClick()
        composeRule.onNodeWithText("←").performClick()
        composeRule.onNodeWithText(res.getString(R.string.settings_plugins)).performClick()

        composeRule.onNodeWithText(res.getString(R.string.settings_plugins_themes)).assertIsDisplayed()
        val lightName = themes.first { it.id == "light" }.name
        composeRule.onNodeWithText(lightName).performClick()

        composeRule.onNodeWithText(res.getString(R.string.theme_tab_ui)).assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.theme_tab_reader)).assertIsDisplayed()
    }

    @Test
    fun librarySectionTogglesViewModeAndGridColumns() {
        val res = composeRule.activity
        val themes = themeStore.listAllThemes(host)
        val darkTokens = themes.first { it.id == "dark" }
        var currentSettings by mutableStateOf(AppSettings())

        composeRule.setContent {
            SettingsScreen(
                settings = currentSettings,
                tokens = darkTokens,
                availableThemes = themes,
                themeStore = themeStore,
                host = host,
                registry = PluginScreenRegistry(),
                currentRoute = AppRoute.Settings,
                onSettingsChange = { currentSettings = it },
                onThemeEdited = {},
                onThemeImported = {},
                onThemeReset = {},
                onLanguageChange = {},
                onNavigate = {},
                onBack = {}
            )
        }

        composeRule.onNodeWithText(res.getString(R.string.settings_library)).performClick()

        // Grid is default -> grid columns selector is visible
        composeRule.onNodeWithText(res.getString(R.string.settings_grid_columns)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("4").performScrollTo().performClick()
        assertEquals(4, currentSettings.library.gridColumns)

        // Switch to List -> grid columns selector disappears
        composeRule.onNodeWithText(res.getString(R.string.settings_view_list)).performScrollTo().performClick()
        assertEquals(LibraryViewMode.LIST, currentSettings.library.viewMode)
        assertEquals(
            0,
            composeRule.onAllNodesWithText(res.getString(R.string.settings_grid_columns)).fetchSemanticsNodes().size
        )

        // Show reading progress & dependent reader progress format toggles are displayed and update settings
        composeRule.onNodeWithText(res.getString(R.string.settings_show_progress)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.settings_show_reader_progress)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.settings_reader_progress_percent)).performScrollTo().performClick()
        assertEquals(false, currentSettings.library.showReaderPercent)
        composeRule.onNodeWithText(res.getString(R.string.settings_reader_progress_total_pages)).performScrollTo().performClick()
        assertEquals(false, currentSettings.library.showReaderTotalPages)
        composeRule.onNodeWithText(res.getString(R.string.settings_reader_progress_chapter_pages)).performScrollTo().performClick()
        assertEquals(false, currentSettings.library.showReaderChapterPages)
    }

    @Test
    fun notificationsSectionDisplaysAllControlsAndDefaultsToCriticalOnly() {
        val res = composeRule.activity
        val themes = themeStore.listAllThemes(host)
        val darkTokens = themes.first { it.id == "dark" }
        var currentSettings by mutableStateOf(AppSettings())

        composeRule.setContent {
            SettingsScreen(
                settings = currentSettings,
                tokens = darkTokens,
                availableThemes = themes,
                themeStore = themeStore,
                host = host,
                registry = PluginScreenRegistry(),
                currentRoute = AppRoute.Settings,
                onSettingsChange = { currentSettings = it },
                onThemeEdited = {},
                onThemeImported = {},
                onThemeReset = {},
                onLanguageChange = {},
                onNavigate = {},
                onBack = {}
            )
        }

        // Root summary shows "Critical only" for defaults
        composeRule.onNodeWithText(res.getString(R.string.settings_notif_summary_critical)).assertIsDisplayed()

        composeRule.onNodeWithText(res.getString(R.string.settings_notifications)).performClick()
        composeRule.onNodeWithText(res.getString(R.string.settings_notif_hide_all)).assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.settings_notif_sync)).assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.settings_notif_downloads)).assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.settings_notif_errors)).assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.settings_notif_permissions)).assertIsDisplayed()
        assertTrue(!currentSettings.notifications.showSyncMessages && currentSettings.notifications.showErrorMessages)
    }

    @Test
    fun pluginsSectionOpensSearchableTranslatorLanguageSelect() {
        val res = composeRule.activity
        host.loadPlugin(com.moreader.plugin.translator.google.GoogleTranslatorPlugin())
        host.loadPlugin(com.moreader.plugin.textaction.translate.TranslateTextActionPlugin())
        val themes = themeStore.listAllThemes(host)
        val darkTokens = themes.first { it.id == "dark" }
        var currentSettings by mutableStateOf(AppSettings())

        composeRule.setContent {
            SettingsScreen(
                settings = currentSettings,
                tokens = darkTokens,
                availableThemes = themes,
                themeStore = themeStore,
                host = host,
                registry = PluginScreenRegistry(),
                currentRoute = AppRoute.Settings,
                onSettingsChange = { currentSettings = it },
                onThemeEdited = {},
                onThemeImported = {},
                onThemeReset = {},
                onLanguageChange = {},
                onNavigate = {},
                onBack = {}
            )
        }

        composeRule.onNodeWithText(res.getString(R.string.settings_plugins)).performClick()
        composeRule.onNodeWithText(res.getString(R.string.settings_translate_target_lang)).performScrollTo().performClick()
        composeRule.waitForIdle()

        // Searchable select exposes all Google Translate languages (e.g. Japanese "ja")
        composeRule.onNodeWithText(res.getString(R.string.settings_search_language)).performTextInput("japanese")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("(ja)", substring = true).performClick()
        composeRule.waitForIdle()

        assertEquals(
            "ja",
            currentSettings.pluginValues[com.moreader.plugin.textaction.translate.TranslateTextActionPlugin.PLUGIN_ID]
                ?.get("targetLang")
        )
    }
}
