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
    val coverPath: String? = null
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
        return runCatching {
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
                    coverPath = o.optString("coverPath").ifBlank { null }
                )
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun saveAll(books: List<LibraryBook>) {
        val arr = JSONArray()
        books.forEach { b ->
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
            })
        }
        file.writeText(arr.toString(2))
    }

    @Synchronized
    fun upsert(book: LibraryBook): List<LibraryBook> {
        val current = loadAll()
        val existing = current.firstOrNull { it.fileUri == book.fileUri || it.id == book.id }
        val merged = if (existing != null) {
            book.copy(addedAt = existing.addedAt)
        } else {
            book
        }
        val updated = current.filterNot { it.fileUri == book.fileUri || it.id == book.id } + merged
        saveAll(updated)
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

    private fun JSONArray.toStringList(): List<String> =
        (0 until length()).mapNotNull { idx -> optString(idx).trim().ifBlank { null } }
}
