package com.moreader.plugin.catalog.opds

import com.moreader.core.OpdsEntry
import com.moreader.core.OpdsFeed
import com.moreader.core.OpdsLink
import com.moreader.core.OpdsSearchLink
import com.moreader.core.ReaderErrorCode
import com.moreader.core.ReaderException
import java.net.URI

/**
 * Pure-JVM парсер OPDS 2.0 (JSON, `application/opds+json`).
 * Не использует Android SDK и `org.json`.
 */
object OpdsJsonParser {

    fun looksLikeJson(bytes: ByteArray, contentType: String?): Boolean {
        if (!contentType.isNullOrBlank() && contentType.contains("json", ignoreCase = true)) {
            return true
        }
        var idx = 0
        // Пропускаем UTF-8 BOM, если есть
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            idx = 3
        }
        while (idx < bytes.size) {
            val b = bytes[idx].toInt() and 0xFF
            if (b == ' '.code || b == '\t'.code || b == '\r'.code || b == '\n'.code) {
                idx++
            } else {
                return b == '{'.code
            }
        }
        return false
    }

    /**
     * Проверяет, является ли JSON-документ валидным OPDS 2.0 фидом,
     * и возвращает его заголовок (или null, если title не указан).
     */
    fun probeOpds2Title(jsonText: String): String? {
        val root = parseRootObject(jsonText)
        val metadata = root["metadata"] as? Map<*, *>
        return extractLocalizedText(metadata?.get("title"))
    }

    fun parseOpds2Feed(
        jsonText: String,
        feedUrl: String,
        resolveUrl: (String, String) -> String
    ): OpdsFeed {
        val root = parseRootObject(jsonText)
        val metadata = root["metadata"] as? Map<*, *>
        val feedTitle = extractLocalizedText(metadata?.get("title"))
            ?: runCatching { URI.create(feedUrl).host }.getOrNull()
            ?: feedUrl

        val rootLinks = parseLinks(root["links"], feedUrl, resolveUrl)
        val nextPageUrl = rootLinks
            .firstOrNull { link -> link.rels.any { it.equals("next", ignoreCase = true) } }
            ?.href

        val searchLinks = rootLinks
            .filter { link -> link.rels.any { it.equals("search", ignoreCase = true) } }
            .map { link ->
                val isOsd = link.type.contains("opensearchdescription", ignoreCase = true)
                OpdsSearchLink(
                    href = link.href,
                    type = link.type.ifBlank { "application/opds+json" },
                    title = link.title,
                    isOpenSearchDescription = isOsd,
                    isTemplated = !isOsd && (link.templated || link.href.contains('{'))
                )
            }

        val entries = mutableListOf<OpdsEntry>()

        // 1. Корневая навигация (если есть)
        entries += parseNavigationItems(
            raw = root["navigation"],
            baseUrl = feedUrl,
            resolveUrl = resolveUrl,
            groupTitle = null,
            groupHref = null
        )

        // 2. Корневые публикации (если есть)
        entries += parsePublications(
            raw = root["publications"],
            baseUrl = feedUrl,
            resolveUrl = resolveUrl,
            groupTitle = null,
            groupHref = null
        )

        // 3. Группы OPDS 2.0 (groups: navigation + publications + опциональная self-ссылка группы)
        val rawGroups = root["groups"] as? List<*>
        if (rawGroups != null) {
            for (groupAny in rawGroups) {
                val group = groupAny as? Map<*, *> ?: continue
                val groupMeta = group["metadata"] as? Map<*, *>
                val groupTitle = extractLocalizedText(groupMeta?.get("title"))
                val groupLinks = parseLinks(group["links"], feedUrl, resolveUrl)
                val groupSelfHref = groupLinks.firstOrNull { link ->
                    link.rels.any {
                        it.equals("self", ignoreCase = true) ||
                            it.equals("subsection", ignoreCase = true) ||
                            it.equals("http://opds-spec.org/subsection", ignoreCase = true)
                    }
                }?.href ?: groupLinks.firstOrNull()?.href

                val groupNav = parseNavigationItems(
                    raw = group["navigation"],
                    baseUrl = feedUrl,
                    resolveUrl = resolveUrl,
                    groupTitle = groupTitle,
                    groupHref = groupSelfHref
                )
                val groupPubs = parsePublications(
                    raw = group["publications"],
                    baseUrl = feedUrl,
                    resolveUrl = resolveUrl,
                    groupTitle = groupTitle,
                    groupHref = groupSelfHref
                )

                if (groupNav.isNotEmpty() || groupPubs.isNotEmpty()) {
                    entries += groupNav
                    entries += groupPubs
                } else if (groupSelfHref != null && !groupTitle.isNullOrBlank()) {
                    entries += OpdsEntry(
                        id = groupSelfHref,
                        title = groupTitle,
                        authors = emptyList(),
                        summary = null,
                        navHref = groupSelfHref,
                        acquisitionLinks = emptyList(),
                        groupTitle = groupTitle,
                        groupHref = groupSelfHref
                    )
                }
            }
        }

        return OpdsFeed(
            title = feedTitle,
            url = feedUrl,
            entries = entries,
            nextPageUrl = nextPageUrl,
            searchLinks = searchLinks
        )
    }

    private fun parseRootObject(jsonText: String): Map<*, *> {
        val cleaned = jsonText.removePrefix("\uFEFF")
        val parsed = try {
            MiniJsonParser(cleaned).parseRoot()
        } catch (e: Exception) {
            throw ReaderException(ReaderErrorCode.NOT_OPDS_FEED, listOf("json"), cause = e)
        }
        val root = parsed as? Map<*, *>
            ?: throw ReaderException(ReaderErrorCode.NOT_OPDS_FEED, listOf("json"))

        val hasOpdsKey = root.containsKey("metadata") ||
            root.containsKey("navigation") ||
            root.containsKey("publications") ||
            root.containsKey("groups") ||
            root.containsKey("links")
        if (!hasOpdsKey) {
            throw ReaderException(ReaderErrorCode.NOT_OPDS_FEED, listOf("json"))
        }
        return root
    }

    private fun parseNavigationItems(
        raw: Any?,
        baseUrl: String,
        resolveUrl: (String, String) -> String,
        groupTitle: String?,
        groupHref: String?
    ): List<OpdsEntry> {
        val list = raw as? List<*> ?: return emptyList()
        return list.mapNotNull { itemAny ->
            val item = itemAny as? Map<*, *> ?: return@mapNotNull null
            val rawHref = (item["href"] as? String)?.trim()?.ifBlank { null } ?: return@mapNotNull null
            val href = resolveUrl(baseUrl, rawHref)
            val title = extractLocalizedText(item["title"]) ?: href
            val summary = extractLocalizedText(item["description"])
            OpdsEntry(
                id = href,
                title = title,
                authors = emptyList(),
                summary = summary,
                navHref = href,
                acquisitionLinks = emptyList(),
                groupTitle = groupTitle,
                groupHref = groupHref
            )
        }
    }

    private fun parsePublications(
        raw: Any?,
        baseUrl: String,
        resolveUrl: (String, String) -> String,
        groupTitle: String?,
        groupHref: String?
    ): List<OpdsEntry> {
        val list = raw as? List<*> ?: return emptyList()
        return list.mapNotNull { pubAny ->
            val pub = pubAny as? Map<*, *> ?: return@mapNotNull null
            parseSinglePublication(pub, baseUrl, resolveUrl, groupTitle, groupHref)
        }
    }

    private fun parseSinglePublication(
        pub: Map<*, *>,
        baseUrl: String,
        resolveUrl: (String, String) -> String,
        groupTitle: String?,
        groupHref: String?
    ): OpdsEntry? {
        val meta = pub["metadata"] as? Map<*, *> ?: return null
        val title = extractLocalizedText(meta["title"]) ?: ""
        val identifier = (meta["identifier"] as? String)?.trim()?.ifBlank { null }
        val summary = extractLocalizedText(meta["description"])
            ?: extractLocalizedText(meta["subtitle"])

        val relatedLinks = mutableListOf<OpdsLink>()
        val authors = extractContributors(meta["author"], baseUrl, resolveUrl, relatedLinks)
        val categories = extractSubjects(meta["subject"])
        val language = extractLanguage(meta["language"])
        val issued = extractIssued(meta["published"] ?: meta["modified"])
        val seriesPair = extractSeries(meta["belongsTo"], baseUrl, resolveUrl, relatedLinks)
        val seriesName = seriesPair.first
        val seriesIndex = seriesPair.second

        val pubLinks = parseLinks(pub["links"], baseUrl, resolveUrl)
        val acquisitionLinks = pubLinks
            .filter { link ->
                link.rels.any {
                    it.startsWith("http://opds-spec.org/acquisition", ignoreCase = true) ||
                        it.equals("acquisition", ignoreCase = true)
                }
            }
            .map { link ->
                OpdsLink(
                    href = link.href,
                    rel = link.rels.firstOrNull().orEmpty(),
                    type = link.type,
                    title = link.title
                )
            }

        pubLinks
            .filter { link ->
                val isAcq = link.rels.any {
                    it.startsWith("http://opds-spec.org/acquisition", ignoreCase = true) ||
                        it.equals("acquisition", ignoreCase = true)
                }
                val isNavigableFeed = link.type.contains("opds+json", ignoreCase = true) ||
                    link.type.contains("atom+xml", ignoreCase = true)
                val isRelatedRel = link.rels.any {
                    it.equals("related", ignoreCase = true) ||
                        it.equals("subsection", ignoreCase = true) ||
                        it.equals("http://opds-spec.org/facet", ignoreCase = true) ||
                        it.equals("collection", ignoreCase = true)
                }
                !isAcq && isNavigableFeed && isRelatedRel
            }
            .forEach { link ->
                relatedLinks += OpdsLink(
                    href = link.href,
                    rel = link.rels.firstOrNull().orEmpty(),
                    type = link.type,
                    title = link.title
                )
            }

        val images = parseLinks(pub["images"], baseUrl, resolveUrl)
        val coverUrl = images.firstOrNull { img ->
            img.rels.any { it.equals("http://opds-spec.org/image", ignoreCase = true) }
        }?.href ?: images.firstOrNull()?.href
        val thumbnailUrl = images.firstOrNull { img ->
            img.rels.any {
                it.equals("http://opds-spec.org/image/thumbnail", ignoreCase = true) ||
                    it.equals("http://opds-spec.org/thumbnail", ignoreCase = true)
            }
        }?.href ?: images.lastOrNull()?.href

        val selfHref = pubLinks.firstOrNull { link ->
            link.rels.any { it.equals("self", ignoreCase = true) }
        }?.href

        // Если это публикация без ссылок на скачивание, но с self-ссылкой на OPDS-фид — разрешаем перейти
        val navHref = if (acquisitionLinks.isEmpty()) {
            pubLinks.firstOrNull { link ->
                link.type.contains("opds+json", ignoreCase = true) ||
                    link.type.contains("atom+xml", ignoreCase = true)
            }?.href
        } else {
            null
        }

        val entryId = identifier ?: selfHref ?: acquisitionLinks.firstOrNull()?.href ?: title
        return OpdsEntry(
            id = entryId,
            title = title,
            authors = authors,
            summary = summary,
            navHref = navHref,
            acquisitionLinks = acquisitionLinks,
            coverUrl = coverUrl ?: thumbnailUrl,
            thumbnailUrl = thumbnailUrl ?: coverUrl,
            relatedLinks = relatedLinks.distinctBy { it.href },
            categories = categories,
            language = language,
            issued = issued,
            groupTitle = groupTitle,
            groupHref = groupHref,
            seriesName = seriesName,
            seriesIndex = seriesIndex
        )
    }

    private data class JsonLink(
        val href: String,
        val rels: List<String>,
        val type: String,
        val title: String?,
        val templated: Boolean
    )

    private fun parseLinks(
        raw: Any?,
        baseUrl: String,
        resolveUrl: (String, String) -> String
    ): List<JsonLink> {
        val list = when (raw) {
            is List<*> -> raw
            is Map<*, *> -> listOf(raw)
            else -> return emptyList()
        }
        return list.mapNotNull { itemAny ->
            val obj = itemAny as? Map<*, *> ?: return@mapNotNull null
            val rawHref = (obj["href"] as? String)?.trim()?.ifBlank { null } ?: return@mapNotNull null
            val href = resolveUrl(baseUrl, rawHref)
            val rels = extractRels(obj["rel"])
            val type = (obj["type"] as? String)?.trim().orEmpty()
            val title = extractLocalizedText(obj["title"])
            val templated = (obj["templated"] as? Boolean) == true
            JsonLink(href = href, rels = rels, type = type, title = title, templated = templated)
        }
    }

    private fun extractRels(raw: Any?): List<String> = when (raw) {
        is String -> raw.split(' ').map { it.trim() }.filter { it.isNotEmpty() }
        is List<*> -> raw.mapNotNull { (it as? String)?.trim()?.ifBlank { null } }
        else -> emptyList()
    }

    private fun extractLocalizedText(raw: Any?): String? = when (raw) {
        is String -> raw.trim().ifBlank { null }
        is Map<*, *> -> {
            val preferred = raw["en"] ?: raw["ru"] ?: raw["uk"]
            (preferred as? String)?.trim()?.ifBlank { null }
                ?: raw.values.firstNotNullOfOrNull { (it as? String)?.trim()?.ifBlank { null } }
        }
        else -> null
    }

    private fun extractContributors(
        raw: Any?,
        baseUrl: String,
        resolveUrl: (String, String) -> String,
        relatedOut: MutableList<OpdsLink>
    ): List<String> {
        val items = when (raw) {
            is String -> listOf(raw)
            is Map<*, *> -> listOf(raw)
            is List<*> -> raw
            else -> return emptyList()
        }
        val names = mutableListOf<String>()
        for (item in items) {
            when (item) {
                is String -> item.trim().ifBlank { null }?.let { names += it }
                is Map<*, *> -> {
                    val name = extractLocalizedText(item["name"])
                    if (name != null) names += name
                    parseLinks(item["links"], baseUrl, resolveUrl)
                        .filter { it.type.contains("opds", true) || it.type.contains("atom+xml", true) || it.type.isBlank() }
                        .forEach { link ->
                            relatedOut += OpdsLink(
                                href = link.href,
                                rel = link.rels.firstOrNull() ?: "related",
                                type = link.type.ifBlank { "application/opds+json" },
                                title = link.title ?: name
                            )
                        }
                }
            }
        }
        return names.distinct()
    }

    private fun extractSubjects(raw: Any?): List<String> {
        val items = when (raw) {
            is String -> listOf(raw)
            is Map<*, *> -> listOf(raw)
            is List<*> -> raw
            else -> return emptyList()
        }
        return items.mapNotNull { item ->
            when (item) {
                is String -> item.trim().ifBlank { null }
                is Map<*, *> -> extractLocalizedText(item["name"])
                    ?: (item["code"] as? String)?.trim()?.ifBlank { null }
                else -> null
            }
        }.distinct()
    }

    private fun extractLanguage(raw: Any?): String? = when (raw) {
        is String -> raw.trim().ifBlank { null }
        is List<*> -> raw.firstNotNullOfOrNull { (it as? String)?.trim()?.ifBlank { null } }
        else -> null
    }

    private fun extractIssued(raw: Any?): String? {
        val text = (raw as? String)?.trim()?.ifBlank { null } ?: return null
        return if (text.length >= 10 && text[4] == '-' && text[7] == '-') {
            text.substring(0, 10)
        } else {
            text
        }
    }

    private fun extractSeries(
        belongsToRaw: Any?,
        baseUrl: String,
        resolveUrl: (String, String) -> String,
        relatedOut: MutableList<OpdsLink>
    ): Pair<String?, String?> {
        val belongsTo = belongsToRaw as? Map<*, *> ?: return null to null
        val seriesRaw = belongsTo["series"] ?: belongsTo["collection"] ?: return null to null
        val firstSeries = when (seriesRaw) {
            is List<*> -> seriesRaw.firstOrNull()
            else -> seriesRaw
        }
        return when (firstSeries) {
            is String -> firstSeries.trim().ifBlank { null } to null
            is Map<*, *> -> {
                val name = extractLocalizedText(firstSeries["name"])
                val pos = when (val p = firstSeries["position"]) {
                    is Long -> p.toString()
                    is Double -> if (p % 1.0 == 0.0) p.toLong().toString() else p.toString()
                    is String -> p.trim().ifBlank { null }
                    else -> null
                }
                parseLinks(firstSeries["links"], baseUrl, resolveUrl)
                    .filter { it.type.contains("opds", true) || it.type.contains("atom+xml", true) || it.type.isBlank() }
                    .forEach { link ->
                        relatedOut += OpdsLink(
                            href = link.href,
                            rel = link.rels.firstOrNull() ?: "related",
                            type = link.type.ifBlank { "application/opds+json" },
                            title = link.title ?: name
                        )
                    }
                name to pos
            }
            else -> null to null
        }
    }
}

