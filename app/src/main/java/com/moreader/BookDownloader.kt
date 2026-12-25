package com.moreader

import android.content.Context
import android.os.Environment
import android.provider.DocumentsContract
import android.util.Log
import androidx.core.net.toUri
import com.moreader.core.CatalogPlugin
import com.moreader.core.OpdsEntry
import com.moreader.core.OpdsLink
import com.moreader.core.PluginHost
import com.moreader.core.ReaderErrorCode
import com.moreader.core.ReaderException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class SavedBookResult(
    val fileName: String,
    val savedUri: String,
    val savedToSaf: Boolean
)

object BookDownloader {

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
        explicitLink: OpdsLink? = null
    ): Result<SavedBookResult> = withContext(Dispatchers.IO) {
        try {
            val link = explicitLink ?: pickBestLink(entry, host)
                ?: throw ReaderException(ReaderErrorCode.NO_DOWNLOAD_LINK)
            val bytes = catalogPlugin.downloadBook(link.href)
            if (bytes.isEmpty()) throw ReaderException(ReaderErrorCode.EMPTY_FILE)

            val ext = inferExtension(link) ?: "bin"
            val fileName = buildSafeFileName(entry.title, ext)
            val mimeType = resolveMimeType(link, ext)

            val savedSaf = trySaveToSaf(context, scanDirectories, fileName, mimeType, bytes)
            val result = if (savedSaf != null) {
                SavedBookResult(fileName = savedSaf.first, savedUri = savedSaf.second, savedToSaf = true)
            } else {
                val savedPublic = trySaveToConfiguredPublicDir(context, scanDirectories, fileName, bytes)
                val target = savedPublic ?: saveToDirectory(File(context.filesDir, "downloads"), fileName, bytes)
                SavedBookResult(
                    fileName = target.name,
                    savedUri = target.absolutePath,
                    savedToSaf = false
                )
            }
            Result.success(result)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.e("BookDownloader", "Failed to download '${entry.title}'", e)
            Result.failure(e)
        }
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
                DocumentsContract.deleteDocument(context.contentResolver, savedUri.toUri())
            } else {
                val file = File(savedUri)
                !file.exists() || file.delete()
            }
        }.getOrDefault(false)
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

    private fun trySaveToConfiguredPublicDir(
        context: Context,
        scanDirectories: List<String>,
        fileName: String,
        bytes: ByteArray
    ): File? {
        if (!StorageAccessHelper.hasAllFilesAccess(context)) return null
        val targetDir = when {
            scanDirectories.any { it.equals("Books", ignoreCase = true) } ->
                File(Environment.getExternalStorageDirectory(), "Books")
            scanDirectories.any {
                it.equals(Environment.DIRECTORY_DOWNLOADS, ignoreCase = true) ||
                    it.equals("Downloads", ignoreCase = true)
            } -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            else -> null
        } ?: return null

        return runCatching {
            saveToDirectory(targetDir, fileName, bytes)
        }.getOrNull()
    }

    private fun saveToDirectory(
        dir: File,
        fileName: String,
        bytes: ByteArray
    ): File {
        dir.mkdirs()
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

    private fun resolveMimeType(link: OpdsLink, ext: String): String {
        val clean = link.type.substringBefore(';').trim()
        if (clean.isNotBlank() && clean.contains('/')) return clean
        return when (ext.lowercase()) {
            "epub" -> "application/epub+zip"
            "fb2.zip", "zip" -> "application/zip"
            "fb2" -> "application/xml"
            "pdf" -> "application/pdf"
            "txt" -> "text/plain"
            else -> "application/octet-stream"
        }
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
