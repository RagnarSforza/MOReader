package com.moreader

import android.graphics.BitmapFactory
import android.util.LruCache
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import com.moreader.core.AuthorCanonicalizer
import com.moreader.core.BookDocument
import com.moreader.core.LibrarySortBy
import com.moreader.core.LibraryViewMode
import com.moreader.core.MatchedReviews
import com.moreader.core.NotificationSettings
import com.moreader.core.PluginHost
import com.moreader.core.ReviewMatchQuery
import com.moreader.core.ReviewRecord
import com.moreader.core.ThemeTokens
import com.moreader.plugin.tutorial.DefaultTutorialPlugin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class ShelfBook(
    val fileName: String,
    val document: BookDocument,
    val bookId: String = document.contentHash(),
    val fileUri: String = ""
)

@Composable
fun BookshelfScreen(
    books: List<LibraryBook>,
    viewMode: LibraryViewMode,
    gridColumns: Int,
    defaultSort: LibrarySortBy,
    notifications: NotificationSettings,
    isSyncing: Boolean,
    statusMessage: String?,
    tokens: ThemeTokens,
    host: PluginHost,
    registry: PluginScreenRegistry,
    currentRoute: AppRoute,
    showProgress: Boolean = true,
    readingProgress: Map<String, ReadingProgress> = emptyMap(),
    onBookClick: (LibraryBook) -> Unit,
    onBookShare: (LibraryBook) -> Unit = {},
    onBookDelete: (LibraryBook) -> Unit = {},
    onAddBooksClick: () -> Unit = {},
    onSyncClick: () -> Unit,
    onDismissStatus: () -> Unit,
    onNavigate: (AppRoute) -> Unit
) {
    val textPrimary = Color(tokens.textPrimary)
    val textSecondary = Color(tokens.textSecondary)
    val surface = Color(tokens.surface)
    val accent = Color(tokens.accent)
    val errorColor = Color(tokens.error)
    val tutorialTargets = LocalTutorialTargets.current

    var selectedSort by remember(defaultSort) { mutableStateOf(defaultSort) }
    var filterAuthor by remember { mutableStateOf<String?>(null) }
    var filterSeries by remember { mutableStateOf<String?>(null) }
    var filterGenre by remember { mutableStateOf<String?>(null) }
    var detailsBook by remember { mutableStateOf<LibraryBook?>(null) }
    var deleteCandidate by remember { mutableStateOf<LibraryBook?>(null) }
    var reviewEditorTarget by remember { mutableStateOf<ReviewEditorTarget?>(null) }
    var viewingMatchedBook by remember { mutableStateOf<LibraryBook?>(null) }
    var reviewsVersion by remember { mutableIntStateOf(0) }
    var matchedReviewsByBookId by remember { mutableStateOf<Map<String, MatchedReviews>>(emptyMap()) }
    val reviewPlugin = remember(host) { host.getActiveReviewPlugin() }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()

    LaunchedEffect(books, reviewPlugin, reviewsVersion) {
        val plugin = reviewPlugin
        if (plugin == null || books.isEmpty()) {
            matchedReviewsByBookId = emptyMap()
            return@LaunchedEffect
        }
        matchedReviewsByBookId = withContext(Dispatchers.IO) {
            books.associate { b ->
                b.id to plugin.findMatchingReviews(
                    ReviewMatchQuery(
                        bookId = b.id,
                        bookTitle = b.title,
                        authors = b.authors,
                        seriesName = b.series
                    )
                )
            }
        }
    }

    LaunchedEffect(selectedSort, filterAuthor, filterSeries, filterGenre) {
        listState.scrollToItem(0)
        gridState.scrollToItem(0)
    }

    val authorClusters = remember(books) {
        AuthorCanonicalizer.clusterAuthors(books.flatMap { it.authors })
    }
    val availableAuthors = remember(authorClusters) {
        authorClusters.map { it.displayName }
    }
    val selectedAuthorCluster = remember(filterAuthor, authorClusters) {
        filterAuthor?.let { selected ->
            authorClusters.firstOrNull { it.displayName == selected }
        }
    }
    val availableSeries = remember(books) {
        AuthorCanonicalizer.deduplicateLabels(books.mapNotNull { it.series })
    }
    val availableGenres = remember(books) {
        AuthorCanonicalizer.deduplicateLabels(books.flatMap { it.genres })
    }

    val filteredAndSorted = remember(books, filterAuthor, selectedAuthorCluster, filterSeries, filterGenre, selectedSort, matchedReviewsByBookId) {
        val normFilterSeries = filterSeries?.let { AuthorCanonicalizer.normalizeText(it) }
        val normFilterGenre = filterGenre?.let { AuthorCanonicalizer.normalizeText(it) }
        val filtered = books.filter { book ->
            val authorOk = when {
                filterAuthor == null -> true
                selectedAuthorCluster != null -> selectedAuthorCluster.matchesAny(book.authors)
                else -> book.authors.any { AuthorCanonicalizer.areSameAuthor(it, filterAuthor!!) }
            }
            val seriesOk = normFilterSeries == null ||
                book.series?.let { AuthorCanonicalizer.normalizeText(it) == normFilterSeries } == true
            val genreOk = normFilterGenre == null ||
                book.genres.any { AuthorCanonicalizer.normalizeText(it) == normFilterGenre }
            authorOk && seriesOk && genreOk
        }

        when (selectedSort) {
            LibrarySortBy.PERSONAL_RATING -> filtered.sortedWith(
                compareByDescending<LibraryBook> { b -> matchedReviewsByBookId[b.id]?.primaryRating?.score ?: 0 }
                    .thenByDescending { b -> b.addedAt }
                    .thenBy { b -> b.title.lowercase() }
            )
            LibrarySortBy.DATE_ADDED -> {
                // Группируем книги одной серии по максимальному времени добавления серии,
                // а внутри серии всегда сохраняем порядок номеров (#1, #2, #3...)
                val seriesMaxAddedAt = filtered
                    .mapNotNull { b -> b.series?.trim()?.lowercase()?.ifEmpty { null }?.let { it to b.addedAt } }
                    .groupBy({ it.first }, { it.second })
                    .mapValues { [_, times] -> times.maxOrNull() ?: 0L }

                filtered.sortedWith(
                    compareByDescending<LibraryBook> { b ->
                        val key = b.series?.trim()?.lowercase()?.ifEmpty { null }
                        if (key != null) seriesMaxAddedAt[key] ?: b.addedAt else b.addedAt
                    }
                        .thenBy { b -> b.series?.trim()?.lowercase().orEmpty() }
                        .thenBy { b -> parseSeriesNumber(b.seriesIndex) }
                        .thenBy { b -> b.addedAt }
                        .thenBy { b -> b.title.lowercase() }
                )
            }
            LibrarySortBy.TITLE -> filtered.sortedBy { it.title.lowercase() }
            LibrarySortBy.AUTHOR -> filtered.sortedWith(
                compareBy<LibraryBook> { book ->
                    book.authors.firstOrNull()?.let { AuthorCanonicalizer.formatSurnameFirst(it).lowercase() } ?: "\uFFFF"
                }
                    .thenBy { it.series?.lowercase() ?: "\uFFFF" }
                    .thenBy { parseSeriesNumber(it.seriesIndex) }
                    .thenBy { it.title.lowercase() }
            )
            LibrarySortBy.GENRE -> filtered.sortedWith(
                compareBy<LibraryBook> { it.genres.firstOrNull()?.lowercase() ?: "\uFFFF" }
                    .thenBy { it.series?.lowercase() ?: "\uFFFF" }
                    .thenBy { parseSeriesNumber(it.seriesIndex) }
                    .thenBy { it.title.lowercase() }
            )
            LibrarySortBy.PUBLISHED_DATE -> filtered.sortedWith(
                compareByDescending<LibraryBook> { it.publishedDate.orEmpty() }
                    .thenBy { parseSeriesNumber(it.seriesIndex) }
                    .thenBy { it.title.lowercase() }
            )
        }
    }

    val syncLabel = stringResource(if (isSyncing) R.string.shelf_syncing else R.string.shelf_sync)
    val addBooksLabel = stringResource(R.string.shelf_add_books)
    val hasActiveFilter = filterAuthor != null || filterSeries != null || filterGenre != null

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        AppTopBar(
            title = stringResource(R.string.library_title, filteredAndSorted.size),
            tokens = tokens,
            host = host,
            registry = registry,
            currentRoute = currentRoute,
            onNavigate = onNavigate,
            extraMenuItems = listOf(
                TopBarMenuItem(
                    label = addBooksLabel,
                    enabled = !isSyncing,
                    onClick = onAddBooksClick
                ),
                TopBarMenuItem(
                    label = syncLabel,
                    enabled = !isSyncing,
                    onClick = onSyncClick
                )
            )
        )

        if (isSyncing) {
            LinearProgressIndicator(
                color = accent,
                trackColor = textPrimary.copy(alpha = 0.12f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            )
        }

        if (!notifications.hideAll) {
            statusMessage?.let { msg ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(accent.copy(alpha = 0.14f))
                        .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = msg,
                        color = textPrimary,
                        fontSize = 13.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    Text(
                        text = "✕",
                        color = textSecondary,
                        fontSize = 14.sp,
                        modifier = Modifier
                            .clickable(onClick = onDismissStatus)
                            .padding(4.dp)
                    )
                }
            }
        }

        if (books.isNotEmpty()) {
            ShelfControlsBar(
                selectedSort = selectedSort,
                filterAuthor = filterAuthor,
                filterSeries = filterSeries,
                filterGenre = filterGenre,
                availableAuthors = availableAuthors,
                availableSeries = availableSeries,
                availableGenres = availableGenres,
                hasActiveFilter = hasActiveFilter,
                fg = textPrimary,
                fgSecondary = textSecondary,
                surface = surface,
                accent = accent,
                onSortSelect = { selectedSort = it },
                onAuthorSelect = { filterAuthor = it },
                onSeriesSelect = { filterSeries = it },
                onGenreSelect = { filterGenre = it },
                onClearFilters = {
                    filterAuthor = null
                    filterSeries = null
                    filterGenre = null
                }
            )
        }

        when {
            books.isEmpty() -> {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp)
                ) {
                    Text(
                        text = stringResource(R.string.shelf_empty),
                        color = textSecondary,
                        fontSize = 15.sp,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = addBooksLabel,
                            color = Color(tokens.buttonText),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(accent)
                                .clickable(enabled = !isSyncing, onClick = onAddBooksClick)
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                        )
                        Text(
                            text = syncLabel,
                            color = accent,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(accent.copy(alpha = 0.15f))
                                .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                                .clickable(enabled = !isSyncing, onClick = onSyncClick)
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                        )
                    }
                }
            }
            filteredAndSorted.isEmpty() -> {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp)
                ) {
                    Text(
                        text = stringResource(R.string.shelf_filter_empty),
                        color = textSecondary,
                        fontSize = 15.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }
            viewMode == LibraryViewMode.LIST -> {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    itemsIndexed(filteredAndSorted, key = { _, item -> item.fileUri }) { index, item ->
                        val progress = if (showProgress) readingProgress[item.id] else null
                        val matched = matchedReviewsByBookId[item.id] ?: MatchedReviews()
                        Box(
                            modifier = if (index == 0) {
                                Modifier.tutorialTarget(DefaultTutorialPlugin.TARGET_FIRST_BOOK)
                            } else {
                                Modifier
                            }
                        ) {
                            BookListRow(
                                item = item,
                                progressPercent = progress?.progressPercent,
                                matchedReviews = matched,
                                tokens = tokens,
                                canReview = reviewPlugin != null,
                                textPrimary = textPrimary,
                                textSecondary = textSecondary,
                                surface = surface,
                                accent = accent,
                                errorColor = errorColor,
                                onClick = {
                                    tutorialTargets?.notifyInteraction(DefaultTutorialPlugin.TARGET_FIRST_BOOK)
                                    onBookClick(item)
                                },
                                onShowDetails = {
                                    tutorialTargets?.notifyInteraction(DefaultTutorialPlugin.TARGET_FIRST_BOOK)
                                    detailsBook = item
                                },
                                onLeaveReview = {
                                    tutorialTargets?.notifyInteraction(DefaultTutorialPlugin.TARGET_FIRST_BOOK)
                                    reviewEditorTarget = ReviewEditorTarget(
                                        bookId = item.id,
                                        bookTitle = item.title.ifBlank { item.fileName },
                                        authors = item.authors,
                                        seriesName = item.series
                                    )
                                },
                                onViewReviews = { viewingMatchedBook = item },
                                onShare = { onBookShare(item) },
                                onRequestDelete = { deleteCandidate = item }
                            )
                        }
                    }
                }
            }
            else -> {
                val cols = gridColumns.coerceIn(2, 5)
                val hGap = when (cols) {
                    2 -> 14.dp
                    3 -> 10.dp
                    else -> 8.dp
                }
                val vGap = if (cols >= 4) 12.dp else 18.dp
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(cols),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(hGap),
                    verticalArrangement = Arrangement.spacedBy(vGap),
                    modifier = Modifier.fillMaxSize()
                ) {
                    itemsIndexed(filteredAndSorted, key = { _, item -> item.fileUri }) { index, item ->
                        val progress = if (showProgress) readingProgress[item.id] else null
                        val matched = matchedReviewsByBookId[item.id] ?: MatchedReviews()
                        Box(
                            modifier = if (index == 0) {
                                Modifier.tutorialTarget(DefaultTutorialPlugin.TARGET_FIRST_BOOK)
                            } else {
                                Modifier
                            }
                        ) {
                            BookCard(
                                item = item,
                                compact = cols >= 4,
                                progressPercent = progress?.progressPercent,
                                matchedReviews = matched,
                                tokens = tokens,
                                canReview = reviewPlugin != null,
                                textPrimary = textPrimary,
                                textSecondary = textSecondary,
                                surface = surface,
                                accent = accent,
                                errorColor = errorColor,
                                onClick = {
                                    tutorialTargets?.notifyInteraction(DefaultTutorialPlugin.TARGET_FIRST_BOOK)
                                    onBookClick(item)
                                },
                                onShowDetails = {
                                    tutorialTargets?.notifyInteraction(DefaultTutorialPlugin.TARGET_FIRST_BOOK)
                                    detailsBook = item
                                },
                                onLeaveReview = {
                                    tutorialTargets?.notifyInteraction(DefaultTutorialPlugin.TARGET_FIRST_BOOK)
                                    reviewEditorTarget = ReviewEditorTarget(
                                        bookId = item.id,
                                        bookTitle = item.title.ifBlank { item.fileName },
                                        authors = item.authors,
                                        seriesName = item.series
                                    )
                                },
                                onViewReviews = { viewingMatchedBook = item },
                                onShare = { onBookShare(item) },
                                onRequestDelete = { deleteCandidate = item }
                            )
                        }
                    }
                }
            }
        }
    }

    detailsBook?.let { book ->
        val progress = if (showProgress) readingProgress[book.id] else null
        val matched = matchedReviewsByBookId[book.id] ?: MatchedReviews()
        BookDetailsDialog(
            book = book,
            progressPercent = progress?.progressPercent,
            matchedReviews = matched,
            canReview = reviewPlugin != null,
            tokens = tokens,
            surface = surface,
            textPrimary = textPrimary,
            textSecondary = textSecondary,
            accent = accent,
            onRead = {
                detailsBook = null
                onBookClick(book)
            },
            onAddReview = {
                reviewEditorTarget = ReviewEditorTarget(
                    bookId = book.id,
                    bookTitle = book.title.ifBlank { book.fileName },
                    authors = book.authors,
                    seriesName = book.series
                )
            },
            onEditReview = { existing ->
                reviewEditorTarget = ReviewEditorTarget(
                    bookId = existing.bookId ?: book.id,
                    bookTitle = existing.bookTitle ?: book.title.ifBlank { book.fileName },
                    authors = book.authors.ifEmpty { listOfNotNull(existing.authorName) },
                    seriesName = existing.seriesName ?: book.series,
                    initialType = existing.targetType,
                    editingReview = existing
                )
            },
            onDeleteReview = { existing ->
                val plugin = reviewPlugin ?: return@BookDetailsDialog
                scope.launch {
                    withContext(Dispatchers.IO) { plugin.deleteReview(existing.id) }
                    reviewsVersion++
                }
            },
            onDismiss = { detailsBook = null }
        )
    }

    viewingMatchedBook?.let { book ->
        val matched = matchedReviewsByBookId[book.id] ?: MatchedReviews()
        if (matched.isEmpty) {
            viewingMatchedBook = null
        } else {
            MatchedReviewsDialog(
                title = book.title.ifBlank { book.fileName },
                matched = matched,
                tokens = tokens,
                onAddReview = {
                    viewingMatchedBook = null
                    reviewEditorTarget = ReviewEditorTarget(
                        bookId = book.id,
                        bookTitle = book.title.ifBlank { book.fileName },
                        authors = book.authors,
                        seriesName = book.series
                    )
                },
                onEditReview = { existing ->
                    viewingMatchedBook = null
                    reviewEditorTarget = ReviewEditorTarget(
                        bookId = existing.bookId ?: book.id,
                        bookTitle = existing.bookTitle ?: book.title.ifBlank { book.fileName },
                        authors = book.authors.ifEmpty { listOfNotNull(existing.authorName) },
                        seriesName = existing.seriesName ?: book.series,
                        initialType = existing.targetType,
                        editingReview = existing
                    )
                },
                onDeleteReview = { existing ->
                    val plugin = reviewPlugin ?: return@MatchedReviewsDialog
                    scope.launch {
                        withContext(Dispatchers.IO) { plugin.deleteReview(existing.id) }
                        reviewsVersion++
                    }
                },
                onDismiss = { viewingMatchedBook = null }
            )
        }
    }

    reviewEditorTarget?.let { target ->
        ReviewEditorDialog(
            target = target,
            tokens = tokens,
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

    deleteCandidate?.let { book ->
        AlertDialog(
            onDismissRequest = { deleteCandidate = null },
            containerColor = surface,
            titleContentColor = textPrimary,
            textContentColor = textPrimary,
            title = { Text(stringResource(R.string.shelf_delete_confirm_title), color = textPrimary) },
            text = {
                Text(
                    text = stringResource(
                        R.string.shelf_delete_confirm_message,
                        book.title.ifBlank { book.fileName }
                    ),
                    color = textSecondary
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteCandidate = null
                        onBookDelete(book)
                    }
                ) {
                    Text(
                        text = stringResource(R.string.action_delete),
                        color = errorColor
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteCandidate = null }) {
                    Text(
                        text = stringResource(R.string.action_cancel),
                        color = textSecondary
                    )
                }
            }
        )
    }
}

