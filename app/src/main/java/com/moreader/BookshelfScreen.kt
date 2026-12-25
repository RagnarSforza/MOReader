package com.moreader

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moreader.core.BookDocument
import com.moreader.core.LibrarySortBy
import com.moreader.core.LibraryViewMode
import com.moreader.core.NotificationSettings
import com.moreader.core.PluginHost
import com.moreader.core.ThemeTokens
import java.io.File

data class ShelfBook(
    val fileName: String,
    val document: BookDocument
)

@Composable
fun BookshelfScreen(
    books: List<LibraryBook>,
    viewMode: LibraryViewMode,
    gridColumns: Int,
    defaultSort: LibrarySortBy,
    notifications: NotificationSettings,
    isSyncing: Boolean,
    hasStorageAccess: Boolean,
    statusMessage: String?,
    tokens: ThemeTokens,
    host: PluginHost,
    registry: PluginScreenRegistry,
    currentRoute: AppRoute,
    onBookClick: (LibraryBook) -> Unit,
    onSyncClick: () -> Unit,
    onRequestStorageAccess: () -> Unit,
    onDismissStatus: () -> Unit,
    onNavigate: (AppRoute) -> Unit
) {
    val textPrimary = Color(tokens.textPrimary)
    val textSecondary = Color(tokens.textSecondary)
    val surface = Color(tokens.surface)
    val accent = Color(tokens.accent)

    var selectedSort by remember(defaultSort) { mutableStateOf(defaultSort) }
    var filterAuthor by remember { mutableStateOf<String?>(null) }
    var filterSeries by remember { mutableStateOf<String?>(null) }
    var filterGenre by remember { mutableStateOf<String?>(null) }

    val availableAuthors = remember(books) {
        books.flatMap { it.authors }.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted()
    }
    val availableSeries = remember(books) {
        books.mapNotNull { it.series?.trim()?.ifEmpty { null } }.distinct().sorted()
    }
    val availableGenres = remember(books) {
        books.flatMap { it.genres }.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted()
    }

    val filteredAndSorted = remember(books, filterAuthor, filterSeries, filterGenre, selectedSort) {
        val filtered = books.filter { book ->
            (filterAuthor == null || book.authors.any { it.equals(filterAuthor, ignoreCase = true) }) &&
                (filterSeries == null || book.series.equals(filterSeries, ignoreCase = true)) &&
                (filterGenre == null || book.genres.any { it.equals(filterGenre, ignoreCase = true) })
        }

        when (selectedSort) {
            LibrarySortBy.DATE_ADDED, LibrarySortBy.PERSONAL_RATING -> {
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
                compareBy<LibraryBook> { it.authors.firstOrNull()?.lowercase() ?: "\uFFFF" }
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

        if (!hasStorageAccess && notifications.canShowPermissions) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(accent.copy(alpha = 0.14f))
                    .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Text(
                    text = stringResource(R.string.shelf_storage_permission_hint),
                    color = textPrimary,
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f).padding(end = 10.dp)
                )
                Text(
                    text = stringResource(R.string.shelf_grant_storage),
                    color = accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(accent.copy(alpha = 0.16f))
                        .clickable(onClick = onRequestStorageAccess)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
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
                    contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(filteredAndSorted, key = { it.fileUri }) { item ->
                        BookListRow(
                            item = item,
                            textPrimary = textPrimary,
                            textSecondary = textSecondary,
                            accent = accent,
                            onClick = { onBookClick(item) }
                        )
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
                    columns = GridCells.Fixed(cols),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(hGap),
                    verticalArrangement = Arrangement.spacedBy(vGap),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(filteredAndSorted, key = { it.fileUri }) { item ->
                        BookCard(
                            item = item,
                            compact = cols >= 4,
                            textPrimary = textPrimary,
                            textSecondary = textSecondary,
                            accent = accent,
                            onClick = { onBookClick(item) }
                        )
                    }
                }
            }
        }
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

@Composable
private fun BookCard(
    item: LibraryBook,
    compact: Boolean,
    textPrimary: Color,
    textSecondary: Color,
    accent: Color,
    onClick: () -> Unit
) {
    val coverBitmap = remember(item.coverPath) {
        item.coverPath?.let { path ->
            runCatching {
                val f = File(path)
                if (f.exists()) BitmapFactory.decodeFile(path)?.asImageBitmap() else null
            }.getOrNull()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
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

        val author = item.authors.joinToString(", ")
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
    }
}

@Composable
private fun BookListRow(
    item: LibraryBook,
    textPrimary: Color,
    textSecondary: Color,
    accent: Color,
    onClick: () -> Unit
) {
    val coverBitmap = remember(item.coverPath) {
        item.coverPath?.let { path ->
            runCatching {
                val f = File(path)
                if (f.exists()) BitmapFactory.decodeFile(path)?.asImageBitmap() else null
            }.getOrNull()
        }
    }
    val shape = RoundedCornerShape(8.dp)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(textPrimary.copy(alpha = 0.06f))
            .border(1.dp, textPrimary.copy(alpha = 0.12f), shape)
            .clickable(onClick = onClick)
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
            val author = item.authors.joinToString(", ")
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
        }
    }
}

private fun buildSeriesLabel(item: LibraryBook): String? {
    val s = item.series?.ifBlank { null } ?: return null
    val idx = item.seriesIndex?.ifBlank { null }
    return if (idx != null) "$s #$idx" else s
}

private fun parseSeriesNumber(raw: String?): Double {
    if (raw.isNullOrBlank()) return Double.MAX_VALUE
    val match = Regex("\\d+(?:[.,]\\d+)?").find(raw) ?: return Double.MAX_VALUE
    return match.value.replace(',', '.').toDoubleOrNull() ?: Double.MAX_VALUE
}
