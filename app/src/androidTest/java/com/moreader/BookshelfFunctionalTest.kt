package com.moreader

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
                hasStorageAccess = true,
                statusMessage = null,
                tokens = darkTokens,
                host = host,
                registry = registry,
                currentRoute = AppRoute.Bookshelf,
                onBookClick = {},
                onSyncClick = {},
                onRequestStorageAccess = {},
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
                hasStorageAccess = true,
                statusMessage = null,
                tokens = darkTokens,
                host = host,
                registry = registry,
                currentRoute = AppRoute.Bookshelf,
                onBookClick = {},
                onSyncClick = {},
                onRequestStorageAccess = {},
                onDismissStatus = {},
                onNavigate = {}
            )
        }

        // Open Author filter dropdown and select Author Beta from the popup menu
        val authorLabel = res.getString(R.string.shelf_filter_author)
        composeRule.onNodeWithText("$authorLabel ▾").performClick()
        composeRule.onNode(hasText("Author Beta") and hasAnyAncestor(isPopup())).performClick()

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
        var navigatedRoute: AppRoute? = null

        composeRule.setContent {
            BookshelfScreen(
                books = sampleBooks(),
                viewMode = LibraryViewMode.GRID,
                gridColumns = 2,
                defaultSort = LibrarySortBy.DATE_ADDED,
                notifications = NotificationSettings(),
                isSyncing = false,
                hasStorageAccess = true,
                statusMessage = null,
                tokens = darkTokens,
                host = host,
                registry = registry,
                currentRoute = AppRoute.Bookshelf,
                onBookClick = {},
                onSyncClick = { syncClicked = true },
                onRequestStorageAccess = {},
                onDismissStatus = {},
                onNavigate = { navigatedRoute = it }
            )
        }

        // Open overflow menu and verify dynamic plugin entry + sync
        composeRule.onNodeWithText("⋮").performClick()
        composeRule.onNodeWithText(res.getString(R.string.menu_opds)).assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.shelf_sync)).performClick()
        assertTrue(syncClicked)

        // Open overflow menu again and navigate to dynamic plugin route
        composeRule.onNodeWithText("⋮").performClick()
        composeRule.onNodeWithText(res.getString(R.string.menu_opds)).performClick()
        assertEquals(AppRoute.Plugin("dummy_opds"), navigatedRoute)
    }

    @Test
    fun notificationSettingsHideAllSuppressesBannersAndBookClickWorksInGrid() {
        val host = PluginHost()
        val registry = PluginScreenRegistry()
        val res = composeRule.activity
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
                hasStorageAccess = false,
                statusMessage = "Sync status banner",
                tokens = darkTokens,
                host = host,
                registry = registry,
                currentRoute = AppRoute.Bookshelf,
                onBookClick = { clickedBook = it },
                onSyncClick = {},
                onRequestStorageAccess = {},
                onDismissStatus = {},
                onNavigate = {}
            )
        }

        // When hideAll = true, neither permission banner nor status banner is displayed
        assertEquals(0, composeRule.onAllNodesWithText(res.getString(R.string.shelf_grant_storage)).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("Sync status banner").fetchSemanticsNodes().size)

        // Re-enable notifications -> banners appear
        notifState = NotificationSettings(hideAll = false, showPermissionPrompts = true)
        composeRule.waitForIdle()
        composeRule.onNodeWithText(res.getString(R.string.shelf_grant_storage)).assertIsDisplayed()
        composeRule.onNodeWithText("Sync status banner").assertIsDisplayed()

        // Tapping a book in 4-column grid fires onBookClick
        composeRule.onNodeWithText("Standalone Mystery").performClick()
        assertEquals("solo", clickedBook?.id)
    }
}
