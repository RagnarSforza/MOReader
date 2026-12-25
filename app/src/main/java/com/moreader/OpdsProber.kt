package com.moreader

import com.moreader.core.ReaderErrorCode
import com.moreader.core.ReaderException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URI
import javax.xml.parsers.DocumentBuilderFactory

suspend fun probeOpdsCatalog(rawUrl: String): Result<String> = withContext(Dispatchers.IO) {
    try {
        val normalized = rawUrl.trim().let {
            if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it"
        }
        val conn = (URI.create(normalized).toURL().openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            useCaches = false
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "MoReader/1.0")
            setRequestProperty("Cache-Control", "no-cache")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                try { conn.errorStream?.use { it.skip(Long.MAX_VALUE) } } catch (_: Throwable) {}
                throw ReaderException(ReaderErrorCode.HTTP_ERROR, listOf(code.toString()))
            }

            val doc = DocumentBuilderFactory.newInstance()
                .apply { isNamespaceAware = true }
                .newDocumentBuilder()
                .parse(conn.inputStream)

            val rootName = doc.documentElement?.localName ?: doc.documentElement?.nodeName
            if (!rootName.equals("feed", ignoreCase = true)) {
                throw ReaderException(ReaderErrorCode.NOT_OPDS_FEED, listOf(rootName.orEmpty()))
            }

            val titles = doc.getElementsByTagNameNS("*", "title")
            val title = if (titles.length > 0) titles.item(0).textContent?.trim() else null
            Result.success(title?.ifBlank { null } ?: URI.create(normalized).host ?: normalized)
        } finally {
            conn.disconnect()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }
}
