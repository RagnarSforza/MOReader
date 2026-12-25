package com.moreader

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.moreader.core.AppSettings
import com.moreader.core.CatalogPlugin
import com.moreader.core.LibrarySettings
import com.moreader.core.NavigablePlugin
import com.moreader.core.OpdsCatalog
import com.moreader.core.OpdsEntry
import com.moreader.core.OpdsFeed
import com.moreader.core.OpdsLink
import com.moreader.core.PluginContext
import com.moreader.core.PluginHost
import com.moreader.core.ReaderErrorCode
import com.moreader.core.ReaderException
import com.moreader.core.ReaderPlugin
import com.moreader.plugin.parser.fb2.Fb2Plugin
import com.moreader.plugin.theme.defaultdark.DefaultDarkThemePlugin
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(AndroidJUnit4::class)
class OpdsFunctionalTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val darkTokens = DefaultDarkThemePlugin().getTokens()
    private val testPrefix = "test_${UUID.randomUUID().toString().take(8)}"
    private val createdUris = CopyOnWriteArrayList<String>()

    private class FakeOpdsPlugin(
        private val feeds: Map<String, OpdsFeed>,
        private val bookBytesByUrl: Map<String, ByteArray>,
        val failingDownloadUrls: MutableSet<String> = mutableSetOf()
    ) : ReaderPlugin, CatalogPlugin, NavigablePlugin {
        override val id: String = "plugin.catalog.fake"
        override val name: String = "Fake OPDS"
        override val version: String = "1.0"
        override val routeId: String = "opds"
        override val menuTitleKey: String = "menu_opds"

        val downloadCalls = CopyOnWriteArrayList<String>()

        override fun onLoad(context: PluginContext) {
            context.registerCatalog(this)
        }

        override suspend fun fetchFeed(url: String): OpdsFeed {
            return feeds[url] ?: throw ReaderException(ReaderErrorCode.HTTP_ERROR, listOf("404"))
        }

        override suspend fun downloadBook(url: String): ByteArray {
            downloadCalls.add(url)
            if (url in failingDownloadUrls) {
                throw ReaderException(ReaderErrorCode.HTTP_ERROR, listOf("503"))
            }
            return bookBytesByUrl[url] ?: throw ReaderException(ReaderErrorCode.EMPTY_FILE)
        }
    }

    private fun buildFb2Bytes(title: String): ByteArray = """
        <?xml version="1.0" encoding="utf-8"?>
        <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0">
          <description>
            <title-info>
              <author><first-name>John</first-name><last-name>Tester</last-name></author>
              <book-title>$title</book-title>
              <lang>en</lang>
            </title-info>
          </description>
          <body><section><p>Body of $title</p></section></body>
        </FictionBook>
    """.trimIndent().toByteArray(Charsets.UTF_8)

    private fun createFixture(): Triple<FakeOpdsPlugin, PluginHost, AppSettings> {
        val rootUrl = "https://fake.opds/$testPrefix/root"
        val authorsUrl = "https://fake.opds/$testPrefix/authors"
        val seriesUrl = "https://fake.opds/$testPrefix/series"
        val b1Url = "https://fake.opds/$testPrefix/b1.fb2"
        val b2Url = "https://fake.opds/$testPrefix/b2.fb2"
        val b3Url = "https://fake.opds/$testPrefix/b3.fb2"

        val book1 = OpdsEntry(
            id = "$testPrefix:book1",
            title = "Series Book 1",
            authors = listOf("John Tester"),
            summary = "First adventure",
            navHref = null,
            acquisitionLinks = listOf(OpdsLink(b1Url, "http://opds-spec.org/acquisition", "application/fb2+xml")),
            relatedLinks = listOf(OpdsLink(authorsUrl, "related", "application/atom+xml", title = "All books by John"))
        )
        val book2 = OpdsEntry(
            id = "$testPrefix:book2",
            title = "Series Book 2",
            authors = listOf("John Tester"),
            summary = "Second adventure",
            navHref = null,
            acquisitionLinks = listOf(OpdsLink(b2Url, "http://opds-spec.org/acquisition", "application/fb2+xml"))
        )
        val book3 = OpdsEntry(
            id = "$testPrefix:book3",
            title = "Series Book 3",
            authors = listOf("John Tester"),
            summary = "Third adventure",
            navHref = null,
            acquisitionLinks = listOf(OpdsLink(b3Url, "http://opds-spec.org/acquisition", "application/fb2+xml"))
        )

        val feeds = mapOf(
            rootUrl to OpdsFeed(
                title = "Catalog Root",
                url = rootUrl,
                entries = listOf(
                    OpdsEntry(
                        id = "$testPrefix:folder_authors",
                        title = "Authors Folder",
                        authors = emptyList(),
                        summary = null,
                        navHref = authorsUrl,
                        acquisitionLinks = emptyList()
                    )
                )
            ),
            authorsUrl to OpdsFeed(
                title = "Authors Folder",
                url = authorsUrl,
                entries = listOf(
                    OpdsEntry(
                        id = "$testPrefix:folder_series",
                        title = "Epic Series",
                        authors = emptyList(),
                        summary = null,
                        navHref = seriesUrl,
                        acquisitionLinks = emptyList()
                    )
                )
            ),
            seriesUrl to OpdsFeed(
                title = "Epic Series",
                url = seriesUrl,
                entries = listOf(book1, book2, book3)
            )
        )

        val bytesMap = mapOf(
            b1Url to buildFb2Bytes("Series Book 1"),
            b2Url to buildFb2Bytes("Series Book 2"),
            b3Url to buildFb2Bytes("Series Book 3")
        )

        val plugin = FakeOpdsPlugin(feeds, bytesMap)
        val host = PluginHost().apply {
            loadPlugin(Fb2Plugin())
            loadPlugin(plugin)
        }
        // Empty scanDirectories ensures BookDownloader saves into app internal filesDir/downloads without touching shared storage
        val settings = AppSettings(
            library = LibrarySettings(
                scanDirectories = emptyList(),
                opdsCatalogs = listOf(OpdsCatalog(id = "cat1", name = "Test Catalog", url = rootUrl))
            )
        )
        return Triple(plugin, host, settings)
    }

    @Before
    fun setUp() {
        createdUris.clear()
    }

    @After
    fun tearDown() {
        val appCtx = composeRule.activity.applicationContext
        val historyStore = OpdsDownloadHistoryStore(appCtx)
        listOf("$testPrefix:book1", "$testPrefix:book2", "$testPrefix:book3").forEach { key ->
            historyStore.findByKey(key)?.savedUri?.let { uri ->
                try { File(uri).delete() } catch (_: Throwable) {}
            }
            historyStore.removeByKey(key)
        }
        createdUris.forEach { uri -> try { File(uri).delete() } catch (_: Throwable) {} }
    }

    private fun waitForText(text: String, substring: Boolean = false, timeoutMillis: Long = 5_000L) {
        composeRule.waitUntil(timeoutMillis) {
            composeRule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun breadcrumbsAndPluginStateStorePreserveNavigationDepth() {
        val [plugin, host, settings] = createFixture()
        val stateStore = PluginStateStore()
        var showOpds by mutableStateOf(true)

        composeRule.setContent {
            if (showOpds) {
                OpdsScreen(
                    PluginScreenContext(
                        host = host,
                        plugin = plugin,
                        registry = PluginScreenRegistry(),
                        settings = settings,
                        tokens = darkTokens,
                        stateStore = stateStore,
                        currentRoute = AppRoute.Plugin("opds"),
                        onSettingsChange = {},
                        onNavigate = {},
                        onBackToShelf = {},
                        onOpenBook = {},
                        onBookFileAdded = { uri, _, _ -> createdUris.add(uri) },
                        onBookFileRemoved = {}
                    )
                )
            }
        }

        // Navigate: Test Catalog -> Authors Folder -> Epic Series
        composeRule.onNodeWithText("Test Catalog").performClick()
        waitForText("Authors Folder")
        composeRule.onNodeWithText("Authors Folder").performClick()
        waitForText("Epic Series")
        composeRule.onNodeWithText("Epic Series").performClick()
        waitForText("Series Book 1")

        // Leave OPDS screen and come back — stateStore must keep us in Epic Series
        showOpds = false
        composeRule.waitForIdle()
        showOpds = true
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Series Book 1").assertIsDisplayed()
        composeRule.onNodeWithText("Authors Folder").assertIsDisplayed()

        // Tap earlier breadcrumb "Authors Folder" -> jumps back to Authors Folder feed
        composeRule.onNodeWithText("Authors Folder").performClick()
        waitForText("Epic Series")
        assertEquals(0, composeRule.onAllNodesWithText("Series Book 1").fetchSemanticsNodes().size)
    }

    @Test
    fun batchDownloadHandles503ShowsDetailsAndRetriesOnlyFailedBook() {
        val [plugin, host, settings] = createFixture()
        val b2Url = "https://fake.opds/$testPrefix/b2.fb2"
        plugin.failingDownloadUrls.add(b2Url)

        val stateStore = PluginStateStore()
        val addedBooks = CopyOnWriteArrayList<String>()
        val res = composeRule.activity

        composeRule.setContent {
            OpdsScreen(
                PluginScreenContext(
                    host = host,
                    plugin = plugin,
                    registry = PluginScreenRegistry(),
                    settings = settings,
                    tokens = darkTokens,
                    stateStore = stateStore,
                    currentRoute = AppRoute.Plugin("opds"),
                    onSettingsChange = {},
                    onNavigate = {},
                    onBackToShelf = {},
                    onOpenBook = {},
                    onBookFileAdded = { uri, _, _ ->
                        createdUris.add(uri)
                        addedBooks.add(uri)
                    },
                    onBookFileRemoved = {}
                )
            )
        }

        composeRule.onNodeWithText("Test Catalog").performClick()
        waitForText("Authors Folder")
        composeRule.onNodeWithText("Authors Folder").performClick()
        waitForText("Epic Series")
        composeRule.onNodeWithText("Epic Series").performClick()
        waitForText("Series Book 1")

        // Enter selection mode -> Select all -> Download (3)
        composeRule.onNodeWithText(res.getString(R.string.opds_select_mode)).performClick()
        composeRule.onNodeWithText(res.getString(R.string.opds_select_all)).performClick()
        composeRule.onNodeWithText(res.getString(R.string.opds_download_selected, 3)).performClick()

        // Wait until failed downloads banner appears with Retry failed (1)
        val retryFailedLabel = res.getString(R.string.opds_retry_failed, 1)
        waitForText(retryFailedLabel)
        assertEquals(2, addedBooks.size)

        // Expand Details and verify Book 2 + 503 error are shown
        composeRule.onNodeWithText("${res.getString(R.string.opds_show_details)} ▾").performClick()
        waitForText("503", substring = true)

        // Now server recovers; tap Retry failed (1) -> downloads ONLY Book 2
        plugin.failingDownloadUrls.clear()
        val callsBeforeRetry = plugin.downloadCalls.size
        composeRule.onNodeWithText(retryFailedLabel).performClick()

        composeRule.waitUntil(5_000L) {
            addedBooks.size == 3 &&
                composeRule.onAllNodesWithText(retryFailedLabel).fetchSemanticsNodes().isEmpty()
        }
        assertEquals(callsBeforeRetry + 1, plugin.downloadCalls.size)
        assertEquals(b2Url, plugin.downloadCalls.last())
    }

    @Test
    fun bookCardOpensDetailViewAndDownloadedBookOffersReadOrDelete() {
        val [plugin, host, settings] = createFixture()
        val stateStore = PluginStateStore()
        val res = composeRule.activity
        var openedBook: ShelfBook? = null
        var removedUri: String? = null

        composeRule.setContent {
            OpdsScreen(
                PluginScreenContext(
                    host = host,
                    plugin = plugin,
                    registry = PluginScreenRegistry(),
                    settings = settings,
                    tokens = darkTokens,
                    stateStore = stateStore,
                    currentRoute = AppRoute.Plugin("opds"),
                    onSettingsChange = {},
                    onNavigate = {},
                    onBackToShelf = {},
                    onOpenBook = { openedBook = it },
                    onBookFileAdded = { uri, _, _ -> createdUris.add(uri) },
                    onBookFileRemoved = { uri -> removedUri = uri }
                )
            )
        }

        composeRule.onNodeWithText("Test Catalog").performClick()
        waitForText("Authors Folder")
        composeRule.onNodeWithText("Authors Folder").performClick()
        waitForText("Epic Series")
        composeRule.onNodeWithText("Epic Series").performClick()
        waitForText("Series Book 1")

        // Clicking the book card opens Book Detail View (showing Download button & related author link)
        composeRule.onNodeWithText("Series Book 1").performClick()
        composeRule.onNodeWithText(res.getString(R.string.opds_book_links)).assertIsDisplayed()
        composeRule.onNodeWithText("All books by John").assertIsDisplayed()

        // Download from detail view
        composeRule.onNodeWithText(res.getString(R.string.opds_download), substring = true).performClick()
        waitForText(res.getString(R.string.action_read))
        assertEquals(1, plugin.downloadCalls.size)

        // Return to list -> downloaded book shows right-side badge and Select all skips it (selects only remaining 2)
        composeRule.onNodeWithText("←").performClick()
        waitForText(res.getString(R.string.opds_downloaded))

        composeRule.onNodeWithText(res.getString(R.string.opds_select_mode)).performClick()
        composeRule.onNodeWithText(res.getString(R.string.opds_select_all)).performClick()
        composeRule.onNodeWithText(res.getString(R.string.opds_download_selected, 2)).assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.opds_downloaded)).assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.action_cancel)).performClick()

        // Tap right-side "Downloaded" badge -> opens Read/Delete dialog (NOT re-download!)
        composeRule.onNodeWithText(res.getString(R.string.opds_downloaded)).performClick()

        composeRule.onNodeWithText(res.getString(R.string.opds_downloaded_actions_title)).assertIsDisplayed()
        assertEquals("Should not re-download on click", 1, plugin.downloadCalls.size)

        // Tap Read -> parses and invokes onOpenBook
        composeRule.onNodeWithText(res.getString(R.string.action_read)).performClick()
        composeRule.waitUntil(5_000L) { openedBook != null }
        assertNotNull(openedBook)
        assertEquals("Series Book 1", openedBook!!.document.title)

        // Tap Downloaded again -> Delete -> deletes file and notifies removal
        composeRule.onNodeWithText(res.getString(R.string.opds_downloaded)).performClick()
        composeRule.onNodeWithText(res.getString(R.string.action_delete)).performClick()
        composeRule.waitUntil(5_000L) { removedUri != null }
        assertTrue(removedUri!!.isNotBlank())
    }

    @Test
    fun addCatalogDialogPrefillsHttpsFocusesUrlAndDeduplicatesPastedScheme() {
        val [plugin, host, settings] = createFixture()
        val stateStore = PluginStateStore()
        val res = composeRule.activity

        composeRule.setContent {
            OpdsScreen(
                PluginScreenContext(
                    host = host,
                    plugin = plugin,
                    registry = PluginScreenRegistry(),
                    settings = settings,
                    tokens = darkTokens,
                    stateStore = stateStore,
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

        // Open "+ Add" dialog
        composeRule.onNodeWithText(res.getString(R.string.settings_add_plus)).performClick()
        composeRule.waitUntil(3_000L) {
            runCatching {
                composeRule.onNodeWithText("https://").assertIsFocused()
                true
            }.getOrDefault(false)
        }
        val urlField = composeRule.onNodeWithText("https://").assertIsDisplayed()
        urlField.assertIsFocused()

        // Verify button stays disabled while only "https://" is present
        composeRule.onNodeWithText(res.getString(R.string.opds_check)).assertIsNotEnabled()

        // Pasting a full URL after https:// deduplicates the scheme and enables Verify
        urlField.performTextInput("https://example.org/opds")
        composeRule.onNodeWithText("https://example.org/opds").assertIsDisplayed()
        composeRule.onNodeWithText(res.getString(R.string.opds_check)).assertIsEnabled()
    }

    @Test
    fun preExistingLibraryBookIsAutomaticallyMarkedDownloadedInOpdsFeed() {
        val [plugin, host, settings] = createFixture()
        val stateStore = PluginStateStore()
        val res = composeRule.activity
        val appCtx = res.applicationContext
        val libraryStore = LibraryStore(appCtx)
        val externalFile = File(appCtx.filesDir, "${testPrefix}_external_book1.fb2").apply {
            writeBytes(buildFb2Bytes("Series Book 1"))
        }
        val externalBook = LibraryBook(
            id = "${testPrefix}_ext_hash_1",
            fileUri = externalFile.absolutePath,
            fileName = externalFile.name,
            title = "Series Book 1",
            authors = listOf("Tester John"),
            addedAt = System.currentTimeMillis(),
            fileHash = BookDownloader.sha256Hex(externalFile.readBytes())
        )
        libraryStore.upsert(externalBook)

        try {
            var openedBook: ShelfBook? = null
            composeRule.setContent {
                OpdsScreen(
                    PluginScreenContext(
                        host = host,
                        plugin = plugin,
                        registry = PluginScreenRegistry(),
                        settings = settings,
                        tokens = darkTokens,
                        stateStore = stateStore,
                        currentRoute = AppRoute.Plugin("opds"),
                        onSettingsChange = {},
                        onNavigate = {},
                        onBackToShelf = {},
                        onOpenBook = { openedBook = it },
                        onBookFileAdded = { _, _, _ -> },
                        onBookFileRemoved = {}
                    )
                )
            }

            composeRule.onNodeWithText("Test Catalog").performClick()
            waitForText("Authors Folder")
            composeRule.onNodeWithText("Authors Folder").performClick()
            waitForText("Epic Series")
            composeRule.onNodeWithText("Epic Series").performClick()
            waitForText("Series Book 1")

            // Series Book 1 was never downloaded through OPDS, yet is recognized from LibraryStore
            waitForText(res.getString(R.string.opds_downloaded))
            composeRule.onNodeWithText(res.getString(R.string.opds_downloaded)).assertIsDisplayed()
            assertEquals(0, plugin.downloadCalls.size)

            // Tapping Downloaded -> Read opens the existing file with its LibraryStore bookId and chapters
            composeRule.onNodeWithText(res.getString(R.string.opds_downloaded)).performClick()
            composeRule.onNodeWithText(res.getString(R.string.action_read)).performClick()
            composeRule.waitUntil(5_000L) { openedBook != null }
            val actualBook = checkNotNull(openedBook)
            assertEquals(externalBook.id, actualBook.bookId)
            assertEquals(externalFile.absolutePath, actualBook.fileUri)
            assertTrue(actualBook.document.chapters.isNotEmpty())
        } finally {
            libraryStore.removeByUri(externalFile.absolutePath)
            externalFile.delete()
        }
    }

    @Test
    fun infiniteScrollAppendsNextPageUpdatesCacheAndDoesNotPolluteBreadcrumbs() {
        val page1Url = "https://fake.opds/$testPrefix/paged_1"
        val page2Url = "https://fake.opds/$testPrefix/paged_2"
        val subFolderUrl = "https://fake.opds/$testPrefix/sub"

        val fetchCounts = java.util.concurrent.ConcurrentHashMap<String, Int>()
        val page1 = OpdsFeed(
            title = "All Books",
            url = page1Url,
            entries = listOf(
                OpdsEntry(
                    id = "$testPrefix:p1_folder",
                    title = "Sub Folder",
                    authors = emptyList(),
                    summary = null,
                    navHref = subFolderUrl,
                    acquisitionLinks = emptyList()
                ),
                OpdsEntry(
                    id = "$testPrefix:p1_b1",
                    title = "Page One Book",
                    authors = listOf("Author One"),
                    summary = null,
                    navHref = null,
                    acquisitionLinks = listOf(OpdsLink("https://fake.opds/p1.fb2", "http://opds-spec.org/acquisition", "application/fb2+xml"))
                )
            ),
            nextPageUrl = page2Url
        )
        val page2 = OpdsFeed(
            title = "All Books",
            url = page2Url,
            entries = listOf(
                OpdsEntry(
                    id = "$testPrefix:p2_b1",
                    title = "Page Two Book",
                    authors = listOf("Author Two"),
                    summary = null,
                    navHref = null,
                    acquisitionLinks = listOf(OpdsLink("https://fake.opds/p2.fb2", "http://opds-spec.org/acquisition", "application/fb2+xml"))
                )
            ),
            nextPageUrl = null
        )
        val subFeed = OpdsFeed(
            title = "Sub Folder",
            url = subFolderUrl,
            entries = listOf(
                OpdsEntry(
                    id = "$testPrefix:sub_b",
                    title = "Nested Book",
                    authors = emptyList(),
                    summary = null,
                    navHref = null,
                    acquisitionLinks = listOf(OpdsLink("https://fake.opds/sub.fb2", "http://opds-spec.org/acquisition", "application/fb2+xml"))
                )
            )
        )

        var failPage2Once = true
        val pagedPlugin = object : ReaderPlugin, CatalogPlugin, NavigablePlugin {
            override val id = "plugin.catalog.paged"
            override val name = "Paged OPDS"
            override val version = "1.0"
            override val routeId = "opds"
            override val menuTitleKey = "menu_opds"
            override fun onLoad(context: PluginContext) = context.registerCatalog(this)
            override suspend fun fetchFeed(url: String): OpdsFeed {
                fetchCounts[url] = (fetchCounts[url] ?: 0) + 1
                if (url == page2Url && failPage2Once) {
                    failPage2Once = false
                    throw ReaderException(ReaderErrorCode.HTTP_ERROR, listOf("503"))
                }
                return when (url) {
                    page1Url -> page1
                    page2Url -> page2
                    subFolderUrl -> subFeed
                    else -> throw ReaderException(ReaderErrorCode.HTTP_ERROR, listOf("404"))
                }
            }
            override suspend fun downloadBook(url: String): ByteArray = ByteArray(0)
        }
        val host = PluginHost().apply {
            loadPlugin(Fb2Plugin())
            loadPlugin(pagedPlugin)
        }
        val settings = AppSettings(
            library = LibrarySettings(
                scanDirectories = emptyList(),
                opdsCatalogs = listOf(OpdsCatalog("cat_paged", "Paged Catalog", page1Url))
            )
        )
        val stateStore = PluginStateStore()
        val res = composeRule.activity

        composeRule.setContent {
            OpdsScreen(
                PluginScreenContext(
                    host = host,
                    plugin = pagedPlugin,
                    registry = PluginScreenRegistry(),
                    settings = settings,
                    tokens = darkTokens,
                    stateStore = stateStore,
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

        // Open catalog -> page 1 loads, auto-load of page 2 hits transient 503 -> Retry footer appears without losing page 1
        composeRule.onNodeWithText("Paged Catalog").performClick()
        waitForText("Page One Book")
        waitForText(res.getString(R.string.action_retry))
        composeRule.onNodeWithText("Page One Book").assertIsDisplayed()

        // Tap Retry -> page 2 appends in place, no "Next page" breadcrumb created
        composeRule.onNodeWithText(res.getString(R.string.action_retry)).performClick()
        waitForText("Page Two Book")
        composeRule.onNodeWithText("Page One Book").assertIsDisplayed()
        composeRule.onNodeWithText("Page Two Book").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithText(res.getString(R.string.opds_next_page)).fetchSemanticsNodes().size)

        // Navigate into Sub Folder and return via breadcrumb -> cache serves merged page1+page2 without refetching!
        val page1FetchesBefore = fetchCounts[page1Url] ?: 0
        val page2FetchesBefore = fetchCounts[page2Url] ?: 0
        composeRule.onNodeWithText("Sub Folder").performClick()
        waitForText("Nested Book")
        composeRule.onNodeWithText("Paged Catalog").performClick()
        waitForText("Page Two Book")
        composeRule.onNodeWithText("Page One Book").assertIsDisplayed()
        assertEquals(page1FetchesBefore, fetchCounts[page1Url] ?: 0)
        assertEquals(page2FetchesBefore, fetchCounts[page2Url] ?: 0)
    }
}
