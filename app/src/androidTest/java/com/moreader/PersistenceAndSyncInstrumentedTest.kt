package com.moreader

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moreader.core.AppSettings
import com.moreader.core.AppearanceSettings
import com.moreader.core.LibrarySettings
import com.moreader.core.LibrarySortBy
import com.moreader.core.LibraryViewMode
import com.moreader.core.NotificationSettings
import com.moreader.core.OpdsCatalog
import com.moreader.core.PluginHost
import com.moreader.core.ReaderCssCodec
import com.moreader.core.ReaderCssParams
import com.moreader.core.ReaderErrorCode
import com.moreader.core.ReaderException
import com.moreader.plugin.parser.fb2.Fb2Plugin
import com.moreader.plugin.theme.defaultdark.DefaultDarkThemePlugin
import com.moreader.plugin.theme.defaultlight.DefaultLightThemePlugin
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.xml.sax.SAXException
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.net.ssl.SSLException

@RunWith(AndroidJUnit4::class)
class PersistenceAndSyncInstrumentedTest {

    private lateinit var baseContext: Context
    private lateinit var isolatedFilesDir: File
    private lateinit var testContext: Context

    @Before
    fun setUp() {
        baseContext = InstrumentationRegistry.getInstrumentation().targetContext
        isolatedFilesDir = File(baseContext.cacheDir, "moreader_test_${UUID.randomUUID()}").apply { mkdirs() }
        testContext = object : ContextWrapper(baseContext) {
            override fun getFilesDir(): File = isolatedFilesDir
        }
    }

    @After
    fun tearDown() {
        isolatedFilesDir.deleteRecursively()
    }

    @Test
    fun jsonSettingsStoreRoundTripAndMigrations() {
        val store = JsonSettingsStore(testContext)
        val expected = AppSettings(
            appearance = AppearanceSettings(
                languageTag = "uk",
                themeId = "light",
                useSystemTheme = false,
                showStatusBar = true,
                showActionBar = false,
                brightnessSwipeEnabled = false,
                customBrightness = 0.42f,
                keepScreenOn = true,
                volumeKeysTurnPages = true
            ),
            library = LibrarySettings(
                scanOnStartup = false,
                scanDirectories = listOf("Download/MOReader", "/custom/folder"),
                showProgress = false,
                showReaderProgress = false,
                showReaderPercent = false,
                showReaderTotalPages = false,
                showReaderChapterPages = true,
                viewMode = LibraryViewMode.LIST,
                gridColumns = 5,
                defaultSort = LibrarySortBy.AUTHOR,
                opdsCatalogs = listOf(OpdsCatalog("c1", "Test OPDS", "https://example.org/opds"))
            ),
            notifications = NotificationSettings(
                hideAll = true,
                showSyncMessages = true,
                showDownloadMessages = true,
                showErrorMessages = false,
                showPermissionPrompts = false
            ),
            pluginValues = mapOf("plugin.sample" to mapOf("key1" to "val1"))
        )

        store.save(expected)
        val loaded = store.load()
        assertEquals(expected, loaded)

        // Migration: legacy root "Downloads"/"Download"/"Books" -> "Download/MOReader", gridColumns clamping, and absent customBrightness -> null
        val legacyJson = """
            {
              "library": {
                "scanDirectories": ["Downloads", "Download", "Books"],
                "gridColumns": 99
              }
            }
        """.trimIndent()
        val migrated = store.importJson(legacyJson)
        assertEquals(listOf("Download/MOReader"), migrated.library.scanDirectories)
        assertEquals(5, migrated.library.gridColumns)
        assertNull(migrated.appearance.customBrightness)
    }

