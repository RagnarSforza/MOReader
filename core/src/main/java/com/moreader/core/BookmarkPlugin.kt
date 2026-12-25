package com.moreader.core

data class BookmarkRecord(
    val id: String,
    val bookId: String,
    val bookTitle: String,
    val chapterIndex: Int,
    val pageIndex: Int,
    val startOffset: Int,
    val endOffset: Int,
    val text: String,
    val note: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

interface BookmarkPlugin {
    suspend fun addBookmark(record: BookmarkRecord): BookmarkRecord
    suspend fun updateBookmarkNote(id: String, note: String?): BookmarkRecord?
    suspend fun deleteBookmark(id: String): Boolean
    suspend fun getBookmarksForBook(bookId: String): List<BookmarkRecord>
    suspend fun getBookmarksForChapter(bookId: String, chapterIndex: Int): List<BookmarkRecord>
    suspend fun getAllBookmarks(): List<BookmarkRecord>
}
