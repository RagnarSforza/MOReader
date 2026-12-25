package com.moreader

import android.content.Context
import android.provider.DocumentsContract
import androidx.core.net.toUri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class DownloadedOpdsRecord(
    val entryKey: String,
    val catalogUrl: String,
    val feedUrl: String,
    val title: String,
    val fileName: String,
    val savedUri: String
)

class OpdsDownloadHistoryStore(private val context: Context) {

    private val file = File(context.filesDir, "opds_downloads.json")

    @Synchronized
    fun loadAll(): List<DownloadedOpdsRecord> {
        if (!file.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val key = o.optString("entryKey")
                val uri = o.optString("savedUri")
                if (key.isBlank() || uri.isBlank()) return@mapNotNull null
                DownloadedOpdsRecord(
                    entryKey = key,
                    catalogUrl = o.optString("catalogUrl"),
                    feedUrl = o.optString("feedUrl"),
                    title = o.optString("title"),
                    fileName = o.optString("fileName"),
                    savedUri = uri
                )
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun findByKey(entryKey: String): DownloadedOpdsRecord? =
        loadAll().firstOrNull { it.entryKey == entryKey }

    @Synchronized
    fun record(item: DownloadedOpdsRecord) {
        val current = loadAll().filterNot { it.entryKey == item.entryKey }
        saveAll(current + item)
    }

    @Synchronized
    fun removeByKey(entryKey: String) {
        val current = loadAll()
        val updated = current.filterNot { it.entryKey == entryKey }
        if (updated.size != current.size) saveAll(updated)
    }

    /**
     * Удаляет из истории записи, файлы которых больше не существуют (были удалены пользователем или при ресинке).
     * Возвращает актуальный набор ключей скачанных книг.
     */
    @Synchronized
    fun pruneMissing(): Set<String> {
        val current = loadAll()
        val existing = current.filter { recordExists(it.savedUri) }
        if (existing.size != current.size) {
            saveAll(existing)
        }
        return existing.map { it.entryKey }.toSet()
    }

    private fun recordExists(savedUri: String): Boolean {
        return if (savedUri.startsWith("content://")) {
            runCatching {
                context.contentResolver.query(
                    savedUri.toUri(),
                    arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
                    null,
                    null,
                    null
                )?.use { cursor -> cursor.moveToFirst() } ?: false
            }.getOrDefault(false)
        } else {
            File(savedUri).exists()
        }
    }

    private fun saveAll(items: List<DownloadedOpdsRecord>) {
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(JSONObject().apply {
                put("entryKey", item.entryKey)
                put("catalogUrl", item.catalogUrl)
                put("feedUrl", item.feedUrl)
                put("title", item.title)
                put("fileName", item.fileName)
                put("savedUri", item.savedUri)
            })
        }
        file.writeText(arr.toString(2))
    }
}