@Composable
private fun ShelfControlsBar(
    selectedSort: LibrarySortBy,
    filterAuthor: String?,
    filterSeries: String?,
    filterGenre: String?,
    availableAuthors: List<String>,
    availableSeries: List<String>,
    availableGenres: List<String>,
    hasActiveFilter: Boolean,
    fg: Color,
    fgSecondary: Color,
    surface: Color,
    accent: Color,
    onSortSelect: (LibrarySortBy) -> Unit,
    onAuthorSelect: (String?) -> Unit,
    onSeriesSelect: (String?) -> Unit,
    onGenreSelect: (String?) -> Unit,
    onClearFilters: () -> Unit
) {
    val sortOptions = listOf(
        LibrarySortBy.DATE_ADDED to R.string.settings_sort_date,
        LibrarySortBy.TITLE to R.string.settings_sort_title,
        LibrarySortBy.AUTHOR to R.string.settings_sort_author,
        LibrarySortBy.GENRE to R.string.settings_sort_genre,
        LibrarySortBy.PUBLISHED_DATE to R.string.settings_sort_published
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 10.dp)
            .horizontalScroll(rememberScrollState())
    ) {
        // Сортировка
        var sortExpanded by remember { mutableStateOf(false) }
        val currentSortLabel = stringResource(
            sortOptions.firstOrNull { it.first == selectedSort }?.second ?: R.string.settings_sort_date
        )
        Box {
            FilterPill(
                text = "${stringResource(R.string.shelf_sort_label)}: $currentSortLabel ▾",
                active = true,
                fg = fg,
                accent = accent,
                onClick = { sortExpanded = true }
            )
            DropdownMenu(
                expanded = sortExpanded,
                onDismissRequest = { sortExpanded = false },
                modifier = Modifier.background(surface)
            ) {
                sortOptions.forEach { [sort, resId] ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(resId),
                                color = if (sort == selectedSort) accent else fg,
                                fontWeight = if (sort == selectedSort) FontWeight.SemiBold else FontWeight.Normal
                            )
                        },
                        onClick = {
                            sortExpanded = false
                            onSortSelect(sort)
                        }
                    )
                }
            }
        }

        if (availableAuthors.isNotEmpty()) {
            StringFilterPill(
                label = stringResource(R.string.shelf_filter_author),
                selected = filterAuthor,
                options = availableAuthors,
                fg = fg,
                surface = surface,
                accent = accent,
                onSelect = onAuthorSelect
            )
        }

        if (availableSeries.isNotEmpty()) {
            StringFilterPill(
                label = stringResource(R.string.shelf_filter_series),
                selected = filterSeries,
                options = availableSeries,
                fg = fg,
                surface = surface,
                accent = accent,
                onSelect = onSeriesSelect
            )
        }

        if (availableGenres.isNotEmpty()) {
            StringFilterPill(
                label = stringResource(R.string.shelf_filter_genre),
                selected = filterGenre,
                options = availableGenres,
                fg = fg,
                surface = surface,
                accent = accent,
                onSelect = onGenreSelect
            )
        }

        if (hasActiveFilter) {
            Text(
                text = stringResource(R.string.shelf_filter_clear),
                color = fgSecondary,
                fontSize = 12.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(fg.copy(alpha = 0.08f))
                    .clickable(onClick = onClearFilters)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }
    }
}

