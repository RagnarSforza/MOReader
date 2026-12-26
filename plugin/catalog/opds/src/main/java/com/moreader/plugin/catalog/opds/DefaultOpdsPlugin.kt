package com.moreader.plugin.catalog.opds

import com.moreader.core.CatalogPlugin
import com.moreader.core.NavigablePlugin
import com.moreader.core.OpdsEntry
import com.moreader.core.OpdsFeed
import com.moreader.core.OpdsLink
import com.moreader.core.OpdsSearchLink
import com.moreader.core.OpdsSearchTemplate
import com.moreader.core.PluginContext
import com.moreader.core.ReaderErrorCode
import com.moreader.core.ReaderException
import com.moreader.core.ReaderPlugin
import com.moreader.core.TorProxySettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import javax.xml.parsers.DocumentBuilderFactory

class DefaultOpdsPlugin : ReaderPlugin, CatalogPlugin, NavigablePlugin {
    override val id = "opds-default"
    override val name = "Default OPDS"
    override val version: String = "1.2.0"

    override val routeId: String = "opds"
    override val menuTitleKey: String = "menu_opds"

    private val openSearchCache = ConcurrentHashMap<String, List<OpdsSearchLink>>()

    override fun onLoad(context: PluginContext) {
        context.registerCatalog(this)
    }

    override suspend fun fetchFeed(url: String): OpdsFeed = fetchFeed(url, proxy = null)

    override suspend fun fetchFeed(url: String, proxy: TorProxySettings?): OpdsFeed =
        withContext(Dispatchers.IO) {
            val fetched = OpdsHttpTransport.fetch(
                url = url,
                proxy = proxy,
                resolveRedirect = ::resolveRedirectUrl
            )
            val finalUrl = fetched.finalUrl
            val bodyBytes = fetched.bytes

            if (OpdsJsonParser.looksLikeJson(bodyBytes, fetched.contentType)) {
                return@withContext OpdsJsonParser.parseOpds2Feed(
                    jsonText = String(bodyBytes, Charsets.UTF_8),
                    feedUrl = finalUrl,
                    resolveUrl = ::resolveUrl
                )
            }

            parseAtomFeed(bodyBytes, finalUrl)
        }

    override suspend fun resolveSearchLinks(searchLinks: List<OpdsSearchLink>): List<OpdsSearchLink> =
        resolveSearchLinks(searchLinks, proxy = null)

