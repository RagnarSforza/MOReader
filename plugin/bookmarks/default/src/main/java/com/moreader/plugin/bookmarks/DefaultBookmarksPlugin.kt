package com.moreader.plugin.bookmarks

import com.moreader.core.BookmarkPlugin
import com.moreader.core.BookmarkRecord
import com.moreader.core.PluginContext
import com.moreader.core.ReaderPlugin
import com.moreader.core.StoragePlugin
import com.moreader.core.StorageQuery
import com.moreader.core.StorageRecord
import com.moreader.core.TextActionOutcome
import com.moreader.core.TextActionPlugin
import com.moreader.core.TextSelectionContext
import java.util.UUID

class DefaultBookmarksPlugin : ReaderPlugin, BookmarkPlugin, TextActionPlugin {

    override val id: String = PLUGIN_ID
    override val name: String = "Bookmarks"
    override val version: String = "1.0.0"

    override val actionId: String = ACTION_ID
    override val labelKey: String = "text_action_bookmark"
    override val iconKey: String = "bookmark"
    override val order: Int = 10

    private var pluginContext: PluginContext? = null

    override fun onLoad(context: PluginContext) {
        pluginContext = context
        context.registerBookmarkPlugin(this)
        context.registerTextAction(this)
    }

    override fun onUnload() {
        pluginContext = null
    }

    private fun requireStorage(): StoragePlugin =
        pluginContext?.getActiveStorage()
            ?: error("No active StoragePlugin registered for Bookmarks")

    override suspend fun execute(
        selection: TextSelectionContext,
        settings: Map<String, String>
    ): TextActionOutcome {
        val text = selection.selectedText.trim()
        if (text.isBlank()) return TextActionOutcome.Done
        val saved = addBookmark(
            BookmarkRecord(
                id = UUID.randomUUID().toString(),
                bookId = selection.bookId,
                bookTitle = selection.bookTitle,
                chapterIndex = selection.chapterIndex.coerceAtLeast(0),
                pageIndex = selection.pageIndex.coerceAtLeast(0),
                startOffset = minOf(selection.startOffset, selection.endOffset).coerceAtLeast(0),
                endOffset = maxOf(selection.startOffset, selection.endOffset).coerceAtLeast(0),
                text = text,
                note = null,
                createdAt = System.currentTimeMillis()
            )
        )
        return TextActionOutcome.BookmarkSaved(saved)
    }

    override suspend fun addBookmark(record: BookmarkRecord): BookmarkRecord {
        val storage = requireStorage()
        val id = record.id.ifBlank { UUID.randomUUID().toString() }
        val normalized = record.copy(
            id = id,
            chapterIndex = record.chapterIndex.coerceAtLeast(0),
            pageIndex = record.pageIndex.coerceAtLeast(0),
            startOffset = minOf(record.startOffset, record.endOffset).coerceAtLeast(0),
            endOffset = maxOf(record.startOffset, record.endOffset).coerceAtLeast(0),
            text = record.text.trim(),
            note = record.note?.trim()?.ifBlank { null }
        )
        storage.write(normalized.toStorageRecord())
        return normalized
    }

    override suspend fun updateBookmarkNote(id: String, note: String?): BookmarkRecord? {
        val storage = requireStorage()
        val existing = storage.read(COLLECTION, id)?.toBookmarkRecord() ?: return null
        val updated = existing.copy(note = note?.trim()?.ifBlank { null })
        storage.write(updated.toStorageRecord())
        return updated
    }

    override suspend fun deleteBookmark(id: String): Boolean {
        val storage = requireStorage()
        return storage.delete(COLLECTION, id)
    }

    override suspend fun getBookmarksForBook(bookId: String): List<BookmarkRecord> {
        val storage = requireStorage()
        return storage.search(
            StorageQuery(
                collection = COLLECTION,
                equalsFilters = mapOf(FIELD_BOOK_ID to bookId),
                orderByUpdatedDesc = false
            )
        )
            .mapNotNull { it.toBookmarkRecord() }
            .sortedWith(compareBy<BookmarkRecord>({ it.chapterIndex }, { it.startOffset }, { it.createdAt }))
    }

    override suspend fun getBookmarksForChapter(bookId: String, chapterIndex: Int): List<BookmarkRecord> {
        val storage = requireStorage()
        return storage.search(
            StorageQuery(
                collection = COLLECTION,
                equalsFilters = mapOf(
                    FIELD_BOOK_ID to bookId,
                    FIELD_CHAPTER_INDEX to chapterIndex.toString()
                ),
                orderByUpdatedDesc = false
            )
        )
            .mapNotNull { it.toBookmarkRecord() }
            .sortedWith(compareBy<BookmarkRecord>({ it.startOffset }, { it.createdAt }))
    }

    override suspend fun getAllBookmarks(): List<BookmarkRecord> {
        val storage = requireStorage()
        return storage.listAll(COLLECTION)
            .mapNotNull { it.toBookmarkRecord() }
            .sortedByDescending { it.createdAt }
    }

    private fun BookmarkRecord.toStorageRecord(): StorageRecord = StorageRecord(
        collection = COLLECTION,
        id = id,
        fields = buildMap {
            put(FIELD_BOOK_ID, bookId)
            put(FIELD_BOOK_TITLE, bookTitle)
            put(FIELD_CHAPTER_INDEX, chapterIndex.toString())
            put(FIELD_PAGE_INDEX, pageIndex.toString())
            put(FIELD_START_OFFSET, startOffset.toString())
            put(FIELD_END_OFFSET, endOffset.toString())
            put(FIELD_TEXT, text)
            note?.let { put(FIELD_NOTE, it) }
            put(FIELD_CREATED_AT, createdAt.toString())
        },
        payload = text,
        updatedAt = createdAt
    )

    private fun StorageRecord.toBookmarkRecord(): BookmarkRecord? {
        val bookId = fields[FIELD_BOOK_ID].orEmpty()
        val text = fields[FIELD_TEXT]?.ifBlank { null } ?: payload.ifBlank { null } ?: return null
        if (bookId.isBlank()) return null
        return BookmarkRecord(
            id = id,
            bookId = bookId,
            bookTitle = fields[FIELD_BOOK_TITLE].orEmpty(),
            chapterIndex = fields[FIELD_CHAPTER_INDEX]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
            pageIndex = fields[FIELD_PAGE_INDEX]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
            startOffset = fields[FIELD_START_OFFSET]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
            endOffset = fields[FIELD_END_OFFSET]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
            text = text,
            note = fields[FIELD_NOTE]?.ifBlank { null },
            createdAt = fields[FIELD_CREATED_AT]?.toLongOrNull() ?: updatedAt
        )
    }

    companion object {
        const val PLUGIN_ID = "plugin.bookmarks.default"
        const val ACTION_ID = "bookmark"
        const val COLLECTION = "bookmarks"

        private const val FIELD_BOOK_ID = "bookId"
        private const val FIELD_BOOK_TITLE = "bookTitle"
        private const val FIELD_CHAPTER_INDEX = "chapterIndex"
        private const val FIELD_PAGE_INDEX = "pageIndex"
        private const val FIELD_START_OFFSET = "startOffset"
        private const val FIELD_END_OFFSET = "endOffset"
        private const val FIELD_TEXT = "text"
        private const val FIELD_NOTE = "note"
        private const val FIELD_CREATED_AT = "createdAt"
    }
}