    @Test
    fun themeStoreOverridesExportImportAndReset() {
        val host = PluginHost().apply {
            loadPlugin(DefaultDarkThemePlugin())
            loadPlugin(DefaultLightThemePlugin())
        }
        val store = ThemeStore(testContext)

        val initial = store.listAllThemes(host)
        assertEquals(2, initial.size)
        assertTrue(store.isBuiltIn("dark", host))
        assertTrue(store.isBuiltIn("light", host))

        val dark = store.resolveTheme("dark", host, fallbackDark = true)
        val editedCss = ReaderCssCodec.buildCss(
            ReaderCssParams(
                backgroundHex = "#101010",
                textHex = "#EFEFEF",
                fontSizePx = 22,
                lineHeight = 1.8f,
                hyphenation = false
            )
        )
        val customizedDark = dark.copy(
            ui = dark.ui.copy(buttonBackground = 0xFF22C55EL, fontScale = 1.15f),
            readerCss = editedCss
        )
        store.saveTheme(customizedDark)

        val resolvedAfterSave = store.resolveTheme("dark", host, fallbackDark = true)
        assertEquals(0xFF22C55EL, resolvedAfterSave.ui.buttonBackground)
        assertEquals(1.15f, resolvedAfterSave.ui.fontScale, 0.001f)
        assertTrue(resolvedAfterSave.readerCss.contains("font-size: 22px"))

        // Export & import as a new custom theme
        val exportedJson = store.exportThemeJson(customizedDark.copy(id = "sepia-custom", name = "Sepia Custom"))
        val imported = store.importThemeJson(exportedJson).getOrThrow()
        assertEquals("sepia-custom", imported.id)
        assertEquals("Sepia Custom", imported.name)
        assertFalse(store.isBuiltIn("sepia-custom", host))
        assertEquals(3, store.listAllThemes(host).size)

        // Reset built-in dark theme restores plugin default
        val resetDark = store.resetOrDeleteTheme("dark", host)
        assertEquals(DefaultDarkThemePlugin().getTokens().ui.buttonBackground, resetDark.ui.buttonBackground)

        // Deleting custom theme removes it completely
        store.resetOrDeleteTheme("sepia-custom", host)
        assertEquals(2, store.listAllThemes(host).size)
    }

    @Test
    fun librarySyncStreamsProgressPreservesAddedAtRemovesMissingAndCleansCovers() = runBlocking {
        val host = PluginHost().apply {
            loadPlugin(Fb2Plugin())
        }
        val store = LibraryStore(testContext)
        val syncManager = LibrarySyncManager(testContext, host, store)

        val scanDir = File(isolatedFilesDir, "scan_books").apply { mkdirs() }
        val book1File = File(scanDir, "alpha.fb2")
        val book2File = File(scanDir, "beta.fb2.zip")

        book1File.writeText(sampleFb2("Alpha Book", "Ivan", "Franko", series = "Legends", num = "1", body = "First story"))
        book2File.writeBytes(zipBytes(sampleFb2("Beta Book", "Lesya", "Ukrainka", series = "Legends", num = "2", body = "Second story")))

        val progressSnapshots = mutableListOf<Int>()
        val firstSync = syncManager.syncLibrary(listOf(scanDir.absolutePath)) { snapshot ->
            progressSnapshots.add(snapshot.size)
        }

        assertEquals(2, firstSync.addedCount)
        assertEquals(0, firstSync.removedCount)
        assertEquals(2, firstSync.books.size)
        // Progressive UI updates: emitted 1 book, then 2 books
        assertEquals(listOf(1, 2), progressSnapshots)

        val alphaOriginal = firstSync.books.first { it.title == "Alpha Book" }
        assertEquals("Legends", alphaOriginal.series)
        assertEquals("1", alphaOriginal.seriesIndex)
        assertEquals(listOf("Ivan Franko"), alphaOriginal.authors)

        // Delete beta.fb2.zip and add gamma.fb2, then re-sync
        assertTrue(book2File.delete())
        val book3File = File(scanDir, "gamma.fb2")
        book3File.writeText(sampleFb2("Gamma Book", "Taras", "Shevchenko", series = null, num = null, body = "Third story"))

        val secondSync = syncManager.syncLibrary(listOf(scanDir.absolutePath))
        assertEquals(1, secondSync.addedCount)
        assertEquals(1, secondSync.removedCount)
        assertEquals(2, secondSync.books.size)

        val alphaAfterResync = secondSync.books.first { it.title == "Alpha Book" }
        assertEquals(alphaOriginal.addedAt, alphaAfterResync.addedAt)
        assertNull(secondSync.books.firstOrNull { it.title == "Beta Book" })
        assertNotNull(secondSync.books.firstOrNull { it.title == "Gamma Book" })

        // Verify importBook applies BookMetaHint fallback when file lacks metadata
        val hintFile = File(scanDir, "plain.fb2")
        hintFile.writeText(sampleFb2("", "", "", series = null, num = null, body = "Minimal body"))
        val afterImport = syncManager.importBook(
            fileUri = hintFile.absolutePath,
            fileName = hintFile.name,
            metaHint = BookMetaHint(
                title = "Hinted Title",
                authors = listOf("Hint Author"),
                series = "Hint Series",
                seriesIndex = "3"
            )
        )
        val importedBook = afterImport.first { it.fileUri == hintFile.absolutePath }
        assertEquals("Hinted Title", importedBook.title)
        assertEquals(listOf("Hint Author"), importedBook.authors)
        assertEquals("Hint Series", importedBook.series)
        assertEquals("3", importedBook.seriesIndex)

        // Touching addedAt updates the book's date, persists it to disk, and survives resync
        val touchedTimestamp = importedBook.addedAt + 123_456L
        val afterTouch = store.touchAddedAt(alphaAfterResync.id, timestamp = touchedTimestamp)
        assertEquals(touchedTimestamp, afterTouch.first { it.id == alphaAfterResync.id }.addedAt)
        assertEquals(importedBook.addedAt, afterTouch.first { it.id == importedBook.id }.addedAt)
        assertEquals(touchedTimestamp, store.loadAll().first { it.id == alphaAfterResync.id }.addedAt)

        val thirdSync = syncManager.syncLibrary(listOf(scanDir.absolutePath))
        assertEquals(touchedTimestamp, thirdSync.books.first { it.id == alphaAfterResync.id }.addedAt)
    }

