package com.moreader

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.util.Log
import androidx.core.net.toUri
import com.moreader.core.PluginHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class LibrarySyncResult(
    val books: List<LibraryBook>,
    val addedCount: Int,
    val removedCount: Int
)

private data class DiscoveredFile(
    val uri: String,
    val fileName: String
)

class LibrarySyncManager(
    private val context: Context,
    private val host: PluginHost,
    private val store: LibraryStore
) {

    suspend fun importBook(
        fileUri: String,
        fileName: String,
        metaHint: BookMetaHint? = null
    ): List<LibraryBook> = withContext(Dispatchers.IO) {
        val book = parseBookFromUri(fileUri, fileName, metaHint) ?: return@withContext store.loadAll()
        store.upsert(book)
    }

    fun ensureDefaultFoldersExist() {
        try {
            File(Environment.getExternalStorageDirectory(), "Books").mkdirs()
        } catch (_: Throwable) {}
        try {
            context.getExternalFilesDir("Books")?.mkdirs()
        } catch (_: Throwable) {}
        try {
            File(context.filesDir, "Books").mkdirs()
        } catch (_: Throwable) {}
    }

    suspend fun removeBookByUri(fileUri: String): List<LibraryBook> = withContext(Dispatchers.IO) {
        store.removeByUri(fileUri)
    }

    /**
     * Пересобирает полку по папкам из настроек:
     * - существующие найденные файлы не трогает (сохраняются addedAt и метаданные),
     * - ненайденные удаляет,
     * - новые парсит доступными парсерами из PluginHost и добавляет постепенно,
     *   вызывая [onProgress] по мере добавления каждого тайтла.
     */
    suspend fun syncLibrary(
        scanDirectories: List<String>,
        onProgress: suspend (List<LibraryBook>) -> Unit = {}
    ): LibrarySyncResult = withContext(Dispatchers.IO) {
        val existing = store.loadAll()
        val discovered = discoverSupportedFiles(scanDirectories)
        val foundUris = discovered.map { it.uri }.toSet()

        val kept = existing.filter { it.fileUri in foundUris }
        val removedCount = existing.size - kept.size

        val currentBooks = kept.toMutableList()
        if (removedCount > 0) {
            store.saveAll(currentBooks)
            onProgress(currentBooks.toList())
        }

        val keptUris = kept.map { it.fileUri }.toSet()
        val keptIds = kept.map { it.id }.toMutableSet()
        var addedCount = 0

        for (file in discovered) {
            if (file.uri in keptUris) continue
            val parsed = parseBookFromUri(file.uri, file.fileName, metaHint = null) ?: continue
            if (parsed.id in keptIds) continue
            keptIds.add(parsed.id)
            currentBooks.add(parsed)
            addedCount++

            // Периодически сбрасываем на диск и сразу отдаём обновлённую полку в UI
            if (addedCount % 5 == 0) {
                store.saveAll(currentBooks)
            }
            onProgress(currentBooks.toList())
        }

        val finalBooks = currentBooks.toList()
        store.saveAll(finalBooks)
        store.cleanupUnusedCovers(finalBooks)
        OpdsDownloadHistoryStore(context).pruneMissing()

        LibrarySyncResult(
            books = finalBooks,
            addedCount = addedCount,
            removedCount = removedCount
        )
    }

    private suspend fun parseBookFromUri(
        fileUri: String,
        fileName: String,
        metaHint: BookMetaHint?
    ): LibraryBook? {
        val parser = host.getParserForFile(fileName) ?: return null
        return try {
            val bytes = BookDownloader.readSavedBytes(context, fileUri) ?: return null
            if (bytes.isEmpty()) return null
            val doc = parser.parse(bytes)
            val id = doc.contentHash()
            val coverPath = doc.coverId?.let { doc.resources[it]?.bytes }?.let { store.saveCover(id, it) }

            val title = doc.title.trim().ifBlank {
                metaHint?.title?.trim()?.ifBlank { null } ?: fileName.substringBeforeLast('.')
            }
            val authors = doc.rawAuthors.ifEmpty { metaHint?.authors.orEmpty() }
            val series = doc.series ?: metaHint?.series
            val seriesIndex = doc.seriesIndex ?: metaHint?.seriesIndex
            val genres = doc.genres.ifEmpty { metaHint?.genres.orEmpty() }
            val publishedDate = doc.publishedDate ?: metaHint?.publishedDate

            LibraryBook(
                id = id,
                fileUri = fileUri,
                fileName = fileName,
                title = title,
                authors = authors,
                series = series,
                seriesIndex = seriesIndex,
                genres = genres,
                publishedDate = publishedDate,
                language = doc.language,
                addedAt = System.currentTimeMillis(),
                coverPath = coverPath
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.e("LibrarySyncManager", "Failed to parse '$fileName' ($fileUri)", e)
            null
        }
    }

    private fun discoverSupportedFiles(scanDirectories: List<String>): List<DiscoveredFile> {
        val result = linkedMapOf<String, DiscoveredFile>()

        for (rawDir in scanDirectories) {
            val dir = rawDir.trim()
            if (dir.isEmpty()) continue

            if (dir.startsWith("content://")) {
                val treeUri = runCatching { dir.toUri() }.getOrNull() ?: continue
                scanSafTree(treeUri, result)
            } else {
                resolveLocalDirectories(dir).forEach { localDir ->
                    scanLocalDirectory(localDir, result, depth = 0)
                }
            }
        }
        return result.values.toList()
    }

    private fun resolveLocalDirectories(dirSpec: String): List<File> {
        val candidates = mutableListOf<File>()
        when {
            dirSpec.equals(Environment.DIRECTORY_DOWNLOADS, ignoreCase = true) ||
                dirSpec.equals("Downloads", ignoreCase = true) -> {
                runCatching {
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                }.getOrNull()?.let { candidates.add(it) }
                runCatching {
                    context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                }.getOrNull()?.let { candidates.add(it) }
                candidates.add(File(context.filesDir, "downloads"))
            }
            dirSpec.equals("Books", ignoreCase = true) -> {
                runCatching {
                    File(Environment.getExternalStorageDirectory(), "Books")
                }.getOrNull()?.let { candidates.add(it) }
                runCatching {
                    context.getExternalFilesDir("Books")
                }.getOrNull()?.let { candidates.add(it) }
                candidates.add(File(context.filesDir, "Books"))
            }
            else -> {
                val direct = File(dirSpec)
                if (direct.isAbsolute) {
                    candidates.add(direct)
                } else {
                    candidates.add(File(context.filesDir, dirSpec))
                    runCatching {
                        File(Environment.getExternalStorageDirectory(), dirSpec)
                    }.getOrNull()?.let { candidates.add(it) }
                }
            }
        }
        return candidates
            .distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }
            .filter { it.exists() && it.isDirectory && it.canRead() }
    }

    private fun scanLocalDirectory(
        dir: File,
        out: MutableMap<String, DiscoveredFile>,
        depth: Int
    ) {
        if (depth > MAX_SCAN_DEPTH) return
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        for (child in children) {
            if (child.isDirectory) {
                scanLocalDirectory(child, out, depth + 1)
            } else if (child.isFile && host.getParserForFile(child.name) != null) {
                val path = child.absolutePath
                out.putIfAbsent(path, DiscoveredFile(uri = path, fileName = child.name))
            }
        }
    }

    private fun scanSafTree(
        treeUri: Uri,
        out: MutableMap<String, DiscoveredFile>
    ) {
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return
        val visited = mutableSetOf<String>()
        scanSafDocumentNode(treeUri, rootDocId, out, visited, depth = 0)
    }

    private fun scanSafDocumentNode(
        treeUri: Uri,
        parentDocId: String,
        out: MutableMap<String, DiscoveredFile>,
        visited: MutableSet<String>,
        depth: Int
    ) {
        if (depth > MAX_SCAN_DEPTH || !visited.add(parentDocId)) return

        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )

        runCatching {
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                if (idCol < 0 || nameCol < 0) return@use

                while (cursor.moveToNext()) {
                    val docId = cursor.getString(idCol) ?: continue
                    val name = cursor.getString(nameCol) ?: continue
                    val mime = if (mimeCol >= 0) cursor.getString(mimeCol) else null

                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        scanSafDocumentNode(treeUri, docId, out, visited, depth + 1)
                    } else if (host.getParserForFile(name) != null) {
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId).toString()
                        out.putIfAbsent(docUri, DiscoveredFile(uri = docUri, fileName = name))
                    }
                }
            }
        }.onFailure { err ->
            Log.w("LibrarySyncManager", "SAF scan failed for $treeUri/$parentDocId: ${err.message}")
        }
    }

    companion object {
        private const val MAX_SCAN_DEPTH = 6
    }
}