@Composable
private fun StringFilterPill(
    label: String,
    selected: String?,
    options: List<String>,
    fg: Color,
    surface: Color,
    accent: Color,
    onSelect: (String?) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val pillText = if (selected != null) "$label: $selected ▾" else "$label ▾"

    Box {
        FilterPill(
            text = pillText,
            active = selected != null,
            fg = fg,
            accent = accent,
            onClick = { expanded = true }
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.background(surface)
        ) {
            DropdownMenuItem(
                text = {
                    Text(
                        text = stringResource(R.string.shelf_filter_all),
                        color = if (selected == null) accent else fg,
                        fontWeight = if (selected == null) FontWeight.SemiBold else FontWeight.Normal
                    )
                },
                onClick = {
                    expanded = false
                    onSelect(null)
                }
            )
            options.forEach { option ->
                val isSelected = option.equals(selected, ignoreCase = true)
                DropdownMenuItem(
                    text = {
                        Text(
                            text = option,
                            color = if (isSelected) accent else fg,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    }
                )
            }
        }
    }
}

@Composable
private fun FilterPill(
    text: String,
    active: Boolean,
    fg: Color,
    accent: Color,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(8.dp)
    Text(
        text = text,
        color = if (active) accent else fg.copy(alpha = 0.85f),
        fontSize = 12.sp,
        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(shape)
            .background(if (active) accent.copy(alpha = 0.14f) else fg.copy(alpha = 0.06f))
            .border(1.dp, if (active) accent.copy(alpha = 0.5f) else fg.copy(alpha = 0.15f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookCard(
    item: LibraryBook,
    compact: Boolean,
    progressPercent: Int?,
    matchedReviews: MatchedReviews,
    tokens: ThemeTokens,
    canReview: Boolean,
    textPrimary: Color,
    textSecondary: Color,
    surface: Color,
    accent: Color,
    errorColor: Color,
    onClick: () -> Unit,
    onShowDetails: () -> Unit,
    onLeaveReview: () -> Unit,
    onViewReviews: () -> Unit,
    onShare: () -> Unit,
    onRequestDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val coverBitmap = rememberCoverBitmap(item.coverPath, maxDimPx = if (compact) 220 else 360)

    val tutorialTargets = LocalTutorialTargets.current
    Box(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = {
                        tutorialTargets?.notifyInteraction(DefaultTutorialPlugin.TARGET_FIRST_BOOK)
                        menuExpanded = true
                    }
                )
        ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.67f)
                .clip(RoundedCornerShape(8.dp))
                .background(textPrimary.copy(alpha = 0.08f))
                .border(1.dp, textPrimary.copy(alpha = 0.15f), RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center
        ) {
            if (coverBitmap != null) {
                Image(
                    bitmap = coverBitmap,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(
                    text = item.title.ifBlank { item.fileName },
                    color = accent,
                    fontSize = if (compact) 11.sp else 14.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    maxLines = if (compact) 3 else 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(if (compact) 6.dp else 12.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(if (compact) 4.dp else 6.dp))

        Text(
            text = item.title.ifBlank { item.fileName },
            color = textPrimary,
            fontSize = if (compact) 11.sp else 14.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        val author = AuthorCanonicalizer.formatAuthorsSurnameFirst(item.authors)
        if (author.isNotBlank()) {
            Text(
                text = author,
                color = textSecondary,
                fontSize = if (compact) 10.sp else 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        val seriesLabel = buildSeriesLabel(item)
        if (seriesLabel != null && !compact) {
            Text(
                text = seriesLabel,
                color = accent.copy(alpha = 0.85f),
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (progressPercent != null) {
            Spacer(modifier = Modifier.height(if (compact) 3.dp else 4.dp))
            BookProgressIndicator(
                percent = progressPercent,
                compact = compact,
                textPrimary = textPrimary,
                accent = accent
            )
        }

        if (!matchedReviews.isEmpty) {
            Spacer(modifier = Modifier.height(if (compact) 3.dp else 4.dp))
            ReviewMatchBadge(
                matched = matchedReviews,
                tokens = tokens,
                compact = true,
                onClick = onViewReviews
            )
        }
        }

        BookContextMenu(
            expanded = menuExpanded,
            surface = surface,
            textPrimary = textPrimary,
            textSecondary = textSecondary,
            accent = accent,
            errorColor = errorColor,
            canReview = canReview,
            onDismiss = { menuExpanded = false },
            onRead = {
                menuExpanded = false
                onClick()
            },
            onShowDetails = {
                menuExpanded = false
                onShowDetails()
            },
            onLeaveReview = {
                menuExpanded = false
                onLeaveReview()
            },
            onShare = {
                menuExpanded = false
                onShare()
            },
            onRequestDelete = {
                menuExpanded = false
                onRequestDelete()
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookListRow(
    item: LibraryBook,
    progressPercent: Int?,
    matchedReviews: MatchedReviews,
    tokens: ThemeTokens,
    canReview: Boolean,
    textPrimary: Color,
    textSecondary: Color,
    surface: Color,
    accent: Color,
    errorColor: Color,
    onClick: () -> Unit,
    onShowDetails: () -> Unit,
    onLeaveReview: () -> Unit,
    onViewReviews: () -> Unit,
    onShare: () -> Unit,
    onRequestDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val coverBitmap = rememberCoverBitmap(item.coverPath, maxDimPx = 180)
    val shape = RoundedCornerShape(8.dp)

    val tutorialTargets = LocalTutorialTargets.current
    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(textPrimary.copy(alpha = 0.06f))
                .border(1.dp, textPrimary.copy(alpha = 0.12f), shape)
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = {
                        tutorialTargets?.notifyInteraction(DefaultTutorialPlugin.TARGET_FIRST_BOOK)
                        menuExpanded = true
                    }
                )
                .padding(10.dp)
        ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .width(48.dp)
                .height(70.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(textPrimary.copy(alpha = 0.08f))
                .border(1.dp, textPrimary.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
        ) {
            if (coverBitmap != null) {
                Image(
                    bitmap = coverBitmap,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(
                    text = item.title.take(2).uppercase(),
                    color = accent,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title.ifBlank { item.fileName },
                color = textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val author = AuthorCanonicalizer.formatAuthorsSurnameFirst(item.authors)
            if (author.isNotBlank()) {
                Text(
                    text = author,
                    color = textSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            val metaParts = buildList {
                buildSeriesLabel(item)?.let { add(it) }
                item.genres.firstOrNull()?.let { add(it) }
                item.publishedDate?.let { add(it) }
            }
            if (metaParts.isNotEmpty()) {
                Text(
                    text = metaParts.joinToString(" · "),
                    color = accent.copy(alpha = 0.85f),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (progressPercent != null) {
                Spacer(Modifier.height(4.dp))
                BookProgressIndicator(
                    percent = progressPercent,
                    compact = false,
                    textPrimary = textPrimary,
                    accent = accent
                )
            }
            if (!matchedReviews.isEmpty) {
                Spacer(Modifier.height(4.dp))
                ReviewMatchBadge(
                    matched = matchedReviews,
                    tokens = tokens,
                    compact = false,
                    onClick = onViewReviews
                )
            }
        }
        }

        BookContextMenu(
            expanded = menuExpanded,
            surface = surface,
            textPrimary = textPrimary,
            textSecondary = textSecondary,
            accent = accent,
            errorColor = errorColor,
            canReview = canReview,
            onDismiss = { menuExpanded = false },
            onRead = {
                menuExpanded = false
                onClick()
            },
            onShowDetails = {
                menuExpanded = false
                onShowDetails()
            },
            onLeaveReview = {
                menuExpanded = false
                onLeaveReview()
            },
            onShare = {
                menuExpanded = false
                onShare()
            },
            onRequestDelete = {
                menuExpanded = false
                onRequestDelete()
            }
        )
    }
}

@Composable
private fun BookContextMenu(
    expanded: Boolean,
    surface: Color,
    textPrimary: Color,
    textSecondary: Color,
    accent: Color,
    errorColor: Color,
    canReview: Boolean,
    onDismiss: () -> Unit,
    onRead: () -> Unit,
    onShowDetails: () -> Unit,
    onLeaveReview: () -> Unit,
    onShare: () -> Unit,
    onRequestDelete: () -> Unit
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier.background(surface)
    ) {
        DropdownMenuItem(
            text = {
                Text(
                    text = stringResource(R.string.action_read),
                    color = accent,
                    fontWeight = FontWeight.Medium
                )
            },
            onClick = onRead
        )
        DropdownMenuItem(
            text = {
                Text(
                    text = stringResource(R.string.shelf_book_details),
                    color = textPrimary
                )
            },
            onClick = onShowDetails
        )
        DropdownMenuItem(
            enabled = canReview,
            text = {
                Text(
                    text = stringResource(R.string.shelf_book_review),
                    color = if (canReview) textPrimary else textSecondary.copy(alpha = 0.45f)
                )
            },
            onClick = onLeaveReview
        )
        DropdownMenuItem(
            text = {
                Text(
                    text = stringResource(R.string.action_share),
                    color = textPrimary
                )
            },
            onClick = onShare
        )
        DropdownMenuItem(
            text = {
                Text(
                    text = stringResource(R.string.action_delete),
                    color = errorColor
                )
            },
            onClick = onRequestDelete
        )
    }
}

@Composable
private fun BookDetailsDialog(
    book: LibraryBook,
    progressPercent: Int?,
    matchedReviews: MatchedReviews,
    canReview: Boolean,
    tokens: ThemeTokens,
    surface: Color,
    textPrimary: Color,
    textSecondary: Color,
    accent: Color,
    onRead: () -> Unit,
    onAddReview: () -> Unit,
    onEditReview: (ReviewRecord) -> Unit,
    onDeleteReview: (ReviewRecord) -> Unit,
    onDismiss: () -> Unit
) {
    val coverBitmap = rememberCoverBitmap(book.coverPath, maxDimPx = 540)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = surface,
        titleContentColor = textPrimary,
        textContentColor = textPrimary,
        title = {
            Text(
                text = book.title.ifBlank { book.fileName },
                color = textPrimary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                if (coverBitmap != null) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Image(
                            bitmap = coverBitmap,
                            contentDescription = book.title,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .heightIn(max = 180.dp)
                                .clip(RoundedCornerShape(8.dp))
                        )
                    }
                }

                if (book.authors.isNotEmpty()) {
                    BookMetaRow(
                        label = stringResource(R.string.opds_book_authors),
                        value = AuthorCanonicalizer.formatAuthorsSurnameFirst(book.authors),
                        labelColor = textSecondary,
                        valueColor = textPrimary
                    )
                }

                buildSeriesLabel(book)?.let { seriesLabel ->
                    BookMetaRow(
                        label = stringResource(R.string.shelf_book_series),
                        value = seriesLabel,
                        labelColor = textSecondary,
                        valueColor = accent
                    )
                }

                if (book.genres.isNotEmpty()) {
                    BookMetaRow(
                        label = stringResource(R.string.opds_book_genres),
                        value = book.genres.joinToString(", "),
                        labelColor = textSecondary,
                        valueColor = textPrimary
                    )
                }

                book.language?.takeIf { it.isNotBlank() }?.let { lang ->
                    BookMetaRow(
                        label = stringResource(R.string.opds_book_language),
                        value = lang,
                        labelColor = textSecondary,
                        valueColor = textPrimary
                    )
                }

                book.publishedDate?.takeIf { it.isNotBlank() }?.let { published ->
                    BookMetaRow(
                        label = stringResource(R.string.opds_book_issued),
                        value = published,
                        labelColor = textSecondary,
                        valueColor = textPrimary
                    )
                }

                if (progressPercent != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = stringResource(R.string.shelf_book_progress),
                            color = textSecondary,
                            fontSize = 11.sp
                        )
                        BookProgressIndicator(
                            percent = progressPercent,
                            compact = false,
                            textPrimary = textPrimary,
                            accent = accent
                        )
                    }
                }

                BookMetaRow(
                    label = stringResource(R.string.shelf_book_file),
                    value = book.fileName,
                    labelColor = textSecondary,
                    valueColor = textSecondary
                )

                if (canReview) {
                    MatchedReviewsSection(
                        matched = matchedReviews,
                        tokens = tokens,
                        onAddReview = onAddReview,
                        onEditReview = onEditReview,
                        onDeleteReview = onDeleteReview
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onRead) {
                Text(stringResource(R.string.action_read), color = accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close), color = textSecondary)
            }
        }
    )
}

@Composable
private fun BookProgressIndicator(
    percent: Int,
    compact: Boolean,
    textPrimary: Color,
    accent: Color
) {
    val clamped = percent.coerceIn(0, 100)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        LinearProgressIndicator(
            progress = { clamped / 100f },
            color = accent,
            trackColor = textPrimary.copy(alpha = 0.14f),
            drawStopIndicator = {},
            modifier = Modifier
                .weight(1f)
                .height(if (compact) 3.dp else 4.dp)
                .clip(RoundedCornerShape(2.dp))
        )
        Text(
            text = "$clamped%",
            color = accent,
            fontSize = if (compact) 10.sp else 11.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun BookMetaRow(
    label: String,
    value: String,
    labelColor: Color,
    valueColor: Color
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(text = label, color = labelColor, fontSize = 11.sp)
        Text(text = value, color = valueColor, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

private fun buildSeriesLabel(item: LibraryBook): String? {
    val s = item.series?.ifBlank { null } ?: return null
    val idx = item.seriesIndex?.ifBlank { null }
    return if (idx != null) "$s #$idx" else s
}

private val coverBitmapCache = LruCache<String, ImageBitmap>(64)

@Composable
private fun rememberCoverBitmap(coverPath: String?, maxDimPx: Int): ImageBitmap? {
    val cacheKey = if (coverPath != null) "$coverPath@$maxDimPx" else null
    var bitmap by remember(cacheKey) {
        mutableStateOf(cacheKey?.let { coverBitmapCache.get(it) })
    }
    LaunchedEffect(cacheKey) {
        if (cacheKey == null || bitmap != null) return@LaunchedEffect
        val decoded = withContext(Dispatchers.IO) {
            decodeSampledCover(coverPath!!, maxDimPx)
        }
        if (decoded != null) {
            coverBitmapCache.put(cacheKey, decoded)
            bitmap = decoded
        }
    }
    return bitmap
}

private fun decodeSampledCover(path: String, maxDimPx: Int): ImageBitmap? = runCatching {
    val file = File(path)
    if (!file.exists()) return@runCatching null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    var sampleSize = 1
    while ((bounds.outWidth / sampleSize) > maxDimPx * 2 || (bounds.outHeight / sampleSize) > maxDimPx * 2) {
        sampleSize *= 2
    }
    val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    BitmapFactory.decodeFile(path, opts)?.asImageBitmap()
}.getOrNull()

private fun parseSeriesNumber(raw: String?): Double {
    if (raw.isNullOrBlank()) return Double.MAX_VALUE
    val match = Regex("\\d+(?:[.,]\\d+)?").find(raw) ?: return Double.MAX_VALUE
    return match.value.replace(',', '.').toDoubleOrNull() ?: Double.MAX_VALUE
}
