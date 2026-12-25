package com.moreader.plugin.catalog.opds

import com.moreader.core.CatalogPlugin
import com.moreader.core.NavigablePlugin
import com.moreader.core.OpdsEntry
import com.moreader.core.OpdsFeed
import com.moreader.core.OpdsLink
import com.moreader.core.PluginContext
import com.moreader.core.ReaderErrorCode
import com.moreader.core.ReaderException
import com.moreader.core.ReaderPlugin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URI
import javax.xml.parsers.DocumentBuilderFactory

class DefaultOpdsPlugin : ReaderPlugin, CatalogPlugin, NavigablePlugin {
    override val id = "opds-default"
    override val name = "Default OPDS"
    override val version: String = "1.0.0"

    override val routeId: String = "opds"
    override val menuTitleKey: String = "menu_opds"

    override fun onLoad(context: PluginContext) {
        context.registerCatalog(this)
    }

    override suspend fun fetchFeed(url: String): OpdsFeed = withContext(Dispatchers.IO) {
        var activeConn: HttpURLConnection? = null
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                try { activeConn?.disconnect() } catch (_: Throwable) {}
            }
        }
        try {
            val [finalUrl, conn] = executeWithRedirects(url) { activeConn = it }
            activeConn = conn
            val code = conn.responseCode
            if (code !in 200..299) {
                drainErrorStream(conn)
                throw ReaderException(ReaderErrorCode.HTTP_ERROR, listOf(code.toString()))
            }

            val bodyBytes = conn.inputStream?.use { it.readBytes() }
                ?: throw ReaderException(ReaderErrorCode.EMPTY_RESPONSE)
            if (bodyBytes.isEmpty()) {
                throw ReaderException(ReaderErrorCode.EMPTY_RESPONSE)
            }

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
            val nextUrl = root.directChildren("link")
                .firstOrNull { it.safeAttr("rel") == "next" }
                ?.safeAttr("href")
                ?.takeIf { it.isNotBlank() }
                ?.let { resolveUrl(finalUrl, it) }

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
                    it.rel.equals("related", ignoreCase = true) &&
                        it.type.contains("atom+xml", ignoreCase = true)
                }

                // Для книги (есть acquisitionLinks) related-ссылки на автора/серию не считаем папкой навигации
                val nav = if (acquisition.isNotEmpty()) {
                    null
                } else {
                    links.firstOrNull {
                        it.type.contains("atom+xml", ignoreCase = true) &&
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

            OpdsFeed(title = feedTitle, url = finalUrl, entries = entries, nextPageUrl = nextUrl)
        } finally {
            cancelHandle.dispose()
            try { activeConn?.disconnect() } catch (_: Throwable) {}
        }
    }

    override suspend fun downloadBook(url: String): ByteArray = withContext(Dispatchers.IO) {
        var activeConn: HttpURLConnection? = null
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                try { activeConn?.disconnect() } catch (_: Throwable) {}
            }
        }
        try {
            val [_, conn] = executeWithRedirects(url) { activeConn = it }
            activeConn = conn
            val code = conn.responseCode
            if (code !in 200..299) {
                drainErrorStream(conn)
                throw ReaderException(ReaderErrorCode.HTTP_ERROR, listOf(code.toString()))
            }
            conn.inputStream?.use { it.readBytes() }
                ?: throw ReaderException(ReaderErrorCode.EMPTY_RESPONSE)
        } finally {
            cancelHandle.dispose()
            try { activeConn?.disconnect() } catch (_: Throwable) {}
        }
    }

    private fun executeWithRedirects(
        startUrl: String,
        maxRedirects: Int = 5,
        onConnectionCreated: (HttpURLConnection) -> Unit
    ): Pair<String, HttpURLConnection> {
        var currentUrl = startUrl
        repeat(maxRedirects + 1) {
            val conn = openConnection(currentUrl)
            onConnectionCreated(conn)
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_MOVED_PERM ||
                code == HttpURLConnection.HTTP_MOVED_TEMP ||
                code == HttpURLConnection.HTTP_SEE_OTHER ||
                code == 307 ||
                code == 308
            ) {
                val location = conn.getHeaderField("Location")
                drainErrorStream(conn)
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw ReaderException(ReaderErrorCode.HTTP_ERROR, listOf(code.toString()))
                }
                currentUrl = resolveUrl(currentUrl, location)
            } else {
                return currentUrl to conn
            }
        }
        throw ReaderException(ReaderErrorCode.TOO_MANY_REDIRECTS)
    }

    private fun openConnection(url: String): HttpURLConnection =
        (URI.create(url).toURL().openConnection() as HttpURLConnection).apply {
            connectTimeout = REQUEST_TIMEOUT_MS
            readTimeout = REQUEST_TIMEOUT_MS
            useCaches = false
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", "MoReader/1.0")
            setRequestProperty("Cache-Control", "no-cache")
            setRequestProperty("Pragma", "no-cache")
        }

    private fun drainErrorStream(conn: HttpURLConnection) {
        try {
            val stream = conn.errorStream ?: return
            stream.use { it.skip(Long.MAX_VALUE) }
        } catch (_: Throwable) {}
    }

    private fun resolveUrl(base: String, href: String): String =
        runCatching { URI.create(base).resolve(href).toString() }.getOrDefault(href)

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

    companion object {
        private const val REQUEST_TIMEOUT_MS = 60_000
    }
}
