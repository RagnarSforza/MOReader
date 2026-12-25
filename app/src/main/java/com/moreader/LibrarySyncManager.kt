package com.moreader

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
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
            val extBooks = context.getExternalFilesDir("Books")
            if (extBooks != null && !extBooks.exists()) {
                val created = extBooks.mkdirs()
                if (!created) Log.d("LibrarySyncManager", "External app Books dir not created")
            }
        } catch (_: Throwable) {}
        try {
            val internalBooks = File(context.filesDir, "Books")
            if (!internalBooks.exists()) {
                val created = internalBooks.mkdirs()
                if (!created) Log.d("LibrarySyncManager", "Internal Books dir not created")
            }
        } catch (_: Throwable) {}
    }

    suspend fun removeBookByUri(fileUri: String): List<LibraryBook> = withContext(Dispatchers.IO) {
        store.removeByUri(fileUri)
    }

    /**
     * Пересобирает полку по папкам из настроек (Scoped Storage + SAF + MediaStore.Downloads):
     * - существующие найденные файлы и доступные вручную импортированные content://-книги не трогает,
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

        val kept = existing.filter { book ->
            book.fileUri in foundUris ||
                (book.fileUri.startsWith("content://") && BookDownloader.isReadableUri(context, book.fileUri))
        }
        val removedCount = existing.size - kept.size

        val currentBooks = kept.toMutableList()
        if (removedCount > 0) {
            store.saveAll(currentBooks)
            onProgress(currentBooks.toList())
        }

        val keptUris = kept.map { it.fileUri }.toSet()
        val keptIds = kept.map { it.id }.toMutableSet()
        val keptFileHashes = kept.mapNotNull { it.fileHash }.toMutableSet()
        var addedCount = 0

        for (file in discovered) {
            if (file.uri in keptUris) continue
            val parsed = parseBookFromUri(file.uri, file.fileName, metaHint = null) ?: continue
            if (parsed.id in keptIds) continue
            if (!parsed.fileHash.isNullOrBlank() && parsed.fileHash in keptFileHashes) continue
            keptIds.add(parsed.id)
            parsed.fileHash?.let { keptFileHashes.add(it) }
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
            val fileHash = BookDownloader.sha256Hex(bytes)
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
                coverPath = coverPath,
                fileHash = fileHash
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
                val downloadsSubfolder = extractDownloadsSubfolder(dir)
                if (downloadsSubfolder != null) {
                    scanMediaStoreDownloads(result, downloadsSubfolder)
                }
                resolveLocalDirectories(dir).forEach { localDir ->
                    scanLocalDirectory(localDir, result, depth = 0)
                }
            }
        }
        return result.values.toList()
    }

    private fun extractDownloadsSubfolder(dirSpec: String): String? {
        val trimmed = dirSpec.trim().trimEnd('/')
        val lower = trimmed.lowercase()
        return when {
            lower == Environment.DIRECTORY_DOWNLOADS.lowercase() || lower == "downloads" -> ""
            lower.startsWith("download/") -> trimmed.substring("download/".length).trim('/')
            lower.startsWith("downloads/") -> trimmed.substring("downloads/".length).trim('/')
            else -> null
        }
    }

    private fun scanMediaStoreDownloads(out: MutableMap<String, DiscoveredFile>, subfolder: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH
        )
        val requiredPrefix = if (subfolder.isBlank()) {
            null
        } else {
            "${Environment.DIRECTORY_DOWNLOADS}/$subfolder/".lowercase()
        }
        runCatching {
            context.contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                null
            )?.use { cursor ->
                val idCol = cursor.getColumnIndex(MediaStore.MediaColumns._ID)
                val nameCol = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val relPathCol = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                if (idCol < 0 || nameCol < 0) return@use
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: continue
                    if (requiredPrefix != null && relPathCol >= 0) {
                        val relPath = cursor.getString(relPathCol).orEmpty().lowercase()
                        val normalizedRel = if (relPath.endsWith("/")) relPath else "$relPath/"
                        if (!normalizedRel.startsWith(requiredPrefix)) continue
                    }
                    if (host.getParserForFile(name) != null) {
                        val contentUri = ContentUris.withAppendedId(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                            id
                        ).toString()
                        out.putIfAbsent(contentUri, DiscoveredFile(uri = contentUri, fileName = name))
                    }
                }
            }
        }.onFailure { err ->
            Log.w("LibrarySyncManager", "MediaStore.Downloads scan failed: ${err.message}")
        }
    }

    private fun resolveLocalDirectories(dirSpec: String): List<File> {
        val candidates = mutableListOf<File>()
        val downloadsSubfolder = extractDownloadsSubfolder(dirSpec)
        when {
            downloadsSubfolder != null -> {
                runCatching {
                    context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                }.getOrNull()?.let { candidates.add(it) }
                candidates.add(File(context.filesDir, "downloads"))
            }
            dirSpec.equals("Books", ignoreCase = true) -> {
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
