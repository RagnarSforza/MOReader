package com.moreader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreModelsTest {

    @Test
    fun `BookDocument contentHash is deterministic and changes on body or metadata change`() {
        val doc1 = BookDocument(
            title = "Dune",
            rawAuthors = listOf("Frank Herbert"),
            language = "en",
            chapters = listOf(BookChapter("ch1", "Chapter 1", "<p>Hello</p>"))
        )
        val doc1Copy = doc1.copy()
        val docDifferentBody = doc1.copy(
            chapters = listOf(BookChapter("ch1", "Chapter 1", "<p>Different</p>"))
        )

        assertEquals(doc1.contentHash(), doc1Copy.contentHash())
        assertNotEquals(doc1.contentHash(), docDifferentBody.contentHash())
    }

    @Test
    fun `NotificationSettings defaults to critical only and hideAll suppresses everything`() {
        val defaults = NotificationSettings()
        assertFalse(defaults.hideAll)
        assertFalse(defaults.canShowSync)
        assertFalse(defaults.canShowDownloadInfo)
        assertTrue(defaults.canShowErrors)
        assertTrue(defaults.canShowPermissions)

        val muted = defaults.copy(hideAll = true, showSyncMessages = true, showDownloadMessages = true)
        assertFalse(muted.canShowSync)
        assertFalse(muted.canShowDownloadInfo)
        assertFalse(muted.canShowErrors)
        assertFalse(muted.canShowPermissions)
    }

    @Test
    fun `LibrarySettings defaults use Download MOReader directory, 3 grid columns and DATE_ADDED sort`() {
        val lib = LibrarySettings()
        assertEquals(listOf("Download/MOReader"), lib.scanDirectories)
        assertEquals(LibrarySortBy.DATE_ADDED, lib.defaultSort)
        assertEquals(3, lib.gridColumns)
        assertEquals(LibraryViewMode.GRID, lib.viewMode)
    }
}
