package com.moreader

import com.moreader.core.ReaderErrorCode
import com.moreader.core.ReaderException
import com.moreader.core.TorProxySettings
import com.moreader.plugin.catalog.opds.OpdsHttpTransport
import com.moreader.plugin.catalog.opds.OpdsJsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.net.URI
import javax.xml.parsers.DocumentBuilderFactory

internal fun normalizeOpdsUrl(rawUrl: String, isTorUrl: Boolean = false): String {
    val trimmed = rawUrl.trim()
    if (trimmed.isEmpty()) return ""
    if (trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)
    ) {
        return trimmed
    }
    val looksOnion = isTorUrl ||
        trimmed.substringBefore('/').substringBefore(':').endsWith(".onion", ignoreCase = true)
    val defaultScheme = if (looksOnion) "http://" else "https://"
    return "$defaultScheme$trimmed"
}

suspend fun probeOpdsCatalog(
    rawUrl: String,
    proxy: TorProxySettings? = null
): Result<String> = withContext(Dispatchers.IO) {
    try {
        val normalized = normalizeOpdsUrl(rawUrl, isTorUrl = proxy != null)
        val response = OpdsHttpTransport.fetch(
            url = normalized,
            proxy = proxy,
            timeoutMs = 30_000
        )
        val title = probeOpdsBytes(response.bytes, response.contentType, response.finalUrl)
        Result.success(title)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }
}

internal fun probeOpdsBytes(
    bodyBytes: ByteArray,
    contentType: String?,
    normalizedUrl: String
): String {
    val fallbackHost = runCatching { URI.create(normalizedUrl).host }.getOrNull() ?: normalizedUrl
    if (OpdsJsonParser.looksLikeJson(bodyBytes, contentType)) {
        val title = OpdsJsonParser.probeOpds2Title(String(bodyBytes, Charsets.UTF_8))
        return title?.ifBlank { null } ?: fallbackHost
    }

    val doc = DocumentBuilderFactory.newInstance()
        .apply { isNamespaceAware = true }
        .newDocumentBuilder()
        .parse(ByteArrayInputStream(bodyBytes))

    val rootName = doc.documentElement?.localName ?: doc.documentElement?.nodeName
    if (!rootName.equals("feed", ignoreCase = true)) {
        throw ReaderException(ReaderErrorCode.NOT_OPDS_FEED, listOf(rootName.orEmpty()))
    }

    val titles = doc.getElementsByTagNameNS("*", "title")
    val title = if (titles.length > 0) titles.item(0).textContent?.trim() else null
    return title?.ifBlank { null } ?: fallbackHost
}
