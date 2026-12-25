package com.moreader.plugin.parser.fb2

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
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.util.Base64
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

class Fb2Plugin : ReaderPlugin, FormatParser {

    override val id: String = "parser.fb2"
    override val name: String = "FB2 Parser (Pure JVM)"
    override val version: String = "1.0.0"

    override val supportedExtensions: Set<String> = setOf("fb2", "fb2.zip")

    override fun onLoad(context: PluginContext) {
        context.registerParser(this)
    }

    override suspend fun parse(bytes: ByteArray): BookDocument = withContext(Dispatchers.IO) {
        val xmlBytes = extractFb2Bytes(bytes)
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }
        val doc: Document = factory.newDocumentBuilder().parse(ByteArrayInputStream(xmlBytes))

        // 1. Метаданные из <title-info> и <publish-info>
        val titleInfo = doc.getElementsByTagNameNS("*", "title-info").item(0) as? Element
        val publishInfo = doc.getElementsByTagNameNS("*", "publish-info").item(0) as? Element
        val title = titleInfo?.firstChildText("book-title") ?: ""
        val language = titleInfo?.firstChildText("lang")
        val authors = titleInfo?.extractAuthors().orEmpty()
        val coverId = titleInfo?.extractCoverId()
        val genres = titleInfo?.directChildren("genre")
            ?.mapNotNull { it.textContent?.trim()?.ifBlank { null } }
            ?.distinct()
            .orEmpty()
        val sequenceEl = titleInfo?.directChildren("sequence")?.firstOrNull()
        val series = sequenceEl?.getAttribute("name")?.trim()?.ifBlank { null }
        val seriesIndex = sequenceEl?.getAttribute("number")?.trim()?.ifBlank { null }
        val publishedDate = publishInfo?.firstChildText("year")
            ?: titleInfo?.directChildren("date")?.firstOrNull()?.let { dateEl ->
                dateEl.getAttribute("value").trim().ifBlank { dateEl.textContent?.trim().orEmpty() }
            }?.ifBlank { null }

        // 2. Картинки из <binary id="..." content-type="...">base64</binary>
        val resources = mutableMapOf<String, BookResource>()
        val binaries = doc.getElementsByTagNameNS("*", "binary")
        val decoder = Base64.getMimeDecoder()
        for (i in 0 until binaries.length) {
            val el = binaries.item(i) as? Element ?: continue
            val id = el.getAttribute("id").trim()
            if (id.isEmpty()) continue
            val mime = el.getAttribute("content-type").ifBlank { "image/jpeg" }
            val rawBase64 = el.textContent ?: continue
            try {
                resources[id] = BookResource(mimeType = mime, bytes = decoder.decode(rawBase64))
            } catch (_: Throwable) {}
        }

        // 3. Собираем главы
        val chapters = mutableListOf<BookChapter>()

        // Если есть обложка — делаем её нулевой главой, как в EPUB
        if (coverId != null && coverId in resources) {
            chapters.add(
                BookChapter(
                    id = "cover.xhtml",
                    title = "Обложка",
                    htmlBody = wrapHtml("""<img src="${escapeHtml(coverId)}" alt="Cover"/>""")
                )
            )
        }

        // Основной <body> (пропускаем body с name="notes", чтобы сноски не мешались)
        val bodies = doc.getElementsByTagNameNS("*", "body")
        var mainBody: Element? = null
        for (i in 0 until bodies.length) {
            val el = bodies.item(i) as? Element ?: continue
            if (!el.getAttribute("name").equals("notes", ignoreCase = true)) {
                mainBody = el
                break
            }
        }

        if (mainBody != null) {
            val sections = mainBody.directChildren("section")
            if (sections.isEmpty()) {
                // Книга без деления на секции — кладём весь body одной главой
                val html = buildString { renderChildren(mainBody, this) }
                chapters.add(BookChapter("chapter_0.xhtml", title, wrapHtml(html)))
            } else {
                sections.forEachIndexed { idx, section ->
                    val chapterTitle = section.extractSectionTitle() ?: "Глава ${idx + 1}"
                    val html = buildString { renderNode(section, this) }
                    chapters.add(BookChapter("chapter_$idx.xhtml", chapterTitle, wrapHtml(html)))
                }
            }
        }

