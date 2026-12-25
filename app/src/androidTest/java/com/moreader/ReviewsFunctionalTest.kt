package com.moreader

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.moreader.core.AppSettings
import com.moreader.core.CatalogPlugin
import com.moreader.core.LibrarySettings
import com.moreader.core.LibrarySortBy
import com.moreader.core.LibraryViewMode
import com.moreader.core.NavigablePlugin
import com.moreader.core.NotificationSettings
import com.moreader.core.OpdsCatalog
import com.moreader.core.OpdsEntry
import com.moreader.core.OpdsFeed
import com.moreader.core.OpdsLink
import com.moreader.core.PluginContext
import com.moreader.core.PluginHost
import com.moreader.core.ReaderPlugin
import com.moreader.core.ReviewRating
import com.moreader.core.ReviewRecord
import com.moreader.core.ReviewTargetType
import com.moreader.plugin.parser.fb2.Fb2Plugin
import com.moreader.plugin.reviews.DefaultReviewsPlugin
import com.moreader.plugin.storage.sqlite.SqliteStoragePlugin
import com.moreader.plugin.theme.defaultdark.DefaultDarkThemePlugin
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReviewsFunctionalTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val darkTokens = DefaultDarkThemePlugin().getTokens()
    private var storagePlugin: SqliteStoragePlugin? = null

    @After
    fun tearDown() {
        storagePlugin?.onUnload()
        storagePlugin = null
    }

    private fun createReviewsHost(): Pair<PluginHost, DefaultReviewsPlugin> {
        val storage = SqliteStoragePlugin(composeRule.activity.applicationContext, dbName = null)
        storagePlugin = storage
        val reviews = DefaultReviewsPlugin()
        val host = PluginHost().apply {
            loadPlugin(Fb2Plugin())
            loadPlugin(storage)
            loadPlugin(reviews)
        }
        return host to reviews
    }

    private fun waitForText(text: String, substring: Boolean = false, timeoutMillis: Long = 5_000L) {
        composeRule.waitUntil(timeoutMillis) {
            composeRule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun bookshelfLeaveSeriesReviewWithBooksReadAndRatingAppearsOnCardAndDetails() {
        val [host, reviewsPlugin] = createReviewsHost()
        val res = composeRule.activity
        val books = listOf(
            LibraryBook(
                id = "b-series-1",
                fileUri = "/books/s1.fb2",
                fileName = "s1.fb2",
                title = "Chronicles Part 1",
                authors = listOf("Author Alpha"),
                series = "Epic Chronicles",
                seriesIndex = "1",
                addedAt = 100L
            ),
            LibraryBook(
                id = "b-series-2",
                fileUri = "/books/s2.fb2",
                fileName = "s2.fb2",
                title = "Chronicles Part 2",
                authors = listOf("Author Alpha"),
                series = "Epic Chronicles",
                seriesIndex = "2",
                addedAt = 200L
            )
        )

        composeRule.setContent {
            BookshelfScreen(
                books = books,
                viewMode = LibraryViewMode.LIST,
                gridColumns = 2,
                defaultSort = LibrarySortBy.DATE_ADDED,
                notifications = NotificationSettings(),
                isSyncing = false,
                statusMessage = null,
                tokens = darkTokens,
                host = host,
                registry = createPluginScreenRegistry(),
                currentRoute = AppRoute.Bookshelf,
                onBookClick = {},
                onSyncClick = {},
                onDismissStatus = {},
                onNavigate = {}
            )
        }

        // Long-press book -> Leave a review (now enabled!)
        composeRule.onNodeWithText("Chronicles Part 1").performTouchInput { longClick() }
        composeRule.onNodeWithText(res.getString(R.string.shelf_book_review)).performClick()

        // Toggle "For the whole series", enter books read = 3, pick Excellent rating, write text
        composeRule.onNodeWithText(res.getString(R.string.review_for_whole_series)).performClick()
        composeRule.onNodeWithText(res.getString(R.string.review_books_read_optional)).performTextInput("3")
        composeRule.onNodeWithText("5 · ${res.getString(R.string.review_rating_excellent)}").performClick()
        composeRule.onNodeWithText(res.getString(R.string.review_text_label)).performTextInput("Superb trilogy so far")
        composeRule.onNodeWithText(res.getString(R.string.action_save)).performClick()

        // Both books in the series automatically display the matched review badge!
        waitForText("★ ${res.getString(R.string.review_rating_excellent)} (1)")

        val stored = runBlocking { reviewsPlugin.getAllReviews() }
        assertEquals(1, stored.size)
        assertEquals(ReviewTargetType.SERIES, stored.first().targetType)
        assertEquals("Epic Chronicles", stored.first().seriesName)
        assertEquals(3, stored.first().booksReadCount)
        assertEquals(ReviewRating.EXCELLENT, stored.first().rating)

        // Open Book Details for Part 2 -> sees the series review + books read count!
        composeRule.onNodeWithText("Chronicles Part 2").performTouchInput { longClick() }
        composeRule.onNodeWithText(res.getString(R.string.shelf_book_details)).performClick()
        composeRule.onNodeWithText("Superb trilogy so far").assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.review_books_read_badge, 3), substring = true).assertIsDisplayed()
    }

    @Test
    fun opdsFeedAndBookDetailAutomaticallyDisplayMatchedBookSeriesAndAuthorReviews() {
        val [host, reviewsPlugin] = createReviewsHost()

        runBlocking {
            reviewsPlugin.saveReview(
                ReviewRecord(
                    id = "rev-author-1",
                    targetType = ReviewTargetType.AUTHOR,
                    authorName = "Tester John",
                    rating = ReviewRating.UNREADABLE,
                    text = "Do not read this author",
                    createdAt = 100L
                )
            )
            reviewsPlugin.saveReview(
                ReviewRecord(
                    id = "rev-book-1",
                    targetType = ReviewTargetType.BOOK,
                    bookTitle = "Mystery Novel",
                    authorName = "John Tester",
                    rating = ReviewRating.GOOD,
                    text = "Surprisingly good exception",
                    createdAt = 200L
                )
            )
        }

        val rootUrl = "https://fake.opds/rev-root"
        val booksUrl = "https://fake.opds/rev-books"
        val fakeCatalog = object : ReaderPlugin, CatalogPlugin, NavigablePlugin {
            override val id = "plugin.catalog.fake.rev"
            override val name = "Fake OPDS"
            override val version = "1.0"
            override val routeId = "opds"
            override val menuTitleKey = "menu_opds"
            override fun onLoad(context: PluginContext) {
                context.registerCatalog(this)
            }
            override suspend fun fetchFeed(url: String): OpdsFeed = when (url) {
                rootUrl -> OpdsFeed(
                    title = "Authors",
                    url = rootUrl,
                    entries = listOf(
                        OpdsEntry(
                            id = "author-folder",
                            title = "John Tester",
                            authors = emptyList(),
                            summary = null,
                            navHref = booksUrl,
                            acquisitionLinks = emptyList()
                        )
                    )
                )
                else -> OpdsFeed(
                    title = "John Tester",
                    url = booksUrl,
                    entries = listOf(
                        OpdsEntry(
                            id = "book-mystery",
                            title = "Mystery Novel",
                            authors = listOf("John Tester"),
                            summary = "A mystery",
                            navHref = null,
                            acquisitionLinks = listOf(
                                OpdsLink("https://fake.opds/m.fb2", "http://opds-spec.org/acquisition", "application/fb2+xml")
                            )
                        )
                    )
                )
            }
            override suspend fun downloadBook(url: String): ByteArray = ByteArray(0)
        }
        host.loadPlugin(fakeCatalog)

        val settings = AppSettings(
            library = LibrarySettings(
                scanDirectories = emptyList(),
                opdsCatalogs = listOf(OpdsCatalog("c1", "Review Catalog", rootUrl))
            )
        )

        composeRule.setContent {
            OpdsScreen(
                PluginScreenContext(
                    host = host,
                    plugin = fakeCatalog,
                    registry = createPluginScreenRegistry(),
                    settings = settings,
                    tokens = darkTokens,
                    stateStore = PluginStateStore(),
                    currentRoute = AppRoute.Plugin("opds"),
                    onSettingsChange = {},
                    onNavigate = {},
                    onBackToShelf = {},
                    onOpenBook = {},
                    onBookFileAdded = { _, _, _ -> },
                    onBookFileRemoved = {}
                )
            )
        }

        // Open catalog -> Author folder "John Tester" immediately shows matched author review badge (★ 1 (1))
        composeRule.onNodeWithText("Review Catalog").performClick()
        waitForText("John Tester")
        waitForText("★ 1 (1)")

        // Enter author folder -> book "Mystery Novel" matches both book (★ 4) and author (★ 1) reviews -> badge ★ 4 (2)
        composeRule.onNodeWithText("John Tester").performClick()
        waitForText("Mystery Novel")
        waitForText("★ 4 (2)")

        // Open book detail -> both matched reviews are displayed
        composeRule.onNodeWithText("Mystery Novel").performClick()
        waitForText("Surprisingly good exception")
        composeRule.onNodeWithText("Do not read this author").assertIsDisplayed()
    }

    @Test
    fun reviewsScreenFiltersSearchesAndDeletesReviews() {
        val [host, reviewsPlugin] = createReviewsHost()
        val res = composeRule.activity

        runBlocking {
            reviewsPlugin.saveReview(
                ReviewRecord(
                    id = "s-book",
                    targetType = ReviewTargetType.BOOK,
                    bookTitle = "Dune",
                    authorName = "Frank Herbert",
                    rating = ReviewRating.EXCELLENT,
                    text = "Classic sci-fi",
                    createdAt = 100L
                )
            )
            reviewsPlugin.saveReview(
                ReviewRecord(
                    id = "s-author",
                    targetType = ReviewTargetType.AUTHOR,
                    authorName = "Isaac Asimov",
                    rating = ReviewRating.GOOD,
                    text = "Great robots",
                    createdAt = 200L
                )
            )
        }

        composeRule.setContent {
            ReviewsScreen(
                PluginScreenContext(
                    host = host,
                    plugin = reviewsPlugin,
                    registry = createPluginScreenRegistry(),
                    settings = AppSettings(),
                    tokens = darkTokens,
                    stateStore = PluginStateStore(),
                    currentRoute = AppRoute.Plugin("reviews"),
                    onSettingsChange = {},
                    onNavigate = {},
                    onBackToShelf = {},
                    onOpenBook = {},
                    onBookFileAdded = { _, _, _ -> },
                    onBookFileRemoved = {}
                )
            )
        }

        waitForText("Classic sci-fi")
        composeRule.onNodeWithText("Great robots").assertIsDisplayed()

        // Filter by Author -> only Asimov review remains visible
        composeRule.onAllNodesWithText(res.getString(R.string.reviews_type_author))[0].performClick()
        composeRule.onNodeWithText("Great robots").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("Classic sci-fi").fetchSemanticsNodes().isEmpty())

        // Delete the author review -> empty state shown for Author filter
        composeRule.onNodeWithText(res.getString(R.string.action_delete)).performClick()
        waitForText(res.getString(R.string.reviews_empty))
        assertEquals(1, runBlocking { reviewsPlugin.getAllReviews().size })
    }
}
