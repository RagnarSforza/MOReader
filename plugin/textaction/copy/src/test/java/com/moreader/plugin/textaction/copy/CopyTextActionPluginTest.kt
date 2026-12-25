package com.moreader.plugin.textaction.copy

import com.moreader.core.PluginHost
import com.moreader.core.TextActionOutcome
import com.moreader.core.TextSelectionContext
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class CopyTextActionPluginTest {

    @Test
    fun returnsTrimmedSelectedTextForClipboard() = runTest {
        val host = PluginHost()
        val plugin = CopyTextActionPlugin()
        host.loadPlugin(plugin)

        val out = plugin.execute(
            TextSelectionContext(
                bookId = "b1",
                bookTitle = "Book",
                chapterIndex = 0,
                pageIndex = 0,
                totalPagesInChapter = 1,
                selectedText = "  Selected sentence  ",
                startOffset = 10,
                endOffset = 31
            )
        ) as TextActionOutcome.CopyToClipboard

        assertEquals("Selected sentence", out.text)
    }
}
