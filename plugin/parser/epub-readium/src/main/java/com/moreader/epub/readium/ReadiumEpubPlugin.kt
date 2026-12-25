package com.moreader.epub.readium

import android.content.Context
import com.moreader.core.BookChapter
import com.moreader.core.BookDocument
import com.moreader.core.BookResource
import com.moreader.core.FormatParser
import com.moreader.core.PluginContext
import com.moreader.core.ReaderErrorCode
import com.moreader.core.ReaderException
import com.moreader.core.ReaderPlugin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser
import java.io.File

class ReadiumEpubPlugin(
    private val appContext: Context
) : ReaderPlugin, FormatParser {

    override val id: String = "parser.epub.readium"
    override val name: String = "Readium EPUB Parser"
    override val version: String = "1.0.0"

    override val supportedExtensions: Set<String> = setOf("epub")

    override fun onLoad(context: PluginContext) {
        context.registerParser(this)
    }

    override suspend fun parse(bytes: ByteArray): BookDocument = withContext(Dispatchers.IO) {
        val tempFile = File.createTempFile("moreader_", ".epub", appContext.cacheDir)
        try {
            tempFile.writeBytes(bytes)

            val httpClient = DefaultHttpClient()
            val assetRetriever = AssetRetriever(appContext.contentResolver, httpClient)
            val parser = DefaultPublicationParser(appContext, httpClient, assetRetriever, pdfFactory = null)
            val opener = PublicationOpener(parser)

            val asset = assetRetriever.retrieve(tempFile).getOrNull()
                ?: throw ReaderException(ReaderErrorCode.EPUB_OPEN_FAILED)

            val publication = opener.open(asset, allowUserInteraction = false).getOrNull()
                ?: throw ReaderException(ReaderErrorCode.EPUB_PARSE_FAILED)

            try {
                val meta = publication.metadata

                // 1. Забираем все ресурсы (картинки, CSS, шрифты) по их родным путям
                val resources = mutableMapOf<String, BookResource>()
                var coverId: String? = null

                for (link in publication.resources) {
                    val path = link.href.toString().trimStart('/')
                    val mime = link.mediaType?.toString() ?: "application/octet-stream"
                    val data = publication.get(link)?.let { res ->
                        try { res.read().getOrNull() } finally { res.close() }
                    } ?: continue

                    resources[path] = BookResource(mimeType = mime, bytes = data)
                    if ("cover" in link.rels) {
                        coverId = path
                    }
                }

                // 2. Забираем главы как есть, сохраняя родной путь в id
                val chapters = publication.readingOrder.mapIndexedNotNull { index, link ->
                    val rawHtml = publication.get(link)?.let { res ->
                        try { res.read().getOrNull()?.decodeToString() } finally { res.close() }
                    } ?: return@mapIndexedNotNull null

                    BookChapter(
                        id = link.href.toString().trimStart('/'),
                        title = link.title ?: "Глава ${index + 1}",
                        htmlBody = rawHtml
                    )
                }

                val seriesCollection = meta.belongsToSeries.firstOrNull()
                val series = seriesCollection?.name?.trim()?.ifBlank { null }
                val seriesIndex = seriesCollection?.position?.let { pos ->
                    if (pos % 1.0 == 0.0) pos.toInt().toString() else pos.toString()
                }
                val genres = meta.subjects.mapNotNull { it.name.trim().ifBlank { null } }.distinct()
                val publishedDate = meta.published?.toString()?.take(10)

                BookDocument(
                    title = meta.title ?: "",
                    rawAuthors = meta.authors.map { it.name },
                    language = meta.languages.firstOrNull(),
                    coverId = coverId,
                    chapters = chapters,
                    resources = resources,
                    series = series,
                    seriesIndex = seriesIndex,
                    genres = genres,
                    publishedDate = publishedDate
                )
            } finally {
                publication.close()
            }
        } finally {
            tempFile.delete()
        }
    }
}
