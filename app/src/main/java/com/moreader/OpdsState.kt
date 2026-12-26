package com.moreader

import com.moreader.core.OpdsEntry
import com.moreader.core.OpdsFeed
import com.moreader.core.OpdsSearchLink

data class OpdsCrumb(
    val url: String,
    val title: String
)

data class BatchDownloadProgress(
    val completed: Int,
    val total: Int
)

data class FailedDownload(
    val entryKey: String,
    val entry: OpdsEntry,
    val reason: String
)

data class OpdsUiState(
    val catalogName: String = "",
    val activeCatalogUseTor: Boolean = false,
    val navStack: List<OpdsCrumb> = emptyList(), // история переходов по каталогу (хлебные крошки)
    val feedCache: Map<String, OpdsFeed> = emptyMap(),
    val currentFeed: OpdsFeed? = null,
    val catalogSearchLinks: List<OpdsSearchLink> = emptyList(), // ссылки поиска из корня каталога
    val resolvedSearchLinks: List<OpdsSearchLink> = emptyList(), // раскрытые и дедуплицированные шаблоны
    val resolvedSearchSourceKey: String? = null,
    val isResolvingSearch: Boolean = false,
    val searchResolveError: String? = null,
    val isSearchOpen: Boolean = false,
    val searchQuery: String = "",
    val selectedSearchIndex: Int = 0,
    val openedBook: Pair<String, OpdsEntry>? = null, // открытая подробная карточка книги
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val loadMoreError: String? = null,
    val downloadingEntryId: String? = null,
    val isSelectionMode: Boolean = false,
    val selectedEntryIds: Set<String> = emptySet(),
    val downloadedEntryKeys: Set<String> = emptySet(),
    val failedDownloads: List<FailedDownload> = emptyList(),
    val isFailuresExpanded: Boolean = false,
    val batchProgress: BatchDownloadProgress? = null,
    val statusMessage: String? = null,
    val statusIsError: Boolean = false,
    val error: String? = null
) {
    val canGoBack: Boolean get() = navStack.size > 1
    val isInCatalog: Boolean get() = navStack.isNotEmpty()
    val currentUrl: String? get() = navStack.lastOrNull()?.url
    val isBusyDownloading: Boolean get() = downloadingEntryId != null || batchProgress != null
    val effectiveRawSearchLinks: List<OpdsSearchLink>
        get() = currentFeed?.searchLinks?.takeIf { it.isNotEmpty() } ?: catalogSearchLinks
}

fun opdsEntryKey(entry: OpdsEntry, index: Int): String =
    entry.id.ifBlank { entry.acquisitionLinks.firstOrNull()?.href ?: entry.navHref ?: "${entry.title}#$index" }
