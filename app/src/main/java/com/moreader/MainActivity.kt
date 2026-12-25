package com.moreader

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Log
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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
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
import com.moreader.core.CoreEvent
import com.moreader.core.PluginHost
import com.moreader.core.ReaderCssCodec
import com.moreader.epub.readium.ReadiumEpubPlugin
import com.moreader.plugin.catalog.opds.DefaultOpdsPlugin
import com.moreader.plugin.parser.fb2.Fb2Plugin
import com.moreader.plugin.renderer.webview.BookReaderView
import com.moreader.plugin.reviews.DefaultReviewsPlugin
import com.moreader.plugin.storage.sqlite.SqliteStoragePlugin
import com.moreader.plugin.theme.defaultdark.DefaultDarkThemePlugin
import com.moreader.plugin.theme.defaultlight.DefaultLightThemePlugin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import java.io.File
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class MainActivity : ComponentActivity() {

    private val incomingBookUri = mutableStateOf<Uri?>(null)
    private var desiredShowStatusBar: Boolean = true
    private var desiredShowActionBar: Boolean = true

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && (!desiredShowStatusBar || !desiredShowActionBar)) {
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            if (!desiredShowStatusBar) controller.hide(WindowInsetsCompat.Type.statusBars())
            if (!desiredShowActionBar) controller.hide(WindowInsetsCompat.Type.navigationBars())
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

        val syncManager = LibrarySyncManager(applicationContext, host, libraryStore)
        val screenRegistry = createPluginScreenRegistry()

        setContent {
            var settings by remember { mutableStateOf(settingsStore.load()) }
            var themeRevision by remember { mutableIntStateOf(0) }
            val systemDark = isSystemInDarkTheme()

            LaunchedEffect(settings.pluginValues) {
                host.preferredStorageDriver =
                    settings.pluginValues[DefaultReviewsPlugin.PLUGIN_ID]?.get("storageDriver")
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
            var openedBook by remember { mutableStateOf<ShelfBook?>(null) }
            var readerOverlayVisible by remember { mutableStateOf(false) }
            var navBarTemporarilyRevealed by remember { mutableStateOf(false) }
            var navBarRevealToken by remember { mutableIntStateOf(0) }
            val scope = rememberCoroutineScope()

            val isReading = openedBook != null
            val reserveStatusBarSpace = !isReading || settings.appearance.showStatusBar
            val reserveActionBarSpace = settings.appearance.showActionBar
            val shouldShowStatusBar = reserveStatusBarSpace || readerOverlayVisible
            val shouldShowActionBar = reserveActionBarSpace || navBarTemporarilyRevealed || (isReading && readerOverlayVisible)

            LaunchedEffect(openedBook?.bookId, openedBook?.fileUri) {
                readerOverlayVisible = false
            }

            fun toggleReaderOverlay() {
                readerOverlayVisible = !readerOverlayVisible
            }

            fun toggleActionBarReveal() {
                if (settings.appearance.showActionBar) return
                if (navBarTemporarilyRevealed) {
                    navBarTemporarilyRevealed = false
                } else {
                    navBarTemporarilyRevealed = true
                    navBarRevealToken++
                }
            }

            LaunchedEffect(navBarRevealToken, navBarTemporarilyRevealed, settings.appearance.showActionBar) {
                if (navBarTemporarilyRevealed && !settings.appearance.showActionBar) {
                    delay(4.seconds)
                    navBarTemporarilyRevealed = false
                }
            }

            LaunchedEffect(settings.appearance.showActionBar) {
                if (settings.appearance.showActionBar) {
                    navBarTemporarilyRevealed = false
                }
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

            var customWindowBrightness by remember { mutableStateOf<Float?>(null) }
            var brightnessOverlayValue by remember { mutableStateOf<Float?>(null) }
            var isDraggingBrightness by remember { mutableStateOf(false) }

            LaunchedEffect(settings.appearance.brightnessSwipeEnabled, customWindowBrightness) {
                if (!settings.appearance.brightnessSwipeEnabled) {
                    customWindowBrightness = null
                    brightnessOverlayValue = null
                    isDraggingBrightness = false
                    BrightnessController.resetWindowBrightness(window)
                } else {
                    customWindowBrightness?.let {
                        BrightnessController.applyWindowBrightness(window, it)
                    }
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
                openedBook = null
                currentRouteKey = route.toStorageKey()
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
                        openedBook = ShelfBook(
                            fileName = book.fileName,
                            document = document,
                            bookId = bookId,
                            fileUri = book.fileUri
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
                    openedBook != null && readerOverlayVisible -> {
                        readerOverlayVisible = false
                    }
                    openedBook != null -> {
                        openedBook = null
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
                if (settings.library.scanOnStartup) {
                    runSync(showSummary = false)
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
                LocalActiveBookAction provides openActiveBookAction
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(tokens.background))
                        .then(if (reserveStatusBarSpace) Modifier.statusBarsPadding() else Modifier)
                        .then(if (reserveActionBarSpace) Modifier.navigationBarsPadding() else Modifier)
                        .pointerInput(settings.appearance.showActionBar, isReading) {
                            if (settings.appearance.showActionBar || isReading) return@pointerInput
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
                                val up = waitForUpOrCancellation(pass = PointerEventPass.Final) ?: return@awaitEachGesture
                                if (up.isConsumed) return@awaitEachGesture
                                val dx = abs(up.position.x - down.position.x)
                                val dy = abs(up.position.y - down.position.y)
                                val w = size.width.toFloat()
                                val h = size.height.toFloat()
                                if (dx < 24f && dy < 24f &&
                                    up.position.x in (w * 0.3f)..(w * 0.7f) &&
                                    up.position.y >= h * 0.75f
                                ) {
                                    toggleActionBarReveal()
                                }
                            }
                        },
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
                            val readerBgColor = remember(readerCssParams.backgroundHex, tokens.background) {
                                Color(ReaderCssCodec.parseHexColor(readerCssParams.backgroundHex) ?: tokens.background)
                            }
                            val readerTextColor = remember(readerCssParams.textHex, tokens.textSecondary) {
                                Color(ReaderCssCodec.parseHexColor(readerCssParams.textHex) ?: tokens.textSecondary)
                            }
                            val readerAccentColor = remember(readerCssParams.buttonBgHex, tokens.accent) {
                                Color(ReaderCssCodec.parseHexColor(readerCssParams.buttonBgHex) ?: tokens.accent)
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
                                                        onBottomCenterTap = { toggleReaderOverlay() }
                                                        brightnessSwipeEnabled = settings.appearance.brightnessSwipeEnabled
                                                        onBrightnessDragStart = {
                                                            val base = customWindowBrightness
                                                                ?: BrightnessController.resolveCurrentBrightness(window, this@MainActivity)
                                                            customWindowBrightness = base
                                                            isDraggingBrightness = true
                                                            brightnessOverlayValue = base
                                                        }
                                                        onBrightnessDelta = { delta ->
                                                            val base = customWindowBrightness
                                                                ?: BrightnessController.resolveCurrentBrightness(window, this@MainActivity)
                                                            val next = BrightnessController.applyDelta(base, delta)
                                                            customWindowBrightness = next
                                                            BrightnessController.applyWindowBrightness(window, next)
                                                            brightnessOverlayValue = next
                                                        }
                                                        onBrightnessDragEnd = {
                                                            isDraggingBrightness = false
                                                        }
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
                                                    view.keepScreenOn = settings.appearance.keepScreenOn
                                                    view.onBottomCenterTap = { toggleReaderOverlay() }
                                                    view.brightnessSwipeEnabled = settings.appearance.brightnessSwipeEnabled
                                                    view.onBrightnessDragStart = {
                                                        val base = customWindowBrightness
                                                            ?: BrightnessController.resolveCurrentBrightness(window, this@MainActivity)
                                                        customWindowBrightness = base
                                                        isDraggingBrightness = true
                                                        brightnessOverlayValue = base
                                                    }
                                                    view.onBrightnessDelta = { delta ->
                                                        val base = customWindowBrightness
                                                            ?: BrightnessController.resolveCurrentBrightness(window, this@MainActivity)
                                                        val next = BrightnessController.applyDelta(base, delta)
                                                        customWindowBrightness = next
                                                        BrightnessController.applyWindowBrightness(window, next)
                                                        brightnessOverlayValue = next
                                                    }
                                                    view.onBrightnessDragEnd = {
                                                        isDraggingBrightness = false
                                                    }
                                                },
                                                onRelease = { view ->
                                                    if (readerViewRef === view) readerViewRef = null
                                                    view.destroyViews()
                                                },
                                                modifier = Modifier.fillMaxSize()
                                            )

                                            brightnessOverlayValue?.let { level ->
                                                val percent = BrightnessController.toPercent(level)
                                                Column(
                                                    horizontalAlignment = Alignment.CenterHorizontally,
                                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                                    modifier = Modifier
                                                        .align(Alignment.CenterStart)
                                                        .padding(start = 16.dp)
                                                        .clip(RoundedCornerShape(16.dp))
                                                        .background(Color(tokens.surface).copy(alpha = 0.90f))
                                                        .border(
                                                            1.dp,
                                                            Color(tokens.accent).copy(alpha = 0.45f),
                                                            RoundedCornerShape(16.dp)
                                                        )
                                                        .padding(horizontal = 10.dp, vertical = 12.dp)
                                                ) {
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
                                                                .fillMaxHeight(level.coerceIn(0.01f, 1f))
                                                                .clip(RoundedCornerShape(3.dp))
                                                                .background(Color(tokens.accent))
                                                        )
                                                    }
                                                    Text(
                                                        text = "$percent%",
                                                        color = Color(tokens.textPrimary),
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
                                            openedBook = null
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
                                        }
                                    )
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
                                onBack = { navigateTo(AppRoute.Bookshelf) }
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
                                                        openedBook = book.copy(fileUri = matchedUri)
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

                    // При скрытой панели действий показываем компактную зону тапа внизу по центру,
                    // чтобы её можно было вызвать поверх любого списка/контента
                    if (!isReading && !shouldShowActionBar) {
                        Box(
                            contentAlignment = Alignment.BottomCenter,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .width(136.dp)
                                .height(26.dp)
                                .clickable { toggleActionBarReveal() }
                                .padding(bottom = 6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(42.dp)
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(Color(tokens.textSecondary).copy(alpha = 0.45f))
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
