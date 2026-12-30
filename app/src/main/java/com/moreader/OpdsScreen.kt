package com.moreader

import android.annotation.SuppressLint
import android.graphics.BitmapFactory
import android.util.Log
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.moreader.core.CatalogPlugin
import com.moreader.core.MatchedReviews
import com.moreader.core.OpdsCatalog
import com.moreader.core.OpdsEntry
import com.moreader.core.OpdsFeed
import com.moreader.core.OpdsLink
import com.moreader.core.OpdsProxyType
import com.moreader.core.OpdsSearchLink
import com.moreader.core.ReviewMatchQuery
import com.moreader.core.ReviewRecord
import com.moreader.core.ReviewTargetType
import com.moreader.core.TorProxySettings
import com.moreader.plugin.tutorial.DefaultTutorialPlugin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URI
import java.util.UUID

@SuppressLint("LocalContextGetResourceValueCall")
@Composable
fun OpdsScreen(ctx: PluginScreenContext) {
    val bg = Color(ctx.tokens.background)
    val surface = Color(ctx.tokens.surface)
    val fg = Color(ctx.tokens.textPrimary)
    val fgSecondary = Color(ctx.tokens.textSecondary)
    val accent = Color(ctx.tokens.accent)
    val errorColor = Color(ctx.tokens.error)

    val catalogPlugin = remember(ctx.plugin, ctx.host) {
        (ctx.plugin as? CatalogPlugin) ?: ctx.host.getCatalogPlugins().firstOrNull()
    }

    val context = LocalContext.current
    val historyStore = remember(context) { OpdsDownloadHistoryStore(context.applicationContext) }
    val libraryStore = remember(context) { LibraryStore(context.applicationContext) }

    val uiStateHolder = remember(ctx.stateStore, ctx.plugin.routeId) {
        ctx.stateStore.getOrPut("state:${ctx.plugin.routeId}") {
            mutableStateOf(OpdsUiState())
        }
    }
    var state by uiStateHolder

    val scope = rememberCoroutineScope()
    var activeRequestToken by remember { mutableIntStateOf(0) }
    var activeFetchJob by remember { mutableStateOf<Job?>(null) }
    var activeLoadMoreJob by remember { mutableStateOf<Job?>(null) }

    var showCatalogDialog by remember { mutableStateOf(false) }
    var editingCatalogId by remember { mutableStateOf<String?>(null) }
    var dialogUrl by remember { mutableStateOf(TextFieldValue("https://", TextRange("https://".length))) }
    var dialogTorUrl by remember { mutableStateOf("") }
    var dialogUseTor by remember { mutableStateOf(false) }
    var dialogName by remember { mutableStateOf("") }
    var dialogStatus by remember { mutableStateOf<String?>(null) }
    var dialogChecking by remember { mutableStateOf(false) }
    var dialogVerified by remember { mutableStateOf(false) }
    var showTorProxyDialog by remember { mutableStateOf(false) }
    var catalogToDelete by remember { mutableStateOf<OpdsCatalog?>(null) }
    var downloadedActionTarget by remember { mutableStateOf<Pair<String, OpdsEntry>?>(null) }
    val reviewPlugin = remember(ctx.host) { ctx.host.getActiveReviewPlugin() }
    var reviewsVersion by remember { mutableIntStateOf(0) }
    var matchedByEntryKey by remember { mutableStateOf<Map<String, MatchedReviews>>(emptyMap()) }
    var reviewEditorTarget by remember { mutableStateOf<ReviewEditorTarget?>(null) }
    var viewingMatchedDialog by remember { mutableStateOf<Pair<String, Pair<MatchedReviews, ReviewEditorTarget>>?>(null) }

    // Подтягиваем отзывы (книга / серия / автор) для всех записей текущего OPDS-фида
    LaunchedEffect(state.currentFeed, reviewPlugin, reviewsVersion) {
        val feed = state.currentFeed
        val plugin = reviewPlugin
        if (feed == null || plugin == null) {
            matchedByEntryKey = emptyMap()
            return@LaunchedEffect
        }
        matchedByEntryKey = withContext(Dispatchers.IO) {
            buildMap {
                feed.entries.forEachIndexed { index, entry ->
                    val key = opdsEntryKey(entry, index)
                    val query = if (entry.acquisitionLinks.isNotEmpty()) {
                        val [hintSeries, _] = extractSeriesHint(entry)
                        ReviewMatchQuery(
                            bookTitle = entry.title,
                            authors = entry.authors,
                            seriesName = hintSeries
                        )
                    } else {
                        val title = entry.title.trim()
                        ReviewMatchQuery(
                            authors = listOfNotNull(title.ifBlank { null }),
                            seriesName = title.ifBlank { null }
                        )
                    }
                    val matched = plugin.findMatchingReviews(query)
                    if (!matched.isEmpty) {
                        put(key, matched)
                    }
                }
            }
        }
    }

    // Синхронизируем историю скачанных книг и сопоставляем текущий фид с уже имеющимися на полке книгами
    LaunchedEffect(state.currentFeed) {
        val feed = state.currentFeed
        val catalogRootUrl = state.navStack.firstOrNull()?.url.orEmpty()
        val feedUrl = state.currentUrl.orEmpty()
        val existingKeys = withContext(Dispatchers.IO) {
            val pruned = historyStore.pruneMissing().toMutableSet()
            if (feed != null) {
                val libraryBooks = libraryStore.loadAll()
                if (libraryBooks.isNotEmpty()) {
                    feed.entries.forEachIndexed { index, entry ->
                        if (entry.acquisitionLinks.isEmpty()) return@forEachIndexed
                        val key = opdsEntryKey(entry, index)
                        if (key in pruned) return@forEachIndexed
                        val match = libraryStore.findByTitleAndAuthors(entry.title, entry.authors, libraryBooks)
                        if (match != null && BookDownloader.isReadableUri(context, match.fileUri)) {
                            historyStore.record(
                                DownloadedOpdsRecord(
                                    entryKey = key,
                                    catalogUrl = catalogRootUrl,
                                    feedUrl = feedUrl,
                                    title = entry.title,
                                    fileName = match.fileName,
                                    savedUri = match.fileUri
                                )
                            )
                            pruned.add(key)
                        }
                    }
                }
            }
            pruned.toSet()
        }
        state = state.copy(
            downloadedEntryKeys = existingKeys,
            selectedEntryIds = state.selectedEntryIds - existingKeys
        )
    }

    @SuppressLint("LocalContextGetResourceValueCall")
    fun fetchIntoStack(
        targetUrl: String,
        newStack: List<OpdsCrumb>,
        catalogName: String = state.catalogName,
        useCache: Boolean = false,
        useTor: Boolean = state.activeCatalogUseTor
    ) {
        val activeProxy = if (useTor) ctx.settings.library.torProxy else null
        val cached = if (useCache) state.feedCache[targetUrl] else null
        if (cached != null) {
            activeFetchJob?.cancel()
            activeLoadMoreJob?.cancel()
            activeRequestToken++
            state = state.copy(
                catalogName = catalogName,
                activeCatalogUseTor = useTor,
                navStack = newStack,
                currentFeed = cached,
                openedBook = null,
                isLoading = false,
                isLoadingMore = false,
                loadMoreError = null,
                error = null,
                isSelectionMode = false,
                selectedEntryIds = emptySet()
            )
            return
        }

        val plugin = catalogPlugin
        if (plugin == null) {
            state = state.copy(
                catalogName = catalogName,
                activeCatalogUseTor = useTor,
                navStack = newStack,
                openedBook = null,
                isLoading = false,
                isLoadingMore = false,
                loadMoreError = null,
                error = context.getString(R.string.opds_no_plugin)
            )
            return
        }

        activeFetchJob?.cancel()
        activeLoadMoreJob?.cancel()
        val token = ++activeRequestToken
        state = state.copy(
            catalogName = catalogName,
            activeCatalogUseTor = useTor,
            navStack = newStack,
            openedBook = null,
            isLoading = true,
            isLoadingMore = false,
            loadMoreError = null,
            error = null,
            isSelectionMode = false,
            selectedEntryIds = emptySet()
        )

        activeFetchJob = scope.launch {
            val result = try {
                Result.success(withContext(Dispatchers.IO) { plugin.fetchFeed(targetUrl, activeProxy) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e("OpdsScreen", "fetchFeed failed for $targetUrl", e)
                Result.failure(e)
            }
            if (token != activeRequestToken) return@launch
            result.onSuccess { feed ->
                val updatedStack = if (newStack.isNotEmpty() && newStack.last().title.isBlank() && feed.title.isNotBlank()) {
                    newStack.dropLast(1) + newStack.last().copy(title = feed.title)
                } else {
                    newStack
                }
                val updatedCatalogSearchLinks = when {
                    updatedStack.size == 1 -> feed.searchLinks
                    state.catalogSearchLinks.isEmpty() && feed.searchLinks.isNotEmpty() -> feed.searchLinks
                    else -> state.catalogSearchLinks
                }
                state = state.copy(
                    navStack = updatedStack,
                    currentFeed = feed,
                    catalogSearchLinks = updatedCatalogSearchLinks,
                    feedCache = state.feedCache + (targetUrl to feed),
                    isLoading = false,
                    isLoadingMore = false,
                    loadMoreError = null,
                    error = null
                )
            }.onFailure { err ->
                state = state.copy(
                    isLoading = false,
                    isLoadingMore = false,
                    error = ErrorLocalizer.format(context, err)
                )
            }
        }
    }

    @SuppressLint("LocalContextGetResourceValueCall")
    fun loadNextPage() {
        val plugin = catalogPlugin ?: return
        val currentFeed = state.currentFeed ?: return
        val currentUrl = state.currentUrl ?: return
        val nextUrl = currentFeed.nextPageUrl ?: return
        if (state.isLoading || state.isLoadingMore) return

        val activeProxy = if (state.activeCatalogUseTor) ctx.settings.library.torProxy else null
        val token = activeRequestToken
        state = state.copy(isLoadingMore = true, loadMoreError = null)
        activeLoadMoreJob?.cancel()
        activeLoadMoreJob = scope.launch {
            val result = try {
                Result.success(withContext(Dispatchers.IO) { plugin.fetchFeed(nextUrl, activeProxy) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e("OpdsScreen", "loadNextPage failed for $nextUrl", e)
                Result.failure(e)
            }
            if (token != activeRequestToken) return@launch
            result.onSuccess { nextFeed ->
                val latestFeed = state.currentFeed ?: currentFeed
                val existingKeys = latestFeed.entries.mapIndexed { idx, e -> opdsEntryKey(e, idx) }.toHashSet()
                val appended = nextFeed.entries.filterIndexed { idx, e ->
                    existingKeys.add(opdsEntryKey(e, latestFeed.entries.size + idx))
                }
                val newNextUrl = nextFeed.nextPageUrl?.takeIf { it != nextUrl && it != currentUrl }
                val mergedFeed = latestFeed.copy(
                    entries = latestFeed.entries + appended,
                    nextPageUrl = newNextUrl
                )
                state = state.copy(
                    currentFeed = mergedFeed,
                    feedCache = state.feedCache + (currentUrl to mergedFeed),
                    isLoadingMore = false,
                    loadMoreError = null
                )
            }.onFailure { err ->
                state = state.copy(
                    isLoadingMore = false,
                    loadMoreError = ErrorLocalizer.format(context, err)
                )
            }
        }
    }

    fun openCatalog(catalog: OpdsCatalog) {
        val useTor = catalog.effectiveUseTor
        val targetUrl = catalog.activeUrl
        val rootCrumb = OpdsCrumb(url = targetUrl, title = catalog.name)
        state = state.copy(
            catalogName = catalog.name,
            activeCatalogUseTor = useTor,
            navStack = listOf(rootCrumb),
            currentFeed = null,
            catalogSearchLinks = emptyList(),
            resolvedSearchLinks = emptyList(),
            resolvedSearchSourceKey = null,
            isResolvingSearch = false,
            searchResolveError = null,
            isSearchOpen = false,
            searchQuery = "",
            selectedSearchIndex = 0,
            openedBook = null,
            isLoadingMore = false,
            loadMoreError = null,
            error = null
        )
        fetchIntoStack(
            targetUrl = targetUrl,
            newStack = listOf(rootCrumb),
            catalogName = catalog.name,
            useCache = false,
            useTor = useTor
        )
    }

    fun openSubFeed(url: String, title: String) {
        val crumbTitle = title.ifBlank { url }
        val newStack = state.navStack + OpdsCrumb(url = url, title = crumbTitle)
        fetchIntoStack(url, newStack, useCache = false)
    }

    fun jumpToCrumb(index: Int) {
        if (index !in state.navStack.indices) return
        if (index == state.navStack.lastIndex && state.openedBook != null) {
            state = state.copy(openedBook = null)
            return
        }
        val targetStack = state.navStack.take(index + 1)
        val target = targetStack.last()
        fetchIntoStack(target.url, targetStack, useCache = true)
    }

    fun retryCurrentFeed() {
        val currentUrl = state.currentUrl ?: return
        fetchIntoStack(currentUrl, state.navStack, useCache = false)
    }

    @SuppressLint("LocalContextGetResourceValueCall")
    fun downloadSingle(entry: OpdsEntry, key: String, explicitLink: OpdsLink? = null) {
        val plugin = catalogPlugin ?: return
        if (state.isBusyDownloading) return

        val catalogRootUrl = state.navStack.firstOrNull()?.url.orEmpty()
        val feedUrl = state.currentUrl.orEmpty()

        val activeProxy = if (state.activeCatalogUseTor) ctx.settings.library.torProxy else null
        state = state.copy(downloadingEntryId = key, statusMessage = null)
        scope.launch {
            val res = BookDownloader.downloadAndSave(
                context = context,
                catalogPlugin = plugin,
                host = ctx.host,
                entry = entry,
                scanDirectories = ctx.settings.library.scanDirectories,
                explicitLink = explicitLink,
                proxy = activeProxy
            )
            res.fold(
                onSuccess = { saved ->
                    withContext(Dispatchers.IO) {
                        historyStore.record(
                            DownloadedOpdsRecord(
                                entryKey = key,
                                catalogUrl = catalogRootUrl,
                                feedUrl = feedUrl,
                                title = entry.title,
                                fileName = saved.fileName,
                                savedUri = saved.savedUri
                            )
                        )
                    }
                    if (!saved.alreadyInLibrary) {
                        val [hintSeries, hintIndex] = extractSeriesHint(entry)
                        ctx.onBookFileAdded(
                            saved.savedUri,
                            saved.fileName,
                            BookMetaHint(
                                title = entry.title.ifBlank { null },
                                authors = entry.authors,
                                series = hintSeries,
                                seriesIndex = hintIndex,
                                genres = entry.categories,
                                publishedDate = entry.issued
                            )
                        )
                    }
                    val remainingFailures = state.failedDownloads.filterNot { it.entryKey == key }
                    state = state.copy(
                        downloadingEntryId = null,
                        downloadedEntryKeys = state.downloadedEntryKeys + key,
                        selectedEntryIds = state.selectedEntryIds - key,
                        failedDownloads = remainingFailures,
                        isFailuresExpanded = if (remainingFailures.isEmpty()) false else state.isFailuresExpanded,
                        statusMessage = if (saved.alreadyInLibrary) {
                            context.getString(R.string.opds_already_in_library, saved.fileName)
                        } else {
                            context.getString(R.string.opds_download_saved, saved.fileName)
                        }
                    )
                },
                onFailure = { err ->
                    val reason = ErrorLocalizer.format(context, err)
                    val updatedFailures = state.failedDownloads.filterNot { it.entryKey == key } +
                        FailedDownload(entryKey = key, entry = entry, reason = reason)
                    state = state.copy(
                        downloadingEntryId = null,
                        failedDownloads = updatedFailures,
                        statusMessage = context.getString(R.string.opds_download_failed, reason)
                    )
                }
            )
        }
    }

    @SuppressLint("LocalContextGetResourceValueCall")
    fun runBatchDownloads(targets: List<Pair<String, OpdsEntry>>) {
        val plugin = catalogPlugin ?: return
        if (state.isBusyDownloading || targets.isEmpty()) return

        val catalogRootUrl = state.navStack.firstOrNull()?.url.orEmpty()
        val feedUrl = state.currentUrl.orEmpty()

        val activeProxy = if (state.activeCatalogUseTor) ctx.settings.library.torProxy else null
        state = state.copy(
            batchProgress = BatchDownloadProgress(completed = 0, total = targets.size),
            statusMessage = null
        )

        scope.launch {
            var succeeded = 0
            val attemptFailures = mutableListOf<FailedDownload>()
            val attemptedKeys = targets.map { it.first }.toSet()

            targets.forEachIndexed { idx, [key, entry] ->
                val res = BookDownloader.downloadAndSave(
                    context = context,
                    catalogPlugin = plugin,
                    host = ctx.host,
                    entry = entry,
                    scanDirectories = ctx.settings.library.scanDirectories,
                    proxy = activeProxy
                )
                res.fold(
                    onSuccess = { saved ->
                        succeeded++
                        withContext(Dispatchers.IO) {
                            historyStore.record(
                                DownloadedOpdsRecord(
                                    entryKey = key,
                                    catalogUrl = catalogRootUrl,
                                    feedUrl = feedUrl,
                                    title = entry.title,
                                    fileName = saved.fileName,
                                    savedUri = saved.savedUri
                                )
                            )
                        }
                        if (!saved.alreadyInLibrary) {
                            val [hintSeries, hintIndex] = extractSeriesHint(entry)
                            ctx.onBookFileAdded(
                                saved.savedUri,
                                saved.fileName,
                                BookMetaHint(
                                    title = entry.title.ifBlank { null },
                                    authors = entry.authors,
                                    series = hintSeries,
                                    seriesIndex = hintIndex,
                                    genres = entry.categories,
                                    publishedDate = entry.issued
                                )
                            )
                        }
                        state = state.copy(
                            downloadedEntryKeys = state.downloadedEntryKeys + key,
                            selectedEntryIds = state.selectedEntryIds - key,
                            failedDownloads = state.failedDownloads.filterNot { it.entryKey == key },
                            batchProgress = BatchDownloadProgress(completed = idx + 1, total = targets.size)
                        )
                    },
                    onFailure = { err ->
                        val reason = ErrorLocalizer.format(context, err)
                        val failedItem = FailedDownload(entryKey = key, entry = entry, reason = reason)
                        attemptFailures.add(failedItem)
                        val merged = state.failedDownloads.filterNot { it.entryKey == key } + failedItem
                        state = state.copy(
                            failedDownloads = merged,
                            batchProgress = BatchDownloadProgress(completed = idx + 1, total = targets.size)
                        )
                    }
                )
            }

            val finalFailures = state.failedDownloads.filterNot { it.entryKey in attemptedKeys } + attemptFailures
            val failedKeys = finalFailures.map { it.entryKey }.toSet()
            val allSucceeded = finalFailures.isEmpty()

            state = state.copy(
                batchProgress = null,
                failedDownloads = finalFailures,
                isFailuresExpanded = if (allSucceeded) false else state.isFailuresExpanded,
                isSelectionMode = if (allSucceeded) false else state.isSelectionMode,
                selectedEntryIds = if (allSucceeded) emptySet() else state.selectedEntryIds.intersect(failedKeys),
                statusMessage = context.getString(R.string.opds_batch_result, succeeded, attemptFailures.size)
            )
        }
    }

    fun downloadSelectedBatch() {
        val feed = state.currentFeed ?: return
        val targets = feed.entries.mapIndexedNotNull { index, entry ->
            val key = opdsEntryKey(entry, index)
            if (key in state.selectedEntryIds && entry.acquisitionLinks.isNotEmpty()) key to entry else null
        }
        runBatchDownloads(targets)
    }

    fun retryAllFailed() {
        val targets = state.failedDownloads.map { it.entryKey to it.entry }
        runBatchDownloads(targets)
    }

    @SuppressLint("LocalContextGetResourceValueCall")
    fun openDownloadedBook(entryKey: String, fallbackEntry: OpdsEntry? = null) {
        if (state.isBusyDownloading) return
        scope.launch {
            val resolved = withContext(Dispatchers.IO) {
                val fromHistory = historyStore.findByKey(entryKey)
                if (fromHistory != null) {
                    val libId = libraryStore.loadAll().firstOrNull { it.fileUri == fromHistory.savedUri }?.id
                    Triple(fromHistory.savedUri, fromHistory.fileName, libId)
                } else if (fallbackEntry != null) {
                    val match = libraryStore.findByTitleAndAuthors(fallbackEntry.title, fallbackEntry.authors)
                    if (match != null && BookDownloader.isReadableUri(context, match.fileUri)) {
                        historyStore.record(
                            DownloadedOpdsRecord(
                                entryKey = entryKey,
                                catalogUrl = state.navStack.firstOrNull()?.url.orEmpty(),
                                feedUrl = state.currentUrl.orEmpty(),
                                title = fallbackEntry.title,
                                fileName = match.fileName,
                                savedUri = match.fileUri
                            )
                        )
                        Triple(match.fileUri, match.fileName, match.id)
                    } else {
                        null
                    }
                } else {
                    null
                }
            }
            if (resolved == null) {
                state = state.copy(
                    downloadedEntryKeys = state.downloadedEntryKeys - entryKey,
                    statusMessage = context.getString(R.string.err_file_not_found),
                    statusIsError = true
                )
                return@launch
            }
            val [savedUri, fileName, knownLibraryId] = resolved
            val parser = ctx.host.getParserForFile(fileName)
            if (parser == null) {
                state = state.copy(
                    statusMessage = context.getString(R.string.err_unsupported_format, fileName),
                    statusIsError = true
                )
                return@launch
            }
            state = state.copy(downloadingEntryId = entryKey, statusMessage = null, statusIsError = false)
            val parsed = try {
                val bytes = BookDownloader.readSavedBytes(context, savedUri)
                if (bytes == null) {
                    withContext(Dispatchers.IO) { historyStore.removeByKey(entryKey) }
                    state = state.copy(
                        downloadingEntryId = null,
                        downloadedEntryKeys = state.downloadedEntryKeys - entryKey,
                        statusMessage = context.getString(R.string.err_file_not_found),
                        statusIsError = true
                    )
                    return@launch
                }
                if (bytes.isEmpty()) {
                    state = state.copy(
                        downloadingEntryId = null,
                        statusMessage = context.getString(R.string.err_empty_file),
                        statusIsError = true
                    )
                    return@launch
                }
                val [doc, bookId] = withContext(Dispatchers.IO) {
                    val parsedDoc = parser.parse(bytes)
                    val id = knownLibraryId?.takeIf { it.isNotBlank() } ?: parsedDoc.contentHash()
                    parsedDoc to id
                }
                if (doc.chapters.isEmpty() || doc.chapters.all { it.htmlBody.isBlank() }) {
                    state = state.copy(
                        downloadingEntryId = null,
                        statusMessage = context.getString(R.string.err_book_empty_content),
                        statusIsError = true
                    )
                    return@launch
                }
                Result.success(
                    ShelfBook(
                        fileName = fileName,
                        document = doc,
                        bookId = bookId,
                        fileUri = savedUri
                    )
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e("OpdsScreen", "Failed to open downloaded book '$fileName'", e)
                Result.failure(e)
            }
            state = state.copy(downloadingEntryId = null)
            parsed.onSuccess { book ->
                ctx.onOpenBook(book)
            }.onFailure { err ->
                state = state.copy(
                    statusMessage = context.getString(R.string.opds_status_error, ErrorLocalizer.format(context, err)),
                    statusIsError = true
                )
            }
        }
    }

    @SuppressLint("LocalContextGetResourceValueCall")
    fun deleteDownloadedBook(entryKey: String) {
        if (state.isBusyDownloading) return
        scope.launch {
            val record = withContext(Dispatchers.IO) { historyStore.findByKey(entryKey) }
            if (record == null) {
                state = state.copy(
                    downloadedEntryKeys = state.downloadedEntryKeys - entryKey,
                    statusMessage = context.getString(R.string.err_file_not_found)
                )
                return@launch
            }
            val deleted = BookDownloader.deleteSavedFile(context, record.savedUri)
            if (deleted) {
                withContext(Dispatchers.IO) { historyStore.removeByKey(entryKey) }
                ctx.onBookFileRemoved(record.savedUri)
                state = state.copy(
                    downloadedEntryKeys = state.downloadedEntryKeys - entryKey,
                    statusMessage = context.getString(R.string.opds_book_deleted, record.fileName)
                )
            } else {
                state = state.copy(
                    statusMessage = context.getString(R.string.err_delete_failed)
                )
            }
        }
    }

    // Если вернулись в незагруженный каталог (например, после прерванного запроса) — догружаем
    LaunchedEffect(state.navStack, state.currentFeed, state.isLoading, state.error) {
        val lastUrl = state.currentUrl
        if (lastUrl != null && state.currentFeed == null && !state.isLoading && state.error == null) {
            fetchIntoStack(lastUrl, state.navStack, useCache = true)
        }
    }

    // Сбрасываем флаги активных корутин при уходе с экрана, сохраняя стек, историю и кэш
    DisposableEffect(Unit) {
        onDispose {
            if (state.isLoading || state.isLoadingMore || state.isBusyDownloading) {
                state = state.copy(
                    isLoading = false,
                    isLoadingMore = false,
                    downloadingEntryId = null,
                    batchProgress = null
                )
            }
        }
    }

    val rawSearchLinks = state.effectiveRawSearchLinks
    val activeProxy = if (state.activeCatalogUseTor) ctx.settings.library.torProxy else null
    val searchSourceKey = remember(rawSearchLinks, activeProxy) {
        val proxyKey = activeProxy?.let { "${it.type}:${it.displayAddress}" }.orEmpty()
        proxyKey + "|" + rawSearchLinks.joinToString("|") { "${it.href}#${it.type}#${it.isOpenSearchDescription}" }
    }
    var searchResolveAttempt by remember { mutableIntStateOf(0) }
    val keyboardController = LocalSoftwareKeyboardController.current

    // Раскрываем OpenSearch XML и дедуплицируем поисковые ссылки при открытии панели поиска
    LaunchedEffect(state.isSearchOpen, searchSourceKey, searchResolveAttempt, catalogPlugin) {
        if (!state.isSearchOpen) return@LaunchedEffect
        val plugin = catalogPlugin ?: return@LaunchedEffect
        if (rawSearchLinks.isEmpty()) {
            state = state.copy(
                resolvedSearchLinks = emptyList(),
                resolvedSearchSourceKey = searchSourceKey,
                isResolvingSearch = false,
                searchResolveError = null
            )
            return@LaunchedEffect
        }
        if (state.resolvedSearchSourceKey == searchSourceKey && state.searchResolveError == null) {
            return@LaunchedEffect
        }
        val needsNetwork = rawSearchLinks.any { it.isOpenSearchDescription }
        if (needsNetwork) {
            state = state.copy(isResolvingSearch = true, searchResolveError = null)
        }
        val result = try {
            Result.success(withContext(Dispatchers.IO) { plugin.resolveSearchLinks(rawSearchLinks, activeProxy) })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.e("OpdsScreen", "resolveSearchLinks failed", e)
            Result.failure(e)
        }
        result.onSuccess { resolved ->
            val clampedIndex = state.selectedSearchIndex.coerceIn(0, (resolved.size - 1).coerceAtLeast(0))
            state = state.copy(
                resolvedSearchLinks = resolved,
                resolvedSearchSourceKey = searchSourceKey,
                selectedSearchIndex = clampedIndex,
                isResolvingSearch = false,
                searchResolveError = null
            )
        }.onFailure { err ->
            val directFallback = rawSearchLinks.filterNot { it.isOpenSearchDescription }
            state = state.copy(
                resolvedSearchLinks = directFallback,
                resolvedSearchSourceKey = if (directFallback.isNotEmpty()) searchSourceKey else null,
                isResolvingSearch = false,
                searchResolveError = if (directFallback.isEmpty()) ErrorLocalizer.format(context, err) else null
            )
        }
    }

    val activeSearchLinks = remember(
        state.resolvedSearchLinks,
        state.resolvedSearchSourceKey,
        searchSourceKey,
        rawSearchLinks
    ) {
        if (state.resolvedSearchSourceKey == searchSourceKey && state.resolvedSearchLinks.isNotEmpty()) {
            state.resolvedSearchLinks
        } else {
            rawSearchLinks.filterNot { it.isOpenSearchDescription }
        }
    }

    fun submitSearch() {
        val query = state.searchQuery.trim()
        if (query.isEmpty()) return
        val plugin = catalogPlugin ?: return
        keyboardController?.hide()

        val readyLinks = activeSearchLinks
        if (readyLinks.isNotEmpty()) {
            val chosen = readyLinks[state.selectedSearchIndex.coerceIn(0, readyLinks.lastIndex)]
            val searchUrl = plugin.buildSearchUrl(chosen, query)
            state = state.copy(isSearchOpen = false, searchResolveError = null)
            openSubFeed(searchUrl, "🔍 $query")
            return
        }

        if (rawSearchLinks.isEmpty() || state.isResolvingSearch) return
        state = state.copy(isResolvingSearch = true, searchResolveError = null)
        scope.launch {
            val res = try {
                Result.success(withContext(Dispatchers.IO) { plugin.resolveSearchLinks(rawSearchLinks, activeProxy) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e("OpdsScreen", "submitSearch resolve failed", e)
                Result.failure(e)
            }
            res.onSuccess { resolved ->
                if (resolved.isEmpty()) {
                    state = state.copy(
                        isResolvingSearch = false,
                        searchResolveError = context.getString(R.string.err_not_opds_feed, "opensearch")
                    )
                    return@onSuccess
                }
                val idx = state.selectedSearchIndex.coerceIn(0, resolved.lastIndex)
                val searchUrl = plugin.buildSearchUrl(resolved[idx], query)
                state = state.copy(
                    resolvedSearchLinks = resolved,
                    resolvedSearchSourceKey = searchSourceKey,
                    selectedSearchIndex = idx,
                    isResolvingSearch = false,
                    searchResolveError = null,
                    isSearchOpen = false
                )
                openSubFeed(searchUrl, "🔍 $query")
            }.onFailure { err ->
                state = state.copy(
                    isResolvingSearch = false,
                    searchResolveError = ErrorLocalizer.format(context, err)
                )
            }
        }
    }

    val handleBack: () -> Unit = {
        when {
            state.openedBook != null -> {
                state = state.copy(openedBook = null)
            }
            state.isSelectionMode -> {
                state = state.copy(isSelectionMode = false, selectedEntryIds = emptySet())
            }
            state.isSearchOpen -> {
                keyboardController?.hide()
                state = state.copy(isSearchOpen = false)
            }
            state.canGoBack -> {
                val previousStack = state.navStack.dropLast(1)
                fetchIntoStack(previousStack.last().url, previousStack, useCache = true)
            }
            state.isInCatalog -> {
                activeFetchJob?.cancel()
                activeLoadMoreJob?.cancel()
                activeRequestToken++
                state = state.copy(
                    catalogName = "",
                    activeCatalogUseTor = false,
                    navStack = emptyList(),
                    currentFeed = null,
                    catalogSearchLinks = emptyList(),
                    resolvedSearchLinks = emptyList(),
                    resolvedSearchSourceKey = null,
                    isResolvingSearch = false,
                    searchResolveError = null,
                    isSearchOpen = false,
                    searchQuery = "",
                    selectedSearchIndex = 0,
                    openedBook = null,
                    isLoading = false,
                    isLoadingMore = false,
                    loadMoreError = null,
                    error = null,
                    isSelectionMode = false,
                    selectedEntryIds = emptySet()
                )
            }
            else -> ctx.onBackToShelf()
        }
    }

    BackHandler(onBack = handleBack)

    val downloadableKeysInFeed = remember(state.currentFeed) {
        state.currentFeed?.entries?.mapIndexedNotNull { index, entry ->
            if (entry.acquisitionLinks.isNotEmpty()) opdsEntryKey(entry, index) else null
        }.orEmpty()
    }
    val hasDownloadableBooks = downloadableKeysInFeed.isNotEmpty()
    val untitledLabel = stringResource(R.string.opds_untitled)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
            .padding(horizontal = 16.dp)
    ) {
        AppTopBar(
            title = when {
                state.openedBook != null -> state.openedBook!!.second.title.ifBlank { untitledLabel }
                state.isSelectionMode -> stringResource(R.string.opds_selected_count, state.selectedEntryIds.size)
                state.isInCatalog -> state.navStack.lastOrNull()?.title?.ifBlank { state.catalogName } ?: state.catalogName
                else -> stringResource(R.string.menu_opds)
            },
            tokens = ctx.tokens,
            host = ctx.host,
            registry = ctx.registry,
            currentRoute = ctx.currentRoute,
            onNavigate = ctx.onNavigate,
            onBack = handleBack,
            actions = {
                if (!state.isInCatalog) {
                    val tutorialTargets = LocalTutorialTargets.current
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.tutorialTarget(DefaultTutorialPlugin.TARGET_OPDS_ACTIONS)
                    ) {
                        Text(
                            text = stringResource(R.string.opds_tor_badge),
                            color = accent,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                                .clickable {
                                    tutorialTargets?.notifyInteraction(DefaultTutorialPlugin.TARGET_OPDS_ACTIONS)
                                    showTorProxyDialog = true
                                }
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                        Text(
                            text = stringResource(R.string.settings_add_plus),
                            color = accent,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clickable {
                                    tutorialTargets?.notifyInteraction(DefaultTutorialPlugin.TARGET_OPDS_ACTIONS)
                                    editingCatalogId = null
                                    dialogUrl = TextFieldValue("https://", TextRange("https://".length))
                                    dialogTorUrl = ""
                                    dialogUseTor = false
                                    dialogName = ""
                                    dialogStatus = null
                                    dialogChecking = false
                                    dialogVerified = false
                                    showCatalogDialog = true
                                }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                    }
                } else if (state.openedBook == null && state.batchProgress == null) {
                    if (rawSearchLinks.isNotEmpty() && !state.isSelectionMode) {
                        Text(
                            text = stringResource(R.string.opds_search),
                            color = if (state.isSearchOpen) bg else accent,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (state.isSearchOpen) accent else Color.Transparent)
                                .clickable {
                                    val nextOpen = !state.isSearchOpen
                                    if (!nextOpen) keyboardController?.hide()
                                    state = state.copy(isSearchOpen = nextOpen)
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    if (hasDownloadableBooks) {
                        Text(
                            text = stringResource(
                                if (state.isSelectionMode) R.string.action_cancel else R.string.opds_select_mode
                            ),
                            color = accent,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clickable {
                                    state = if (state.isSelectionMode) {
                                        state.copy(isSelectionMode = false, selectedEntryIds = emptySet())
                                    } else {
                                        state.copy(
                                            isSelectionMode = true,
                                            isSearchOpen = false,
                                            selectedEntryIds = emptySet()
                                        )
                                    }
                                }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        )

        if (state.isInCatalog) {
            OpdsBreadcrumbs(
                crumbs = state.navStack,
                openedBookTitle = state.openedBook?.second?.title?.ifBlank { untitledLabel },
                fg = fg,
                fgSecondary = fgSecondary,
                accent = accent,
                onCrumbClick = { idx -> jumpToCrumb(idx) }
            )
        }

        if (state.isInCatalog && state.openedBook == null && state.isSearchOpen && rawSearchLinks.isNotEmpty()) {
            OpdsSearchBar(
                query = state.searchQuery,
                searchLinks = activeSearchLinks,
                selectedIndex = state.selectedSearchIndex,
                isResolving = state.isResolvingSearch,
                resolveError = state.searchResolveError,
                bg = bg,
                surface = surface,
                fg = fg,
                fgSecondary = fgSecondary,
                accent = accent,
                errorColor = errorColor,
                onQueryChange = { state = state.copy(searchQuery = it) },
                onSelectIndex = { state = state.copy(selectedSearchIndex = it) },
                onSubmit = { submitSearch() },
                onRetryResolve = {
                    state = state.copy(resolvedSearchSourceKey = null, searchResolveError = null)
                    searchResolveAttempt++
                },
                onClose = {
                    keyboardController?.hide()
                    state = state.copy(isSearchOpen = false)
                }
            )
        }

        val notif = ctx.settings.notifications
        if (state.failedDownloads.isNotEmpty() && state.openedBook == null && notif.canShowErrors) {
            FailedDownloadsBanner(
                failures = state.failedDownloads,
                statusMessage = state.statusMessage,
                expanded = state.isFailuresExpanded,
                isBusy = state.isBusyDownloading,
                fg = fg,
                fgSecondary = fgSecondary,
                accent = accent,
                errorColor = errorColor,
                onToggleExpanded = {
                    state = state.copy(isFailuresExpanded = !state.isFailuresExpanded)
                },
                onRetryAll = { retryAllFailed() },
                onRetrySingle = { item -> downloadSingle(item.entry, item.entryKey) },
                onDismiss = {
                    state = state.copy(
                        failedDownloads = emptyList(),
                        isFailuresExpanded = false,
                        statusMessage = null
                    )
                }
            )
        } else if (
            state.statusMessage != null &&
            ((state.statusIsError && notif.canShowErrors) || (state.openedBook == null && notif.canShowDownloadInfo))
        ) {
            state.statusMessage?.let { msg ->
                val bannerColor = if (state.statusIsError) errorColor else accent
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(bannerColor.copy(alpha = 0.14f))
                        .border(1.dp, bannerColor.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = msg,
                        color = fg,
                        fontSize = 13.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    Text(
                        text = "✕",
                        color = if (state.statusIsError) errorColor else fgSecondary,
                        fontSize = 14.sp,
                        modifier = Modifier
                            .clickable { state = state.copy(statusMessage = null, statusIsError = false) }
                            .padding(4.dp)
                    )
                }
            }
        }

        if (!state.isInCatalog) {
            OpdsCatalogList(
                catalogs = ctx.settings.library.opdsCatalogs,
                bg = bg,
                fg = fg,
                fgSecondary = fgSecondary,
                accent = accent,
                onOpen = { openCatalog(it) },
                onToggleTor = { catalog ->
                    if (!catalog.hasTorUrl || !catalog.hasRegularUrl) return@OpdsCatalogList
                    val updated = ctx.settings.library.opdsCatalogs.map {
                        if (it.id == catalog.id) it.copy(useTor = !it.useTor) else it
                    }
                    ctx.onSettingsChange(
                        ctx.settings.copy(library = ctx.settings.library.copy(opdsCatalogs = updated))
                    )
                },
                onEdit = { catalog ->
                    editingCatalogId = catalog.id
                    dialogUrl = TextFieldValue(catalog.url, TextRange(catalog.url.length))
                    dialogTorUrl = catalog.torUrl
                    dialogUseTor = catalog.effectiveUseTor
                    dialogName = catalog.name
                    dialogStatus = null
                    dialogChecking = false
                    dialogVerified = true
                    showCatalogDialog = true
                },
                onDelete = { catalog ->
                    catalogToDelete = catalog
                }
            )
        } else if (state.openedBook != null) {
            val [bookKey, bookEntry] = state.openedBook!!
            val [hintSeries, _] = extractSeriesHint(bookEntry)
            val bookMatched = matchedByEntryKey[bookKey] ?: MatchedReviews()
            OpdsBookDetailView(
                entryKey = bookKey,
                entry = bookEntry,
                state = state,
                ctx = ctx,
                catalogPlugin = catalogPlugin,
                activeProxy = activeProxy,
                matchedReviews = bookMatched,
                canReview = reviewPlugin != null,
                bg = bg,
                fg = fg,
                fgSecondary = fgSecondary,
                accent = accent,
                onDownload = { link -> downloadSingle(bookEntry, bookKey, explicitLink = link) },
                onRead = { openDownloadedBook(bookKey, fallbackEntry = bookEntry) },
                onDelete = { deleteDownloadedBook(bookKey) },
                onAddReview = {
                    reviewEditorTarget = ReviewEditorTarget(
                        bookTitle = bookEntry.title,
                        authors = bookEntry.authors,
                        seriesName = hintSeries
                    )
                },
                onEditReview = { existing ->
                    reviewEditorTarget = ReviewEditorTarget(
                        bookId = existing.bookId,
                        bookTitle = existing.bookTitle ?: bookEntry.title,
                        authors = bookEntry.authors.ifEmpty { listOfNotNull(existing.authorName) },
                        seriesName = existing.seriesName ?: hintSeries,
                        initialType = existing.targetType,
                        editingReview = existing
                    )
                },
                onDeleteReview = { existing ->
                    val plugin = reviewPlugin ?: return@OpdsBookDetailView
                    scope.launch {
                        withContext(Dispatchers.IO) { plugin.deleteReview(existing.id) }
                        reviewsVersion++
                    }
                },
                onOpenRelated = { link ->
                    val label = link.title?.ifBlank { null } ?: bookEntry.authors.firstOrNull() ?: link.href
                    openSubFeed(link.href, label)
                }
            )
        } else {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when {
                    state.isLoading -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.align(Alignment.Center)
                        ) {
                            CircularProgressIndicator(color = accent)
                            Text(
                                text = stringResource(R.string.opds_loading),
                                color = fgSecondary,
                                fontSize = 14.sp
                            )
                        }
                    }
                    state.error != null -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(24.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.opds_status_error, state.error.orEmpty()),
                                color = fg,
                                fontSize = 14.sp
                            )
                            TextButton(onClick = { retryCurrentFeed() }) {
                                Text(
                                    text = stringResource(R.string.action_retry),
                                    color = accent,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                    state.currentFeed != null -> {
                        OpdsFeedList(
                            feed = state.currentFeed!!,
                            state = state,
                            ctx = ctx,
                            matchedByEntryKey = matchedByEntryKey,
                            fg = fg,
                            fgSecondary = fgSecondary,
                            accent = accent,
                            onNavigateFolder = { url, title -> openSubFeed(url, title) },
                            onOpenBookDetail = { key, entry ->
                                state = state.copy(openedBook = key to entry)
                            },
                            onDownloadSingle = { entry, key -> downloadSingle(entry, key) },
                            onDownloadedBookAction = { entry, key ->
                                downloadedActionTarget = key to entry
                            },
                            onLoadNextPage = { loadNextPage() },
                            onViewMatchedReviews = { entry, matched ->
                                val isBookEntry = entry.acquisitionLinks.isNotEmpty()
                                val [hintSeries, _] = extractSeriesHint(entry)
                                val editor = if (isBookEntry) {
                                    ReviewEditorTarget(
                                        bookTitle = entry.title,
                                        authors = entry.authors,
                                        seriesName = hintSeries
                                    )
                                } else {
                                    val defaultType = if (matched.seriesReviews.isNotEmpty()) {
                                        ReviewTargetType.SERIES
                                    } else {
                                        ReviewTargetType.AUTHOR
                                    }
                                    ReviewEditorTarget(
                                        authors = listOf(entry.title),
                                        seriesName = entry.title,
                                        initialType = defaultType
                                    )
                                }
                                viewingMatchedDialog = entry.title.ifBlank { context.getString(R.string.opds_untitled) } to (matched to editor)
                            },
                            onToggleFlag = { key ->
                                val next = if (key in state.selectedEntryIds) {
                                    state.selectedEntryIds - key
                                } else {
                                    state.selectedEntryIds + key
                                }
                                state = state.copy(
                                    isSelectionMode = state.isSelectionMode || next.isNotEmpty(),
                                    selectedEntryIds = next
                                )
                            },
                            onStartSelection = { key ->
                                state = state.copy(
                                    isSelectionMode = true,
                                    selectedEntryIds = state.selectedEntryIds + key
                                )
                            }
                        )
                    }
                }
            }

            if (state.batchProgress != null || state.isSelectionMode) {
                HorizontalDivider(color = fg.copy(alpha = 0.12f))
                val progress = state.batchProgress
                if (progress != null) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(surface)
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.opds_batch_progress, progress.completed, progress.total),
                            color = fg,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                        LinearProgressIndicator(
                            progress = {
                                if (progress.total > 0) progress.completed.toFloat() / progress.total.toFloat() else 0f
                            },
                            color = accent,
                            trackColor = fg.copy(alpha = 0.15f),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                } else {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = stringResource(R.string.opds_select_all),
                                color = accent,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(accent.copy(alpha = 0.14f))
                                    .clickable {
                                        val notDownloaded = downloadableKeysInFeed.filterNot { it in state.downloadedEntryKeys }
                                        state = state.copy(selectedEntryIds = notDownloaded.toSet())
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                            Text(
                                text = stringResource(R.string.opds_deselect_all),
                                color = fgSecondary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(fg.copy(alpha = 0.08f))
                                    .clickable { state = state.copy(selectedEntryIds = emptySet()) }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = stringResource(R.string.opds_selected_count, state.selectedEntryIds.size),
                                color = fg,
                                fontSize = 14.sp
                            )
                            val canDownload = state.selectedEntryIds.isNotEmpty() && !state.isBusyDownloading
                            Text(
                                text = stringResource(R.string.opds_download_selected, state.selectedEntryIds.size),
                                color = if (canDownload) bg else fgSecondary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (canDownload) accent else fg.copy(alpha = 0.12f))
                                    .clickable(enabled = canDownload) { downloadSelectedBatch() }
                                    .padding(horizontal = 16.dp, vertical = 10.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCatalogDialog) {
        val urlFocusRequester = remember { FocusRequester() }
        val rawUrl = dialogUrl.text.trim()
        val hasUrlHost = rawUrl.isNotBlank() &&
            !rawUrl.equals("https://", ignoreCase = true) &&
            !rawUrl.equals("http://", ignoreCase = true)
        val rawTorUrl = dialogTorUrl.trim()
        val hasTorHost = rawTorUrl.isNotBlank() &&
            !rawTorUrl.equals("https://", ignoreCase = true) &&
            !rawTorUrl.equals("http://", ignoreCase = true)
        val effectiveDialogUseTor = hasTorHost && (dialogUseTor || !hasUrlHost)
        val hasAnyHost = hasUrlHost || hasTorHost

        fun triggerVerify() {
            if (dialogChecking || !hasAnyHost) return
            val targetRaw = if (effectiveDialogUseTor) rawTorUrl else rawUrl
            val verifyProxy = if (effectiveDialogUseTor) ctx.settings.library.torProxy else null
            dialogChecking = true
            dialogStatus = context.getString(R.string.opds_checking)
            scope.launch {
                val res = probeOpdsCatalog(targetRaw, proxy = verifyProxy)
                dialogChecking = false
                res.onSuccess { title ->
                    dialogVerified = true
                    if (dialogName.isBlank()) dialogName = title
                    dialogStatus = context.getString(R.string.opds_status_ok, title)
                }.onFailure { err ->
                    dialogVerified = false
                    dialogStatus = context.getString(
                        R.string.opds_status_error,
                        ErrorLocalizer.format(context, err)
                    )
                }
            }
        }

        AlertDialog(
            onDismissRequest = { showCatalogDialog = false },
            title = {
                Text(
                    stringResource(
                        if (editingCatalogId == null) R.string.opds_dialog_add_title
                        else R.string.opds_dialog_edit_title
                    )
                )
            },
            text = {
                val dialogKeyboardController = LocalSoftwareKeyboardController.current
                val windowInfo = LocalWindowInfo.current
                val dialogView = LocalView.current
                LaunchedEffect(editingCatalogId) {
                    if (editingCatalogId == null) {
                        val dialogWindow = (dialogView.parent as? DialogWindowProvider)?.window
                        dialogWindow?.setSoftInputMode(
                            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                        )
                        // Сначала ждём фокус окна диалога, иначе TextInputSession и IME игнорируют запрос
                        snapshotFlow { windowInfo.isWindowFocused }.first { it }
                        withFrameNanos {}
                        urlFocusRequester.requestFocus()
                        dialogKeyboardController?.show()
                        if (dialogWindow != null) {
                            WindowCompat.getInsetsController(dialogWindow, dialogView)
                                .show(WindowInsetsCompat.Type.ime())
                        }
                    }
                }
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    OutlinedTextField(
                        value = dialogUrl,
                        onValueChange = { incoming ->
                            // Если пользователь вставил полный URL поверх префикса https:// — убираем дубль схемы
                            val cleaned = incoming.text
                                .replace(Regex("^https?://(https?://)", RegexOption.IGNORE_CASE), "$1")
                            dialogUrl = if (cleaned != incoming.text) {
                                TextFieldValue(cleaned, TextRange(cleaned.length))
                            } else {
                                incoming
                            }
                            if (editingCatalogId == null) dialogVerified = false
                            dialogStatus = null
                        },
                        label = { Text(stringResource(R.string.opds_url_label)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Go
                        ),
                        keyboardActions = KeyboardActions(
                            onGo = { triggerVerify() }
                        ),
                        modifier = Modifier.focusRequester(urlFocusRequester)
                    )
                    OutlinedTextField(
                        value = dialogTorUrl,
                        onValueChange = { incoming ->
                            dialogTorUrl = incoming.trim()
                            if (editingCatalogId == null) dialogVerified = false
                            dialogStatus = null
                        },
                        label = { Text(stringResource(R.string.opds_tor_url_label)) },
                        placeholder = { Text("http://…onion/opds") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Go
                        ),
                        keyboardActions = KeyboardActions(
                            onGo = { triggerVerify() }
                        )
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = stringResource(R.string.opds_use_tor),
                            color = if (hasTorHost) fg else fgSecondary,
                            fontSize = 14.sp
                        )
                        Switch(
                            checked = effectiveDialogUseTor,
                            enabled = hasTorHost && hasUrlHost,
                            onCheckedChange = { checked ->
                                dialogUseTor = checked
                                if (editingCatalogId == null) dialogVerified = false
                                dialogStatus = null
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = bg,
                                checkedTrackColor = accent
                            )
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TextButton(
                            enabled = !dialogChecking && hasAnyHost,
                            onClick = { triggerVerify() }
                        ) {
                            Text(if (dialogChecking) "…" else stringResource(R.string.opds_check))
                        }

                        dialogStatus?.let {
                            Text(
                                text = it,
                                fontSize = 12.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    OutlinedTextField(
                        value = dialogName,
                        onValueChange = { dialogName = it },
                        label = { Text(stringResource(R.string.opds_name_label)) },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                val canSave = dialogName.isNotBlank() && hasAnyHost &&
                    (editingCatalogId != null || dialogVerified)
                TextButton(
                    enabled = canSave,
                    onClick = {
                        val normalizedUrl = if (hasUrlHost) normalizeOpdsUrl(rawUrl, isTorUrl = false) else ""
                        val normalizedTorUrl = if (hasTorHost) normalizeOpdsUrl(rawTorUrl, isTorUrl = true) else ""
                        val list = ctx.settings.library.opdsCatalogs
                        val updated = if (editingCatalogId == null) {
                            list + OpdsCatalog(
                                id = UUID.randomUUID().toString(),
                                name = dialogName.trim(),
                                url = normalizedUrl,
                                torUrl = normalizedTorUrl,
                                useTor = effectiveDialogUseTor
                            )
                        } else {
                            list.map {
                                if (it.id == editingCatalogId) {
                                    it.copy(
                                        name = dialogName.trim(),
                                        url = normalizedUrl,
                                        torUrl = normalizedTorUrl,
                                        useTor = effectiveDialogUseTor
                                    )
                                } else {
                                    it
                                }
                            }
                        }
                        ctx.onSettingsChange(
                            ctx.settings.copy(
                                library = ctx.settings.library.copy(opdsCatalogs = updated)
                            )
                        )
                        showCatalogDialog = false
                    }
                ) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = {
                TextButton(onClick = { showCatalogDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    if (showTorProxyDialog) {
        val currentProxy = ctx.settings.library.torProxy
        var proxyType by remember(showTorProxyDialog) { mutableStateOf(currentProxy.type) }
        var proxyHost by remember(showTorProxyDialog) { mutableStateOf(currentProxy.host) }
        var proxyPortText by remember(showTorProxyDialog) { mutableStateOf(currentProxy.port.toString()) }
        val parsedPort = proxyPortText.trim().toIntOrNull()
        val isPortValid = parsedPort != null && parsedPort in 1..65535

        AlertDialog(
            onDismissRequest = { showTorProxyDialog = false },
            title = { Text(stringResource(R.string.opds_tor_proxy_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = stringResource(R.string.opds_tor_proxy_type),
                        color = fgSecondary,
                        fontSize = 12.sp
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OpdsProxyType.entries.forEach { option ->
                            val selected = proxyType == option
                            Text(
                                text = option.name,
                                color = if (selected) bg else fg,
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(if (selected) accent else fg.copy(alpha = 0.08f))
                                    .border(
                                        width = 1.dp,
                                        color = if (selected) accent else fg.copy(alpha = 0.2f),
                                        shape = RoundedCornerShape(16.dp)
                                    )
                                    .clickable {
                                        val prev = proxyType
                                        proxyType = option
                                        if (prev == OpdsProxyType.SOCKS5 && option == OpdsProxyType.HTTP && proxyPortText.trim() == "9050") {
                                            proxyPortText = "8118"
                                        } else if (prev == OpdsProxyType.HTTP && option == OpdsProxyType.SOCKS5 && proxyPortText.trim() == "8118") {
                                            proxyPortText = "9050"
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                    OutlinedTextField(
                        value = proxyHost,
                        onValueChange = { proxyHost = it },
                        label = { Text(stringResource(R.string.opds_tor_proxy_host)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            autoCorrectEnabled = false
                        )
                    )
                    OutlinedTextField(
                        value = proxyPortText,
                        onValueChange = { proxyPortText = it.filter { ch -> ch.isDigit() } },
                        label = { Text(stringResource(R.string.opds_tor_proxy_port)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                    Text(
                        text = stringResource(R.string.opds_tor_proxy_hint),
                        color = fgSecondary,
                        fontSize = 12.sp
                    )
                    TextButton(
                        onClick = {
                            proxyType = OpdsProxyType.SOCKS5
                            proxyHost = "127.0.0.1"
                            proxyPortText = "9050"
                        }
                    ) {
                        Text(stringResource(R.string.opds_tor_proxy_reset), color = accent)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = proxyHost.isNotBlank() && isPortValid,
                    onClick = {
                        val updatedProxy = TorProxySettings(
                            type = proxyType,
                            host = proxyHost.trim(),
                            port = parsedPort!!
                        )
                        ctx.onSettingsChange(
                            ctx.settings.copy(
                                library = ctx.settings.library.copy(torProxy = updatedProxy)
                            )
                        )
                        showTorProxyDialog = false
                    }
                ) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = {
                TextButton(onClick = { showTorProxyDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    catalogToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { catalogToDelete = null },
            title = { Text(stringResource(R.string.opds_delete_confirm_title)) },
            text = { Text(stringResource(R.string.opds_delete_confirm_message, target.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        val updated = ctx.settings.library.opdsCatalogs.filterNot { it.id == target.id }
                        ctx.onSettingsChange(
                            ctx.settings.copy(
                                library = ctx.settings.library.copy(opdsCatalogs = updated)
                            )
                        )
                        catalogToDelete = null
                    }
                ) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { catalogToDelete = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    downloadedActionTarget?.let { [targetKey, targetEntry] ->
        AlertDialog(
            onDismissRequest = { downloadedActionTarget = null },
            title = { Text(stringResource(R.string.opds_downloaded_actions_title)) },
            text = {
                Text(
                    text = targetEntry.title.ifBlank { stringResource(R.string.opds_untitled) },
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        downloadedActionTarget = null
                        openDownloadedBook(targetKey, fallbackEntry = targetEntry)
                    }
                ) { Text(stringResource(R.string.action_read)) }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            downloadedActionTarget = null
                            deleteDownloadedBook(targetKey)
                        }
                    ) { Text(stringResource(R.string.action_delete), color = errorColor) }
                    TextButton(onClick = { downloadedActionTarget = null }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
            }
        )
    }

    viewingMatchedDialog?.let { [dialogTitle, payload] ->
        val [matched, editor] = payload
        MatchedReviewsDialog(
            title = dialogTitle,
            matched = matched,
            tokens = ctx.tokens,
            onAddReview = {
                viewingMatchedDialog = null
                reviewEditorTarget = editor
            },
            onEditReview = { existing ->
                viewingMatchedDialog = null
                reviewEditorTarget = editor.copy(
                    initialType = existing.targetType,
                    editingReview = existing
                )
            },
            onDeleteReview = { existing ->
                val plugin = reviewPlugin ?: return@MatchedReviewsDialog
                scope.launch {
                    withContext(Dispatchers.IO) { plugin.deleteReview(existing.id) }
                    viewingMatchedDialog = null
                    reviewsVersion++
                }
            },
            onDismiss = { viewingMatchedDialog = null }
        )
    }

    reviewEditorTarget?.let { target ->
        ReviewEditorDialog(
            target = target,
            tokens = ctx.tokens,
            onSave = { record ->
                val plugin = reviewPlugin ?: return@ReviewEditorDialog
                scope.launch {
                    withContext(Dispatchers.IO) { plugin.saveReview(record) }
                    reviewEditorTarget = null
                    reviewsVersion++
                }
            },
            onDelete = target.editingReview?.let { existing ->
                {
                    val plugin = reviewPlugin ?: return@let
                    scope.launch {
                        withContext(Dispatchers.IO) { plugin.deleteReview(existing.id) }
                        reviewEditorTarget = null
                        reviewsVersion++
                    }
                }
            },
            onDismiss = { reviewEditorTarget = null }
        )
    }
}

@Composable
private fun OpdsBreadcrumbs(
    crumbs: List<OpdsCrumb>,
    openedBookTitle: String?,
    fg: Color,
    fgSecondary: Color,
    accent: Color,
    onCrumbClick: (Int) -> Unit
) {
    val scrollState = rememberScrollState()
    LaunchedEffect(crumbs.size, openedBookTitle) {
        scrollState.animateScrollTo(scrollState.maxValue)
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .horizontalScroll(scrollState)
    ) {
        crumbs.forEachIndexed { index, crumb ->
            val isLast = index == crumbs.lastIndex && openedBookTitle == null
            if (index > 0) {
                Text(
                    text = " › ",
                    color = fgSecondary,
                    fontSize = 13.sp
                )
            }
            Text(
                text = crumb.title,
                color = if (isLast) fg else accent,
                fontSize = 13.sp,
                fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .widthIn(max = 180.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .clickable(enabled = !isLast) { onCrumbClick(index) }
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            )
        }
        if (openedBookTitle != null) {
            Text(
                text = " › ",
                color = fgSecondary,
                fontSize = 13.sp
            )
            Text(
                text = openedBookTitle,
                color = fg,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .widthIn(max = 180.dp)
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
private fun BookFlagBox(
    isSelected: Boolean,
    enabled: Boolean,
    accent: Color,
    fgSecondary: Color,
    bg: Color,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(5.dp)
    val fillColor = when {
        !enabled -> fgSecondary.copy(alpha = 0.08f)
        isSelected -> accent
        else -> Color.Transparent
    }
    val borderColor = when {
        !enabled -> fgSecondary.copy(alpha = 0.25f)
        isSelected -> accent
        else -> fgSecondary.copy(alpha = 0.65f)
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .padding(end = 10.dp)
            .size(22.dp)
            .clip(shape)
            .background(fillColor)
            .border(1.5.dp, borderColor, shape)
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        if (enabled && isSelected) {
            Text(
                text = "✓",
                color = bg,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OpdsFeedList(
    feed: OpdsFeed,
    state: OpdsUiState,
    ctx: PluginScreenContext,
    matchedByEntryKey: Map<String, MatchedReviews>,
    fg: Color,
    fgSecondary: Color,
    accent: Color,
    onNavigateFolder: (String, String) -> Unit,
    onOpenBookDetail: (String, OpdsEntry) -> Unit,
    onDownloadSingle: (OpdsEntry, String) -> Unit,
    onDownloadedBookAction: (OpdsEntry, String) -> Unit,
    onLoadNextPage: () -> Unit,
    onViewMatchedReviews: (OpdsEntry, MatchedReviews) -> Unit,
    onToggleFlag: (String) -> Unit,
    onStartSelection: (String) -> Unit
) {
    val bg = Color(ctx.tokens.background)
    val successColor = Color(ctx.tokens.success)
    val errorColor = Color(ctx.tokens.error)
    val untitledLabel = stringResource(R.string.opds_untitled)
    val listState = remember(state.currentUrl) { LazyListState() }

    if (feed.entries.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(R.string.opds_empty_feed),
                color = fgSecondary,
                fontSize = 15.sp
            )
        }
        return
    }

    // Автоматически догружаем следующую страницу при приближении к концу списка
    LaunchedEffect(listState, feed.entries.size, feed.nextPageUrl, state.isLoadingMore, state.loadMoreError) {
        if (feed.nextPageUrl == null || state.isLoadingMore || state.loadMoreError != null) return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            lastVisible to info.totalItemsCount
        }.collect { [lastVisible, total] ->
            if (total > 0 && lastVisible >= total - 4) {
                onLoadNextPage()
            }
        }
    }

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        itemsIndexed(
            items = feed.entries,
            key = { index, entry -> "${opdsEntryKey(entry, index)}_$index" }
        ) { index, entry ->
            val key = opdsEntryKey(entry, index)
            val isBook = entry.acquisitionLinks.isNotEmpty()
            val navHref = entry.navHref
            val isFolder = navHref != null
            val isSelected = key in state.selectedEntryIds
            val isDownloaded = key in state.downloadedEntryKeys
            val failure = state.failedDownloads.firstOrNull { it.entryKey == key }
            val canSelectBook = isBook && (!isDownloaded || failure != null)
            val isDownloadingThis = state.downloadingEntryId == key
            val preferredLink = remember(entry) { BookDownloader.pickBestLink(entry, ctx.host) }
            val displayTitle = entry.title.ifBlank { untitledLabel }
            val shape = RoundedCornerShape(8.dp)
            val prevGroupTitle = feed.entries.getOrNull(index - 1)?.groupTitle
            val currentGroupTitle = entry.groupTitle
            val currentGroupHref = entry.groupHref

            Column(modifier = Modifier.fillMaxWidth()) {
                if (!currentGroupTitle.isNullOrBlank() && currentGroupTitle != prevGroupTitle) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = if (index == 0) 0.dp else 8.dp, bottom = 6.dp)
                    ) {
                        Text(
                            text = currentGroupTitle,
                            color = fgSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (!currentGroupHref.isNullOrBlank()) {
                            Text(
                                text = "${stringResource(R.string.opds_group_see_all)} →",
                                color = accent,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .clickable { onNavigateFolder(currentGroupHref, currentGroupTitle) }
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }

                Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(
                        when {
                            isSelected -> accent.copy(alpha = 0.14f)
                            failure != null -> errorColor.copy(alpha = 0.10f)
                            else -> fg.copy(alpha = 0.06f)
                        }
                    )
                    .border(
                        width = 1.dp,
                        color = when {
                            isSelected -> accent
                            failure != null -> errorColor.copy(alpha = 0.55f)
                            else -> fg.copy(alpha = 0.12f)
                        },
                        shape = shape
                    )
                    .combinedClickable(
                        enabled = !state.isBusyDownloading,
                        onClick = {
                            when {
                                state.isSelectionMode && canSelectBook -> onToggleFlag(key)
                                state.isSelectionMode -> Unit
                                isBook -> onOpenBookDetail(key, entry)
                                navHref != null -> onNavigateFolder(navHref, displayTitle)
                            }
                        },
                        onLongClick = {
                            if (canSelectBook && !state.isSelectionMode) {
                                onStartSelection(key)
                            }
                        }
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                if (isBook) {
                    BookFlagBox(
                        isSelected = isSelected && canSelectBook,
                        enabled = canSelectBook && !state.isBusyDownloading,
                        accent = accent,
                        fgSecondary = fgSecondary,
                        bg = bg,
                        onClick = {
                            if (canSelectBook && !state.isBusyDownloading) onToggleFlag(key)
                        }
                    )
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 10.dp)
                ) {
                    Text(
                        text = displayTitle,
                        color = if (state.isSelectionMode && !isBook) fgSecondary else fg,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    if (entry.authors.isNotEmpty()) {
                        Text(
                            text = entry.authors.joinToString(", "),
                            color = fgSecondary,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    val matchedReviews = matchedByEntryKey[key]
                    if (matchedReviews != null && !matchedReviews.isEmpty) {
                        Spacer(Modifier.height(4.dp))
                        ReviewMatchBadge(
                            matched = matchedReviews,
                            tokens = ctx.tokens,
                            compact = true,
                            onClick = { onViewMatchedReviews(entry, matchedReviews) }
                        )
                    }

                    if (failure != null) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = stringResource(R.string.opds_status_error, failure.reason),
                            color = errorColor,
                            fontSize = 12.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        val summaryText = remember(entry.summary) { cleanHtmlSummary(entry.summary, singleLine = true) }
                        if (summaryText != null) {
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = summaryText,
                                color = fgSecondary.copy(alpha = 0.85f),
                                fontSize = 12.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                when {
                    isDownloadingThis -> {
                        CircularProgressIndicator(
                            color = accent,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    isBook && isDownloaded && failure == null -> {
                        val badgeShape = RoundedCornerShape(12.dp)
                        Column(
                            horizontalAlignment = Alignment.End,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier
                                .clip(badgeShape)
                                .background(successColor.copy(alpha = 0.15f))
                                .border(1.dp, successColor.copy(alpha = 0.55f), badgeShape)
                                .clickable(enabled = !state.isBusyDownloading && !state.isSelectionMode) {
                                    onDownloadedBookAction(entry, key)
                                }
                                .padding(horizontal = 8.dp, vertical = 5.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "✓",
                                    color = successColor,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = stringResource(R.string.opds_downloaded),
                                    color = successColor,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            preferredLink?.let { link ->
                                Text(
                                    text = BookDownloader.formatBadge(link),
                                    color = successColor.copy(alpha = 0.8f),
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                    isBook && !state.isSelectionMode -> {
                        Column(
                            horizontalAlignment = Alignment.End,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(enabled = !state.isBusyDownloading) {
                                    onDownloadSingle(entry, key)
                                }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        ) {
                            preferredLink?.let { link ->
                                Text(
                                    text = BookDownloader.formatBadge(link),
                                    color = fgSecondary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Text(
                                text = stringResource(
                                    if (failure != null) R.string.action_retry else R.string.opds_download
                                ),
                                color = if (failure != null) errorColor else accent,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    isFolder && !state.isSelectionMode -> {
                        Text(
                            text = "›",
                            color = accent,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                    }
                }
            }
            }
        }

        if (state.isLoadingMore) {
            item(key = "next_page_loading") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        color = accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        } else if (state.loadMoreError != null && feed.nextPageUrl != null) {
            item(key = "next_page_error") {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(errorColor.copy(alpha = 0.10f))
                        .border(1.dp, errorColor.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.opds_status_error, state.loadMoreError),
                        color = fg,
                        fontSize = 13.sp
                    )
                    TextButton(onClick = onLoadNextPage) {
                        Text(
                            text = stringResource(R.string.action_retry),
                            color = accent,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OpdsBookDetailView(
    entryKey: String,
    entry: OpdsEntry,
    state: OpdsUiState,
    ctx: PluginScreenContext,
    catalogPlugin: CatalogPlugin?,
    activeProxy: TorProxySettings?,
    matchedReviews: MatchedReviews,
    canReview: Boolean,
    bg: Color,
    fg: Color,
    fgSecondary: Color,
    accent: Color,
    onDownload: (OpdsLink) -> Unit,
    onRead: () -> Unit,
    onDelete: () -> Unit,
    onAddReview: () -> Unit,
    onEditReview: (ReviewRecord) -> Unit,
    onDeleteReview: (ReviewRecord) -> Unit,
    onOpenRelated: (OpdsLink) -> Unit
) {
    val defaultLink = remember(entry) { BookDownloader.pickBestLink(entry, ctx.host) }
    var selectedLink by remember(entryKey) { mutableStateOf(defaultLink) }
    val successColor = Color(ctx.tokens.success)
    val errorColor = Color(ctx.tokens.error)
    val isDownloading = state.downloadingEntryId == entryKey
    val isDownloaded = entryKey in state.downloadedEntryKeys
    val failure = state.failedDownloads.firstOrNull { it.entryKey == entryKey }

    var coverBitmap by remember(entry.coverUrl, activeProxy) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(entry.coverUrl, activeProxy, catalogPlugin) {
        val url = entry.coverUrl ?: return@LaunchedEffect
        coverBitmap = loadCoverBitmap(url, catalogPlugin, activeProxy)
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp)
    ) {
        // 1. Кнопка «Скачать» (или «Читать» / «Удалить» для уже скачанной книги)
        val activeLink = selectedLink ?: defaultLink
        if (isDownloaded && failure == null && !isDownloading) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(successColor)
                        .clickable(enabled = !state.isBusyDownloading, onClick = onRead)
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    Text(
                        text = stringResource(R.string.action_read),
                        color = bg,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(errorColor.copy(alpha = 0.16f))
                        .border(1.dp, errorColor.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                        .clickable(enabled = !state.isBusyDownloading, onClick = onDelete)
                        .padding(horizontal = 18.dp, vertical = 14.dp)
                ) {
                    Text(
                        text = stringResource(R.string.action_delete),
                        color = errorColor,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        } else if (activeLink != null) {
            val buttonLabel = when {
                isDownloading -> stringResource(R.string.opds_downloading)
                failure != null -> "${stringResource(R.string.action_retry)} (${BookDownloader.formatBadge(activeLink)})"
                else -> "${stringResource(R.string.opds_download)} (${BookDownloader.formatBadge(activeLink)})"
            }
            val buttonBg = when {
                isDownloading -> fg.copy(alpha = 0.14f)
                failure != null -> errorColor
                else -> accent
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(buttonBg)
                    .clickable(enabled = !state.isBusyDownloading) { onDownload(activeLink) }
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                if (isDownloading) {
                    CircularProgressIndicator(
                        color = accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier
                            .padding(end = 10.dp)
                            .size(18.dp)
                    )
                }
                Text(
                    text = buttonLabel,
                    color = if (isDownloading) fg else bg,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            if (entry.acquisitionLinks.size > 1) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    entry.acquisitionLinks.forEach { link ->
                        val chosen = link.href == activeLink.href
                        val chipShape = RoundedCornerShape(6.dp)
                        Text(
                            text = BookDownloader.formatBadge(link),
                            color = if (chosen) accent else fgSecondary,
                            fontSize = 12.sp,
                            fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier
                                .clip(chipShape)
                                .background(if (chosen) accent.copy(alpha = 0.16f) else fg.copy(alpha = 0.06f))
                                .border(1.dp, if (chosen) accent else fg.copy(alpha = 0.15f), chipShape)
                                .clickable { selectedLink = link }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }

        if (failure != null) {
            Text(
                text = stringResource(R.string.opds_status_error, failure.reason),
                color = errorColor,
                fontSize = 13.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(errorColor.copy(alpha = 0.12f))
                    .border(1.dp, errorColor.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }

        // 2. Большая обложка
        coverBitmap?.let { bmp ->
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
            ) {
                Image(
                    bitmap = bmp,
                    contentDescription = entry.title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth(0.72f)
                        .heightIn(max = 380.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .border(1.dp, fg.copy(alpha = 0.15f), RoundedCornerShape(10.dp))
                )
            }
        }

        // 3. Наличествующее инфо — подряд
        Text(
            text = entry.title.ifBlank { stringResource(R.string.opds_untitled) },
            color = fg,
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold
        )

        if (entry.authors.isNotEmpty()) {
            DetailMetaRow(
                label = stringResource(R.string.opds_book_authors),
                value = entry.authors.joinToString(", "),
                fg = fg,
                fgSecondary = fgSecondary
            )
        }
        if (entry.categories.isNotEmpty()) {
            DetailMetaRow(
                label = stringResource(R.string.opds_book_genres),
                value = entry.categories.joinToString(", "),
                fg = fg,
                fgSecondary = fgSecondary
            )
        }
        entry.language?.let { lang ->
            DetailMetaRow(
                label = stringResource(R.string.opds_book_language),
                value = lang,
                fg = fg,
                fgSecondary = fgSecondary
            )
        }
        entry.issued?.let { issued ->
            DetailMetaRow(
                label = stringResource(R.string.opds_book_issued),
                value = issued,
                fg = fg,
                fgSecondary = fgSecondary
            )
        }
        if (entry.acquisitionLinks.isNotEmpty()) {
            DetailMetaRow(
                label = stringResource(R.string.opds_book_format),
                value = entry.acquisitionLinks.map { BookDownloader.formatBadge(it) }.distinct().joinToString(", "),
                fg = fg,
                fgSecondary = fgSecondary
            )
        }

        val fullDescription = remember(entry.summary) { cleanHtmlSummary(entry.summary, singleLine = false) }
        if (fullDescription != null) {
            HorizontalDivider(color = fg.copy(alpha = 0.12f))
            Text(
                text = stringResource(R.string.opds_book_description),
                color = accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = fullDescription,
                color = fg.copy(alpha = 0.9f),
                fontSize = 14.sp,
                lineHeight = 20.sp
            )
        }

        // 4. Ссылки на автора и на все книги серии
        if (entry.relatedLinks.isNotEmpty()) {
            HorizontalDivider(color = fg.copy(alpha = 0.12f))
            Text(
                text = stringResource(R.string.opds_book_links),
                color = accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            entry.relatedLinks.forEach { link ->
                val shape = RoundedCornerShape(8.dp)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(fg.copy(alpha = 0.06f))
                        .border(1.dp, fg.copy(alpha = 0.12f), shape)
                        .clickable { onOpenRelated(link) }
                        .padding(horizontal = 12.dp, vertical = 12.dp)
                ) {
                    Text(
                        text = link.title?.ifBlank { null } ?: link.href,
                        color = fg,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp)
                    )
                    Text(
                        text = "›",
                        color = accent,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // 5. Совпавшие отзывы (книга / серия / автор)
        if (canReview) {
            MatchedReviewsSection(
                matched = matchedReviews,
                tokens = ctx.tokens,
                onAddReview = onAddReview,
                onEditReview = onEditReview,
                onDeleteReview = onDeleteReview
            )
        }
    }
}

@Composable
private fun DetailMetaRow(
    label: String,
    value: String,
    fg: Color,
    fgSecondary: Color
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            color = fgSecondary,
            fontSize = 12.sp
        )
        Text(
            text = value,
            color = fg,
            fontSize = 14.sp
        )
    }
}

private suspend fun loadCoverBitmap(
    url: String,
    catalogPlugin: CatalogPlugin?,
    proxy: TorProxySettings?
): ImageBitmap? = withContext(Dispatchers.IO) {
    runCatching {
        val bytes = if (catalogPlugin != null) {
            catalogPlugin.fetchResource(url, proxy)
        } else {
            val conn = (URI.create(url).toURL().openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "MoReader/1.0")
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                conn.inputStream?.use { it.readBytes() } ?: return@runCatching null
            } finally {
                conn.disconnect()
            }
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    }.getOrNull()
}

private fun cleanHtmlSummary(raw: String?, singleLine: Boolean): String? {
    if (raw.isNullOrBlank()) return null
    val withBreaks = if (singleLine) {
        raw.replace(Regex("<[^>]+>"), " ")
    } else {
        raw
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(Regex("(?i)</p>"), "\n\n")
            .replace(Regex("<[^>]+>"), "")
    }
    val decoded = withBreaks
        .replace("&quot;", "\"")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&nbsp;", " ")
    return if (singleLine) {
        decoded.replace(Regex("\\s+"), " ").trim().ifBlank { null }
    } else {
        decoded.replace(Regex("[ \\t]+"), " ").replace(Regex("\\n{3,}"), "\n\n").trim().ifBlank { null }
    }
}

private fun extractSeriesHint(entry: OpdsEntry): Pair<String?, String?> {
    if (!entry.seriesName.isNullOrBlank()) {
        return entry.seriesName to entry.seriesIndex
    }
    val summary = cleanHtmlSummary(entry.summary, singleLine = false)
    if (summary != null) {
        val match = Regex("(?im)^\\s*(?:Серия|Серія|Series)\\s*:\\s*(.+?)(?:\\s*#\\s*(\\d+(?:[.,]\\d+)?))?\\s*$")
            .find(summary)
        if (match != null) {
            val seriesName = match.groupValues[1].trim().ifBlank { null }
            val index = match.groupValues.getOrNull(2)?.trim()?.ifBlank { null }
            if (seriesName != null) return seriesName to index
        }
    }

    val seqLinkTitle = entry.relatedLinks
        .firstOrNull {
            it.href.contains("sequence", ignoreCase = true) ||
                it.title?.contains("серии", ignoreCase = true) == true ||
                it.title?.contains("серії", ignoreCase = true) == true
        }
        ?.title
    if (!seqLinkTitle.isNullOrBlank()) {
        val quoted = Regex("[\"«](.+?)[\"»]").find(seqLinkTitle)?.groupValues?.getOrNull(1)?.trim()
        if (!quoted.isNullOrBlank()) return quoted to null
    }

    return null to null
}

@Composable
private fun FailedDownloadsBanner(
    failures: List<FailedDownload>,
    statusMessage: String?,
    expanded: Boolean,
    isBusy: Boolean,
    fg: Color,
    fgSecondary: Color,
    accent: Color,
    errorColor: Color,
    onToggleExpanded: () -> Unit,
    onRetryAll: () -> Unit,
    onRetrySingle: (FailedDownload) -> Unit,
    onDismiss: () -> Unit
) {
    val shape = RoundedCornerShape(8.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(shape)
            .background(errorColor.copy(alpha = 0.12f))
            .border(1.dp, errorColor.copy(alpha = 0.45f), shape)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = statusMessage ?: stringResource(R.string.opds_failed_summary, failures.size),
                color = fg,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
            )
            Text(
                text = "✕",
                color = fgSecondary,
                fontSize = 14.sp,
                modifier = Modifier
                    .clickable(enabled = !isBusy, onClick = onDismiss)
                    .padding(4.dp)
            )
        }

        Spacer(Modifier.height(6.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = stringResource(R.string.opds_retry_failed, failures.size),
                color = if (isBusy) fgSecondary else accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(accent.copy(alpha = if (isBusy) 0.06f else 0.16f))
                    .clickable(enabled = !isBusy, onClick = onRetryAll)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            )

            Text(
                text = if (expanded) {
                    "${stringResource(R.string.opds_hide_details)} ▴"
                } else {
                    "${stringResource(R.string.opds_show_details)} ▾"
                },
                color = fg.copy(alpha = 0.85f),
                fontSize = 13.sp,
                modifier = Modifier
                    .clickable(onClick = onToggleExpanded)
                    .padding(horizontal = 6.dp, vertical = 6.dp)
            )
        }

        if (expanded) {
            HorizontalDivider(
                color = errorColor.copy(alpha = 0.25f),
                modifier = Modifier.padding(vertical = 8.dp)
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 220.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                failures.forEach { item ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp)
                        ) {
                            Text(
                                text = item.entry.title.ifBlank { stringResource(R.string.opds_untitled) },
                                color = fg,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = item.reason,
                                color = errorColor,
                                fontSize = 12.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = "↻",
                            color = if (isBusy) fgSecondary else accent,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clickable(enabled = !isBusy) { onRetrySingle(item) }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OpdsCatalogList(
    catalogs: List<OpdsCatalog>,
    bg: Color,
    fg: Color,
    fgSecondary: Color,
    accent: Color,
    onOpen: (OpdsCatalog) -> Unit,
    onToggleTor: (OpdsCatalog) -> Unit,
    onEdit: (OpdsCatalog) -> Unit,
    onDelete: (OpdsCatalog) -> Unit
) {
    if (catalogs.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(R.string.opds_empty_catalogs),
                color = fgSecondary,
                fontSize = 15.sp
            )
        }
        return
    }

    LazyColumn(
        contentPadding = PaddingValues(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(catalogs, key = { it.id }) { catalog ->
            val shape = RoundedCornerShape(8.dp)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(fg.copy(alpha = 0.06f))
                    .border(1.dp, fg.copy(alpha = 0.12f), shape)
                    .clickable { onOpen(catalog) }
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp)
                ) {
                    Text(
                        text = catalog.name,
                        color = fg,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = catalog.activeUrl,
                        color = fgSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (catalog.hasTorUrl) {
                        val isTorOn = catalog.effectiveUseTor
                        val canToggle = catalog.hasRegularUrl
                        Text(
                            text = stringResource(R.string.opds_tor_badge),
                            color = if (isTorOn) bg else fgSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isTorOn) accent else fg.copy(alpha = 0.08f))
                                .border(
                                    width = 1.dp,
                                    color = if (isTorOn) accent else fg.copy(alpha = 0.2f),
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .clickable(enabled = canToggle) { onToggleTor(catalog) }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    Text(
                        text = "✎",
                        color = accent,
                        fontSize = 18.sp,
                        modifier = Modifier
                            .clickable { onEdit(catalog) }
                            .padding(4.dp)
                    )
                    Text(
                        text = "✕",
                        color = fgSecondary,
                        fontSize = 16.sp,
                        modifier = Modifier
                            .clickable { onDelete(catalog) }
                            .padding(4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun OpdsSearchBar(
    query: String,
    searchLinks: List<OpdsSearchLink>,
    selectedIndex: Int,
    isResolving: Boolean,
    resolveError: String?,
    bg: Color,
    surface: Color,
    fg: Color,
    fgSecondary: Color,
    accent: Color,
    errorColor: Color,
    onQueryChange: (String) -> Unit,
    onSelectIndex: (Int) -> Unit,
    onSubmit: () -> Unit,
    onRetryResolve: () -> Unit,
    onClose: () -> Unit
) {
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(Unit) {
        withFrameNanos {}
        runCatching { focusRequester.requestFocus() }
        keyboardController?.show()
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(surface)
            .border(1.dp, fg.copy(alpha = 0.14f), RoundedCornerShape(10.dp))
            .padding(10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = {
                    Text(
                        text = stringResource(R.string.opds_search_placeholder),
                        color = fgSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    imeAction = ImeAction.Search
                ),
                keyboardActions = KeyboardActions(
                    onSearch = { onSubmit() }
                ),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = fg,
                    unfocusedTextColor = fg,
                    cursorColor = accent,
                    focusedBorderColor = accent,
                    unfocusedBorderColor = fg.copy(alpha = 0.25f)
                ),
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        Text(
                            text = "✕",
                            color = fgSecondary,
                            fontSize = 14.sp,
                            modifier = Modifier
                                .clickable { onQueryChange("") }
                                .padding(6.dp)
                        )
                    }
                } else {
                    null
                },
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
            )

            val canSubmit = query.isNotBlank() && !isResolving
            Text(
                text = stringResource(R.string.opds_search_action),
                color = if (canSubmit) bg else fgSecondary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (canSubmit) accent else fg.copy(alpha = 0.12f))
                    .clickable(enabled = canSubmit) { onSubmit() }
                    .padding(horizontal = 12.dp, vertical = 12.dp)
            )

            Text(
                text = "✕",
                color = fgSecondary,
                fontSize = 16.sp,
                modifier = Modifier
                    .clickable { onClose() }
                    .padding(4.dp)
            )
        }

        if (searchLinks.size > 1) {
            val titleCounts = remember(searchLinks) {
                searchLinks.groupingBy { it.title?.trim().orEmpty() }.eachCount()
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                searchLinks.forEachIndexed { idx, link ->
                    val rawTitle = link.title?.trim().orEmpty()
                    val label = when {
                        rawTitle.isNotEmpty() && (titleCounts[rawTitle] ?: 0) == 1 -> rawTitle
                        rawTitle.isNotEmpty() -> "$rawTitle (${idx + 1})"
                        else -> stringResource(R.string.opds_search_option_numbered, idx + 1)
                    }
                    val isSelected = idx == selectedIndex.coerceIn(0, searchLinks.lastIndex)
                    Text(
                        text = label,
                        color = if (isSelected) bg else fg,
                        fontSize = 12.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (isSelected) accent else fg.copy(alpha = 0.08f))
                            .border(
                                width = 1.dp,
                                color = if (isSelected) accent else fg.copy(alpha = 0.18f),
                                shape = RoundedCornerShape(16.dp)
                            )
                            .clickable { onSelectIndex(idx) }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }

        if (isResolving) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CircularProgressIndicator(
                    color = accent,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = stringResource(R.string.opds_search_resolving),
                    color = fgSecondary,
                    fontSize = 12.sp
                )
            }
        } else if (resolveError != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = resolveError,
                    color = errorColor,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                Text(
                    text = stringResource(R.string.action_retry),
                    color = accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clickable { onRetryResolve() }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
    }
}
