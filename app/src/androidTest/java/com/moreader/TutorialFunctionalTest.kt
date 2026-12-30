package com.moreader

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.moreader.core.AppSettings
import com.moreader.core.PluginHost
import com.moreader.core.StorageRecord
import com.moreader.plugin.storage.sqlite.SqliteStoragePlugin
import com.moreader.plugin.theme.defaultdark.DefaultDarkThemePlugin
import com.moreader.plugin.tutorial.DefaultTutorialPlugin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class TutorialFunctionalTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val darkTokens = DefaultDarkThemePlugin().getTokens()

    @Test
    fun welcomeDialogExposesAllActionsAndCallbacks() {
        var started = false
        var addedFolders = false
        var imported = false
        var dismissed = false
        val res = composeRule.activity

        composeRule.setContent {
            TutorialWelcomeDialog(
                tokens = darkTokens,
                onStartTutorial = { started = true },
                onAddFolders = { addedFolders = true },
                onImportBackup = { imported = true },
                onDismissForever = { dismissed = true }
            )
        }

        composeRule.onNodeWithText(res.getString(R.string.tutorial_welcome_title)).assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.tutorial_welcome_settings_hint)).assertIsDisplayed()

        composeRule.onNodeWithText(res.getString(R.string.tutorial_welcome_start)).performClick()
        assertTrue(started)

        composeRule.onNodeWithText(res.getString(R.string.tutorial_welcome_add_folders)).performClick()
        assertTrue(addedFolders)

        composeRule.onNodeWithText(res.getString(R.string.tutorial_welcome_import)).performClick()
        assertTrue(imported)

        composeRule.onNodeWithText(res.getString(R.string.tutorial_welcome_dismiss)).performClick()
        assertTrue(dismissed)
    }

    @Test
    fun spotlightOverlayEnforcesActionCompletionSupportsPrevSkipAndExit() {
        val plugin = DefaultTutorialPlugin()
        var stepIdx by mutableIntStateOf(0)
        var completedStep0 by mutableStateOf(false)
        var openedSample by mutableStateOf(false)
        var exited by mutableStateOf(false)
        var finished by mutableStateOf(false)
        val res = composeRule.activity

        composeRule.setContent {
            val step = plugin.steps[stepIdx]
            val isDone = when {
                !step.requiresAction -> true
                stepIdx == 0 -> completedStep0
                stepIdx == 1 -> openedSample
                else -> false
            }
            TutorialSpotlightOverlay(
                step = step,
                stepIndex = stepIdx,
                totalSteps = plugin.steps.size,
                targetRect = if (step.targetId != null) Rect(40f, 120f, 900f, 340f) else null,
                isStepCompleted = isDone,
                tokens = darkTokens,
                canOpenSampleBook = true,
                onTrySampleBook = { openedSample = true },
                onPrev = { stepIdx = (stepIdx - 1).coerceAtLeast(0) },
                onNext = {
                    if (stepIdx >= plugin.steps.lastIndex) finished = true else stepIdx++
                },
                onSkip = {
                    if (stepIdx >= plugin.steps.lastIndex) finished = true else stepIdx++
                },
                onExit = { exited = true }
            )
        }

        // Step 1 (interactive): Next is disabled until action completes, Skip is shown, Prev is hidden
        composeRule.onNodeWithText(res.getString(R.string.tutorial_step_folders_title)).assertIsDisplayed()
        composeRule.onNodeWithText("1 / 9").assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.tutorial_action_next)).assertIsNotEnabled()
        composeRule.onNodeWithText(res.getString(R.string.tutorial_action_skip)).assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.tutorial_action_prev)).assertDoesNotExist()

        // Complete step 1 -> Done label appears, Skip disappears, Next unlocks
        composeRule.runOnUiThread { completedStep0 = true }
        composeRule.onNodeWithText(res.getString(R.string.tutorial_step_done)).assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.tutorial_action_skip)).assertDoesNotExist()
        composeRule.onNodeWithText(res.getString(R.string.tutorial_action_next)).assertIsEnabled().performClick()

        // Step 2 (interactive): Prev appears and navigates back to Step 1
        composeRule.onNodeWithText(res.getString(R.string.tutorial_step_book_title)).assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.tutorial_action_prev)).performClick()
        composeRule.onNodeWithText(res.getString(R.string.tutorial_step_folders_title)).assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.tutorial_action_next)).performClick()

        // Try sample book unlocks Step 2 Next
        composeRule.onNodeWithText(res.getString(R.string.tutorial_open_sample_book)).performClick()
        assertTrue(openedSample)
        composeRule.onNodeWithText(res.getString(R.string.tutorial_action_next)).assertIsEnabled().performClick()

        // Step 3 (interactive: menu) -> Skip advances to Step 4 (overview: themes)
        composeRule.onNodeWithText(res.getString(R.string.tutorial_step_menu_title)).assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.tutorial_action_skip)).performClick()

        // Step 4 (overview): no Skip button, Next is immediately enabled
        composeRule.onNodeWithText(res.getString(R.string.tutorial_step_themes_title)).assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.tutorial_action_skip)).assertDoesNotExist()
        composeRule.onNodeWithText(res.getString(R.string.tutorial_action_next)).assertIsEnabled().performClick()

        // Step 5 (overview: appearance) -> Next
        composeRule.onNodeWithText(res.getString(R.string.tutorial_action_next)).performClick()
        // Step 6 (overview: library) -> Next
        composeRule.onNodeWithText(res.getString(R.string.tutorial_action_next)).performClick()
        // Step 7 (interactive: OPDS) -> Skip
        composeRule.onNodeWithText(res.getString(R.string.tutorial_action_skip)).performClick()
        // Step 8 (overview: restart) -> Next
        composeRule.onNodeWithText(res.getString(R.string.tutorial_action_next)).performClick()

        // Step 9 (Goodbye)
        composeRule.onNodeWithText(res.getString(R.string.tutorial_step_goodbye_title)).assertIsDisplayed()
        composeRule.onNodeWithText("9 / 9").assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.tutorial_action_finish)).performClick()
        assertTrue(finished)

        // Exit works from any step
        composeRule.onNodeWithText(res.getString(R.string.tutorial_action_exit)).performClick()
        assertTrue(exited)
    }

    @Test
    fun spotlightOverlayAllowsClickingUnderlyingHighlightedControl() {
        val plugin = DefaultTutorialPlugin()
        var underlyingClicks = 0
        val res = composeRule.activity

        composeRule.setContent {
            val registry = remember { TutorialTargetRegistry() }
            val step = plugin.steps.first() // CONNECT_FOLDERS (requiresAction = true)
            CompositionLocalProvider(LocalTutorialTargets provides registry) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Text(
                        text = "+ Add folder under overlay",
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 48.dp)
                            .tutorialTarget(DefaultTutorialPlugin.TARGET_SCAN_DIRS)
                            .clickable {
                                underlyingClicks++
                                registry.notifyInteraction(DefaultTutorialPlugin.TARGET_SCAN_DIRS)
                            }
                            .padding(16.dp)
                    )
                    TutorialSpotlightOverlay(
                        step = step,
                        stepIndex = 0,
                        totalSteps = plugin.steps.size,
                        targetRect = registry.get(step.targetId),
                        isStepCompleted = registry.interactionCount(step.targetId) > 0,
                        tokens = darkTokens,
                        canOpenSampleBook = false,
                        onTrySampleBook = {},
                        onPrev = {},
                        onNext = {},
                        onSkip = {},
                        onExit = {}
                    )
                }
            }
        }

        // Before clicking the underlying control, Next is disabled
        composeRule.onNodeWithText(res.getString(R.string.tutorial_action_next)).assertIsNotEnabled()

        // Click goes directly through the spotlight overlay to the highlighted button
        composeRule.onNodeWithText("+ Add folder under overlay").performClick()
        assertEquals(1, underlyingClicks)

        // Interaction marks the step as completed and unlocks Next
        composeRule.onNodeWithText(res.getString(R.string.tutorial_step_done)).assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.tutorial_action_next)).assertIsEnabled()
    }

    @Test
    fun settingsPluginsSectionShowsRestartTutorialButtonAndBackupInRoot() {
        val darkPlugin = DefaultDarkThemePlugin()
        val tutorialPlugin = DefaultTutorialPlugin()
        val host = PluginHost().apply {
            loadPlugin(darkPlugin)
            loadPlugin(tutorialPlugin)
        }
        val themeStore = ThemeStore(composeRule.activity.applicationContext)
        val res = composeRule.activity
        var restarted = false

        composeRule.setContent {
            SettingsScreen(
                settings = AppSettings(),
                tokens = darkTokens,
                availableThemes = listOf(darkTokens),
                themeStore = themeStore,
                host = host,
                registry = PluginScreenRegistry(),
                currentRoute = AppRoute.Settings,
                onSettingsChange = {},
                onThemeEdited = {},
                onThemeImported = {},
                onThemeReset = {},
                onLanguageChange = {},
                onNavigate = {},
                onBack = {},
                onStartTutorial = { restarted = true }
            )
        }

        // Root settings menu includes Backup & Import card
        composeRule.onNodeWithText(res.getString(R.string.settings_backup_title)).assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.settings_import_settings)).assertIsDisplayed()

        // Open Plugin settings -> Start tutorial button is displayed and triggers callback
        composeRule.onNodeWithText(res.getString(R.string.settings_plugins)).performClick()
        composeRule.onNodeWithText(res.getString(R.string.settings_tutorial_plugin)).assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.settings_tutorial_start)).performClick()
        assertTrue(restarted)
    }

    @Test
    fun storageBackupCodecExportsAndImportsRecords() = runBlocking {
        val dbName = "test_backup_${UUID.randomUUID().toString().take(8)}.db"
        val storage = SqliteStoragePlugin(composeRule.activity.applicationContext, dbName)
        try {
            storage.write(
                StorageRecord(
                    collection = "reviews",
                    id = "rev-1",
                    fields = mapOf("bookTitle" to "Test Book"),
                    payload = "Great read"
                )
            )
            storage.write(
                StorageRecord(
                    collection = "bookmarks",
                    id = "bm-1",
                    fields = mapOf("bookId" to "b1"),
                    payload = "Highlight"
                )
            )

            val json = StorageBackupCodec.exportJson(storage)
            storage.delete("reviews", "rev-1")
            storage.delete("bookmarks", "bm-1")
            assertEquals(0, storage.listAll("reviews").size)

            val importedCount = StorageBackupCodec.importJson(storage, json)
            assertEquals(2, importedCount)
            assertEquals("Great read", storage.read("reviews", "rev-1")?.payload)
            assertEquals("Highlight", storage.read("bookmarks", "bm-1")?.payload)
        } finally {
            composeRule.activity.applicationContext.deleteDatabase(dbName)
        }
    }
}
