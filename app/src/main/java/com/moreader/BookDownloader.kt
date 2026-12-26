package com.moreader

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import androidx.core.net.toUri
import com.moreader.core.CatalogPlugin
import com.moreader.core.OpdsEntry
import com.moreader.core.OpdsLink
import com.moreader.core.PluginHost
import com.moreader.core.ReaderErrorCode
import com.moreader.core.ReaderException
import com.moreader.core.TorProxySettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

data class SavedBookResult(
    val fileName: String,
    val savedUri: String,
    val savedToSaf: Boolean,
    val alreadyInLibrary: Boolean = false
)

object BookDownloader {

    const val MEDIASTORE_SUBFOLDER = "MOReader"

    fun pickBestLink(entry: OpdsEntry, host: PluginHost): OpdsLink? {
        if (entry.acquisitionLinks.isEmpty()) return null
        val supported = entry.acquisitionLinks.firstOrNull { link ->
            val ext = inferExtension(link)
            ext != null && host.getParserForFile("book.$ext") != null
        }
        return supported ?: entry.acquisitionLinks.first()
    }

    fun formatBadge(link: OpdsLink): String {
        val ext = inferExtension(link)
        return ext?.uppercase() ?: "FILE"
    }

    suspend fun downloadAndSave(
        context: Context,
        catalogPlugin: CatalogPlugin,
        host: PluginHost,
        entry: OpdsEntry,
        scanDirectories: List<String>,
        explicitLink: OpdsLink? = null,
        proxy: TorProxySettings? = null
    ): Result<SavedBookResult> = withContext(Dispatchers.IO) {
        try {
            val link = explicitLink ?: pickBestLink(entry, host)
                ?: throw ReaderException(ReaderErrorCode.NO_DOWNLOAD_LINK)
            val bytes = catalogPlugin.downloadBook(link.href, proxy)
            if (bytes.isEmpty()) throw ReaderException(ReaderErrorCode.EMPTY_FILE)

            val ext = inferExtension(link) ?: "bin"
            val fileName = buildSafeFileName(entry.title, ext)
            val mimeType = resolveMimeType(link, ext)

            // Проверяем дубль по хешу файла и контентному хешу до сохранения на диск
            val fileHash = sha256Hex(bytes)
            val contentHash = host.getParserForFile(fileName)?.let { parser ->
                runCatching { parser.parse(bytes).contentHash() }.getOrNull()
            }
            val existing = LibraryStore(context).findDuplicate(contentHash, fileHash)
            if (existing != null && isReadableUri(context, existing.fileUri)) {
                return@withContext Result.success(
                    SavedBookResult(
                        fileName = existing.fileName,
                        savedUri = existing.fileUri,
                        savedToSaf = existing.fileUri.startsWith("content://"),
                        alreadyInLibrary = true
                    )
                )
            }

            Result.success(saveBookBytes(context, scanDirectories, fileName, mimeType, bytes))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.e("BookDownloader", "Failed to download '${entry.title}'", e)
            Result.failure(e)
        }
    }

    suspend fun saveBookBytes(
        context: Context,
        scanDirectories: List<String>,
        fileName: String,
        mimeType: String,
        bytes: ByteArray
    ): SavedBookResult = withContext(Dispatchers.IO) {
        val savedSaf = trySaveToSaf(context, scanDirectories, fileName, mimeType, bytes)
        if (savedSaf != null) {
            return@withContext SavedBookResult(
                fileName = savedSaf.first,
                savedUri = savedSaf.second,
                savedToSaf = true
            )
        }

        val mediaStoreSubfolder = resolveMediaStoreDownloadsSubfolder(scanDirectories)
        if (mediaStoreSubfolder != null) {
            val savedMedia = trySaveToMediaStoreDownloads(context, fileName, mimeType, bytes, mediaStoreSubfolder)
            if (savedMedia != null) {
                return@withContext SavedBookResult(
                    fileName = savedMedia.first,
                    savedUri = savedMedia.second,
                    savedToSaf = false
                )
            }
        }

        val target = saveToDirectory(File(context.filesDir, "downloads"), fileName, bytes)
        SavedBookResult(
            fileName = target.name,
            savedUri = target.absolutePath,
            savedToSaf = false
        )
    }

