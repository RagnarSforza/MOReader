package com.moreader

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.moreader.core.BookChapter
import com.moreader.core.BookDocument
import com.moreader.core.PluginHost
import com.moreader.plugin.catalog.opds.DefaultOpdsPlugin
import com.moreader.plugin.theme.defaultdark.DefaultDarkThemePlugin
import com.moreader.plugin.theme.defaultlight.DefaultLightThemePlugin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReaderOverlayFunctionalTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val darkTokens = DefaultDarkThemePlugin().getTokens()
    private val lightTokens = DefaultLightThemePlugin().getTokens()

    private fun sampleDocument(): BookDocument = BookDocument(
        title = "The Left Hand of Darkness",
        rawAuthors = listOf("Ursula K. Le Guin"),
        language = "en",
        chapters = listOf(
            BookChapter("ch1", "Chapter 1: A Parade in Erhenrang", "<p>${"a".repeat(1200)}</p>"),
            BookChapter("ch2", "Chapter 2: The Place Inside the Blizzard", "<p>${"b".repeat(1200)}</p>"),
            BookChapter("ch3", "Chapter 3: The Mad King", "<p>${"c".repeat(1200)}</p>")
        )
    )

    @Test
    fun overlayDisplaysBookInfoTogglesThemeOpensDynamicMenuAndSeeksViaSlider() {
        val res = composeRule.activity
        val opdsPlugin = DefaultOpdsPlugin()
        val host = PluginHost().apply {
            loadPlugin(opdsPlugin)
        }
        val registry = createPluginScreenRegistry()
        val doc = sampleDocument()

        var visible by mutableStateOf(true)
        var isDark by mutableStateOf(true)
        var navigatedRoute: AppRoute? = null
        var seekTarget: BookSeekTarget? = null

        composeRule.setContent {
            ReaderOverlay(
                visible = visible,
                bookTitle = doc.title,
                bookAuthors = doc.rawAuthors.joinToString(", "),
                document = doc,
                currentChapterIndex = 0,
                currentPageIndex = 0,
                totalPagesInChapter = 4,
                currentPercent = 10,
                measuredChapterPages = mapOf(0 to 4),
                tokens = if (isDark) darkTokens else lightTokens,
                host = host,
                registry = registry,
                currentRoute = AppRoute.Bookshelf,
                applyStatusBarPadding = false,
                applyNavigationBarPadding = false,
                onDismiss = { visible = false },
                onBackToShelf = { navigatedRoute = AppRoute.Bookshelf },
                onToggleDarkLight = { isDark = !isDark },
                onNavigate = { navigatedRoute = it },
                onSeekTo = { seekTarget = it }
            )
        }

        // Top overlay shows title, author, quick theme toggle and menu
        composeRule.onNodeWithText("The Left Hand of Darkness").assertIsDisplayed()
        composeRule.onNodeWithText("Ursula K. Le Guin").assertIsDisplayed()
        composeRule.onNodeWithText("Chapter 1: A Parade in Erhenrang").assertIsDisplayed()
        composeRule.onNodeWithText("10%").assertIsDisplayed()

        // Toggle dark -> light -> dark
        composeRule.onNodeWithContentDescription(res.getString(R.string.reader_switch_to_light)).performClick()
        composeRule.waitForIdle()
        assertFalse(isDark)
        composeRule.onNodeWithContentDescription(res.getString(R.string.reader_switch_to_dark)).assertIsDisplayed()

        // Interactive slider drag triggers seek callback towards end of book
        val sliderNode = composeRule.onNodeWithTag("reader_progress_slider")
        val bounds = sliderNode.fetchSemanticsNode().boundsInRoot
        sliderNode.performTouchInput {
            swipe(
                start = Offset(width * 0.15f, centerY),
                end = Offset(width * 0.85f, centerY),
                durationMillis = 300L
            )
        }
        composeRule.waitForIdle()
        val resolvedSeek = seekTarget
        assertNotNull("Expected slider interaction to trigger onSeekTo (bounds=$bounds)", resolvedSeek)
        assertTrue("Expected seek progress to move forward, got ${resolvedSeek!!.progressPercent}", resolvedSeek.progressPercent > 20)

        // Menu contains dynamically loaded OPDS plugin and navigates on click
        composeRule.onNodeWithText("⋮").performClick()
        composeRule.onNodeWithText(res.getString(R.string.menu_opds)).assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.menu_opds)).performClick()
        composeRule.waitForIdle()
        assertEquals(AppRoute.Plugin(opdsPlugin.routeId), navigatedRoute)

        // Tapping outside scrim dismisses overlay
        composeRule.onNodeWithTag("reader_overlay_scrim").performClick()
        composeRule.waitForIdle()
        assertFalse(visible)
    }
}
