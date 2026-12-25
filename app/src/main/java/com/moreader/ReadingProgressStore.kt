package com.moreader

import android.content.Context
import com.moreader.core.BookDocument
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.roundToInt

data class ReadingProgress(
    val bookId: String,
    val fileUri: String,
    val chapterIndex: Int,
    val pageIndex: Int,
    val totalPagesInChapter: Int,
    val progressPercent: Int,
    val updatedAt: Long
)

fun calculateBookProgressPercent(
    document: BookDocument,
    chapterIndex: Int,
    pageIndex: Int,
    totalPagesInChapter: Int
): Int {
    val chapters = document.chapters
    if (chapters.isEmpty()) return 0

    val safeChapter = chapterIndex.coerceIn(0, chapters.lastIndex)
    val safeTotalPages = totalPagesInChapter.coerceAtLeast(1)
    val safePage = pageIndex.coerceIn(0, safeTotalPages - 1)

    if (safeChapter == chapters.lastIndex && safePage >= safeTotalPages - 1) {
        return 100
    }
    if (safeChapter == 0 && safePage == 0) {
        return 0
    }

    val weights = chapters.map { it.htmlBody.length.coerceAtLeast(1).toDouble() }
    val totalWeight = weights.sum().coerceAtLeast(1.0)
    val beforeWeight = weights.take(safeChapter).sum()
    val currentWeight = weights[safeChapter]
    val inChapterFraction = safePage.toDouble() / safeTotalPages.toDouble()

    val raw = ((beforeWeight + currentWeight * inChapterFraction) / totalWeight * 100.0).roundToInt()
    return raw.coerceIn(1, 99)
}

data class BookPageSummary(
    val currentBookPage: Int,
    val totalBookPages: Int,
    val chapterIndex: Int,
    val chapterCount: Int,
    val currentChapterPage: Int,
    val totalChapterPages: Int,
    val progressPercent: Int
)

private val htmlTagRegex = Regex("<[^>]+>")

fun estimateBookPageSummary(
    document: BookDocument,
    chapterIndex: Int,
    pageIndex: Int,
    totalPagesInChapter: Int,
    measuredChapterPages: Map<Int, Int> = emptyMap(),
    charsPerPageHint: Double = 1200.0
): BookPageSummary {
    val chapters = document.chapters
    if (chapters.isEmpty()) {
        return BookPageSummary(
            currentBookPage = 1,
            totalBookPages = 1,
            chapterIndex = 0,
            chapterCount = 0,
            currentChapterPage = 1,
            totalChapterPages = 1,
            progressPercent = 0
        )
    }

    val safeChapter = chapterIndex.coerceIn(0, chapters.lastIndex)
    val safeTotalChapterPages = totalPagesInChapter.coerceAtLeast(1)
    val safePage = pageIndex.coerceIn(0, safeTotalChapterPages - 1)
    val textLengths = chapters.map { ch ->
        ch.htmlBody.replace(htmlTagRegex, " ").trim().length
    }

    val currentTextLen = textLengths[safeChapter]
    val charsPerPage = when {
        currentTextLen >= 200 -> (currentTextLen.toDouble() / safeTotalChapterPages.toDouble()).coerceIn(150.0, 5000.0)
        else -> {
            val fromMeasured = measuredChapterPages.entries
                .firstOrNull { [idx, pages] -> idx in textLengths.indices && textLengths[idx] >= 200 && pages > 0 }
                ?.let { [idx, pages] -> (textLengths[idx].toDouble() / pages.toDouble()).coerceIn(150.0, 5000.0) }
            fromMeasured ?: charsPerPageHint.coerceAtLeast(150.0)
        }
    }

    val perChapterPages = IntArray(chapters.size) { idx ->
        when {
            idx == safeChapter -> safeTotalChapterPages
            measuredChapterPages[idx] != null -> measuredChapterPages.getValue(idx).coerceAtLeast(1)
            textLengths[idx] <= 0 -> 1
            else -> (textLengths[idx].toDouble() / charsPerPage).roundToInt().coerceAtLeast(1)
        }
    }

    val totalBookPages = perChapterPages.sum().coerceAtLeast(1)
    val pagesBefore = (0 until safeChapter).sumOf { perChapterPages[it] }
    val currentBookPage = (pagesBefore + safePage + 1).coerceIn(1, totalBookPages)
    val percent = calculateBookProgressPercent(document, safeChapter, safePage, safeTotalChapterPages)

    return BookPageSummary(
        currentBookPage = currentBookPage,
        totalBookPages = totalBookPages,
        chapterIndex = safeChapter,
        chapterCount = chapters.size,
        currentChapterPage = safePage + 1,
        totalChapterPages = safeTotalChapterPages,
        progressPercent = percent
    )
}