    @Test
    fun opdsDownloadHistoryStoreRecordsFindsAndPrunesDeletedFiles() {
        val historyStore = OpdsDownloadHistoryStore(testContext)
        val existingFile = File(isolatedFilesDir, "kept.fb2").apply { writeText("ok") }
        val deletedFile = File(isolatedFilesDir, "gone.fb2")

        historyStore.record(
            DownloadedOpdsRecord(
                entryKey = "k1",
                catalogUrl = "https://cat",
                feedUrl = "https://cat/feed",
                title = "Kept Book",
                fileName = "kept.fb2",
                savedUri = existingFile.absolutePath
            )
        )
        historyStore.record(
            DownloadedOpdsRecord(
                entryKey = "k2",
                catalogUrl = "https://cat",
                feedUrl = "https://cat/feed",
                title = "Gone Book",
                fileName = "gone.fb2",
                savedUri = deletedFile.absolutePath
            )
        )

        assertNotNull(historyStore.findByKey("k1"))
        assertNotNull(historyStore.findByKey("k2"))

        val remainingKeys = historyStore.pruneMissing()
        assertEquals(setOf("k1"), remainingKeys)
        assertNotNull(historyStore.findByKey("k1"))
        assertNull(historyStore.findByKey("k2"))
    }

    @Test
    fun errorLocalizerTranslatesAllErrorCodesInEnUkAndRu() {
        val locales = listOf(Locale.ENGLISH, Locale.forLanguageTag("uk"), Locale.forLanguageTag("ru"))
        val errors: List<Throwable> = ReaderErrorCode.entries.map { code ->
            val args = when (code) {
                ReaderErrorCode.HTTP_ERROR -> listOf("503")
                ReaderErrorCode.NOT_OPDS_FEED -> listOf("html")
                else -> emptyList()
            }
            ReaderException(code, args)
        } + listOf(
            ReaderException(ReaderErrorCode.HTTP_ERROR, listOf("404")),
            SocketTimeoutException("timed out"),
            UnknownHostException("host"),
            SSLException("ssl"),
            SAXException("xml")
        )

        for (locale in locales) {
            val cfg = Configuration(baseContext.resources.configuration).apply { setLocale(locale) }
            val localizedCtx = baseContext.createConfigurationContext(cfg)
            for (err in errors) {
                val msg = ErrorLocalizer.format(localizedCtx, err)
                assertTrue("Empty message for $err in $locale", msg.isNotBlank())
            }
            // Verify 503 explicitly mentions server overload / 503
            val msg503 = ErrorLocalizer.format(localizedCtx, ReaderException(ReaderErrorCode.HTTP_ERROR, listOf("503")))
            assertTrue("Expected 503 in '$msg503'", msg503.contains("503"))
        }
    }

