package com.moreader

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.moreader.core.LibrarySortBy
import com.moreader.core.LibraryViewMode
import com.moreader.core.NavigablePlugin
import com.moreader.core.NotificationSettings
import com.moreader.core.PluginContext
import com.moreader.core.PluginHost
import com.moreader.core.ReaderPlugin
import com.moreader.plugin.theme.defaultdark.DefaultDarkThemePlugin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BookshelfFunctionalTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val darkTokens = DefaultDarkThemePlugin().getTokens()

    private class DummyNavPlugin : ReaderPlugin, NavigablePlugin {
        override val id: String = "plugin.dummy.nav"
        override val name: String = "Dummy Catalog"
        override val version: String = "1.0"
        override val routeId: String = "dummy_opds"
        override val menuTitleKey: String = "menu_opds"
        override fun onLoad(context: PluginContext) = Unit
    }

    private fun sampleBooks(): List<LibraryBook> = listOf(
        LibraryBook(
            id = "s1",
            fileUri = "/books/c1.fb2",
            fileName = "c1.fb2",
            title = "Chronicles Part 1",
            authors = listOf("Author Alpha"),
            series = "Chronicles",
            seriesIndex = "1",
            genres = listOf("Fantasy"),
            publishedDate = "2020-01-01",
            addedAt = 1_000L
        ),
        LibraryBook(
            id = "s2",
            fileUri = "/books/c2.fb2",
            fileName = "c2.fb2",
            title = "Chronicles Part 2",
            authors = listOf("Author Alpha"),
            series = "Chronicles",
            seriesIndex = "2",
            genres = listOf("Fantasy"),
            publishedDate = "2021-01-01",
            addedAt = 5_000L // newest in series, simulating retried download finishing last
        ),
        LibraryBook(
            id = "s3",
            fileUri = "/books/c3.fb2",
            fileName = "c3.fb2",
            title = "Chronicles Part 3",
            authors = listOf("Author Alpha"),
            series = "Chronicles",
            seriesIndex = "3",
            genres = listOf("Fantasy"),
            publishedDate = "2022-01-01",
            addedAt = 3_000L
        ),
        LibraryBook(
            id = "solo",
            fileUri = "/books/solo.fb2",
            fileName = "solo.fb2",
            title = "Standalone Mystery",
            authors = listOf("Author Beta"),
            series = null,
            seriesIndex = null,
            genres = listOf("Detective"),
            publishedDate = "2023-05-01",
            addedAt = 2_000L // newer than Part 1 individually, but older than series max (5000)
        )
    )

    @Test
    fun dateAddedSortKeepsSeriesTogetherInIndexOrder() {
        val host = PluginHost()
        val registry = PluginScreenRegistry()

        composeRule.setContent {
            BookshelfScreen(
                books = sampleBooks(),
                viewMode = LibraryViewMode.LIST,
                gridColumns = 3,
                defaultSort = LibrarySortBy.DATE_ADDED,
                notifications = NotificationSettings(),
                isSyncing = false,
                statusMessage = null,
                tokens = darkTokens,
                host = host,
                registry = registry,
                currentRoute = AppRoute.Bookshelf,
                onBookClick = {},
                onSyncClick = {},
                onDismissStatus = {},
                onNavigate = {}
            )
        }

        val y1 = composeRule.onNodeWithText("Chronicles Part 1").getUnclippedBoundsInRoot().top
        val y2 = composeRule.onNodeWithText("Chronicles Part 2").getUnclippedBoundsInRoot().top
        val y3 = composeRule.onNodeWithText("Chronicles Part 3").getUnclippedBoundsInRoot().top
        val ySolo = composeRule.onNodeWithText("Standalone Mystery").getUnclippedBoundsInRoot().top

        assertTrue("Expected Part 1 above Part 2 ($y1 < $y2)", y1 < y2)
        assertTrue("Expected Part 2 above Part 3 ($y2 < $y3)", y2 < y3)
        assertTrue("Expected series above older standalone ($y3 < $ySolo)", y3 < ySolo)
    }

    @Test
    fun filtersByAuthorAndGenreAndResets() {
        val host = PluginHost()
        val registry = PluginScreenRegistry()
        val res = composeRule.activity

        composeRule.setContent {
            BookshelfScreen(
                books = sampleBooks(),
                viewMode = LibraryViewMode.LIST,
                gridColumns = 3,
                defaultSort = LibrarySortBy.DATE_ADDED,
                notifications = NotificationSettings(),
                isSyncing = false,
                statusMessage = null,
                tokens = darkTokens,
                host = host,
                registry = registry,
                currentRoute = AppRoute.Bookshelf,
                onBookClick = {},
                onSyncClick = {},
                onDismissStatus = {},
                onNavigate = {}
            )
        }

        // Open Author filter dropdown and select Beta Author (surname-first) from the popup menu
        val authorLabel = res.getString(R.string.shelf_filter_author)
        composeRule.onNodeWithText("$authorLabel ▾").performClick()
        composeRule.onNode(hasText("Beta Author") and hasAnyAncestor(isPopup())).performClick()

        composeRule.onNodeWithText("Standalone Mystery").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithText("Chronicles Part 1").fetchSemanticsNodes().size)

        // Tap Reset to restore all books
        composeRule.onNodeWithText(res.getString(R.string.shelf_filter_clear)).performClick()
        composeRule.onNodeWithText("Chronicles Part 1").assertIsDisplayed()
        composeRule.onNodeWithText("Standalone Mystery").assertIsDisplayed()
    }

    @Test
    fun topBarMenuShowsDynamicPluginsAndTriggersSync() {
        val host = PluginHost().apply { loadPlugin(DummyNavPlugin()) }
        val registry = PluginScreenRegistry().apply {
            register(routeId = "dummy_opds", menuTitleKey = "menu_opds", titleResId = R.string.menu_opds) {}
        }
        val res = composeRule.activity
        var syncClicked = false
        var addBooksClicked = false
        var navigatedRoute: AppRoute? = null

        composeRule.setContent {
            BookshelfScreen(
                books = sampleBooks(),
                viewMode = LibraryViewMode.GRID,
                gridColumns = 2,
                defaultSort = LibrarySortBy.DATE_ADDED,
                notifications = NotificationSettings(),
                isSyncing = false,
                statusMessage = null,
                tokens = darkTokens,
                host = host,
                registry = registry,
                currentRoute = AppRoute.Bookshelf,
                onBookClick = {},
                onAddBooksClick = { addBooksClicked = true },
                onSyncClick = { syncClicked = true },
                onDismissStatus = {},
                onNavigate = { navigatedRoute = it }
            )
        }

        // Open overflow menu and verify dynamic plugin entry + Add books + Sync
        composeRule.onNodeWithText("⋮").performClick()
        composeRule.onNodeWithText(res.getString(R.string.menu_opds)).assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.shelf_add_books)).performClick()
        assertTrue(addBooksClicked)

        composeRule.onNodeWithText("⋮").performClick()
        composeRule.onNodeWithText(res.getString(R.string.shelf_sync)).performClick()
        assertTrue(syncClicked)

        // Open overflow menu again and navigate to dynamic plugin route
        composeRule.onNodeWithText("⋮").performClick()
        composeRule.onNodeWithText(res.getString(R.string.menu_opds)).performClick()
        assertEquals(AppRoute.Plugin("dummy_opds"), navigatedRoute)
    }

    @Test
    fun notificationSettingsHideAllSuppressesStatusBannerAndBookClickWorksInGrid() {
        val host = PluginHost()
        val registry = PluginScreenRegistry()
        var notifState by mutableStateOf(NotificationSettings(hideAll = true))
        var clickedBook: LibraryBook? = null

        composeRule.setContent {
            BookshelfScreen(
                books = sampleBooks(),
                viewMode = LibraryViewMode.GRID,
                gridColumns = 4,
                defaultSort = LibrarySortBy.DATE_ADDED,
                notifications = notifState,
                isSyncing = false,
                statusMessage = "Sync status banner",
                tokens = darkTokens,
                host = host,
                registry = registry,
                currentRoute = AppRoute.Bookshelf,
                onBookClick = { clickedBook = it },
                onSyncClick = {},
                onDismissStatus = {},
                onNavigate = {}
            )
        }

        // When hideAll = true, status banner is suppressed
        assertEquals(0, composeRule.onAllNodesWithText("Sync status banner").fetchSemanticsNodes().size)

        // Re-enable notifications -> status banner appears
        notifState = NotificationSettings(hideAll = false)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Sync status banner").assertIsDisplayed()

        // Tapping a book in 4-column grid fires onBookClick
        composeRule.onNodeWithText("Standalone Mystery").performClick()
        assertEquals("solo", clickedBook?.id)
    }

    @Test
    fun changingSortResetsScrollToTopOfLibrary() {
        val host = PluginHost()
        val registry = PluginScreenRegistry()
        val res = composeRule.activity

        // 25 books: newest has title "Zzz Book 25" (shown first by DATE_ADDED),
        // oldest has title "Aaa Book 01" (shown first by TITLE)
        val manyBooks = (1..25).map { idx ->
            val prefix = if (idx == 1) "Aaa" else if (idx == 25) "Zzz" else "Mid"
            val num = idx.toString().padStart(2, '0')
            LibraryBook(
                id = "b$num",
                fileUri = "/books/b$num.fb2",
                fileName = "b$num.fb2",
                title = "$prefix Book $num",
                authors = listOf("Author $num"),
                addedAt = idx * 1_000L
            )
        }

        composeRule.setContent {
            BookshelfScreen(
                books = manyBooks,
                viewMode = LibraryViewMode.LIST,
                gridColumns = 3,
                defaultSort = LibrarySortBy.DATE_ADDED,
                notifications = NotificationSettings(),
                isSyncing = false,
                statusMessage = null,
                tokens = darkTokens,
                host = host,
                registry = registry,
                currentRoute = AppRoute.Bookshelf,
                onBookClick = {},
                onSyncClick = {},
                onDismissStatus = {},
                onNavigate = {}
            )
        }

        // Initially newest ("Zzz Book 25") is visible at the top; "Aaa Book 01" is offscreen at the bottom
        composeRule.onNodeWithText("Zzz Book 25").assertIsDisplayed()

        // Switch sort to Title -> scroll must jump to the start so "Aaa Book 01" is displayed
        val sortLabel = res.getString(R.string.shelf_sort_label)
        val dateLabel = res.getString(R.string.settings_sort_date)
        val titleLabel = res.getString(R.string.settings_sort_title)
        composeRule.onNodeWithText("$sortLabel: $dateLabel ▾").performClick()
        composeRule.onNode(hasText(titleLabel) and hasAnyAncestor(isPopup())).performClick()

        composeRule.onNodeWithText("Aaa Book 01").assertIsDisplayed()
    }

    @Test
    fun longPressOpensBookMenuWithExactOrderDetailsShareReadAndDelete() {
        val host = PluginHost()
        val registry = PluginScreenRegistry()
        val res = composeRule.activity
        var openedBook: LibraryBook? = null
        var sharedBook: LibraryBook? = null
        var deletedBook: LibraryBook? = null

        composeRule.setContent {
            BookshelfScreen(
                books = sampleBooks(),
                viewMode = LibraryViewMode.GRID,
                gridColumns = 2,
                defaultSort = LibrarySortBy.DATE_ADDED,
                notifications = NotificationSettings(),
                isSyncing = false,
                statusMessage = null,
                tokens = darkTokens,
                host = host,
                registry = registry,
                currentRoute = AppRoute.Bookshelf,
                onBookClick = { openedBook = it },
                onBookShare = { sharedBook = it },
                onBookDelete = { deletedBook = it },
                onSyncClick = {},
                onDismissStatus = {},
                onNavigate = {}
            )
        }

        // Long-press on book card -> verify exact menu order: Read, Book info, Leave a review (disabled), Share, Delete
        composeRule.onNodeWithText("Chronicles Part 1").performTouchInput { longClick() }
        val readNode = composeRule.onNodeWithText(res.getString(R.string.action_read)).assertIsDisplayed()
        val infoNode = composeRule.onNodeWithText(res.getString(R.string.shelf_book_details)).assertIsDisplayed()
        val reviewNode = composeRule.onNodeWithText(res.getString(R.string.shelf_book_review)).assertIsDisplayed().assertIsNotEnabled()
        val shareNode = composeRule.onNodeWithText(res.getString(R.string.action_share)).assertIsDisplayed()
        val deleteNode = composeRule.onNodeWithText(res.getString(R.string.action_delete)).assertIsDisplayed()

        val yRead = readNode.getUnclippedBoundsInRoot().top
        val yInfo = infoNode.getUnclippedBoundsInRoot().top
        val yReview = reviewNode.getUnclippedBoundsInRoot().top
        val yShare = shareNode.getUnclippedBoundsInRoot().top
        val yDelete = deleteNode.getUnclippedBoundsInRoot().top
        assertTrue("Menu order must be Read < Info < Review < Share < Delete",
            yRead < yInfo && yInfo < yReview && yReview < yShare && yShare < yDelete
        )
        assertEquals(null, openedBook)

        // Tap Read directly from menu -> opens book
        readNode.performClick()
        assertEquals("s1", openedBook?.id)

        // Long-press -> Share -> calls onBookShare
        composeRule.onNodeWithText("Chronicles Part 2").performTouchInput { longClick() }
        composeRule.onNodeWithText(res.getString(R.string.action_share)).performClick()
        assertEquals("s2", sharedBook?.id)

        // Long-press -> Book info -> shows metadata
        composeRule.onNodeWithText("Chronicles Part 1").performTouchInput { longClick() }
        composeRule.onNodeWithText(res.getString(R.string.shelf_book_details)).performClick()
        composeRule.onNodeWithText(res.getString(R.string.shelf_book_file)).assertIsDisplayed()
        composeRule.onNodeWithText("c1.fb2").assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.action_close)).performClick()

        // Long-press -> Delete -> confirm -> calls onBookDelete
        composeRule.onNodeWithText("Standalone Mystery").performTouchInput { longClick() }
        composeRule.onNodeWithText(res.getString(R.string.action_delete)).performClick()
        composeRule.onNodeWithText(res.getString(R.string.shelf_delete_confirm_title)).assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.action_delete)).performClick()
        assertEquals("solo", deletedBook?.id)
    }

    @Test
    fun readMenuItemFollowsLibraryAndReadingProgressRespectsToggle() {
        val host = PluginHost()
        val registry = PluginScreenRegistry()
        val res = composeRule.activity
        var showProgressState by mutableStateOf(true)
        var openedActiveBook = false

        val progressMap = mapOf(
            "s1" to ReadingProgress(
                bookId = "s1",
                fileUri = "/books/c1.fb2",
                chapterIndex = 1,
                pageIndex = 4,
                totalPagesInChapter = 10,
                progressPercent = 42,
                updatedAt = 9_999L
            )
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalActiveBookAction provides { openedActiveBook = true }) {
                BookshelfScreen(
                    books = sampleBooks(),
                    viewMode = LibraryViewMode.LIST,
                    gridColumns = 2,
                    defaultSort = LibrarySortBy.DATE_ADDED,
                    notifications = NotificationSettings(),
                    isSyncing = false,
                    statusMessage = null,
                    tokens = darkTokens,
                    host = host,
                    registry = registry,
                    currentRoute = AppRoute.Bookshelf,
                    showProgress = showProgressState,
                    readingProgress = progressMap,
                    onBookClick = {},
                    onSyncClick = {},
                    onDismissStatus = {},
                    onNavigate = {}
                )
            }
        }

        // Progress 42% is displayed on the book card and in BookDetailsDialog when showProgress = true
        composeRule.onNodeWithText("42%").assertIsDisplayed()
        composeRule.onNodeWithText("Chronicles Part 1").performTouchInput { longClick() }
        composeRule.onNodeWithText(res.getString(R.string.shelf_book_details)).performClick()
        composeRule.onNodeWithText(res.getString(R.string.shelf_book_progress)).assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.action_close)).performClick()

        // Disabling showProgress hides percentage from bookshelf
        showProgressState = false
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithText("42%").fetchSemanticsNodes().size)

        // Overflow menu has Read right after Library and invokes active book callback
        composeRule.onNodeWithText("⋮").performClick()
        val yLib = composeRule.onNodeWithText(res.getString(R.string.menu_bookshelf)).getUnclippedBoundsInRoot().top
        val readItem = composeRule.onNodeWithText(res.getString(R.string.action_read)).assertIsDisplayed()
        val yRead = readItem.getUnclippedBoundsInRoot().top
        val ySettings = composeRule.onNodeWithText(res.getString(R.string.settings_title)).getUnclippedBoundsInRoot().top
        assertTrue("Expected Read between Library and Settings", yLib < yRead && yRead < ySettings)

        readItem.performClick()
        assertTrue(openedActiveBook)
    }

    @Test
    fun authorFilterDeduplicatesMiddleNamesAndTyposAndMatchesAllVariants() {
        val res = composeRule.activity
        val host = PluginHost()
        val registry = PluginScreenRegistry()
        val booksWithAuthorDuplicates = listOf(
            LibraryBook("u1", "/u1.epub", "u1.epub", "Earthsea 1", listOf("Ursula Le Guin"), addedAt = 1L),
            LibraryBook("u2", "/u2.epub", "u2.epub", "Earthsea 2", listOf("Ursula Kroeber Le Guin"), addedAt = 2L),
            LibraryBook("u3", "/u3.epub", "u3.epub", "Earthsea 3", listOf("Ursula Kroeber Le Giun"), addedAt = 3L),
            LibraryBook("r1", "/r1.epub", "r1.epub", "Amber 1", listOf("Roger Joseph Zelazny"), addedAt = 4L),
            LibraryBook("r2", "/r2.epub", "r2.epub", "Amber 2", listOf("Roger Zelazny"), addedAt = 5L)
        )

        composeRule.setContent {
            BookshelfScreen(
                books = booksWithAuthorDuplicates,
                viewMode = LibraryViewMode.LIST,
                gridColumns = 2,
                defaultSort = LibrarySortBy.DATE_ADDED,
                notifications = NotificationSettings(),
                isSyncing = false,
                statusMessage = null,
                tokens = darkTokens,
                host = host,
                registry = registry,
                currentRoute = AppRoute.Bookshelf,
                onBookClick = {},
                onSyncClick = {},
                onDismissStatus = {},
                onNavigate = {}
            )
        }

        // Open Author filter dropdown -> only canonical surname-first names appear in popup
        composeRule.onNodeWithText(res.getString(R.string.shelf_filter_author), substring = true).performClick()
        val inPopup = hasAnyAncestor(isPopup())
        composeRule.onNode(hasText("Le Guin Ursula") and inPopup).assertIsDisplayed()
        composeRule.onNode(hasText("Zelazny Roger") and inPopup).assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodes(hasText("Ursula Kroeber Le Giun") and inPopup).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodes(hasText("Roger Joseph Zelazny") and inPopup).fetchSemanticsNodes().size)

        // Selecting Le Guin Ursula matches all 3 books (including middle-name and typo variants) and hides Roger's
        composeRule.onNode(hasText("Le Guin Ursula") and inPopup).performClick()
        composeRule.onNodeWithText("Earthsea 1").assertIsDisplayed()
        composeRule.onNodeWithText("Earthsea 2").assertIsDisplayed()
        composeRule.onNodeWithText("Earthsea 3").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithText("Amber 1").fetchSemanticsNodes().size)
    }

    @Test
    fun openingBookTouchesDateAndMovesItFirstInDateSort() {
        val host = PluginHost()
        val registry = PluginScreenRegistry()
        var booksState by mutableStateOf(
            listOf(
                LibraryBook("old", "/old.fb2", "old.fb2", "Older Book", listOf("Author One"), addedAt = 1_000L),
                LibraryBook("new", "/new.fb2", "new.fb2", "Newer Book", listOf("Author Two"), addedAt = 5_000L)
            )
        )

        composeRule.setContent {
            BookshelfScreen(
                books = booksState,
                viewMode = LibraryViewMode.LIST,
                gridColumns = 3,
                defaultSort = LibrarySortBy.DATE_ADDED,
                notifications = NotificationSettings(),
                isSyncing = false,
                statusMessage = null,
                tokens = darkTokens,
                host = host,
                registry = registry,
                currentRoute = AppRoute.Bookshelf,
                onBookClick = { clicked ->
                    booksState = booksState.map {
                        if (it.id == clicked.id) it.copy(addedAt = 10_000L) else it
                    }
                },
                onSyncClick = {},
                onDismissStatus = {},
                onNavigate = {}
            )
        }

        val yNewBefore = composeRule.onNodeWithText("Newer Book").fetchSemanticsNode().boundsInRoot.top
        val yOldBefore = composeRule.onNodeWithText("Older Book").fetchSemanticsNode().boundsInRoot.top
        assertTrue("Newer Book should be above Older Book initially", yNewBefore < yOldBefore)

        composeRule.onNodeWithText("Older Book").performClick()
        composeRule.waitForIdle()

        val yOldAfter = composeRule.onNodeWithText("Older Book").fetchSemanticsNode().boundsInRoot.top
        val yNewAfter = composeRule.onNodeWithText("Newer Book").fetchSemanticsNode().boundsInRoot.top
        assertTrue("Opened Older Book should move above Newer Book", yOldAfter < yNewAfter)
    }
}
