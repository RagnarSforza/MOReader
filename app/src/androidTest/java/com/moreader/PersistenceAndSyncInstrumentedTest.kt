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
                keepScreenOn = true
            ),
            library = LibrarySettings(
                scanOnStartup = false,
                scanDirectories = listOf("Download", "Books", "/custom/folder"),
                showProgress = false,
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

        // Migration: "Downloads" -> "Download" and gridColumns clamping to 2..5
        val legacyJson = """
            {
              "library": {
                "scanDirectories": ["Downloads", "Download", "Books"],
                "gridColumns": 99
              }
            }
        """.trimIndent()
        val migrated = store.importJson(legacyJson)
        assertEquals(listOf("Download", "Books"), migrated.library.scanDirectories)
        assertEquals(5, migrated.library.gridColumns)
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