    @Test
    fun readingProgressStorePersistsActiveBookPositionAndCalculatesWeightedPercent() {
        val store = ReadingProgressStore(testContext)
        assertNull(store.getLastActiveBookId())

        store.markActive("book-1", "/books/b1.fb2")
        assertEquals("book-1", store.getLastActiveBookId())

        store.recordPosition(
            bookId = "book-1",
            fileUri = "/books/b1.fb2",
            chapterIndex = 2,
            pageIndex = 5,
            totalPagesInChapter = 10,
            progressPercent = 47
        )
        store.recordPosition(
            bookId = "book-2",
            fileUri = "/books/b2.fb2",
            chapterIndex = 0,
            pageIndex = 3,
            totalPagesInChapter = 8,
            progressPercent = 12
        )

        // Fresh store instance reads persisted state
        val reloaded = ReadingProgressStore(testContext)
        assertEquals("book-2", reloaded.getLastActiveBookId())
        val p1 = reloaded.getForBook("book-1")
        assertNotNull(p1)
        assertEquals(2, p1!!.chapterIndex)
        assertEquals(5, p1.pageIndex)
        assertEquals(47, p1.progressPercent)

        // Removing active book falls back to previous most-recently-read book
        reloaded.removeBook("book-2")
        assertEquals("book-1", reloaded.getLastActiveBookId())

        // Weighted progress percent calculation
        val doc = com.moreader.core.BookDocument(
            title = "Weighted",
            rawAuthors = emptyList(),
            language = "en",
            chapters = listOf(
                com.moreader.core.BookChapter("c0", "Cover", "a".repeat(100)),
                com.moreader.core.BookChapter("c1", "Ch 1", "b".repeat(900))
            )
        )
        assertEquals(0, calculateBookProgressPercent(doc, chapterIndex = 0, pageIndex = 0, totalPagesInChapter = 1))
        assertEquals(55, calculateBookProgressPercent(doc, chapterIndex = 1, pageIndex = 5, totalPagesInChapter = 10))
        assertEquals(100, calculateBookProgressPercent(doc, chapterIndex = 1, pageIndex = 9, totalPagesInChapter = 10))

        val multiDoc = com.moreader.core.BookDocument(
            title = "Multi",
            rawAuthors = emptyList(),
            language = "ru",
            chapters = listOf(
                com.moreader.core.BookChapter("c0", "Cover", "<img src=\"cover.jpg\"/>"),
                com.moreader.core.BookChapter("c1", "Ch 1", "<p>" + "x".repeat(2000) + "</p>"),
                com.moreader.core.BookChapter("c2", "Ch 2", "<p>" + "y".repeat(4000) + "</p>")
            )
        )
        // Chapter 1 has 2000 chars over 2 pages -> 1000 chars/page -> Ch 2 estimates 4 pages, Cover=1 -> total 7
        val summary = estimateBookPageSummary(
            document = multiDoc,
            chapterIndex = 1,
            pageIndex = 0,
            totalPagesInChapter = 2
        )
        assertEquals(2, summary.currentBookPage)
        assertEquals(7, summary.totalBookPages)
        assertEquals("2 / 7", formatReaderProgressLeft(summary, showTotalPages = true, showChapterPages = false))
        assertEquals("2/3 · 1/2", formatReaderProgressLeft(summary, showTotalPages = false, showChapterPages = true))
        assertEquals("2/7 · 2/3 (1/2)", formatReaderProgressLeft(summary, showTotalPages = true, showChapterPages = true))
        assertEquals("", formatReaderProgressLeft(summary, showTotalPages = false, showChapterPages = false))

        val seekStart = resolveBookSeekTarget(multiDoc, fraction = 0f, currentChapterIndex = 1, currentTotalPagesInChapter = 2)
        assertEquals(0, seekStart.chapterIndex)
        assertEquals(0f, seekStart.pageFractionInChapter, 0.001f)
        assertEquals(0, seekStart.progressPercent)
        assertEquals(1, seekStart.estimatedBookPage)

        val seekMid = resolveBookSeekTarget(multiDoc, fraction = 0.5f, currentChapterIndex = 1, currentTotalPagesInChapter = 2)
        assertEquals(2, seekMid.chapterIndex)
        assertEquals(50, seekMid.progressPercent)
        assertTrue(seekMid.pageFractionInChapter in 0f..1f)

        val seekEnd = resolveBookSeekTarget(multiDoc, fraction = 1f, currentChapterIndex = 1, currentTotalPagesInChapter = 2)
        assertEquals(2, seekEnd.chapterIndex)
        assertEquals(1f, seekEnd.pageFractionInChapter, 0.001f)
        assertEquals(100, seekEnd.progressPercent)
        assertEquals(seekEnd.totalBookPages, seekEnd.estimatedBookPage)
    }

