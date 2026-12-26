package com.moreader.core

import java.net.URLEncoder

data class OpdsLink(
    val href: String,
    val rel: String,
    val type: String,
    val title: String? = null
)

/**
 * Ссылка поиска из OPDS-фида (как прямой URI-шаблон OpenSearch / RFC 6570,
 * так и ссылка на документ описания `application/opensearchdescription+xml`).
 */
data class OpdsSearchLink(
    val href: String,
    val type: String,
    val title: String? = null,
    val isOpenSearchDescription: Boolean = false,
    val isTemplated: Boolean = false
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
    val issued: String? = null,
    val groupTitle: String? = null,
    val groupHref: String? = null,
    val seriesName: String? = null,
    val seriesIndex: String? = null
)

data class OpdsFeed(
    val title: String,
    val url: String,
    val entries: List<OpdsEntry>,
    val nextPageUrl: String? = null,
    val searchLinks: List<OpdsSearchLink> = emptyList()
)

interface CatalogPlugin {
    suspend fun fetchFeed(url: String): OpdsFeed
    suspend fun downloadBook(url: String): ByteArray

    suspend fun fetchFeed(url: String, proxy: TorProxySettings?): OpdsFeed =
        fetchFeed(url)

    suspend fun downloadBook(url: String, proxy: TorProxySettings?): ByteArray =
        downloadBook(url)

    /**
     * Загружает бинарный ресурс каталога (например, обложку книги) с учётом прокси.
     */
    suspend fun fetchResource(url: String, proxy: TorProxySettings? = null): ByteArray =
        downloadBook(url, proxy)

    /**
     * Раскрывает поисковые ссылки каталога (включая загрузку OpenSearch Description XML)
     * и возвращает дедуплицированный список готовых шаблонов поиска.
     */
    suspend fun resolveSearchLinks(searchLinks: List<OpdsSearchLink>): List<OpdsSearchLink> =
        searchLinks.filterNot { it.isOpenSearchDescription }

    suspend fun resolveSearchLinks(
        searchLinks: List<OpdsSearchLink>,
        proxy: TorProxySettings?
    ): List<OpdsSearchLink> = resolveSearchLinks(searchLinks)

    /**
     * Подставляет поисковый запрос пользователя в шаблон поиска (OpenSearch или RFC 6570).
     */
    fun buildSearchUrl(searchLink: OpdsSearchLink, query: String): String =
        OpdsSearchTemplate.expand(searchLink.href, query)
}

/**
 * Раскрытие URI-шаблонов поиска для OPDS 1.x (OpenSearch `{searchTerms}`)
 * и OPDS 2.0 (RFC 6570 `{?query}`, `{&q}`, `{?query,author}` и т.п.).
 */
object OpdsSearchTemplate {

    private val PREFERRED_QUERY_VARS = listOf(
        "searchterms",
        "query",
        "q",
        "searchterm",
        "search",
        "term",
        "terms",
        "title",
        "keyword",
        "keywords"
    )

    private val OPTIONAL_PARAM_PAIR = Regex("([?&])([^=&?#]+)=\\{[^}]+\\?\\}")
    private val RFC6570_QUERY_EXPR = Regex("\\{([?&])([^}]+)\\}")
    private val OPENSEARCH_TERMS = Regex("\\{searchTerms\\??\\}", RegexOption.IGNORE_CASE)
    private val OPTIONAL_PLACEHOLDER = Regex("\\{[^}]+\\?\\}")
    private val SIMPLE_PLACEHOLDER = Regex("\\{([A-Za-z0-9_.:-]+)\\}")

    fun expand(template: String, query: String): String {
        val trimmedTemplate = template.trim()
        val encoded = URLEncoder.encode(query.trim(), "UTF-8").replace("+", "%20")

        var result = trimmedTemplate
        var substituted = false

        // 1. OpenSearch {searchTerms} / {searchTerms?}
        if (OPENSEARCH_TERMS.containsMatchIn(result)) {
            result = OPENSEARCH_TERMS.replace(result, Regex.escapeReplacement(encoded))
            substituted = true
        }

        // 2. Убираем опциональные пары вроде &page={startPage?} или ?lang={language?}
        result = OPTIONAL_PARAM_PAIR.replace(result) { match ->
            // Сохраняем '?' только если за ним остались другие параметры (почистим позже)
            if (match.groupValues[1] == "?") "?" else ""
        }
        result = OPTIONAL_PLACEHOLDER.replace(result, "")

        // 3. RFC 6570 query/continuation выражения: {?query}, {?query,author}, {&q}
        if (RFC6570_QUERY_EXPR.containsMatchIn(result)) {
            result = RFC6570_QUERY_EXPR.replace(result) { match ->
                val op = match.groupValues[1]
                val vars = match.groupValues[2]
                    .split(',')
                    .map { it.trim().trimEnd('*') }
                    .filter { it.isNotEmpty() }
                val targetVar = vars.firstOrNull { v ->
                    PREFERRED_QUERY_VARS.any { pref -> v.equals(pref, ignoreCase = true) }
                } ?: vars.firstOrNull()
                if (targetVar != null && !substituted) {
                    substituted = true
                    val prefixBefore = result.substring(0, match.range.first)
                    val sep = if (op == "&" || prefixBefore.contains('?')) "&" else "?"
                    "$sep$targetVar=$encoded"
                } else {
                    ""
                }
            }
        }

        // 4. Простые одиночные плейсхолдеры вроде {query} или {q}
        if (!substituted && SIMPLE_PLACEHOLDER.containsMatchIn(result)) {
            val match = SIMPLE_PLACEHOLDER.find(result)
            if (match != null) {
                result = result.replaceRange(match.range, encoded)
                substituted = true
            }
        }

        // 5. Подчищаем возможные артефакты "?&", "&&", висячие "?" / "&"
        result = result
            .replace("?&", "?")
            .replace(Regex("&{2,}"), "&")
            .trimEnd('?', '&')

        // 6. Если шаблон вообще не содержал плейсхолдеров — добавляем стандартный query-параметр
        if (!substituted) {
            val sep = if (result.contains('?')) "&" else "?"
            result = "$result${sep}searchTerm=$encoded"
        }

        return result
    }

    /**
     * Канонический ключ для дедупликации одинаковых поисковых шаблонов
     * (например, когда фид объявляет и OpenSearch XML, и тот же шаблон инлайн).
     */
    fun canonicalKey(template: String): String {
        val expandedProbe = expand(template, "__PROBE__")
        return expandedProbe
            .trim()
            .replaceFirst(Regex("^https?://", RegexOption.IGNORE_CASE), "")
            .lowercase()
    }
}