fun formatReaderProgressLeft(
    summary: BookPageSummary,
    showTotalPages: Boolean,
    showChapterPages: Boolean
): String {
    val totalText = if (showTotalPages) "${summary.currentBookPage} / ${summary.totalBookPages}" else null
    val chapterText = if (showChapterPages) {
        if (summary.chapterCount > 1) {
            "${summary.chapterIndex + 1}/${summary.chapterCount} · ${summary.currentChapterPage}/${summary.totalChapterPages}"
        } else {
            "${summary.currentChapterPage} / ${summary.totalChapterPages}"
        }
    } else {
        null
    }

    return when {
        totalText != null && chapterText != null -> {
            if (summary.chapterCount > 1) {
                "${summary.currentBookPage}/${summary.totalBookPages} · ${summary.chapterIndex + 1}/${summary.chapterCount} (${summary.currentChapterPage}/${summary.totalChapterPages})"
            } else {
                totalText
            }
        }
        totalText != null -> totalText
        chapterText != null -> chapterText
        else -> ""
    }
}

data class BookSeekTarget(
    val chapterIndex: Int,
    val pageFractionInChapter: Float,
    val estimatedBookPage: Int,
    val totalBookPages: Int,
    val chapterCount: Int,
    val progressPercent: Int,
    val chapterTitle: String?
)

fun resolveBookSeekTarget(
    document: BookDocument,
    fraction: Float,
    currentChapterIndex: Int = 0,
    currentTotalPagesInChapter: Int = 1,
    measuredChapterPages: Map<Int, Int> = emptyMap(),
    charsPerPageHint: Double = 1200.0
): BookSeekTarget {
    val chapters = document.chapters
    if (chapters.isEmpty()) {
        return BookSeekTarget(
            chapterIndex = 0,
            pageFractionInChapter = 0f,
            estimatedBookPage = 1,
            totalBookPages = 1,
            chapterCount = 0,
            progressPercent = 0,
            chapterTitle = null
        )
    }

    val clamped = fraction.coerceIn(0f, 1f)
    val weights = chapters.map { it.htmlBody.length.coerceAtLeast(1).toDouble() }
    val totalWeight = weights.sum().coerceAtLeast(1.0)

    val targetChapter: Int
    val pageFraction: Float
    when {
        clamped <= 0f -> {
            targetChapter = 0
            pageFraction = 0f
        }
        clamped >= 1f -> {
            targetChapter = chapters.lastIndex
            pageFraction = 1f
        }
        else -> {
            val targetWeight = clamped.toDouble() * totalWeight
            var acc = 0.0
            var foundIdx = chapters.lastIndex
            for (i in chapters.indices) {
                val nextAcc = acc + weights[i]
                if (targetWeight <= nextAcc || i == chapters.lastIndex) {
                    foundIdx = i
                    break
                }
                acc = nextAcc
            }
            targetChapter = foundIdx
            pageFraction = ((targetWeight - acc) / weights[foundIdx]).toFloat().coerceIn(0f, 1f)
        }
    }

    val baselineSummary = estimateBookPageSummary(
        document = document,
        chapterIndex = currentChapterIndex.coerceIn(0, chapters.lastIndex),
        pageIndex = 0,
        totalPagesInChapter = currentTotalPagesInChapter.coerceAtLeast(1),
        measuredChapterPages = measuredChapterPages,
        charsPerPageHint = charsPerPageHint
    )
    val totalBookPages = baselineSummary.totalBookPages.coerceAtLeast(1)
    val estimatedBookPage = when {
        clamped <= 0f -> 1
        clamped >= 1f -> totalBookPages
        else -> ((clamped * (totalBookPages - 1)).roundToInt() + 1).coerceIn(1, totalBookPages)
    }
    val progressPercent = (clamped * 100f).roundToInt().coerceIn(0, 100)
    val chapterTitle = chapters[targetChapter].title?.trim()?.ifBlank { null }

    return BookSeekTarget(
        chapterIndex = targetChapter,
        pageFractionInChapter = pageFraction,
        estimatedBookPage = estimatedBookPage,
        totalBookPages = totalBookPages,
        chapterCount = chapters.size,
        progressPercent = progressPercent,
        chapterTitle = chapterTitle
    )
}

class ReadingProgressStore(context: Context) {

    private val file = File(context.filesDir, "reading_progress.json")

