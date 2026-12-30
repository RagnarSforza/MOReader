package com.moreader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Log
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.moreader.core.BookmarkRecord
import com.moreader.core.CoreEvent
import com.moreader.core.PluginHost
import com.moreader.core.ReaderCssCodec
import com.moreader.core.TextActionOutcome
import com.moreader.core.TextActionPlugin
import com.moreader.core.TextSelectionContext
import com.moreader.core.TutorialDestination
import com.moreader.epub.readium.ReadiumEpubPlugin
import com.moreader.plugin.bookmarks.DefaultBookmarksPlugin
import com.moreader.plugin.catalog.opds.DefaultOpdsPlugin
import com.moreader.plugin.parser.fb2.Fb2Plugin
import com.moreader.plugin.renderer.webview.BookReaderView
import com.moreader.plugin.renderer.webview.ChapterBookmarkRange
import com.moreader.plugin.renderer.webview.ReaderTextSelection
import com.moreader.plugin.reviews.DefaultReviewsPlugin
import com.moreader.plugin.storage.sqlite.SqliteStoragePlugin
import com.moreader.plugin.textaction.copy.CopyTextActionPlugin
import com.moreader.plugin.textaction.translate.TranslateTextActionPlugin
import com.moreader.plugin.theme.defaultdark.DefaultDarkThemePlugin
import com.moreader.plugin.theme.defaultlight.DefaultLightThemePlugin
import com.moreader.plugin.translator.google.GoogleTranslatorPlugin
import com.moreader.plugin.tutorial.DefaultTutorialPlugin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import java.io.File
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.time.Duration.Companion.milliseconds

class MainActivity : ComponentActivity() {

