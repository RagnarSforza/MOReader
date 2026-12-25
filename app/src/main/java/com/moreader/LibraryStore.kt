package com.moreader

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class LibraryBook(
    val id: String,
    val fileUri: String,
    val fileName: String,
    val title: String,
    val authors: List<String>,
    val series: String? = null,
    val seriesIndex: String? = null,
    val genres: List<String> = emptyList(),
    val publishedDate: String? = null,
    val language: String? = null,
    val addedAt: Long,
    val coverPath: String? = null,
    val fileHash: String? = null
)

data class BookMetaHint(
    val title: String? = null,
    val authors: List<String> = emptyList(),
    val series: String? = null,
    val seriesIndex: String? = null,
    val genres: List<String> = emptyList(),
    val publishedDate: String? = null
)

class LibraryStore(context: Context) {

    private val file = File(context.filesDir, "library.json")
    private val coversDir = File(context.filesDir, "covers")

    @Synchronized
    fun loadAll(): List<LibraryBook> {
        if (!file.exists()) return emptyList()
        val raw = runCatching {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id")
                val uri = o.optString("fileUri")
                val fileName = o.optString("fileName")
                if (id.isBlank() || uri.isBlank()) return@mapNotNull null
                LibraryBook(
                    id = id,
                    fileUri = uri,
                    fileName = fileName,
                    title = o.optString("title"),
                    authors = o.optJSONArray("authors")?.toStringList().orEmpty(),
                    series = o.optString("series").ifBlank { null },
                    seriesIndex = o.optString("seriesIndex").ifBlank { null },
                    genres = o.optJSONArray("genres")?.toStringList().orEmpty(),
                    publishedDate = o.optString("publishedDate").ifBlank { null },
                    language = o.optString("language").ifBlank { null },
                    addedAt = o.optLong("addedAt", 0L),
                    coverPath = o.optString("coverPath").ifBlank { null },
                    fileHash = o.optString("fileHash").ifBlank { null }
                )
            }
        }.getOrDefault(emptyList())
        return deduplicate(raw)
    }

    @Synchronized
    fun findDuplicate(contentHash: String?, fileHash: String?): LibraryBook? {
        val books = loadAll()
        if (!contentHash.isNullOrBlank()) {
            books.firstOrNull { it.id == contentHash }?.let { return it }
        }
        if (!fileHash.isNullOrBlank()) {
            books.firstOrNull { it.fileHash == fileHash }?.let { return it }
        }
        return null
    }

    @Synchronized
    fun findByTitleAndAuthors(
        title: String,
        authors: List<String>,
        books: List<LibraryBook> = loadAll()
    ): LibraryBook? {
        val normTitle = normalizeMatchText(title)
        if (normTitle.isBlank()) return null
        val targetAuthorTokens = extractAuthorTokens(authors)

        return books.firstOrNull { book ->
            val bookTitle = normalizeMatchText(book.title)
            if (bookTitle != normTitle) return@firstOrNull false
            val bookAuthorTokens = extractAuthorTokens(book.authors)
            when {
                targetAuthorTokens.isNotEmpty() && bookAuthorTokens.isNotEmpty() ->
                    targetAuthorTokens.any { it in bookAuthorTokens }
                else -> normTitle.length >= 5
            }
        }
    }

    @Synchronized
    fun saveAll(books: List<LibraryBook>) {
        val unique = deduplicate(books)
        val arr = JSONArray()
        unique.forEach { b ->
            arr.put(JSONObject().apply {
                put("id", b.id)
                put("fileUri", b.fileUri)
                put("fileName", b.fileName)
                put("title", b.title)
                put("authors", JSONArray(b.authors))
                if (b.series != null) put("series", b.series)
                if (b.seriesIndex != null) put("seriesIndex", b.seriesIndex)
                put("genres", JSONArray(b.genres))
                if (b.publishedDate != null) put("publishedDate", b.publishedDate)
                if (b.language != null) put("language", b.language)
                put("addedAt", b.addedAt)
                if (b.coverPath != null) put("coverPath", b.coverPath)
                if (b.fileHash != null) put("fileHash", b.fileHash)
            })
        }
        file.writeText(arr.toString(2))
    }

    @Synchronized
    fun upsert(book: LibraryBook): List<LibraryBook> {
        val current = loadAll()
        val existing = current.firstOrNull {
            it.fileUri == book.fileUri ||
                it.id == book.id ||
                (!book.fileHash.isNullOrBlank() && it.fileHash == book.fileHash)
        }
        val merged = if (existing != null) {
            book.copy(
                addedAt = existing.addedAt,
                fileHash = book.fileHash ?: existing.fileHash
            )
        } else {
            book
        }
        val updated = current.filterNot {
            it.fileUri == book.fileUri ||
                it.id == book.id ||
                (!merged.fileHash.isNullOrBlank() && it.fileHash == merged.fileHash)
        } + merged
        saveAll(updated)
        return updated
    }

    @Synchronized
    fun touchAddedAt(
        bookId: String,
        fileUri: String? = null,
        timestamp: Long = System.currentTimeMillis()
    ): List<LibraryBook> {
        val current = loadAll()
        var changed = false
        val updated = current.map { book ->
            val matches = (bookId.isNotBlank() && book.id == bookId) ||
                (!fileUri.isNullOrBlank() && book.fileUri == fileUri)
            if (matches && book.addedAt != timestamp) {
                changed = true
                book.copy(addedAt = timestamp)
            } else {
                book
            }
        }
        if (changed) {
            saveAll(updated)
        }
        return updated
    }

    @Synchronized
    fun removeByUri(fileUri: String): List<LibraryBook> {
        val current = loadAll()
        val removed = current.filter { it.fileUri == fileUri }
        if (removed.isEmpty()) return current
        val updated = current.filterNot { it.fileUri == fileUri }
        saveAll(updated)
        val activeCoverPaths = updated.mapNotNull { it.coverPath }.toSet()
        removed.mapNotNull { it.coverPath }
            .filterNot { it in activeCoverPaths }
            .forEach { path -> try { File(path).delete() } catch (_: Throwable) {} }
        return updated
    }

    @Synchronized
    fun saveCover(bookId: String, bytes: ByteArray): String? = runCatching {
        if (bytes.isEmpty()) return@runCatching null
        coversDir.mkdirs()
        val target = File(coversDir, "${bookId.take(32)}.img")
        target.writeBytes(bytes)
        target.absolutePath
    }.getOrNull()

    @Synchronized
    fun cleanupUnusedCovers(activeBooks: List<LibraryBook>) {
        if (!coversDir.exists()) return
        val used = activeBooks.mapNotNull { it.coverPath }.toSet()
        coversDir.listFiles().orEmpty().forEach { f ->
            if (f.absolutePath !in used) {
                try { f.delete() } catch (_: Throwable) {}
            }
        }
    }

    private fun deduplicate(books: List<LibraryBook>): List<LibraryBook> {
        val seenIds = mutableSetOf<String>()
        val seenUris = mutableSetOf<String>()
        val seenFileHashes = mutableSetOf<String>()
        val result = mutableListOf<LibraryBook>()
        for (b in books) {
            if (!seenIds.add(b.id)) continue
            if (!seenUris.add(b.fileUri)) continue
            val fh = b.fileHash
            if (!fh.isNullOrBlank() && !seenFileHashes.add(fh)) continue
            result.add(b)
        }
        return result
    }

    private fun JSONArray.toStringList(): List<String> =
        (0 until length()).mapNotNull { idx -> optString(idx).trim().ifBlank { null } }

    companion object {
        fun normalizeMatchText(raw: String): String =
            raw.lowercase()
                .replace('ё', 'е')
                .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
                .trim()

        fun extractAuthorTokens(authors: List<String>): Set<String> =
            authors
                .flatMap { normalizeMatchText(it).split(' ') }
                .filter { it.length >= 3 }
                .toSet()
    }
}