        BookDocument(
            title = title,
            rawAuthors = authors,
            language = language,
            coverId = coverId,
            chapters = chapters,
            resources = resources,
            series = series,
            seriesIndex = seriesIndex,
            genres = genres,
            publishedDate = publishedDate
        )
    }

    private fun extractFb2Bytes(bytes: ByteArray): ByteArray {
        // Проверяем ZIP-сигнатуру "PK" (0x50, 0x4B)
        val isZip = bytes.size >= 2 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()
        if (!isZip) return bytes

        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var fallback: ByteArray? = null
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val data = zis.readBytes()
                    if (entry.name.endsWith(".fb2", ignoreCase = true)) {
                        return data
                    }
                    if (fallback == null) fallback = data
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
            return fallback ?: throw ReaderException(ReaderErrorCode.FB2_EMPTY_ARCHIVE)
        }
    }

    private fun renderNode(node: Node, out: StringBuilder) {
        when (node.nodeType) {
            Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> {
                out.append(escapeHtml(node.textContent ?: ""))
            }
            Node.ELEMENT_NODE -> {
                val el = node as Element
                when (el.localName ?: el.nodeName) {
                    "section" -> renderChildren(el, out)
                    "title" -> {
                        out.append("<h2>")
                        renderChildren(el, out)
                        out.append("</h2>")
                    }
                    "subtitle" -> {
                        out.append("<h3>")
                        renderChildren(el, out)
                        out.append("</h3>")
                    }
                    "p" -> {
                        out.append("<p>")
                        renderChildren(el, out)
                        out.append("</p>")
                    }
                    "empty-line" -> out.append("<br/>")
                    "emphasis" -> {
                        out.append("<em>")
                        renderChildren(el, out)
                        out.append("</em>")
                    }
                    "strong" -> {
                        out.append("<strong>")
                        renderChildren(el, out)
                        out.append("</strong>")
                    }
                    "strikethrough" -> {
                        out.append("<s>")
                        renderChildren(el, out)
                        out.append("</s>")
                    }
                    "sub", "sup", "table", "tr", "td", "th" -> {
                        val tag = el.localName ?: el.nodeName
                        out.append("<$tag>")
                        renderChildren(el, out)
                        out.append("</$tag>")
                    }
                    "epigraph", "cite" -> {
                        out.append("<blockquote>")
                        renderChildren(el, out)
                        out.append("</blockquote>")
                    }
                    "poem", "stanza" -> {
                        out.append("<div style=\"margin: 8px 0;\">")
                        renderChildren(el, out)
                        out.append("</div>")
                    }
                    "v" -> {
                        out.append("<p style=\"margin: 2px 0; font-style: italic;\">")
                        renderChildren(el, out)
                        out.append("</p>")
                    }
                    "image" -> {
                        val href = el.findHref()?.removePrefix("#")
                        if (!href.isNullOrBlank()) {
                            out.append("""<img src="${escapeHtml(href)}"/>""")
                        }
                    }
                    else -> renderChildren(el, out)
                }
            }
        }
    }

    private fun renderChildren(parent: Node, out: StringBuilder) {
        val children = parent.childNodes
        for (i in 0 until children.length) {
            renderNode(children.item(i), out)
        }
    }

    private fun wrapHtml(body: String): String =
        "<!DOCTYPE html><html><head><meta charset=\"UTF-8\"/></head><body>$body</body></html>"

    private fun Element.extractAuthors(): List<String> =
        directChildren("author").mapNotNull { authorEl ->
            listOfNotNull(
                authorEl.firstChildText("first-name"),
                authorEl.firstChildText("middle-name"),
                authorEl.firstChildText("last-name")
            ).joinToString(" ").ifBlank { authorEl.firstChildText("nickname") }
        }

    private fun Element.extractCoverId(): String? {
        val coverpage = directChildren("coverpage").firstOrNull() ?: return null
        val image = coverpage.directChildren("image").firstOrNull() ?: return null
        return image.findHref()?.removePrefix("#")?.ifBlank { null }
    }

    private fun Element.extractSectionTitle(): String? {
        val titleEl = directChildren("title").firstOrNull() ?: return null
        return titleEl.textContent?.replace(Regex("\\s+"), " ")?.trim()?.ifBlank { null }
    }

    @Suppress("CheckResult")
    private fun Element.findHref(): String? {
        val attrs = attributes
        for (i in 0 until attrs.length) {
            val attr = attrs.item(i)
            if (attr.localName == "href" || attr.nodeName.endsWith(":href")) {
                return attr.nodeValue
            }
        }
        return null
    }

    @Suppress("CheckResult")
    private fun Element.directChildren(name: String): List<Element> {
        val list = mutableListOf<Element>()
        val children = childNodes
        for (i in 0 until children.length) {
            val child = children.item(i) as? Element ?: continue
            if ((child.localName ?: child.nodeName) == name) {
                list.add(child)
            }
        }
        return list
    }

    private fun Element.firstChildText(name: String): String? =
        directChildren(name).firstOrNull()?.textContent?.trim()?.ifBlank { null }

    private fun escapeHtml(text: String): String = buildString(text.length) {
        for (ch in text) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                else -> append(ch)
            }
        }
    }
}