    @Synchronized
    fun loadAll(): Map<String, ReadingProgress> {
        val root = readRoot() ?: return emptyMap()
        return parseEntries(root)
    }

    @Synchronized
    fun getLastActiveBookId(): String? {
        val root = readRoot() ?: return null
        val explicit = root.optString("lastActiveBookId").trim().ifBlank { null }
        if (explicit != null) return explicit
        return parseEntries(root).values.maxByOrNull { it.updatedAt }?.bookId
    }

    @Synchronized
    fun getForBook(bookId: String): ReadingProgress? = loadAll()[bookId]

    @Synchronized
    fun markActive(bookId: String, fileUri: String): Map<String, ReadingProgress> {
        val map = loadAll().toMutableMap()
        val existing = map[bookId]
        val now = System.currentTimeMillis()
        if (existing != null) {
            map[bookId] = existing.copy(fileUri = fileUri.ifBlank { existing.fileUri }, updatedAt = now)
        } else {
            map[bookId] = ReadingProgress(
                bookId = bookId,
                fileUri = fileUri,
                chapterIndex = 0,
                pageIndex = 0,
                totalPagesInChapter = 1,
                progressPercent = 0,
                updatedAt = now
            )
        }
        persist(lastActiveBookId = bookId, entries = map)
        return map.toMap()
    }

    @Synchronized
    fun recordPosition(
        bookId: String,
        fileUri: String,
        chapterIndex: Int,
        pageIndex: Int,
        totalPagesInChapter: Int,
        progressPercent: Int
    ): Map<String, ReadingProgress> {
        val map = loadAll().toMutableMap()
        map[bookId] = ReadingProgress(
            bookId = bookId,
            fileUri = fileUri.ifBlank { map[bookId]?.fileUri.orEmpty() },
            chapterIndex = chapterIndex.coerceAtLeast(0),
            pageIndex = pageIndex.coerceAtLeast(0),
            totalPagesInChapter = totalPagesInChapter.coerceAtLeast(1),
            progressPercent = progressPercent.coerceIn(0, 100),
            updatedAt = System.currentTimeMillis()
        )
        persist(lastActiveBookId = bookId, entries = map)
        return map.toMap()
    }

    @Synchronized
    fun removeBook(bookId: String): Map<String, ReadingProgress> {
        val map = loadAll().toMutableMap()
        val removed = map.remove(bookId)
        val currentLast = getLastActiveBookId()
        val nextLast = if (currentLast == bookId) {
            map.values.maxByOrNull { it.updatedAt }?.bookId
        } else {
            currentLast
        }
        if (removed != null || nextLast != currentLast) {
            persist(lastActiveBookId = nextLast, entries = map)
        }
        return map.toMap()
    }

    private fun readRoot(): JSONObject? {
        if (!file.exists()) return null
        return runCatching { JSONObject(file.readText()) }.getOrNull()
    }

    private fun parseEntries(root: JSONObject): Map<String, ReadingProgress> {
        val arr = root.optJSONArray("entries") ?: return emptyMap()
        val map = linkedMapOf<String, ReadingProgress>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val bookId = o.optString("bookId").trim()
            if (bookId.isBlank()) continue
            map[bookId] = ReadingProgress(
                bookId = bookId,
                fileUri = o.optString("fileUri"),
                chapterIndex = o.optInt("chapterIndex", 0).coerceAtLeast(0),
                pageIndex = o.optInt("pageIndex", 0).coerceAtLeast(0),
                totalPagesInChapter = o.optInt("totalPagesInChapter", 1).coerceAtLeast(1),
                progressPercent = o.optInt("progressPercent", 0).coerceIn(0, 100),
                updatedAt = o.optLong("updatedAt", 0L)
            )
        }
        return map
    }

    private fun persist(lastActiveBookId: String?, entries: Map<String, ReadingProgress>) {
        val arr = JSONArray()
        entries.values.forEach { p ->
            arr.put(JSONObject().apply {
                put("bookId", p.bookId)
                put("fileUri", p.fileUri)
                put("chapterIndex", p.chapterIndex)
                put("pageIndex", p.pageIndex)
                put("totalPagesInChapter", p.totalPagesInChapter)
                put("progressPercent", p.progressPercent)
                put("updatedAt", p.updatedAt)
            })
        }
        val root = JSONObject().apply {
            if (!lastActiveBookId.isNullOrBlank()) {
                put("lastActiveBookId", lastActiveBookId)
            }
            put("entries", arr)
        }
        file.writeText(root.toString(2))
    }
}
