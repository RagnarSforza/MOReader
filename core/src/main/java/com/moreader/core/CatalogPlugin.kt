package com.moreader.core

data class OpdsLink(
    val href: String,
    val rel: String,
    val type: String,
    val title: String? = null
)

data class OpdsEntry(
    val id: String,
    val title: String,
    val authors: List<String>,
    val summary: String?,
    val navHref: String?,               // если не null — это папка/раздел, можно провалиться
    val acquisitionLinks: List<OpdsLink>, // если не пусто — это книга, можно скачать
    val coverUrl: String? = null,
    val thumbnailUrl: String? = null,
    val relatedLinks: List<OpdsLink> = emptyList(), // ссылки на автора, серию и т.д.
    val categories: List<String> = emptyList(),
    val language: String? = null,
    val issued: String? = null
)

data class OpdsFeed(
    val title: String,
    val url: String,
    val entries: List<OpdsEntry>,
    val nextPageUrl: String? = null
)

interface CatalogPlugin {
    suspend fun fetchFeed(url: String): OpdsFeed
    suspend fun downloadBook(url: String): ByteArray
}
