package com.moreader

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import com.moreader.core.PluginHost
import com.moreader.epub.readium.ReadiumEpubPlugin
import com.moreader.plugin.catalog.opds.DefaultOpdsPlugin
import com.moreader.plugin.parser.fb2.Fb2Plugin
import com.moreader.plugin.renderer.webview.BookWebView
import com.moreader.plugin.theme.defaultdark.DefaultDarkThemePlugin
import com.moreader.plugin.theme.defaultlight.DefaultLightThemePlugin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class MainActivity : ComponentActivity() {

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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val settingsStore = JsonSettingsStore(applicationContext)
        val libraryStore = LibraryStore(applicationContext)
        val themeStore = ThemeStore(applicationContext)

        val host = PluginHost()
        host.loadPlugin(DefaultDarkThemePlugin())
        host.loadPlugin(DefaultLightThemePlugin())
        host.loadPlugin(ReadiumEpubPlugin(applicationContext))
        host.loadPlugin(Fb2Plugin())
        host.loadPlugin(DefaultOpdsPlugin())

        val syncManager = LibrarySyncManager(applicationContext, host, libraryStore)
        val screenRegistry = createPluginScreenRegistry()

        setContent {
            var settings by remember { mutableStateOf(settingsStore.load()) }
            var themeRevision by remember { mutableIntStateOf(0) }
            val systemDark = isSystemInDarkTheme()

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

            SideEffect {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = !tokens.isDark
                controller.isAppearanceLightNavigationBars = !tokens.isDark
            }

            var currentRouteKey by rememberSaveable { mutableStateOf(AppRoute.Bookshelf.toStorageKey()) }
            val currentRoute = AppRoute.fromStorageKey(currentRouteKey)
            val pluginStateStore = remember { PluginStateStore() }
            var shelf by remember { mutableStateOf(libraryStore.loadAll()) }
            var hasStorageAccess by remember { mutableStateOf(StorageAccessHelper.hasAllFilesAccess(applicationContext)) }
            var isSyncing by remember { mutableStateOf(false) }
            var isOpeningBook by remember { mutableStateOf(false) }
            var shelfStatus by remember { mutableStateOf<String?>(null) }
            var openedBook by remember { mutableStateOf<ShelfBook?>(null) }
            val scope = rememberCoroutineScope()

            val navigateTo: (AppRoute) -> Unit = { route ->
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
                        val document = withContext(Dispatchers.IO) { parser.parse(bytes) }
                        openedBook = ShelfBook(fileName = book.fileName, document = document)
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

            BackHandler(enabled = openedBook != null || currentRoute != AppRoute.Bookshelf) {
                when {
                    openedBook != null -> openedBook = null
                    currentRoute != AppRoute.Bookshelf -> navigateTo(AppRoute.Bookshelf)
                }
            }

            fun onStorageAccessUpdated(grantedNow: Boolean) {
                hasStorageAccess = grantedNow
                if (grantedNow) {
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            syncManager.ensureDefaultFoldersExist()
                        }
                        runSync(showSummary = true)
                    }
                }
            }

            val allFilesLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.StartActivityForResult()
            ) {
                onStorageAccessUpdated(StorageAccessHelper.hasAllFilesAccess(applicationContext))
            }

            val legacyStorageLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestMultiplePermissions()
            ) {
                onStorageAccessUpdated(StorageAccessHelper.hasAllFilesAccess(applicationContext))
            }

            fun requestStorageAccess() {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    runCatching {
                        allFilesLauncher.launch(StorageAccessHelper.createAllFilesAccessIntent(this@MainActivity))
                    }.onFailure {
                        allFilesLauncher.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                    }
                } else {
                    legacyStorageLauncher.launch(
                        arrayOf(
                            Manifest.permission.READ_EXTERNAL_STORAGE,
                            Manifest.permission.WRITE_EXTERNAL_STORAGE
                        )
                    )
                }
            }

            LaunchedEffect(Unit) {
                hasStorageAccess = StorageAccessHelper.hasAllFilesAccess(applicationContext)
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

            CompositionLocalProvider(
                LocalDensity provides scaledDensity,
                LocalTextStyle provides baseTextStyle.copy(fontFamily = uiFontFamily)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(tokens.background))
                        .systemBarsPadding(),
                    contentAlignment = Alignment.Center
                ) {
                    val active = openedBook

                    when {
                        active != null -> {
                            AndroidView(
                                factory = { ctx ->
                                    BookWebView(ctx).apply {
                                        openBook(active.document, tokens)
                                    }
                                },
                                modifier = Modifier.fillMaxSize()
                            )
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
                                        onOpenBook = { book -> openedBook = book },
                                        onBookFileAdded = { fileUri, fileName, metaHint ->
                                            shelf = syncManager.importBook(fileUri, fileName, metaHint)
                                        },
                                        onBookFileRemoved = { fileUri ->
                                            shelf = syncManager.removeBookByUri(fileUri)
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
                                hasStorageAccess = hasStorageAccess,
                                statusMessage = shelfStatus,
                                tokens = tokens,
                                host = host,
                                registry = screenRegistry,
                                currentRoute = currentRoute,
                                onBookClick = { openLibraryBook(it) },
                                onSyncClick = { runSync(showSummary = true) },
                                onRequestStorageAccess = { requestStorageAccess() },
                                onDismissStatus = { shelfStatus = null },
                                onNavigate = navigateTo
                            )
                        }
                    }
                }
            }
        }
    }
}
