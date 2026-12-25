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
