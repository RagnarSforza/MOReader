package com.moreader.plugin.bookmarks

import com.moreader.core.PluginHost
import com.moreader.core.ReaderPlugin
import com.moreader.core.StoragePlugin
import com.moreader.core.StorageQuery
import com.moreader.core.StorageRecord
import com.moreader.core.TextActionOutcome
import com.moreader.core.TextSelectionContext
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultBookmarksPluginTest {

    private class InMemoryStorage : ReaderPlugin, StoragePlugin {
        override val id = "storage.mem"
        override val name = "Mem"
        override val version = "1.0"
        override val driverId = "mem"
        private val data = linkedMapOf<Pair<String, String>, StorageRecord>()

        override fun onLoad(context: com.moreader.core.PluginContext) {
            context.registerStorage(this)
        }

        override suspend fun write(record: StorageRecord) {
            data[record.collection to record.id] = record
        }

        override suspend fun read(collection: String, id: String): StorageRecord? =
            data[collection to id]

        override suspend fun search(query: StorageQuery): List<StorageRecord> =
            data.values.filter { rec ->
                rec.collection == query.collection &&
                    query.equalsFilters.all { (k, v) -> rec.fields[k] == v }
            }

        override suspend fun delete(collection: String, id: String): Boolean =
            data.remove(collection to id) != null
    }

    @Test
    fun textActionCreatesBookmarkAndSupportsFullCrud() = runTest {
        val host = PluginHost()
        val storage = InMemoryStorage()
        val plugin = DefaultBookmarksPlugin()
        host.loadPlugin(storage)
        host.loadPlugin(plugin)

        assertTrue(host.getTextActionPlugins().any { it.actionId == DefaultBookmarksPlugin.ACTION_ID })
        assertEquals(plugin, host.getActiveBookmarkPlugin())

        val sel1 = TextSelectionContext(
            bookId = "book-1",
            bookTitle = "Dune",
            chapterIndex = 2,
            pageIndex = 4,
            totalPagesInChapter = 10,
            selectedText = "Fear is the mind-killer",
            startOffset = 320,
            endOffset = 343
        )
        val sel2 = TextSelectionContext(
            bookId = "book-1",
            bookTitle = "Dune",
            chapterIndex = 0,
            pageIndex = 1,
            totalPagesInChapter = 5,
            selectedText = "Arrakis",
            startOffset = 40,
            endOffset = 47
        )

        val out1 = plugin.execute(sel1) as TextActionOutcome.BookmarkSaved
        val out2 = plugin.execute(sel2) as TextActionOutcome.BookmarkSaved

        // Ordered by chapterIndex, then startOffset
        val list = plugin.getBookmarksForBook("book-1")
        assertEquals(2, list.size)
        assertEquals(out2.bookmark.id, list[0].id)
        assertEquals(out1.bookmark.id, list[1].id)

        val ch2 = plugin.getBookmarksForChapter("book-1", 2)
        assertEquals(1, ch2.size)
        assertEquals("Fear is the mind-killer", ch2[0].text)

        // Update note
        val withNote = plugin.updateBookmarkNote(out1.bookmark.id, "Classic quote")
        assertEquals("Classic quote", withNote?.note)
        val clearedNote = plugin.updateBookmarkNote(out1.bookmark.id, "   ")
        assertNull(clearedNote?.note)

        // Delete
        assertTrue(plugin.deleteBookmark(out1.bookmark.id))
        assertEquals(1, plugin.getBookmarksForBook("book-1").size)
    }
}