    suspend fun readSavedBytes(context: Context, savedUri: String): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            if (savedUri.startsWith("content://")) {
                context.contentResolver.openInputStream(savedUri.toUri())?.use { it.readBytes() }
            } else {
                File(savedUri).takeIf { it.exists() }?.readBytes()
            }
        }.getOrNull()
    }

    suspend fun deleteSavedFile(context: Context, savedUri: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            if (savedUri.startsWith("content://")) {
                val uri = savedUri.toUri()
                if (DocumentsContract.isDocumentUri(context, uri)) {
                    DocumentsContract.deleteDocument(context.contentResolver, uri)
                } else {
                    context.contentResolver.delete(uri, null, null) > 0
                }
            } else {
                val file = File(savedUri)
                !file.exists() || file.delete()
            }
        }.getOrDefault(false)
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun isReadableUri(context: Context, savedUri: String): Boolean {
        return if (savedUri.startsWith("content://")) {
            runCatching {
                context.contentResolver.openAssetFileDescriptor(savedUri.toUri(), "r")?.use { true } ?: false
            }.getOrDefault(false)
        } else {
            File(savedUri).exists()
        }
    }

    private fun trySaveToSaf(
        context: Context,
        scanDirectories: List<String>,
        fileName: String,
        mimeType: String,
        bytes: ByteArray
    ): Pair<String, String>? {
        val resolver = context.contentResolver
        val persistedWritable = resolver.persistedUriPermissions
            .filter { it.isWritePermission }
            .map { it.uri }
            .toSet()

        val safUris = scanDirectories
            .filter { it.startsWith("content://") }
            .mapNotNull { runCatching { it.toUri() }.getOrNull() }

        for (treeUri in safUris) {
            if (treeUri !in persistedWritable) continue
            val saved = runCatching {
                val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
                val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
                val createdUri = DocumentsContract.createDocument(resolver, parentUri, mimeType, fileName)
                    ?: return@runCatching null
                resolver.openOutputStream(createdUri)?.use { out ->
                    out.write(bytes)
                    out.flush()
                } ?: return@runCatching null
                fileName to createdUri.toString()
            }.getOrNull()

            if (saved != null) return saved
        }
        return null
    }

    private fun resolveMediaStoreDownloadsSubfolder(scanDirectories: List<String>): String? {
        for (raw in scanDirectories) {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.equals(Environment.DIRECTORY_DOWNLOADS, ignoreCase = true) ||
                trimmed.equals("Downloads", ignoreCase = true)
            ) {
                return MEDIASTORE_SUBFOLDER
            }
            val lower = trimmed.lowercase()
            if (lower.startsWith("download/")) {
                return trimmed.substring("download/".length).trim('/').ifBlank { MEDIASTORE_SUBFOLDER }
            }
            if (lower.startsWith("downloads/")) {
                return trimmed.substring("downloads/".length).trim('/').ifBlank { MEDIASTORE_SUBFOLDER }
            }
        }
        return null
    }

    private fun trySaveToMediaStoreDownloads(
        context: Context,
        fileName: String,
        mimeType: String,
        bytes: ByteArray,
        subfolder: String = MEDIASTORE_SUBFOLDER
    ): Pair<String, String>? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val resolver = context.contentResolver
        return runCatching {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    "${Environment.DIRECTORY_DOWNLOADS}/$subfolder"
                )
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return@runCatching null
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    out.write(bytes)
                    out.flush()
                } ?: error("Cannot open MediaStore output stream")
                val done = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                val updated = resolver.update(uri, done, null, null)
                if (updated <= 0) {
                    Log.w("BookDownloader", "MediaStore IS_PENDING clear returned $updated for $uri")
                }
                fileName to uri.toString()
            } catch (e: Throwable) {
                try {
                    resolver.delete(uri, null, null)
                } catch (_: Throwable) {}
                throw e
            }
        }.getOrNull()
    }

    private fun saveToDirectory(
        dir: File,
        fileName: String,
        bytes: ByteArray
    ): File {
        if (!dir.exists()) {
            try { dir.mkdirs() } catch (_: Throwable) {}
        }
        var candidate = File(dir, fileName)
        if (candidate.exists()) {
            val dotIndex = fileName.indexOf('.')
            val base = if (dotIndex > 0) fileName.substring(0, dotIndex) else fileName
            val suffix = if (dotIndex > 0) fileName.substring(dotIndex) else ""
            var counter = 1
            while (candidate.exists()) {
                candidate = File(dir, "$base ($counter)$suffix")
                counter++
            }
        }
        candidate.writeBytes(bytes)
        return candidate
    }

    private fun inferExtension(link: OpdsLink): String? {
        val type = link.type.substringBefore(';').trim().lowercase()
        when {
            type == "application/epub+zip" -> return "epub"
            type == "application/fb2+zip" || type == "application/x-fictionbook+zip" -> return "fb2.zip"
            type == "application/fb2+xml" || type == "application/x-fictionbook+xml" || type == "text/fb2+xml" -> return "fb2"
            type == "application/pdf" -> return "pdf"
            type == "application/x-mobipocket-ebook" -> return "mobi"
            type == "text/plain" -> return "txt"
            type == "application/zip" && link.href.lowercase().contains("fb2") -> return "fb2.zip"
        }

        val path = link.href.substringBefore('?').substringBefore('#').lowercase()
        val known = listOf("fb2.zip", "epub", "fb2", "pdf", "mobi", "azw3", "txt", "zip")
        return known.firstOrNull { path.endsWith(".$it") }
    }

    fun resolveMimeTypeForFileName(fileName: String): String {
        val lower = fileName.lowercase()
        return when {
            lower.endsWith(".epub") -> "application/epub+zip"
            lower.endsWith(".fb2.zip") || lower.endsWith(".zip") -> "application/zip"
            lower.endsWith(".fb2") -> "application/xml"
            lower.endsWith(".pdf") -> "application/pdf"
            lower.endsWith(".txt") -> "text/plain"
            else -> "application/octet-stream"
        }
    }

    private fun resolveMimeType(link: OpdsLink, ext: String): String {
        val clean = link.type.substringBefore(';').trim()
        if (clean.isNotBlank() && clean.contains('/')) return clean
        return resolveMimeTypeForFileName("book.$ext")
    }

    private fun buildSafeFileName(title: String, ext: String): String {
        val cleaned = title
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]+"), "_")
            .trim()
            .take(80)
            .ifBlank { "book" }
        val normalizedExt = ext.trimStart('.')
        return if (cleaned.endsWith(".$normalizedExt", ignoreCase = true)) {
            cleaned
        } else {
            "$cleaned.$normalizedExt"
        }
    }
}