    @Test
    fun libraryDeduplicatesByContentHashAndFileHashAndMatchesOpdsMetadata() = runBlocking {
        val booksDir = File(isolatedFilesDir, "dup_books").apply { mkdirs() }
        val fb2Content = sampleFb2(
            title = "Ёлка и дорога",
            firstName = "Евгений",
            lastName = "Понарошку",
            series = "Дороги",
            num = "1",
            body = "Duplicate detection body text"
        )
        val firstFile = File(booksDir, "copy_1.fb2").apply { writeText(fb2Content) }
        val secondFile = File(booksDir, "copy_2.fb2").apply { writeText(fb2Content) }
        val zipCopy = File(booksDir, "copy_3.fb2.zip").apply { writeBytes(zipBytes(fb2Content)) }

        val host = PluginHost().apply { loadPlugin(Fb2Plugin()) }
        val store = LibraryStore(testContext)
        val syncManager = LibrarySyncManager(testContext, host, store)

        val result = syncManager.syncLibrary(listOf(booksDir.absolutePath))
        // All 3 files have the same book content -> only 1 book must appear on the shelf
        assertEquals(1, result.books.size)
        val savedBook = result.books.first()
        assertNotNull(savedBook.fileHash)

        // Matching OPDS entry by title + author (different word order and ё/е variation)
        val matched = store.findByTitleAndAuthors("Елка и дорога", listOf("Понарошку Евгений"))
        assertNotNull(matched)
        assertEquals(savedBook.id, matched!!.id)

        // Non-matching author must not produce a false positive
        val wrongAuthor = store.findByTitleAndAuthors("Елка и дорога", listOf("Иван Другой"))
        assertNull(wrongAuthor)

        // Downloading the same book again detects duplicate by hash and does not write a second file
        val fakeCatalog = object : com.moreader.core.CatalogPlugin {
            override suspend fun fetchFeed(url: String): com.moreader.core.OpdsFeed = error("unused")
            override suspend fun downloadBook(url: String): ByteArray = fb2Content.toByteArray(Charsets.UTF_8)
        }
        val entry = com.moreader.core.OpdsEntry(
            id = "opds:dup-1",
            title = "Елка и дорога",
            authors = listOf("Понарошку Евгений"),
            summary = null,
            navHref = null,
            acquisitionLinks = listOf(
                com.moreader.core.OpdsLink("https://example.org/dup.fb2", "http://opds-spec.org/acquisition", "application/fb2+xml")
            )
        )
        val downloadDir = File(isolatedFilesDir, "downloads")
        val downloadRes = BookDownloader.downloadAndSave(
            context = testContext,
            catalogPlugin = fakeCatalog,
            host = host,
            entry = entry,
            scanDirectories = emptyList()
        )
        assertTrue(downloadRes.isSuccess)
        val saved = downloadRes.getOrThrow()
        assertTrue("Expected duplicate download to be skipped", saved.alreadyInLibrary)
        assertEquals(savedBook.fileUri, saved.savedUri)
        assertEquals(0, downloadDir.listFiles().orEmpty().size)

        // Cleanup extra files
        assertTrue(firstFile.exists() && secondFile.exists() && zipCopy.exists())
    }