/**
 * Компактный pure-JVM JSON парсер (RFC 8259) без зависимости от org.json / Android SDK.
 */
private class MiniJsonParser(private val src: String) {
    private var pos = 0

    fun parseRoot(): Any? {
        val value = parseValue()
        skipWs()
        if (pos != src.length) {
            throw IllegalArgumentException("Trailing content at position $pos")
        }
        return value
    }

    private fun parseValue(): Any? {
        skipWs()
        if (pos >= src.length) throw IllegalArgumentException("Unexpected end of JSON")
        return when (src[pos]) {
            '{' -> parseObject()
            '[' -> parseArray()
            '"' -> parseString()
            't' -> parseLiteral("true", true)
            'f' -> parseLiteral("false", false)
            'n' -> parseLiteral("null", null)
            '-', in '0'..'9' -> parseNumber()
            else -> throw IllegalArgumentException("Unexpected char '${src[pos]}' at $pos")
        }
    }

    private fun parseObject(): Map<String, Any?> {
        pos++ // '{'
        val map = LinkedHashMap<String, Any?>()
        skipWs()
        if (pos < src.length && src[pos] == '}') {
            pos++
            return map
        }
        while (pos < src.length) {
            skipWs()
            if (pos >= src.length || src[pos] != '"') {
                throw IllegalArgumentException("Expected object key at $pos")
            }
            val key = parseString()
            skipWs()
            if (pos >= src.length || src[pos] != ':') {
                throw IllegalArgumentException("Expected ':' after key at $pos")
            }
            pos++ // ':'
            map[key] = parseValue()
            skipWs()
            if (pos < src.length && src[pos] == ',') {
                pos++
            } else if (pos < src.length && src[pos] == '}') {
                pos++
                return map
            } else {
                throw IllegalArgumentException("Expected ',' or '}' at $pos")
            }
        }
        throw IllegalArgumentException("Unterminated JSON object")
    }

