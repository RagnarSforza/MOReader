package com.moreader.plugin.textaction.translate

import com.moreader.core.PluginContext
import com.moreader.core.PluginHost
import com.moreader.core.ReaderErrorCode
import com.moreader.core.ReaderException
import com.moreader.core.ReaderPlugin
import com.moreader.core.TextActionOutcome
import com.moreader.core.TextSelectionContext
import com.moreader.core.TranslationResult
import com.moreader.core.TranslatorLanguage
import com.moreader.core.TranslatorPlugin
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class TranslateTextActionPluginTest {

    private class FakeTranslator(
        override val engineId: String,
        override val engineName: String
    ) : ReaderPlugin, TranslatorPlugin {
        override val id: String = "plugin.translator.$engineId"
        override val name: String = engineName
        override val version: String = "1.0"
        override val supportedLanguages: List<TranslatorLanguage> = listOf(
            TranslatorLanguage("en", "English"),
            TranslatorLanguage("uk", "Ukrainian"),
            TranslatorLanguage("ru", "Russian")
        )

        override fun onLoad(context: PluginContext) {
            context.registerTranslator(this)
        }

        override suspend fun translate(text: String, sourceLang: String, targetLang: String): TranslationResult =
            TranslationResult(
                originalText = text,
                translatedText = "[$engineId:$sourceLang->$targetLang] $text",
                detectedSourceLang = "en",
                sourceLang = sourceLang,
                targetLang = targetLang,
                engineName = engineName
            )
    }

    @Test
    fun routesTranslationToSelectedEngineWithConfiguredLanguages() = runTest {
        val host = PluginHost()
        val translateAction = TranslateTextActionPlugin()
        host.loadPlugin(translateAction)

        val selection = TextSelectionContext(
            bookId = "b1",
            bookTitle = "Book",
            chapterIndex = 0,
            pageIndex = 0,
            totalPagesInChapter = 1,
            selectedText = "Hello",
            startOffset = 0,
            endOffset = 5
        )

        // Without translator registered -> TRANSLATOR_UNAVAILABLE
        try {
            translateAction.execute(selection)
            fail("Expected TRANSLATOR_UNAVAILABLE")
        } catch (e: ReaderException) {
            assertEquals(ReaderErrorCode.TRANSLATOR_UNAVAILABLE, e.code)
        }

        host.loadPlugin(FakeTranslator("google", "Google"))
        host.loadPlugin(FakeTranslator("deepl", "DeepL"))

        val outcome = translateAction.execute(
            selection = selection,
            settings = mapOf(
                TranslateTextActionPlugin.KEY_TRANSLATOR_ENGINE to "deepl",
                TranslateTextActionPlugin.KEY_SOURCE_LANG to "en",
                TranslateTextActionPlugin.KEY_TARGET_LANG to "uk"
            )
        ) as TextActionOutcome.TranslationReady

        assertEquals("[deepl:en->uk] Hello", outcome.result.translatedText)
        assertEquals("DeepL", outcome.result.engineName)
    }
}