    override suspend fun resolveSearchLinks(
        searchLinks: List<OpdsSearchLink>,
        proxy: TorProxySettings?
    ): List<OpdsSearchLink> = withContext(Dispatchers.IO) {
        if (searchLinks.isEmpty()) return@withContext emptyList()

        val directLinks = mutableListOf<OpdsSearchLink>()
        val resolvedOsdLinks = mutableListOf<OpdsSearchLink>()
        var lastOsdError: Throwable? = null
        val proxyCachePrefix = proxy?.let { "${it.type}:${it.displayAddress}|" }.orEmpty()

        for (link in searchLinks) {
            if (!link.isOpenSearchDescription) {
                directLinks += link
            } else {
                val cacheKey = proxyCachePrefix + link.href
                val cached = openSearchCache[cacheKey]
                if (cached != null) {
                    resolvedOsdLinks += cached
                } else {
                    try {
                        val templates = fetchOpenSearchDescription(link.href, fallbackTitle = link.title, proxy = proxy)
                        if (templates.isNotEmpty()) {
                            openSearchCache[cacheKey] = templates
                            resolvedOsdLinks += templates
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        lastOsdError = e
                    }
                }
            }
        }

        // Сначала берём прямые ссылки (сохраняют схему/хост текущего фида),
        // затем обогащаем заголовками и уникальными шаблонами из OpenSearch XML.
        val merged = deduplicateSearchLinks(directLinks, resolvedOsdLinks)
        if (merged.isEmpty() && lastOsdError != null) {
            throw lastOsdError
        }
        merged
    }

    override suspend fun downloadBook(url: String): ByteArray = downloadBook(url, proxy = null)

    override suspend fun downloadBook(url: String, proxy: TorProxySettings?): ByteArray =
        withContext(Dispatchers.IO) {
            OpdsHttpTransport.fetch(
                url = url,
                proxy = proxy,
                resolveRedirect = ::resolveRedirectUrl
            ).bytes
        }

    override suspend fun fetchResource(url: String, proxy: TorProxySettings?): ByteArray =
        withContext(Dispatchers.IO) {
            OpdsHttpTransport.fetch(
                url = url,
                proxy = proxy,
                timeoutMs = 30_000,
                resolveRedirect = ::resolveRedirectUrl
            ).bytes
        }

    private fun parseAtomFeed(bodyBytes: ByteArray, finalUrl: String): OpdsFeed {
        val doc = try {
            DocumentBuilderFactory.newInstance()
                .apply { isNamespaceAware = true }
                .newDocumentBuilder()
                .parse(ByteArrayInputStream(bodyBytes))
        } catch (e: Exception) {
            throw ReaderException(ReaderErrorCode.INVALID_XML, cause = e)
        }

        val root = doc.documentElement
            ?: throw ReaderException(ReaderErrorCode.INVALID_XML)

        val feedTitle = root.firstChildText("title")
            ?: runCatching { URI.create(finalUrl).host }.getOrNull()
            ?: finalUrl

        val rootLinks = root.directChildren("link")
        val nextUrl = rootLinks
            .firstOrNull { it.safeAttr("rel").split(' ').any { r -> r.equals("next", ignoreCase = true) } }
            ?.safeAttr("href")
            ?.takeIf { it.isNotBlank() }
            ?.let { resolveUrl(finalUrl, it) }

        val searchLinks = rootLinks
            .filter { linkEl ->
                linkEl.safeAttr("rel").split(' ').any { it.equals("search", ignoreCase = true) }
            }
            .mapNotNull { linkEl ->
                val rawHref = linkEl.safeAttr("href").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val type = linkEl.safeAttr("type").trim()
                val title = linkEl.safeAttr("title").trim().ifBlank { null }
                val isOsd = type.contains("opensearchdescription", ignoreCase = true)
                OpdsSearchLink(
                    href = resolveUrl(finalUrl, rawHref),
                    type = type.ifBlank { "application/atom+xml" },
                    title = title,
                    isOpenSearchDescription = isOsd,
                    isTemplated = !isOsd && rawHref.contains('{')
                )
            }

        val entries = root.directChildren("entry").map { entryEl ->
            val id = entryEl.firstChildText("id") ?: ""
            val title = entryEl.firstChildText("title") ?: ""
            val summary = entryEl.firstChildText("summary") ?: entryEl.firstChildText("content")
            val authors = entryEl.directChildren("author")
                .mapNotNull { it.firstChildText("name") }
            val categories = entryEl.directChildren("category")
                .mapNotNull { cat ->
                    cat.safeAttr("label").ifBlank { cat.safeAttr("term") }.ifBlank { null }
                }
                .distinct()
            val language = entryEl.firstChildText("language")
            val issued = entryEl.firstChildText("issued")

            val links = entryEl.directChildren("link").mapNotNull { linkEl ->
                val href = linkEl.safeAttr("href").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                OpdsLink(
                    href = resolveUrl(finalUrl, href),
                    rel = linkEl.safeAttr("rel"),
                    type = linkEl.safeAttr("type"),
                    title = linkEl.safeAttr("title").ifBlank { null }
                )
            }

            val acquisition = links.filter { it.rel.startsWith("http://opds-spec.org/acquisition") }

            val coverUrl = links.firstOrNull {
                it.rel == "http://opds-spec.org/image" || it.rel == "x-stanza-cover-image"
            }?.href
            val thumbnailUrl = links.firstOrNull {
                it.rel == "http://opds-spec.org/thumbnail" ||
                    it.rel == "http://opds-spec.org/image/thumbnail" ||
                    it.rel == "x-stanza-cover-image-thumbnail"
            }?.href

            val relatedLinks = links.filter {
                !it.rel.startsWith("http://opds-spec.org/acquisition") &&
                    (it.type.contains("atom+xml", ignoreCase = true) ||
                        it.type.contains("opds+json", ignoreCase = true)) &&
                    (it.rel == "related" || it.rel == "alternate" || it.rel == "subsection" || !it.title.isNullOrBlank())
            }

            // Для книг (есть acquisitionLinks) navHref = null, чтобы клик открывал карточку книги,
            // а не уводил в related-ссылку (например, на автора).
            val nav = if (acquisition.isNotEmpty()) {
                null
            } else {
                links.firstOrNull {
                    (it.type.contains("atom+xml", ignoreCase = true) ||
                        it.type.contains("opds+json", ignoreCase = true)) &&
                        !it.rel.startsWith("http://opds-spec.org/acquisition")
                }?.href
            }

            OpdsEntry(
                id = id,
                title = title,
                authors = authors,
                summary = summary,
                navHref = nav,
                acquisitionLinks = acquisition,
                coverUrl = coverUrl ?: thumbnailUrl,
                thumbnailUrl = thumbnailUrl ?: coverUrl,
                relatedLinks = relatedLinks,
                categories = categories,
                language = language,
                issued = issued
            )
        }

        return OpdsFeed(
            title = feedTitle,
            url = finalUrl,
            entries = entries,
            nextPageUrl = nextUrl,
            searchLinks = searchLinks
        )
    }

    private suspend fun fetchOpenSearchDescription(
        osdUrl: String,
        fallbackTitle: String?,
        proxy: TorProxySettings?
    ): List<OpdsSearchLink> {
        val fetched = OpdsHttpTransport.fetch(
            url = osdUrl,
            proxy = proxy,
            resolveRedirect = ::resolveRedirectUrl
        )
        return parseOpenSearchDescriptionXml(fetched.bytes, fetched.finalUrl, fallbackTitle)
    }

    internal fun parseOpenSearchDescriptionXml(
        bodyBytes: ByteArray,
        osdUrl: String,
        fallbackTitle: String? = null
    ): List<OpdsSearchLink> {
        val doc = try {
            DocumentBuilderFactory.newInstance()
                .apply { isNamespaceAware = true }
                .newDocumentBuilder()
                .parse(ByteArrayInputStream(bodyBytes))
        } catch (e: Exception) {
            throw ReaderException(ReaderErrorCode.INVALID_XML, cause = e)
        }
        val root = doc.documentElement
            ?: throw ReaderException(ReaderErrorCode.INVALID_XML)

        val shortName = root.firstChildText("ShortName")
        val description = root.firstChildText("Description")

        val allUrlElements = root.directChildren("Url")
        val rawTemplates = allUrlElements.mapNotNull { urlEl ->
            val rawTemplate = urlEl.safeAttr("template").trim().ifBlank { null } ?: return@mapNotNull null
            val rel = urlEl.safeAttr("rel").trim()
            if (rel.equals("self", ignoreCase = true) || rel.equals("suggestions", ignoreCase = true)) {
                return@mapNotNull null
            }
            val type = urlEl.safeAttr("type").trim()
            if (type.contains("opensearchdescription", ignoreCase = true)) {
                return@mapNotNull null
            }
            val explicitTitle = urlEl.safeAttr("title").trim().ifBlank { null }
                ?: urlEl.safeAttr("name").trim().ifBlank { null }
            val resolvedTemplate = resolveUrl(osdUrl, rawTemplate)
            Triple(resolvedTemplate, type.ifBlank { "application/atom+xml" }, explicitTitle)
        }

        val feedRaw = rawTemplates.filter { isFeedSearchMimeType(it.second) }
        val nonHtmlRaw = rawTemplates.filterNot { it.second.contains("html", ignoreCase = true) }
        val chosenRaw = when {
            feedRaw.isNotEmpty() -> feedRaw
            nonHtmlRaw.isNotEmpty() -> nonHtmlRaw
            else -> rawTemplates
        }

        val baseTitle = shortName ?: fallbackTitle ?: description
        return chosenRaw.map { item ->
            val resolvedTemplate = item.first
            val mimeType = item.second
            val explicitTitle = item.third
            val title = explicitTitle ?: inferSearchTemplateLabel(
                template = resolvedTemplate,
                baseTitle = baseTitle,
                hasMultiple = chosenRaw.size > 1
            )
            OpdsSearchLink(
                href = resolvedTemplate,
                type = mimeType,
                title = title,
                isOpenSearchDescription = false,
                isTemplated = true
            )
        }
    }

    private fun inferSearchTemplateLabel(
        template: String,
        baseTitle: String?,
        hasMultiple: Boolean
    ): String? {
        if (!hasMultiple) return baseTitle
        val paramMatch = Regex("[?&](?:searchType|search_type|type|scope|by|filter)=([^&{}]+)", RegexOption.IGNORE_CASE)
            .find(template)
        val hint = paramMatch?.groupValues?.getOrNull(1)?.trim()?.ifBlank { null }
        return when {
            hint != null && !baseTitle.isNullOrBlank() -> "$baseTitle ($hint)"
            hint != null -> hint
            else -> baseTitle
        }
    }

    private fun isFeedSearchMimeType(type: String): Boolean {
        val lower = type.lowercase()
        return lower.contains("atom+xml") ||
            lower.contains("opds+json") ||
            lower.contains("opds") ||
            lower.contains("application/json") ||
            lower.contains("application/xml")
    }

    private fun deduplicateSearchLinks(
        directLinks: List<OpdsSearchLink>,
        osdLinks: List<OpdsSearchLink>
    ): List<OpdsSearchLink> {
        val byKey = LinkedHashMap<String, OpdsSearchLink>()

        fun addOrMerge(link: OpdsSearchLink) {
            val key = OpdsSearchTemplate.canonicalKey(link.href)
            val existing = byKey[key]
            if (existing == null) {
                byKey[key] = link
            } else {
                // Предпочитаем https при совпадении, но подтягиваем непустой title из второго варианта
                val preferNewHref = !existing.href.startsWith("https://", ignoreCase = true) &&
                    link.href.startsWith("https://", ignoreCase = true)
                val mergedTitle = existing.title?.takeIf { it.isNotBlank() }
                    ?: link.title?.takeIf { it.isNotBlank() }
                byKey[key] = existing.copy(
                    href = if (preferNewHref) link.href else existing.href,
                    type = existing.type.ifBlank { link.type },
                    title = mergedTitle
                )
            }
        }

        directLinks.forEach(::addOrMerge)
        osdLinks.forEach(::addOrMerge)
        return byKey.values.toList()
    }

    internal fun resolveRedirectUrl(base: String, href: String): String {
        val trimmed = href.trim()
        val resolved = runCatching { URI.create(base).resolve(trimmed).toString() }.getOrDefault(trimmed)
        val upgraded = upgradeSameHostSchemeIfNeeded(base, resolved)
        // Повышаем same-host http->https при редиректе, только если это не приведёт к циклу на тот же URL
        return if (upgraded != base) upgraded else resolved
    }

    internal fun resolveUrl(base: String, href: String): String {
        val trimmed = href.trim()
        // URI.resolve падает на фигурных скобках URI-шаблонов ({searchTerms}, {?query}),
        // поэтому аккуратно склеиваем относительные шаблоны через временно экранированные скобки.
        val resolved = if (trimmed.contains('{') || trimmed.contains('}')) {
            val encodedBraces = trimmed
                .replace("{", "__OPDS_LB__")
                .replace("}", "__OPDS_RB__")
            val merged = runCatching { URI.create(base).resolve(encodedBraces).toString() }
                .getOrDefault(encodedBraces)
            merged
                .replace("__OPDS_LB__", "{")
                .replace("__OPDS_RB__", "}")
        } else {
            runCatching { URI.create(base).resolve(trimmed).toString() }.getOrDefault(trimmed)
        }
        return upgradeSameHostSchemeIfNeeded(base, resolved)
    }

    /**
     * Многие OPDS-сервера за SSL-прокси (например, Flibusta) отдают внутри XML/OpenSearch
     * абсолютные ссылки со схемой `http://` на свой же хост, даже когда запрос пришёл по `https://`.
     * Сохраняем `https://` для того же хоста (если не указан нестандартный порт).
     */
    private fun upgradeSameHostSchemeIfNeeded(base: String, resolved: String): String {
        if (!base.startsWith("https://", ignoreCase = true) ||
            !resolved.startsWith("http://", ignoreCase = true)
        ) {
            return resolved
        }
        val baseHost = extractNormalizedHost(base) ?: return resolved
        val targetHost = extractNormalizedHost(resolved) ?: return resolved
        if (!baseHost.equals(targetHost, ignoreCase = true)) return resolved

        val targetPort = extractExplicitPort(resolved)
        if (targetPort != null && targetPort != 80) return resolved

        return "https://" + resolved.substring("http://".length)
    }

    private fun extractNormalizedHost(url: String): String? {
        val safe = url.replace("{", "%7B").replace("}", "%7D")
        val host = runCatching { URI.create(safe).host }.getOrNull()?.trim()?.ifBlank { null }
            ?: return null
        return host.removePrefix("www.")
    }

    private fun extractExplicitPort(url: String): Int? {
        val safe = url.replace("{", "%7B").replace("}", "%7D")
        val port = runCatching { URI.create(safe).port }.getOrDefault(-1)
        return port.takeIf { it > 0 }
    }

    private fun Element.safeAttr(name: String): String =
        runCatching { getAttribute(name) }.getOrNull().orEmpty()

    private fun Element.directChildren(localName: String): List<Element> {
        val result = mutableListOf<Element>()
        val nodes = childNodes ?: return result
        for (i in 0 until nodes.length) {
            val node = nodes.item(i)
            if (node is Element && (node.localName == localName || node.nodeName == localName || node.nodeName.endsWith(":$localName"))) {
                result.add(node)
            }
        }
        return result
    }

    private fun Element.firstChildText(localName: String): String? =
        directChildren(localName).firstOrNull()?.textContent?.trim()?.ifBlank { null }
}