    private val incomingBookUri = mutableStateOf<Uri?>(null)
    private var desiredShowStatusBar: Boolean = true
    private var desiredShowActionBar: Boolean = true
    private var desiredWindowBrightness: Float? = null
    private var volumeKeyPageTurnHandler: ((direction: Int) -> Boolean)? = null

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val handler = volumeKeyPageTurnHandler
        if (handler != null &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP)
        ) {
            if ((event?.repeatCount ?: 0) == 0) {
                val direction = if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) 1 else -1
                handler(direction)
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        val handler = volumeKeyPageTurnHandler
        if (handler != null &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP)
        ) {
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun reapplyDesiredWindowBrightness() {
        val target = desiredWindowBrightness
        if (target != null) {
            BrightnessController.applyWindowBrightness(window, target, force = true)
        } else {
            BrightnessController.resetWindowBrightness(window)
        }
    }

    override fun onResume() {
        super.onResume()
        reapplyDesiredWindowBrightness()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            reapplyDesiredWindowBrightness()
            if (!desiredShowStatusBar || !desiredShowActionBar) {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                if (!desiredShowStatusBar) controller.hide(WindowInsetsCompat.Type.statusBars())
                if (!desiredShowActionBar) controller.hide(WindowInsetsCompat.Type.navigationBars())
            }
        }
    }

    override fun attachBaseContext(newBase: Context) {
        val lang = JsonSettingsStore(newBase).load().appearance.languageTag
        if (lang.isBlank()) {
            super.attachBaseContext(newBase)
            return
        }
        val config = Configuration(newBase.resources.configuration).apply {
            setLocale(Locale.forLanguageTag(lang))
        }
        super.attachBaseContext(newBase.createConfigurationContext(config))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_VIEW && intent.data != null) {
            incomingBookUri.value = intent.data
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            ),
            navigationBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            )
        )
        if (intent?.action == Intent.ACTION_VIEW && intent.data != null) {
            incomingBookUri.value = intent.data
        }

        val settingsStore = JsonSettingsStore(applicationContext)
        val initialSettings = DevFixtures.seedSettingsIfNeeded(applicationContext, settingsStore)
        desiredWindowBrightness = if (initialSettings.appearance.brightnessSwipeEnabled) {
            initialSettings.appearance.customBrightness
        } else {
            null
        }
        reapplyDesiredWindowBrightness()
        val libraryStore = LibraryStore(applicationContext)
        val themeStore = ThemeStore(applicationContext)
        val progressStore = ReadingProgressStore(applicationContext)

        val host = PluginHost()
        host.loadPlugin(DefaultDarkThemePlugin())
        host.loadPlugin(DefaultLightThemePlugin())
        host.loadPlugin(ReadiumEpubPlugin(applicationContext))
        host.loadPlugin(Fb2Plugin())
        host.loadPlugin(DefaultOpdsPlugin())
        host.loadPlugin(SqliteStoragePlugin(applicationContext))
        host.loadPlugin(DefaultReviewsPlugin())
        host.loadPlugin(DefaultBookmarksPlugin())
        host.loadPlugin(GoogleTranslatorPlugin())
        host.loadPlugin(CopyTextActionPlugin())
        host.loadPlugin(TranslateTextActionPlugin())
        host.loadPlugin(DefaultTutorialPlugin())

        val syncManager = LibrarySyncManager(applicationContext, host, libraryStore)
        val screenRegistry = createPluginScreenRegistry()

        setContent {
            var settings by remember { mutableStateOf(initialSettings) }
            var themeRevision by remember { mutableIntStateOf(0) }
            val systemDark = isSystemInDarkTheme()

            LaunchedEffect(settings.pluginValues) {
                host.preferredStorageDriver =
                    settings.pluginValues[DefaultReviewsPlugin.PLUGIN_ID]?.get("storageDriver")
                host.preferredTranslatorEngine =
                    settings.pluginValues[TranslateTextActionPlugin.PLUGIN_ID]
                        ?.get(TranslateTextActionPlugin.KEY_TRANSLATOR_ENGINE)
            }

            val effectiveThemeId = if (settings.appearance.useSystemTheme) {
                if (systemDark) "dark" else "light"
            } else {
                settings.appearance.themeId
            }
            val tokens = remember(effectiveThemeId, themeRevision, systemDark) {
                themeStore.resolveTheme(effectiveThemeId, host, fallbackDark = systemDark)
            }
            val availableThemes = remember(themeRevision) {
                themeStore.listAllThemes(host)
            }

            var currentRouteKey by rememberSaveable { mutableStateOf(AppRoute.Bookshelf.toStorageKey()) }
            val currentRoute = AppRoute.fromStorageKey(currentRouteKey)
            val pluginStateStore = remember { PluginStateStore() }
            var shelf by remember { mutableStateOf(libraryStore.loadAll()) }
            var progressByBookId by remember { mutableStateOf(progressStore.loadAll()) }
            var lastActiveBookId by remember { mutableStateOf(progressStore.getLastActiveBookId()) }
            var isSyncing by remember { mutableStateOf(false) }
            var isOpeningBook by remember { mutableStateOf(false) }
            var shelfStatus by remember { mutableStateOf<String?>(null) }
            var savedOpenedBookId by rememberSaveable { mutableStateOf<String?>(null) }
            var savedOpenedBookUri by rememberSaveable { mutableStateOf<String?>(null) }
            var openedBook by remember { mutableStateOf<ShelfBook?>(null) }
            var readerOverlayVisible by remember { mutableStateOf(false) }
            val tutorialPlugin = remember(host) { host.getActiveTutorialPlugin() }
            val tutorialTargets = remember { TutorialTargetRegistry() }
            var showTutorialWelcome by rememberSaveable { mutableStateOf(false) }
            var activeTutorialStepIndex by rememberSaveable { mutableStateOf<Int?>(null) }
            var tutorialSampleBookUri by rememberSaveable { mutableStateOf<String?>(null) }
            var settingsSectionRequest by remember { mutableStateOf<Pair<Int, SettingsSection?>?>(null) }
            var settingsSectionRequestSeq by remember { mutableIntStateOf(0) }
            val scope = rememberCoroutineScope()

            fun setOpenedBook(book: ShelfBook?) {
                openedBook = book
                savedOpenedBookId = book?.bookId
                savedOpenedBookUri = book?.fileUri
            }

            val isReading = openedBook != null
            val reserveStatusBarSpace = !isReading || settings.appearance.showStatusBar
            val reserveActionBarSpace = !isReading || settings.appearance.showActionBar
            val shouldShowStatusBar = reserveStatusBarSpace || readerOverlayVisible
            val shouldShowActionBar = reserveActionBarSpace || readerOverlayVisible

            LaunchedEffect(openedBook?.bookId, openedBook?.fileUri) {
                readerOverlayVisible = false
            }

            fun toggleReaderOverlay() {
                readerOverlayVisible = !readerOverlayVisible
            }

            LaunchedEffect(tokens.isDark, tokens.background) {
                val barStyle = if (tokens.isDark) {
                    SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT
                    )
                }
                enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    window.isNavigationBarContrastEnforced = false
                }
                window.decorView.setBackgroundColor((tokens.background or 0xFF000000L).toInt())
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = !tokens.isDark
                controller.isAppearanceLightNavigationBars = !tokens.isDark
                reapplyDesiredWindowBrightness()
            }

            LaunchedEffect(shouldShowStatusBar, shouldShowActionBar) {
                desiredShowStatusBar = shouldShowStatusBar
                desiredShowActionBar = shouldShowActionBar
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (shouldShowStatusBar) {
                    controller.show(WindowInsetsCompat.Type.statusBars())
                } else {
                    controller.hide(WindowInsetsCompat.Type.statusBars())
                }
                if (shouldShowActionBar) {
                    controller.show(WindowInsetsCompat.Type.navigationBars())
                } else {
                    controller.hide(WindowInsetsCompat.Type.navigationBars())
                }
            }

            val shouldKeepScreenOn = isReading && settings.appearance.keepScreenOn
            DisposableEffect(shouldKeepScreenOn) {
                if (shouldKeepScreenOn) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                onDispose {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            var customWindowBrightness by remember { mutableStateOf(initialSettings.appearance.customBrightness) }
            var brightnessOverlayValue by remember { mutableStateOf<Float?>(null) }
            var isDraggingBrightness by remember { mutableStateOf(false) }

            LaunchedEffect(settings.appearance.customBrightness) {
                if (!isDraggingBrightness) {
                    customWindowBrightness = settings.appearance.customBrightness
                }
            }

            LaunchedEffect(settings.appearance.brightnessSwipeEnabled, customWindowBrightness) {
                if (!settings.appearance.brightnessSwipeEnabled) {
                    desiredWindowBrightness = null
                    brightnessOverlayValue = null
                    isDraggingBrightness = false
                    BrightnessController.resetWindowBrightness(window)
                } else {
                    desiredWindowBrightness = customWindowBrightness
                    reapplyDesiredWindowBrightness()
                }
            }

            val activeCssBrightness = if (settings.appearance.brightnessSwipeEnabled) {
                customWindowBrightness?.let { BrightnessController.cssBrightness(it) } ?: 1.0f
            } else {
                1.0f
            }

            val handleBrightnessDragStart: () -> Unit = {
                val base = customWindowBrightness
                    ?: BrightnessController.resolveCurrentBrightness(window, this@MainActivity)
                customWindowBrightness = base
                desiredWindowBrightness = base
                isDraggingBrightness = true
                brightnessOverlayValue = base
            }
            val handleBrightnessDelta: (Float) -> Unit = { delta ->
                val base = customWindowBrightness
                    ?: BrightnessController.resolveCurrentBrightness(window, this@MainActivity)
                val next = BrightnessController.applyDelta(base, delta)
                customWindowBrightness = next
                desiredWindowBrightness = next
                BrightnessController.applyWindowBrightness(window, next)
                brightnessOverlayValue = next
            }
            val handleBrightnessDragEnd: () -> Unit = {
                isDraggingBrightness = false
                val finalBrightness = customWindowBrightness
                if (finalBrightness != null && settings.appearance.customBrightness != finalBrightness) {
                    val updated = settings.copy(
                        appearance = settings.appearance.copy(customBrightness = finalBrightness)
                    )
                    settings = updated
                    settingsStore.save(updated)
                }
            }

            LaunchedEffect(isDraggingBrightness, brightnessOverlayValue) {
                if (!isDraggingBrightness && brightnessOverlayValue != null) {
                    delay(700.milliseconds)
                    brightnessOverlayValue = null
                }
            }

            val navigateTo: (AppRoute) -> Unit = { route ->
                readerOverlayVisible = false
                setOpenedBook(null)
                currentRouteKey = route.toStorageKey()
            }

            fun openSettingsSection(section: SettingsSection?) {
                settingsSectionRequestSeq++
                settingsSectionRequest = settingsSectionRequestSeq to section
                navigateTo(AppRoute.Settings)
            }

            fun cleanupTutorialSampleBook() {
                val uri = tutorialSampleBookUri ?: return
                tutorialSampleBookUri = null
                scope.launch {
                    val removedId = shelf.firstOrNull { it.fileUri == uri }?.id
                    withContext(Dispatchers.IO) {
                        runCatching { File(uri).delete() }
                    }
                    shelf = syncManager.removeBookByUri(uri)
                    if (removedId != null) {
                        progressByBookId = withContext(Dispatchers.IO) {
                            progressStore.removeBook(removedId)
                        }
                        lastActiveBookId = progressStore.getLastActiveBookId()
                    }
                }
            }

            fun dismissTutorialForever() {
                showTutorialWelcome = false
                activeTutorialStepIndex = null
                cleanupTutorialSampleBook()
                val plugin = tutorialPlugin ?: return
                val currentPluginMap = settings.pluginValues[plugin.id].orEmpty()
                if (plugin.shouldShowOnStartup(currentPluginMap)) {
                    val updatedPluginValues = settings.pluginValues + (plugin.id to plugin.markDismissed(currentPluginMap))
                    val updated = settings.copy(pluginValues = updatedPluginValues)
                    settings = updated
                    settingsStore.save(updated)
                }
            }

            fun startGuidedTutorial() {
                val plugin = tutorialPlugin ?: return
                if (plugin.steps.isEmpty()) return
                tutorialTargets.clearInteractions()
                showTutorialWelcome = false
                activeTutorialStepIndex = 0
            }

            suspend fun ensureTutorialSampleBook() {
                val plugin = tutorialPlugin ?: return
                val existingUri = tutorialSampleBookUri
                if (existingUri != null && shelf.any { it.fileUri == existingUri }) return
                val langTag = settings.appearance.languageTag.ifBlank { Locale.getDefault().language }
                val samplePair = plugin.buildSampleBookFb2(langTag)
                val fileName = samplePair.first
                val bytes = samplePair.second
                val targetFile = withContext(Dispatchers.IO) {
                    val dir = File(applicationContext.filesDir, "tutorial").apply {
                        if (!exists()) mkdirs()
                    }
                    File(dir, fileName).apply { writeBytes(bytes) }
                }
                val filePath = targetFile.absolutePath
                tutorialSampleBookUri = filePath
                shelf = syncManager.importBook(filePath, fileName)
            }

            LaunchedEffect(activeTutorialStepIndex) {
                val idx = activeTutorialStepIndex ?: return@LaunchedEffect
                val plugin = tutorialPlugin ?: return@LaunchedEffect
                val step = plugin.steps.getOrNull(idx) ?: return@LaunchedEffect
                if (step.requiresSampleBook) {
                    ensureTutorialSampleBook()
                }
                when (step.destination) {
                    TutorialDestination.BOOKSHELF -> navigateTo(AppRoute.Bookshelf)
                    TutorialDestination.SETTINGS_ROOT -> openSettingsSection(null)
                    TutorialDestination.SETTINGS_LIBRARY -> openSettingsSection(SettingsSection.LIBRARY)
                    TutorialDestination.SETTINGS_APPEARANCE -> openSettingsSection(SettingsSection.APPEARANCE)
                    TutorialDestination.SETTINGS_PLUGINS -> openSettingsSection(SettingsSection.PLUGINS)
                    TutorialDestination.OPDS_CATALOGS -> navigateTo(AppRoute.Plugin("opds"))
                }
            }

            fun runSync(showSummary: Boolean) {
                if (isSyncing) return
                isSyncing = true
                if (showSummary) shelfStatus = null
                scope.launch {
                    try {
                        val result = syncManager.syncLibrary(settings.library.scanDirectories) { partialBooks ->
                            withContext(Dispatchers.Main) {
                                shelf = partialBooks
                            }
                        }
                        shelf = result.books
                        if (showSummary && settings.notifications.canShowSync) {
                            shelfStatus = getString(
                                R.string.shelf_sync_result,
                                result.addedCount,
                                result.removedCount
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        Log.e("MainActivity", "Library sync failed", e)
                        if (settings.notifications.canShowErrors) {
                            shelfStatus = getString(
                                R.string.shelf_load_error,
                                ErrorLocalizer.format(this@MainActivity, e)
                            )
                        }
                    } finally {
                        isSyncing = false
                    }
                }
            }

            fun openLibraryBook(book: LibraryBook) {
                if (isOpeningBook) return
                val parser = host.getParserForFile(book.fileName)
                if (parser == null) {
                    if (settings.notifications.canShowErrors) {
                        shelfStatus = getString(R.string.err_unsupported_format, book.fileName)
                    }
                    return
                }
                isOpeningBook = true
                shelfStatus = null
                scope.launch {
                    try {
                        val bytes = BookDownloader.readSavedBytes(applicationContext, book.fileUri)
                        if (bytes == null) {
                            shelf = syncManager.removeBookByUri(book.fileUri)
                            if (settings.notifications.canShowErrors) {
                                shelfStatus = getString(R.string.err_file_not_found)
                            }
                            return@launch
                        }
                        if (bytes.isEmpty()) {
                            if (settings.notifications.canShowErrors) {
                                shelfStatus = getString(R.string.err_empty_file)
                            }
                            return@launch
                        }
                        val document = withContext(Dispatchers.IO) { parser.parse(bytes) }
                        if (document.chapters.isEmpty() || document.chapters.all { it.htmlBody.isBlank() }) {
                            if (settings.notifications.canShowErrors) {
                                shelfStatus = getString(R.string.err_book_empty_content)
                            }
                            return@launch
                        }
                        val bookId = book.id.ifBlank { document.contentHash() }
                        val openResult = withContext(Dispatchers.IO) {
                            progressStore.markActive(bookId, book.fileUri) to
                                libraryStore.touchAddedAt(bookId, book.fileUri)
                        }
                        progressByBookId = openResult.first
                        shelf = openResult.second
                        lastActiveBookId = bookId
                        setOpenedBook(
                            ShelfBook(
                                fileName = book.fileName,
                                document = document,
                                bookId = bookId,
                                fileUri = book.fileUri
                            )
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        Log.e("MainActivity", "Failed to open '${book.fileName}'", e)
                        if (settings.notifications.canShowErrors) {
                            shelfStatus = getString(
                                R.string.opds_status_error,
                                ErrorLocalizer.format(this@MainActivity, e)
                            )
                        }
                    } finally {
                        isOpeningBook = false
                    }
                }
            }

            fun deleteLibraryBook(book: LibraryBook) {
                scope.launch {
                    val deleted = BookDownloader.deleteSavedFile(applicationContext, book.fileUri)
                    if (deleted) {
                        shelf = syncManager.removeBookByUri(book.fileUri)
                        val updatedProgress = withContext(Dispatchers.IO) {
                            OpdsDownloadHistoryStore(applicationContext).pruneMissing()
                            progressStore.removeBook(book.id)
                        }
                        progressByBookId = updatedProgress
                        lastActiveBookId = progressStore.getLastActiveBookId()
                        host.emit(CoreEvent.BookDeleted(book.fileUri))
                    } else if (settings.notifications.canShowErrors) {
                        shelfStatus = getString(R.string.err_delete_failed)
                    }
                }
            }

            fun shareLibraryBook(book: LibraryBook) {
                scope.launch {
                    try {
                        val shareUri: Uri? = withContext(Dispatchers.IO) {
                            resolveShareUri(applicationContext, book)
                        }
                        if (shareUri == null) {
                            if (settings.notifications.canShowErrors) {
                                shelfStatus = getString(R.string.err_file_not_found)
                            }
                            return@launch
                        }
                        val mime = inferShareMimeType(book.fileName)
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = mime
                            putExtra(Intent.EXTRA_STREAM, shareUri)
                            putExtra(Intent.EXTRA_SUBJECT, book.title.ifBlank { book.fileName })
                            clipData = ClipData.newRawUri(book.fileName, shareUri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(Intent.createChooser(shareIntent, getString(R.string.action_share)))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        Log.e("MainActivity", "Failed to share '${book.fileName}'", e)
                        if (settings.notifications.canShowErrors) {
                            shelfStatus = getString(R.string.err_share_failed)
                        }
                    }
                }
            }

            BackHandler(enabled = openedBook != null || currentRoute != AppRoute.Bookshelf) {
                when {
                    openedBook != null -> {
                        readerOverlayVisible = false
                        setOpenedBook(null)
                        currentRouteKey = AppRoute.Bookshelf.toStorageKey()
                        progressByBookId = progressStore.loadAll()
                        lastActiveBookId = progressStore.getLastActiveBookId()
                    }
                    currentRoute != AppRoute.Bookshelf -> navigateTo(AppRoute.Bookshelf)
                }
            }

            suspend fun importExternalUri(uri: Uri): LibraryBook? {
                val fileName = resolveDisplayName(applicationContext, uri)
                if (host.getParserForFile(fileName) == null) return null

                val persisted = try {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    true
                } catch (_: Throwable) {
                    false
                }

                val targetUri: String
                val targetName: String
                if (persisted) {
                    targetUri = uri.toString()
                    targetName = fileName
                } else {
                    val bytes = withContext(Dispatchers.IO) {
                        runCatching { contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
                    } ?: return null
                    if (bytes.isEmpty()) return null
                    val saved = BookDownloader.saveBookBytes(
                        context = applicationContext,
                        scanDirectories = settings.library.scanDirectories,
                        fileName = fileName,
                        mimeType = BookDownloader.resolveMimeTypeForFileName(fileName),
                        bytes = bytes
                    )
                    targetUri = saved.savedUri
                    targetName = saved.fileName
                }

                val updated = syncManager.importBook(targetUri, targetName, metaHint = null)
                shelf = updated
                return updated.firstOrNull { it.fileUri == targetUri }
            }

            val addBooksLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenMultipleDocuments()
            ) { uris: List<Uri> ->
                if (uris.isEmpty()) return@rememberLauncherForActivityResult
                scope.launch {
                    var importedCount = 0
                    for (uri in uris) {
                        if (importExternalUri(uri) != null) {
                            importedCount++
                        }
                    }
                    if (importedCount > 0 && settings.notifications.canShowSync) {
                        shelfStatus = getString(R.string.shelf_imported_books, importedCount)
                    } else if (importedCount == 0 && settings.notifications.canShowErrors) {
                        val firstName = resolveDisplayName(applicationContext, uris.first())
                        shelfStatus = getString(R.string.err_unsupported_format, firstName)
                    }
                }
            }

            val pendingUri = incomingBookUri.value
            LaunchedEffect(pendingUri) {
                val uri = pendingUri ?: return@LaunchedEffect
                incomingBookUri.value = null
                val imported = importExternalUri(uri)
                if (imported != null) {
                    openLibraryBook(imported)
                } else if (settings.notifications.canShowErrors) {
                    shelfStatus = getString(
                        R.string.err_unsupported_format,
                        resolveDisplayName(applicationContext, uri)
                    )
                }
            }

            LaunchedEffect(Unit) {
                withContext(Dispatchers.IO) {
                    syncManager.ensureDefaultFoldersExist()
                }
                val seededShelf = DevFixtures.seedBooksIfNeeded(
                    context = applicationContext,
                    host = host,
                    settings = settings,
                    syncManager = syncManager
                )
                if (seededShelf != null) {
                    shelf = seededShelf
                }
                if (openedBook == null && (savedOpenedBookId != null || savedOpenedBookUri != null)) {
                    val toRestore = shelf.firstOrNull { b ->
                        (savedOpenedBookId != null && b.id == savedOpenedBookId) ||
                            (savedOpenedBookUri != null && b.fileUri == savedOpenedBookUri)
                    }
                    if (toRestore != null) {
                        openLibraryBook(toRestore)
                    } else {
                        savedOpenedBookId = null
                        savedOpenedBookUri = null
                    }
                }
                if (settings.library.scanOnStartup) {
                    runSync(showSummary = false)
                }
                val isTestRun = runCatching {
                    Class.forName("androidx.test.platform.app.InstrumentationRegistry")
                    true
                }.getOrDefault(false)
                if (!isTestRun &&
                    tutorialPlugin != null &&
                    activeTutorialStepIndex == null &&
                    openedBook == null &&
                    tutorialPlugin.shouldShowOnStartup(settings.pluginValues[tutorialPlugin.id].orEmpty())
                ) {
                    showTutorialWelcome = true
                }
            }

            val baseDensity = LocalDensity.current
            val uiFontFamily = remember(tokens.ui.fontFamily) { resolveComposeFontFamily(tokens.ui.fontFamily) }
            val scaledDensity = remember(baseDensity, tokens.ui.fontScale) {
                Density(
                    density = baseDensity.density,
                    fontScale = baseDensity.fontScale * tokens.ui.fontScale.coerceIn(0.85f, 1.30f)
                )
            }
            val baseTextStyle = LocalTextStyle.current
            val materialColorScheme = remember(tokens) {
                val bg = Color(tokens.background)
                val surf = Color(tokens.surface)
                val fg = Color(tokens.textPrimary)
                val fgSec = Color(tokens.textSecondary)
                val acc = Color(tokens.accent)
                val btnFg = Color(tokens.buttonText)
                val err = Color(tokens.error)
                if (tokens.isDark) {
                    darkColorScheme(
                        primary = acc,
                        onPrimary = btnFg,
                        error = err,
                        background = bg,
                        onBackground = fg,
                        surface = surf,
                        surfaceContainer = surf,
                        surfaceContainerHigh = surf,
                        surfaceContainerHighest = surf,
                        onSurface = fg,
                        onSurfaceVariant = fgSec,
                        outline = fgSec.copy(alpha = 0.45f)
                    )
                } else {
                    lightColorScheme(
                        primary = acc,
                        onPrimary = btnFg,
                        error = err,
                        background = bg,
                        onBackground = fg,
                        surface = surf,
                        surfaceContainer = surf,
                        surfaceContainerHigh = surf,
                        surfaceContainerHighest = surf,
                        onSurface = fg,
                        onSurfaceVariant = fgSec,
                        outline = fgSec.copy(alpha = 0.45f)
                    )
                }
            }

            val activeLibraryBook = remember(lastActiveBookId, shelf, progressByBookId) {
                lastActiveBookId?.let { id -> shelf.firstOrNull { it.id == id } }
                    ?: progressByBookId.values
                        .sortedByDescending { it.updatedAt }
                        .firstNotNullOfOrNull { p -> shelf.firstOrNull { it.id == p.bookId } }
            }
            val openActiveBookAction: (() -> Unit)? = activeLibraryBook?.let { target ->
                { openLibraryBook(target) }
            }

            MaterialTheme(colorScheme = materialColorScheme) {
            CompositionLocalProvider(
                LocalDensity provides scaledDensity,
                LocalTextStyle provides baseTextStyle.copy(fontFamily = uiFontFamily),
                LocalActiveBookAction provides openActiveBookAction,
                LocalTutorialTargets provides tutorialTargets
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(tokens.background))
                        .then(if (reserveStatusBarSpace) Modifier.statusBarsPadding() else Modifier)
                        .then(if (reserveActionBarSpace) Modifier.navigationBarsPadding() else Modifier),
                    contentAlignment = Alignment.Center
                ) {
                    val active = openedBook

                    when {
                        active != null -> {
                            val savedPosition = remember(active.bookId) {
                                progressByBookId[active.bookId]
                            }
                            var liveChapter by remember(active.bookId) {
                                mutableIntStateOf(savedPosition?.chapterIndex ?: 0)
                            }
                            var livePage by remember(active.bookId) {
                                mutableIntStateOf(savedPosition?.pageIndex ?: 0)
                            }
                            var liveTotalPages by remember(active.bookId) {
                                mutableIntStateOf(savedPosition?.totalPagesInChapter ?: 1)
                            }
                            var livePercent by remember(active.bookId) {
                                mutableIntStateOf(savedPosition?.progressPercent ?: 0)
                            }
                            var measuredChapterPages by remember(active.bookId, tokens.readerCss) {
                                mutableStateOf(
                                    savedPosition?.let { mapOf(it.chapterIndex to it.totalPagesInChapter) }
                                        ?: emptyMap()
                                )
                            }

                            val readerCssParams = remember(tokens.readerCss) {
                                ReaderCssCodec.parseParams(tokens.readerCss)
                            }
                            val readerBgColor = remember(readerCssParams.backgroundHex, tokens.background, activeCssBrightness) {
                                dimComposeColor(
                                    Color(ReaderCssCodec.parseHexColor(readerCssParams.backgroundHex) ?: tokens.background),
                                    activeCssBrightness
                                )
                            }
                            val readerTextColor = remember(readerCssParams.textHex, tokens.textSecondary, activeCssBrightness) {
                                dimComposeColor(
                                    Color(ReaderCssCodec.parseHexColor(readerCssParams.textHex) ?: tokens.textSecondary),
                                    activeCssBrightness
                                )
                            }
                            val readerAccentColor = remember(readerCssParams.buttonBgHex, tokens.accent, activeCssBrightness) {
                                dimComposeColor(
                                    Color(ReaderCssCodec.parseHexColor(readerCssParams.buttonBgHex) ?: tokens.accent),
                                    activeCssBrightness
                                )
                            }

                            val matchedLibraryBook = remember(shelf, active.bookId, active.fileUri) {
                                shelf.firstOrNull { it.id == active.bookId }
                                    ?: shelf.firstOrNull { it.fileUri == active.fileUri }
                            }
                            val overlayTitle = matchedLibraryBook?.title?.ifBlank { null }
                                ?: active.document.title.ifBlank { active.fileName }
                            val overlayAuthors = (matchedLibraryBook?.authors?.takeIf { it.isNotEmpty() }
                                ?: active.document.rawAuthors).joinToString(", ")

                            key(active.bookId, active.fileUri) {
                                var readerViewRef by remember { mutableStateOf<BookReaderView?>(null) }
                                var bookBookmarks by remember { mutableStateOf<List<BookmarkRecord>>(emptyList()) }
                                var activeSelection by remember { mutableStateOf<ReaderTextSelection?>(null) }
                                var tappedBookmark by remember { mutableStateOf<BookmarkRecord?>(null) }
                                var translationState by remember { mutableStateOf<TranslationOverlayState?>(null) }
                                var lastTranslateRequest by remember {
                                    mutableStateOf<Pair<TextActionPlugin, TextSelectionContext>?>(null)
                                }
                                var bookmarksListVisible by remember { mutableStateOf(false) }
                                var readerToast by remember { mutableStateOf<String?>(null) }
                                val textActionPlugins = remember(host) { host.getTextActionPlugins() }
                                val bookmarkPlugin = remember(host) { host.getActiveBookmarkPlugin() }

                                val canTurnPagesWithVolume = settings.appearance.volumeKeysTurnPages &&
                                    !bookmarksListVisible &&
                                    translationState == null &&
                                    tappedBookmark == null

                                DisposableEffect(canTurnPagesWithVolume, readerViewRef) {
                                    if (canTurnPagesWithVolume && readerViewRef != null) {
                                        volumeKeyPageTurnHandler = { direction ->
                                            val view = readerViewRef
                                            if (view != null) {
                                                readerOverlayVisible = false
                                                if (direction > 0) view.nextPage() else view.prevPage()
                                                true
                                            } else {
                                                false
                                            }
                                        }
                                    } else {
                                        volumeKeyPageTurnHandler = null
                                    }
                                    onDispose {
                                        volumeKeyPageTurnHandler = null
                                    }
                                }

                                LaunchedEffect(active.bookId, bookmarkPlugin) {
                                    if (bookmarkPlugin != null) {
                                        bookBookmarks = withContext(Dispatchers.IO) {
                                            bookmarkPlugin.getBookmarksForBook(active.bookId)
                                        }
                                    }
                                }

                                LaunchedEffect(bookBookmarks, readerViewRef) {
                                    readerViewRef?.refreshBookmarks()
                                }

                                LaunchedEffect(readerToast) {
                                    if (readerToast != null) {
                                        delay(1_800.milliseconds)
                                        readerToast = null
                                    }
                                }

                                BackHandler(
                                    enabled = bookmarksListVisible ||
                                        translationState != null ||
                                        tappedBookmark != null ||
                                        activeSelection != null
                                ) {
                                    when {
                                        bookmarksListVisible -> bookmarksListVisible = false
                                        translationState != null -> translationState = null
                                        tappedBookmark != null -> tappedBookmark = null
                                        activeSelection != null -> {
                                            readerViewRef?.clearSelection()
                                            activeSelection = null
                                        }
                                    }
                                }

                                fun copyToClipboard(text: String) {
                                    val cm = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("MOReader", text))
                                    if (!settings.notifications.hideAll) {
                                        readerToast = getString(R.string.text_copied)
                                    }
                                }

                                fun runTextAction(action: TextActionPlugin, selectionCtx: TextSelectionContext) {
                                    val actionSettings = settings.pluginValues[action.id].orEmpty()
                                    val isTranslateAction = action.actionId == TranslateTextActionPlugin.ACTION_ID
                                    if (isTranslateAction) {
                                        lastTranslateRequest = action to selectionCtx
                                        translationState = TranslationOverlayState(
                                            originalText = selectionCtx.selectedText,
                                            isLoading = true
                                        )
                                    }
                                    scope.launch {
                                        try {
                                            val outcome = withContext(Dispatchers.IO) {
                                                action.execute(selectionCtx, actionSettings)
                                            }
                                            when (outcome) {
                                                is TextActionOutcome.CopyToClipboard -> copyToClipboard(outcome.text)
                                                is TextActionOutcome.BookmarkSaved -> {
                                                    if (bookmarkPlugin != null) {
                                                        bookBookmarks = withContext(Dispatchers.IO) {
                                                            bookmarkPlugin.getBookmarksForBook(active.bookId)
                                                        }
                                                    }
                                                    if (!settings.notifications.hideAll) {
                                                        readerToast = getString(R.string.bookmark_added)
                                                    }
                                                }
                                                is TextActionOutcome.TranslationReady -> {
                                                    translationState = TranslationOverlayState(
                                                        originalText = outcome.result.originalText,
                                                        isLoading = false,
                                                        result = outcome.result
                                                    )
                                                }
                                                is TextActionOutcome.Message -> {
                                                    if ((outcome.isError && settings.notifications.canShowErrors) ||
                                                        (!outcome.isError && !settings.notifications.hideAll)
                                                    ) {
                                                        readerToast = outcome.text
                                                    }
                                                }
                                                TextActionOutcome.Done -> Unit
                                            }
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: Throwable) {
                                            val msg = ErrorLocalizer.format(this@MainActivity, e)
                                            if (isTranslateAction) {
                                                translationState = TranslationOverlayState(
                                                    originalText = selectionCtx.selectedText,
                                                    isLoading = false,
                                                    error = msg
                                                )
                                            } else if (settings.notifications.canShowErrors) {
                                                readerToast = msg
                                            }
                                        }
                                    }
                                }

                                val bookmarksProvider: (Int) -> List<ChapterBookmarkRange> = { ch ->
                                    bookBookmarks
                                        .filter { it.chapterIndex == ch }
                                        .map { ChapterBookmarkRange(it.id, it.startOffset, it.endOffset) }
                                }
                                val selectionChangedHandler: (ReaderTextSelection?) -> Unit = { sel ->
                                    activeSelection = sel
                                    if (sel != null) {
                                        readerOverlayVisible = false
                                    }
                                }
                                val bookmarkTapHandler: (com.moreader.plugin.renderer.webview.BookmarkTapInfo) -> Unit = { tap ->
                                    val found = bookBookmarks.firstOrNull { it.id == tap.bookmarkId }
                                    if (found != null) {
                                        readerOverlayVisible = false
                                        tappedBookmark = found
                                    }
                                }

                                Box(modifier = Modifier.fillMaxSize()) {
                                    Column(modifier = Modifier.fillMaxSize()) {
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxWidth()
                                        ) {
                                            AndroidView(
                                                factory = { ctx ->
                                                    BookReaderView(ctx).apply {
                                                        readerViewRef = this
                                                        keepScreenOn = settings.appearance.keepScreenOn
                                                        setCssBrightness(activeCssBrightness)
                                                        onBottomCenterTap = { toggleReaderOverlay() }
                                                        brightnessSwipeEnabled = settings.appearance.brightnessSwipeEnabled
                                                        onBrightnessDragStart = handleBrightnessDragStart
                                                        onBrightnessDelta = { delta ->
                                                            handleBrightnessDelta(delta)
                                                            val updatedLevel = customWindowBrightness
                                                            if (updatedLevel != null) {
                                                                setCssBrightness(BrightnessController.cssBrightness(updatedLevel))
                                                            }
                                                        }
                                                        onBrightnessDragEnd = handleBrightnessDragEnd
                                                        chapterBookmarksProvider = bookmarksProvider
                                                        onSelectionChanged = selectionChangedHandler
                                                        onBookmarkTapped = bookmarkTapHandler
                                                        onPositionChanged = { chapter, page, totalPages ->
                                                            val percent = calculateBookProgressPercent(
                                                                document = active.document,
                                                                chapterIndex = chapter,
                                                                pageIndex = page,
                                                                totalPagesInChapter = totalPages
                                                            )
                                                            liveChapter = chapter
                                                            livePage = page
                                                            liveTotalPages = totalPages
                                                            livePercent = percent
                                                            if (measuredChapterPages[chapter] != totalPages) {
                                                                measuredChapterPages = measuredChapterPages + (chapter to totalPages)
                                                            }
                                                            scope.launch(Dispatchers.IO) {
                                                                progressStore.recordPosition(
                                                                    bookId = active.bookId,
                                                                    fileUri = active.fileUri,
                                                                    chapterIndex = chapter,
                                                                    pageIndex = page,
                                                                    totalPagesInChapter = totalPages,
                                                                    progressPercent = percent
                                                                )
                                                            }
                                                        }
                                                        openBook(
                                                            doc = active.document,
                                                            tokens = tokens,
                                                            startChapter = savedPosition?.chapterIndex ?: 0,
                                                            startPage = savedPosition?.pageIndex ?: 0
                                                        )
                                                    }
                                                },
                                                update = { view ->
                                                    readerViewRef = view
                                                    view.updateTheme(tokens)
                                                    view.setCssBrightness(activeCssBrightness)
                                                    view.keepScreenOn = settings.appearance.keepScreenOn
                                                    view.onBottomCenterTap = { toggleReaderOverlay() }
                                                    view.brightnessSwipeEnabled = settings.appearance.brightnessSwipeEnabled
                                                    view.onBrightnessDragStart = handleBrightnessDragStart
                                                    view.onBrightnessDelta = { delta ->
                                                        handleBrightnessDelta(delta)
                                                        val updatedLevel = customWindowBrightness
                                                        if (updatedLevel != null) {
                                                            view.setCssBrightness(BrightnessController.cssBrightness(updatedLevel))
                                                        }
                                                    }
                                                    view.onBrightnessDragEnd = handleBrightnessDragEnd
                                                    view.chapterBookmarksProvider = bookmarksProvider
                                                    view.onSelectionChanged = selectionChangedHandler
                                                    view.onBookmarkTapped = bookmarkTapHandler
                                                },
                                                onRelease = { view ->
                                                    if (readerViewRef === view) readerViewRef = null
                                                    view.destroyViews()
                                                },
                                                modifier = Modifier.fillMaxSize()
                                            )

                                            brightnessOverlayValue?.let { level ->
                                                val percent = BrightnessController.toPercent(level)
                                                val isCssZone = BrightnessController.isCssDimmed(level)
                                                val barFraction = if (isCssZone) {
                                                    BrightnessController.cssBrightness(level)
                                                } else {
                                                    level.coerceIn(0.01f, 1f)
                                                }
                                                val indicatorDim = if (isCssZone) {
                                                    BrightnessController.cssBrightness(level).coerceAtLeast(0.35f)
                                                } else {
                                                    1f
                                                }
                                                Column(
                                                    horizontalAlignment = Alignment.CenterHorizontally,
                                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                                    modifier = Modifier
                                                        .align(Alignment.CenterStart)
                                                        .padding(start = 16.dp)
                                                        .clip(RoundedCornerShape(16.dp))
                                                        .background(
                                                            dimComposeColor(Color(tokens.surface), indicatorDim)
                                                                .copy(alpha = 0.90f)
                                                        )
                                                        .border(
                                                            1.dp,
                                                            dimComposeColor(Color(tokens.accent), indicatorDim)
                                                                .copy(alpha = 0.45f),
                                                            RoundedCornerShape(16.dp)
                                                        )
                                                        .padding(horizontal = 10.dp, vertical = 12.dp)
                                                ) {
                                                    if (isCssZone) {
                                                        Text(
                                                            text = "CSS",
                                                            color = dimComposeColor(Color(tokens.textSecondary), indicatorDim),
                                                            fontSize = 9.sp
                                                        )
                                                    }
                                                    Box(
                                                        contentAlignment = Alignment.BottomCenter,
                                                        modifier = Modifier
                                                            .width(6.dp)
                                                            .height(140.dp)
                                                            .clip(RoundedCornerShape(3.dp))
                                                            .background(Color(tokens.textSecondary).copy(alpha = 0.25f))
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .fillMaxHeight(barFraction.coerceIn(0.01f, 1f))
                                                                .clip(RoundedCornerShape(3.dp))
                                                                .background(
                                                                    dimComposeColor(
                                                                        Color(tokens.accent),
                                                                        if (isCssZone) indicatorDim * 0.75f else 1f
                                                                    )
                                                                )
                                                        )
                                                    }
                                                    Text(
                                                        text = "$percent%",
                                                        color = dimComposeColor(Color(tokens.textPrimary), indicatorDim),
                                                        fontSize = 11.sp
                                                    )
                                                }
                                            }
                                        }

                                        if (settings.library.canShowReaderProgress) {
                                            val summary = remember(
                                                active.document,
                                                liveChapter,
                                                livePage,
                                                liveTotalPages,
                                                measuredChapterPages
                                            ) {
                                                estimateBookPageSummary(
                                                    document = active.document,
                                                    chapterIndex = liveChapter,
                                                    pageIndex = livePage,
                                                    totalPagesInChapter = liveTotalPages,
                                                    measuredChapterPages = measuredChapterPages
                                                )
                                            }
                                            val clampedPercent = livePercent.coerceIn(0, 100)
                                            val leftText = formatReaderProgressLeft(
                                                summary = summary,
                                                showTotalPages = settings.library.showReaderTotalPages,
                                                showChapterPages = settings.library.showReaderChapterPages
                                            )
                                            val rightText = if (settings.library.showReaderPercent) "$clampedPercent%" else ""

                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .background(readerBgColor)
                                                    .clickable { toggleReaderOverlay() }
                                            ) {
                                                LinearProgressIndicator(
                                                    progress = { clampedPercent / 100f },
                                                    color = readerAccentColor,
                                                    trackColor = readerTextColor.copy(alpha = 0.14f),
                                                    drawStopIndicator = {},
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .height(2.dp)
                                                )
                                                if (leftText.isNotEmpty() || rightText.isNotEmpty()) {
                                                    Row(
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(horizontal = 12.dp, vertical = 3.dp)
                                                    ) {
                                                        Text(
                                                            text = leftText,
                                                            color = readerTextColor.copy(alpha = 0.65f),
                                                            fontSize = 11.sp
                                                        )
                                                        Text(
                                                            text = rightText,
                                                            color = readerTextColor.copy(alpha = 0.65f),
                                                            fontSize = 11.sp
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    // Контекстная панель плагинов работы с выделенным текстом
                                    activeSelection?.let { sel ->
                                        val selectionCtx = TextSelectionContext(
                                            bookId = active.bookId,
                                            bookTitle = overlayTitle,
                                            chapterIndex = sel.chapterIndex,
                                            pageIndex = sel.pageIndex,
                                            totalPagesInChapter = sel.totalPagesInChapter,
                                            selectedText = sel.text,
                                            startOffset = sel.startOffset,
                                            endOffset = sel.endOffset,
                                            bookLanguage = active.document.language
                                        )
                                        val availableActions = textActionPlugins.filter { it.isAvailable(selectionCtx) }
                                        TextSelectionContextMenu(
                                            selection = sel,
                                            actions = availableActions,
                                            tokens = tokens,
                                            onActionClick = { action ->
                                                readerViewRef?.clearSelection()
                                                activeSelection = null
                                                runTextAction(action, selectionCtx)
                                            }
                                        )
                                    }

                                    ReaderOverlay(
                                        visible = readerOverlayVisible,
                                        bookTitle = overlayTitle,
                                        bookAuthors = overlayAuthors,
                                        document = active.document,
                                        currentChapterIndex = liveChapter,
                                        currentPageIndex = livePage,
                                        totalPagesInChapter = liveTotalPages,
                                        currentPercent = livePercent,
                                        measuredChapterPages = measuredChapterPages,
                                        tokens = tokens,
                                        host = host,
                                        registry = screenRegistry,
                                        currentRoute = currentRoute,
                                        applyStatusBarPadding = !reserveStatusBarSpace,
                                        applyNavigationBarPadding = !reserveActionBarSpace,
                                        onDismiss = { readerOverlayVisible = false },
                                        onBackToShelf = {
                                            readerOverlayVisible = false
                                            setOpenedBook(null)
                                            currentRouteKey = AppRoute.Bookshelf.toStorageKey()
                                            progressByBookId = progressStore.loadAll()
                                            lastActiveBookId = progressStore.getLastActiveBookId()
                                        },
                                        onToggleDarkLight = {
                                            val targetThemeId = if (tokens.isDark) "light" else "dark"
                                            val updated = settings.copy(
                                                appearance = settings.appearance.copy(
                                                    useSystemTheme = false,
                                                    themeId = targetThemeId
                                                )
                                            )
                                            settings = updated
                                            settingsStore.save(updated)
                                        },
                                        onNavigate = navigateTo,
                                        onSeekTo = { target ->
                                            readerViewRef?.seekToPosition(
                                                chapterIndex = target.chapterIndex,
                                                pageFraction = target.pageFractionInChapter
                                            )
                                        },
                                        onOpenBookmarks = if (bookmarkPlugin != null) {
                                            {
                                                readerOverlayVisible = false
                                                bookmarksListVisible = true
                                            }
                                        } else {
                                            null
                                        }
                                    )

                                    tappedBookmark?.let { bm ->
                                        BookmarkDeleteOverlay(
                                            bookmark = bm,
                                            tokens = tokens,
                                            onConfirmDelete = {
                                                tappedBookmark = null
                                                scope.launch {
                                                    if (bookmarkPlugin != null) {
                                                        withContext(Dispatchers.IO) {
                                                            bookmarkPlugin.deleteBookmark(bm.id)
                                                        }
                                                        bookBookmarks = withContext(Dispatchers.IO) {
                                                            bookmarkPlugin.getBookmarksForBook(active.bookId)
                                                        }
                                                        if (!settings.notifications.hideAll) {
                                                            readerToast = getString(R.string.bookmark_deleted)
                                                        }
                                                    }
                                                }
                                            },
                                            onDismiss = { tappedBookmark = null }
                                        )
                                    }

                                    translationState?.let { tState ->
                                        TranslationOverlay(
                                            state = tState,
                                            tokens = tokens,
                                            onCopyTranslation = { copyToClipboard(it) },
                                            onRetry = {
                                                lastTranslateRequest?.let { [action, ctx] ->
                                                    runTextAction(action, ctx)
                                                }
                                            },
                                            onDismiss = { translationState = null }
                                        )
                                    }

                                    if (bookmarksListVisible) {
                                        BookBookmarksOverlay(
                                            bookTitle = overlayTitle,
                                            bookmarks = bookBookmarks,
                                            tokens = tokens,
                                            onBookmarkSelect = { bm ->
                                                bookmarksListVisible = false
                                                readerViewRef?.jumpToBookmark(
                                                    chapterIndex = bm.chapterIndex,
                                                    startOffset = bm.startOffset,
                                                    fallbackPage = bm.pageIndex
                                                )
                                            },
                                            onUpdateNote = { bm, note ->
                                                scope.launch {
                                                    if (bookmarkPlugin != null) {
                                                        withContext(Dispatchers.IO) {
                                                            bookmarkPlugin.updateBookmarkNote(bm.id, note)
                                                        }
                                                        bookBookmarks = withContext(Dispatchers.IO) {
                                                            bookmarkPlugin.getBookmarksForBook(active.bookId)
                                                        }
                                                    }
                                                }
                                            },
                                            onDeleteBookmark = { bm ->
                                                scope.launch {
                                                    if (bookmarkPlugin != null) {
                                                        withContext(Dispatchers.IO) {
                                                            bookmarkPlugin.deleteBookmark(bm.id)
                                                        }
                                                        bookBookmarks = withContext(Dispatchers.IO) {
                                                            bookmarkPlugin.getBookmarksForBook(active.bookId)
                                                        }
                                                    }
                                                }
                                            },
                                            onDismiss = { bookmarksListVisible = false }
                                        )
                                    }

                                    readerToast?.let { msg ->
                                        val pillShape = RoundedCornerShape(18.dp)
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.BottomCenter)
                                                .padding(bottom = 44.dp, start = 20.dp, end = 20.dp)
                                                .clip(pillShape)
                                                .background(Color(tokens.surface).copy(alpha = 0.94f))
                                                .border(1.dp, Color(tokens.accent).copy(alpha = 0.45f), pillShape)
                                                .padding(horizontal = 14.dp, vertical = 8.dp)
                                        ) {
                                            Text(
                                                text = msg,
                                                color = Color(tokens.textPrimary),
                                                fontSize = 13.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        isOpeningBook -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                CircularProgressIndicator(color = Color(tokens.accent))
                                Text(
                                    text = stringResource(R.string.shelf_opening_book),
                                    color = Color(tokens.textSecondary),
                                    fontSize = 15.sp
                                )
                            }
                        }
                        currentRoute == AppRoute.Settings -> {
                            SettingsScreen(
                                settings = settings,
                                tokens = tokens,
                                availableThemes = availableThemes,
                                themeStore = themeStore,
                                host = host,
                                registry = screenRegistry,
                                currentRoute = currentRoute,
                                onSettingsChange = { updated ->
                                    settings = updated
                                    settingsStore.save(updated)
                                },
                                onThemeEdited = { edited ->
                                    themeStore.saveTheme(edited)
                                    themeRevision++
                                },
                                onThemeImported = { imported ->
                                    val updated = settings.copy(
                                        appearance = settings.appearance.copy(
                                            themeId = imported.id,
                                            useSystemTheme = false
                                        )
                                    )
                                    settings = updated
                                    settingsStore.save(updated)
                                    themeRevision++
                                },
                                onThemeReset = { themeId ->
                                    val fallback = themeStore.resetOrDeleteTheme(themeId, host)
                                    if (!settings.appearance.useSystemTheme && settings.appearance.themeId != fallback.id) {
                                        val updated = settings.copy(
                                            appearance = settings.appearance.copy(themeId = fallback.id)
                                        )
                                        settings = updated
                                        settingsStore.save(updated)
                                    }
                                    themeRevision++
                                },
                                onLanguageChange = { newLang ->
                                    val updated = settings.copy(
                                        appearance = settings.appearance.copy(languageTag = newLang)
                                    )
                                    settings = updated
                                    settingsStore.save(updated)
                                    recreate()
                                },
                                onNavigate = navigateTo,
                                onBack = { navigateTo(AppRoute.Bookshelf) },
                                requestedSection = settingsSectionRequest,
                                settingsStore = settingsStore,
                                onStartTutorial = if (tutorialPlugin != null) {
                                    { startGuidedTutorial() }
                                } else {
                                    null
                                }
                            )
                        }
                        currentRoute is AppRoute.Plugin -> {
                            val plugin = host.getNavigablePlugin(currentRoute.routeId)
                            val screen = screenRegistry.getScreen(currentRoute.routeId)
                            if (plugin != null && screen != null) {
                                screen(
                                    PluginScreenContext(
                                        host = host,
                                        plugin = plugin,
                                        registry = screenRegistry,
                                        settings = settings,
                                        tokens = tokens,
                                        stateStore = pluginStateStore,
                                        currentRoute = currentRoute,
                                        onSettingsChange = { updated ->
                                            settings = updated
                                            settingsStore.save(updated)
                                        },
                                        onNavigate = navigateTo,
                                        onBackToShelf = { navigateTo(AppRoute.Bookshelf) },
                                        onOpenBook = { book ->
                                            if (!isOpeningBook) {
                                                isOpeningBook = true
                                                scope.launch {
                                                    try {
                                                        val bookId = book.bookId
                                                        val matchedUri = book.fileUri.ifBlank {
                                                            shelf.firstOrNull { it.id == bookId }?.fileUri.orEmpty()
                                                        }
                                                        val openResult = withContext(Dispatchers.IO) {
                                                            progressStore.markActive(bookId, matchedUri) to
                                                                libraryStore.touchAddedAt(bookId, matchedUri)
                                                        }
                                                        progressByBookId = openResult.first
                                                        shelf = openResult.second
                                                        lastActiveBookId = bookId
                                                        setOpenedBook(book.copy(fileUri = matchedUri))
                                                    } finally {
                                                        isOpeningBook = false
                                                    }
                                                }
                                            }
                                        },
                                        onBookFileAdded = { fileUri, fileName, metaHint ->
                                            shelf = syncManager.importBook(fileUri, fileName, metaHint)
                                        },
                                        onBookFileRemoved = { fileUri ->
                                            val removedId = shelf.firstOrNull { it.fileUri == fileUri }?.id
                                            shelf = syncManager.removeBookByUri(fileUri)
                                            if (removedId != null) {
                                                progressByBookId = withContext(Dispatchers.IO) {
                                                    progressStore.removeBook(removedId)
                                                }
                                                lastActiveBookId = progressStore.getLastActiveBookId()
                                            }
                                        }
                                    )
                                )
                            } else {
                                Text(
                                    text = stringResource(R.string.plugin_screen_missing),
                                    color = Color(tokens.accent),
                                    fontSize = 18.sp,
                                    modifier = Modifier.padding(24.dp)
                                )
                            }
                        }
                        else -> {
                            BookshelfScreen(
                                books = shelf,
                                viewMode = settings.library.viewMode,
                                gridColumns = settings.library.gridColumns,
                                defaultSort = settings.library.defaultSort,
                                notifications = settings.notifications,
                                isSyncing = isSyncing,
                                statusMessage = shelfStatus,
                                tokens = tokens,
                                host = host,
                                registry = screenRegistry,
                                currentRoute = currentRoute,
                                showProgress = settings.library.showProgress,
                                readingProgress = progressByBookId,
                                onBookClick = { openLibraryBook(it) },
                                onBookShare = { shareLibraryBook(it) },
                                onBookDelete = { deleteLibraryBook(it) },
                                onAddBooksClick = { addBooksLauncher.launch(arrayOf("*/*")) },
                                onSyncClick = { runSync(showSummary = true) },
                                onDismissStatus = { shelfStatus = null },
                                onNavigate = navigateTo
                            )
                        }
                    }
                }

                if (showTutorialWelcome && tutorialPlugin != null) {
                    TutorialWelcomeDialog(
                        tokens = tokens,
                        onStartTutorial = { startGuidedTutorial() },
                        onAddFolders = {
                            dismissTutorialForever()
                            openSettingsSection(SettingsSection.LIBRARY)
                        },
                        onImportBackup = {
                            dismissTutorialForever()
                            openSettingsSection(null)
                        },
                        onDismissForever = { dismissTutorialForever() }
                    )
                }

                val currentStepIdx = activeTutorialStepIndex
                if (currentStepIdx != null && tutorialPlugin != null && openedBook == null) {
                    val step = tutorialPlugin.steps.getOrNull(currentStepIdx)
                    if (step != null) {
                        val sampleBook = tutorialSampleBookUri?.let { uri ->
                            shelf.firstOrNull { it.fileUri == uri }
                        }
                        val isStepCompleted = !step.requiresAction ||
                            tutorialTargets.interactionCount(step.targetId) > 0
                        TutorialSpotlightOverlay(
                            step = step,
                            stepIndex = currentStepIdx,
                            totalSteps = tutorialPlugin.steps.size,
                            targetRect = tutorialTargets.get(step.targetId),
                            isStepCompleted = isStepCompleted,
                            tokens = tokens,
                            canOpenSampleBook = sampleBook != null,
                            onTrySampleBook = {
                                if (sampleBook != null) {
                                    tutorialTargets.notifyInteraction(DefaultTutorialPlugin.TARGET_FIRST_BOOK)
                                    openLibraryBook(sampleBook)
                                }
                            },
                            onPrev = {
                                activeTutorialStepIndex = (currentStepIdx - 1).coerceAtLeast(0)
                            },
                            onNext = {
                                if (currentStepIdx >= tutorialPlugin.steps.lastIndex) {
                                    dismissTutorialForever()
                                    navigateTo(AppRoute.Bookshelf)
                                } else {
                                    activeTutorialStepIndex = currentStepIdx + 1
                                }
                            },
                            onSkip = {
                                if (currentStepIdx >= tutorialPlugin.steps.lastIndex) {
                                    dismissTutorialForever()
                                    navigateTo(AppRoute.Bookshelf)
                                } else {
                                    activeTutorialStepIndex = currentStepIdx + 1
                                }
                            },
                            onExit = { dismissTutorialForever() }
                        )
                    }
                }
                }
            }
            }
        }
    }
}

private fun resolveDisplayName(context: Context, uri: Uri): String {
    val queried = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()?.trim()?.ifBlank { null }
    if (queried != null) return queried
    return uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null } ?: "book"
}

private fun resolveShareUri(context: Context, book: LibraryBook): Uri? {
    if (book.fileUri.startsWith("content://")) {
        return book.fileUri.toUri()
    }
    val sourceFile = File(book.fileUri)
    if (!sourceFile.exists() || !sourceFile.isFile) return null
    val authority = "${context.packageName}.fileprovider"
    return runCatching {
        FileProvider.getUriForFile(context, authority, sourceFile)
    }.getOrElse {
        // Fallback: копируем во временную папку shared_books внутри cacheDir,
        // если путь не покрыт напрямую правилами FileProvider
        val shareDir = File(context.cacheDir, "shared_books").apply {
            if (!exists()) {
                val created = mkdirs()
                if (!created && !exists()) return null
            }
        }
        val target = File(shareDir, book.fileName.ifBlank { sourceFile.name })
        sourceFile.copyTo(target, overwrite = true)
        FileProvider.getUriForFile(context, authority, target)
    }
}

private fun inferShareMimeType(fileName: String): String {
    val lower = fileName.lowercase()
    return when {
        lower.endsWith(".epub") -> "application/epub+zip"
        lower.endsWith(".fb2.zip") || lower.endsWith(".zip") -> "application/zip"
        lower.endsWith(".fb2") -> "application/x-fictionbook+xml"
        lower.endsWith(".pdf") -> "application/pdf"
        lower.endsWith(".txt") -> "text/plain"
        else -> "*/*"
    }
}

private fun dimComposeColor(color: Color, factor: Float): Color {
    val clamped = factor.coerceIn(0.01f, 1f)
    if (clamped >= 0.999f) return color
    return Color(
        red = (color.red * clamped).coerceIn(0f, 1f),
        green = (color.green * clamped).coerceIn(0f, 1f),
        blue = (color.blue * clamped).coerceIn(0f, 1f),
        alpha = color.alpha
    )
}