    private fun parseArray(): List<Any?> {
        pos++ // '['
        val list = ArrayList<Any?>()
        skipWs()
        if (pos < src.length && src[pos] == ']') {
            pos++
            return list
        }
        while (pos < src.length) {
            list.add(parseValue())
            skipWs()
            if (pos < src.length && src[pos] == ',') {
                pos++
            } else if (pos < src.length && src[pos] == ']') {
                pos++
                return list
            } else {
                throw IllegalArgumentException("Expected ',' or ']' at $pos")
            }
        }
        throw IllegalArgumentException("Unterminated JSON array")
    }

    private fun parseString(): String {
        pos++ // '"'
        val sb = StringBuilder()
        while (pos < src.length) {
            val c = src[pos++]
            when (c) {
                '"' -> return sb.toString()
                '\\' -> {
                    if (pos >= src.length) throw IllegalArgumentException("Unterminated escape")
                    when (val esc = src[pos++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 > src.length) throw IllegalArgumentException("Incomplete unicode escape")
                            val code = src.substring(pos, pos + 4).toInt(16)
                            sb.append(code.toChar())
                            pos += 4
                        }
                        else -> throw IllegalArgumentException("Invalid escape '\\$esc'")
                    }
                }
                else -> sb.append(c)
            }
        }
        throw IllegalArgumentException("Unterminated JSON string")
    }

    private fun parseLiteral(expected: String, result: Any?): Any? {
        if (!src.startsWith(expected, pos)) {
            throw IllegalArgumentException("Expected '$expected' at $pos")
        }
        pos += expected.length
        return result
    }

    private fun parseNumber(): Number {
        val start = pos
        if (pos < src.length && src[pos] == '-') pos++
        var isFloat = false
        while (pos < src.length) {
            val c = src[pos]
            if (c in '0'..'9') {
                pos++
            } else if (c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-') {
                isFloat = true
                pos++
            } else {
                break
            }
        }
        val raw = src.substring(start, pos)
        return if (isFloat) raw.toDouble() else raw.toLongOrNull() ?: raw.toDouble()
    }

    private fun skipWs() {
        while (pos < src.length) {
            val c = src[pos]
            if (c == ' ' || c == '\t' || c == '\r' || c == '\n') pos++ else break
        }
    }
}