    @Test
    fun brightnessControllerClampsNormalizesAndFormatsPercent() {
        assertEquals(0.75f, BrightnessController.applyDelta(0.50f, 0.25f), 0.0001f)
        assertEquals(BrightnessController.MAX_BRIGHTNESS, BrightnessController.applyDelta(0.90f, 0.50f), 0.0001f)
        // Going below 1% hardware enters the 99% CSS dimming zone down to MIN_BRIGHTNESS (-0.98f)
        assertEquals(-0.40f, BrightnessController.applyDelta(0.10f, -0.50f), 0.0001f)
        assertEquals(BrightnessController.MIN_BRIGHTNESS, BrightnessController.applyDelta(-0.50f, -0.80f), 0.0001f)

        // Hardware zone (1%..100%) -> CSS brightness stays 1.0
        assertEquals(1, BrightnessController.toPercent(0.01f))
        assertEquals(50, BrightnessController.toPercent(0.5f))
        assertEquals(100, BrightnessController.toPercent(1.5f))
        assertEquals(1.0f, BrightnessController.cssBrightness(0.01f), 0.0001f)
        assertEquals(0.50f, BrightnessController.windowBrightness(0.50f), 0.0001f)

        // CSS dimming zone below 1% hardware: hardware pins at 0.01f, CSS dims another 99% (to 0.01f)
        assertEquals(BrightnessController.MIN_HARDWARE_BRIGHTNESS, BrightnessController.windowBrightness(-0.49f), 0.0001f)
        assertEquals(0.99f, BrightnessController.cssBrightness(0.00f), 0.0001f)
        assertEquals(0.50f, BrightnessController.cssBrightness(-0.49f), 0.0001f)
        assertEquals(0.01f, BrightnessController.cssBrightness(BrightnessController.MIN_BRIGHTNESS), 0.0001f)
        assertEquals(-1, BrightnessController.toPercent(0.00f))
        assertEquals(-50, BrightnessController.toPercent(-0.49f))
        assertEquals(-99, BrightnessController.toPercent(BrightnessController.MIN_BRIGHTNESS))
        assertEquals(-99, BrightnessController.toPercent(-5.0f))

        // Persist extended negative CSS brightness in JsonSettingsStore
        val store = JsonSettingsStore(testContext)
        store.save(AppSettings(appearance = AppearanceSettings(customBrightness = -0.64f)))
        assertEquals(-0.64f, store.load().appearance.customBrightness!!, 0.0001f)

        assertEquals(BrightnessController.MIN_HARDWARE_BRIGHTNESS, BrightnessController.normalizeSystemBrightness(0, 255), 0.0001f)
        assertEquals(1.0f, BrightnessController.normalizeSystemBrightness(255, 255), 0.0001f)
        assertEquals(0.5f, BrightnessController.normalizeSystemBrightness(2048, 4096), 0.001f)

        val sys = BrightnessController.readSystemBrightness(baseContext)
        assertTrue("System brightness out of range: $sys", sys in BrightnessController.MIN_HARDWARE_BRIGHTNESS..BrightnessController.MAX_BRIGHTNESS)
    }

    private fun sampleFb2(
        title: String,
        firstName: String,
        lastName: String,
        series: String?,
        num: String?,
        body: String
    ): String {
        val seqTag = if (series != null) """<sequence name="$series" number="${num ?: ""}"/>""" else ""
        val authorTag = if (firstName.isNotBlank() || lastName.isNotBlank()) {
            """<author><first-name>$firstName</first-name><last-name>$lastName</last-name></author>"""
        } else {
            ""
        }
        return """
            <?xml version="1.0" encoding="utf-8"?>
            <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0">
              <description>
                <title-info>
                  <genre>sf</genre>
                  $authorTag
                  <book-title>$title</book-title>
                  <lang>uk</lang>
                  $seqTag
                </title-info>
              </description>
              <body>
                <section><p>$body</p></section>
              </body>
            </FictionBook>
        """.trimIndent()
    }

    private fun zipBytes(content: String): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            zos.putNextEntry(ZipEntry("beta.fb2"))
            zos.write(content.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        return out.toByteArray()
    }
}
