package com.moreader

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.moreader.core.BookmarkRecord
import com.moreader.core.PluginHost
import com.moreader.core.TranslationResult
import com.moreader.plugin.bookmarks.DefaultBookmarksPlugin
import com.moreader.plugin.renderer.webview.ReaderHighlightRect
import com.moreader.plugin.renderer.webview.ReaderTextSelection
import com.moreader.plugin.textaction.copy.CopyTextActionPlugin
import com.moreader.plugin.textaction.translate.TranslateTextActionPlugin
import com.moreader.plugin.theme.defaultdark.DefaultDarkThemePlugin
import com.moreader.plugin.translator.google.GoogleTranslatorPlugin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TextSelectionFunctionalTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val darkTokens = DefaultDarkThemePlugin().getTokens()

    @Test
    fun contextMenuRendersAllRegisteredTextActionPluginsDynamically() {
        val res = composeRule.activity
        val host = PluginHost().apply {
            loadPlugin(DefaultBookmarksPlugin())
            loadPlugin(GoogleTranslatorPlugin())
            loadPlugin(CopyTextActionPlugin())
            loadPlugin(TranslateTextActionPlugin())
        }
        val selection = ReaderTextSelection(
            chapterIndex = 0,
            pageIndex = 0,
            totalPagesInChapter = 3,
            text = "Arrakis",
            startOffset = 10,
            endOffset = 17,
            rects = listOf(ReaderHighlightRect(120f, 300f, 260f, 340f)),
            startHandleX = 120f,
            startHandleY = 340f,
            startHandleHeight = 40f,
            endHandleX = 260f,
            endHandleY = 340f,
            endHandleHeight = 40f
        )
        val clickedIds = mutableListOf<String>()

        composeRule.setContent {
            TextSelectionContextMenu(
                selection = selection,
                actions = host.getTextActionPlugins(),
                tokens = darkTokens,
                onActionClick = { clickedIds.add(it.actionId) }
            )
        }

        composeRule.onNodeWithTag("text_selection_context_menu").assertIsDisplayed()
        composeRule.onNodeWithContentDescription(res.getString(R.string.text_action_bookmark)).performClick()
        composeRule.onNodeWithContentDescription(res.getString(R.string.text_action_translate)).performClick()
        composeRule.onNodeWithContentDescription(res.getString(R.string.text_action_copy)).performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("bookmark", "translate", "copy"), clickedIds)
    }

    @Test
    fun bookmarkDeleteOverlayRequiresTwoStepConfirmation() {
        val res = composeRule.activity
        val bookmark = BookmarkRecord(
            id = "bm-1",
            bookId = "book-1",
            bookTitle = "Dune",
            chapterIndex = 1,
            pageIndex = 3,
            startOffset = 50,
            endOffset = 75,
            text = "The spice must flow"
        )
        var confirmed = false

        composeRule.setContent {
            BookmarkDeleteOverlay(
                bookmark = bookmark,
                tokens = darkTokens,
                onConfirmDelete = { confirmed = true },
                onDismiss = {}
            )
        }

        composeRule.onNodeWithText("«The spice must flow»").assertIsDisplayed()
        // Step 1: tap Delete bookmark -> confirmation appears, not deleted yet
        composeRule.onNodeWithTag("bookmark_delete_step1").performClick()
        composeRule.waitForIdle()
        assertFalse(confirmed)
        composeRule.onNodeWithText(res.getString(R.string.bookmark_delete_confirm_title)).assertIsDisplayed()

        // Step 2: confirm deletion
        composeRule.onNodeWithTag("bookmark_delete_confirm").performClick()
        composeRule.waitForIdle()
        assertTrue(confirmed)
    }

    @Test
    fun translationOverlayDisplaysResultCopiesAndRetriesErrors() {
        val res = composeRule.activity
        var state by mutableStateOf(
            TranslationOverlayState(
                originalText = "Hello world",
                isLoading = false,
                result = TranslationResult(
                    originalText = "Hello world",
                    translatedText = "Привет, мир",
                    detectedSourceLang = "en",
                    sourceLang = "auto",
                    targetLang = "ru",
                    engineName = "Google Translate"
                )
            )
        )
        var copiedText: String? = null
        var retried = false

        composeRule.setContent {
            TranslationOverlay(
                state = state,
                tokens = darkTokens,
                onCopyTranslation = { copiedText = it },
                onRetry = { retried = true },
                onDismiss = {}
            )
        }

        composeRule.onNodeWithText("Привет, мир").assertIsDisplayed()
        composeRule.onNodeWithText("EN → RU · Google Translate").assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.translation_copy)).performClick()
        composeRule.waitForIdle()
        assertEquals("Привет, мир", copiedText)

        // Switch to error state and test Retry
        state = TranslationOverlayState(originalText = "Hello world", error = "Network timeout")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Network timeout").assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.action_retry)).performClick()
        composeRule.waitForIdle()
        assertTrue(retried)
    }

    @Test
    fun bookmarksListSupportsSelectEditNoteAndDeleteWithConfirmation() {
        val res = composeRule.activity
        var list by mutableStateOf(
            listOf(
                BookmarkRecord(
                    id = "b1",
                    bookId = "book-1",
                    bookTitle = "Dune",
                    chapterIndex = 0,
                    pageIndex = 2,
                    startOffset = 10,
                    endOffset = 30,
                    text = "First passage"
                ),
                BookmarkRecord(
                    id = "b2",
                    bookId = "book-1",
                    bookTitle = "Dune",
                    chapterIndex = 3,
                    pageIndex = 1,
                    startOffset = 100,
                    endOffset = 125,
                    text = "Second passage"
                )
            )
        )
        var selectedBookmark: BookmarkRecord? = null

        composeRule.setContent {
            BookBookmarksOverlay(
                bookTitle = "Dune",
                bookmarks = list,
                tokens = darkTokens,
                onBookmarkSelect = { selectedBookmark = it },
                onUpdateNote = { target, note ->
                    list = list.map { if (it.id == target.id) it.copy(note = note) else it }
                },
                onDeleteBookmark = { target ->
                    list = list.filterNot { it.id == target.id }
                },
                onDismiss = {}
            )
        }

        // Tap bookmark jumps to it
        composeRule.onNodeWithText("«Second passage»").performClick()
        composeRule.waitForIdle()
        assertEquals("b2", selectedBookmark?.id)

        // Edit note on first bookmark
        composeRule.onNodeWithText(res.getString(R.string.reader_bookmarks) + " (2)").assertIsDisplayed()
        composeRule.onAllNodesWithText(res.getString(R.string.bookmark_edit_note))[0].performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(res.getString(R.string.bookmark_note_label)).performTextInput("My note")
        composeRule.onNodeWithText(res.getString(R.string.action_save)).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("My note").assertIsDisplayed()

        // Delete first bookmark with confirmation
        val deleteLabel = res.getString(R.string.action_delete)
        composeRule.onAllNodesWithText(deleteLabel)[0].performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(res.getString(R.string.bookmark_delete_confirm_action)).performClick()
        composeRule.waitForIdle()
        assertEquals(1, list.size)
        assertEquals("b2", list[0].id)
    }
}
