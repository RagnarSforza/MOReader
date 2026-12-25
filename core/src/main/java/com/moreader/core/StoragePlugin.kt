package com.moreader.core

data class StorageRecord(
    val collection: String,
    val id: String,
    val fields: Map<String, String> = emptyMap(),
    val payload: String = "",
    val updatedAt: Long = System.currentTimeMillis()
)

data class StorageQuery(
    val collection: String,
    val equalsFilters: Map<String, String> = emptyMap(),
    val containsFilters: Map<String, String> = emptyMap(),
    val anyFieldContains: String? = null,
    val orderByUpdatedDesc: Boolean = true,
    val limit: Int? = null
)

/**
 * Универсальный контракт плагина хранилища (:plugin:storage:{driver}).
 * Может быть реализован поверх SQLite, файлов, облачного API и т.д.
 */
interface StoragePlugin {
    val driverId: String

    suspend fun write(record: StorageRecord)
    suspend fun read(collection: String, id: String): StorageRecord?
    suspend fun search(query: StorageQuery): List<StorageRecord>
    suspend fun delete(collection: String, id: String): Boolean

    suspend fun listAll(collection: String): List<StorageRecord> =
        search(StorageQuery(collection = collection))
}
