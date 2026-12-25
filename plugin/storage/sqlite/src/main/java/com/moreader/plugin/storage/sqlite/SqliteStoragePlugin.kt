package com.moreader.plugin.storage.sqlite

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.moreader.core.PluginContext
import com.moreader.core.ReaderPlugin
import com.moreader.core.StoragePlugin
import com.moreader.core.StorageQuery
import com.moreader.core.StorageRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Реализация универсального плагина хранилища поверх Android SQLite.
 * Передача [dbName] = null создаёт in-memory базу (удобно для тестов).
 */
class SqliteStoragePlugin(
    appContext: Context,
    dbName: String? = DEFAULT_DB_NAME
) : ReaderPlugin, StoragePlugin {

    override val id: String = PLUGIN_ID
    override val name: String = "SQLite Storage"
    override val version: String = "1.0.0"
    override val driverId: String = DRIVER_ID

    private val helper = StorageSqliteHelper(appContext.applicationContext, dbName)
    private val dbLock = Any()

    override fun onLoad(context: PluginContext) {
        context.registerStorage(this)
    }

    override fun onUnload() {
        synchronized(dbLock) {
            helper.close()
        }
    }

    override suspend fun write(record: StorageRecord) = withContext(Dispatchers.IO) {
        synchronized(dbLock) {
            val db = helper.writableDatabase
            db.beginTransaction()
            try {
                val recValues = ContentValues().apply {
                    put(COL_COLLECTION, record.collection)
                    put(COL_ID, record.id)
                    put(COL_PAYLOAD, record.payload)
                    put(COL_UPDATED_AT, record.updatedAt)
                }
                db.insertWithOnConflict(
                    TABLE_RECORDS,
                    null,
                    recValues,
                    SQLiteDatabase.CONFLICT_REPLACE
                )
                db.delete(
                    TABLE_FIELDS,
                    "$COL_COLLECTION = ? AND $COL_RECORD_ID = ?",
                    arrayOf(record.collection, record.id)
                )
                for ((key, value) in record.fields) {
                    val fieldValues = ContentValues().apply {
                        put(COL_COLLECTION, record.collection)
                        put(COL_RECORD_ID, record.id)
                        put(COL_FIELD_KEY, key)
                        put(COL_FIELD_VALUE, value)
                    }
                    db.insertWithOnConflict(
                        TABLE_FIELDS,
                        null,
                        fieldValues,
                        SQLiteDatabase.CONFLICT_REPLACE
                    )
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    override suspend fun read(collection: String, id: String): StorageRecord? = withContext(Dispatchers.IO) {
        synchronized(dbLock) {
            val db = helper.readableDatabase
            db.query(
                TABLE_RECORDS,
                arrayOf(COL_PAYLOAD, COL_UPDATED_AT),
                "$COL_COLLECTION = ? AND $COL_ID = ?",
                arrayOf(collection, id),
                null,
                null,
                null
            ).use { cursor ->
                if (!cursor.moveToFirst()) return@withContext null
                val payload = cursor.getString(0)
                val updatedAt = cursor.getLong(1)
                val fields = readFields(db, collection, id)
                StorageRecord(
                    collection = collection,
                    id = id,
                    fields = fields,
                    payload = payload,
                    updatedAt = updatedAt
                )
            }
        }
    }

    override suspend fun search(query: StorageQuery): List<StorageRecord> = withContext(Dispatchers.IO) {
        synchronized(dbLock) {
            val db = helper.readableDatabase
            val whereParts = mutableListOf("r.$COL_COLLECTION = ?")
            val args = mutableListOf(query.collection)

            for ((key, value) in query.equalsFilters) {
                whereParts.add(
                    "EXISTS (SELECT 1 FROM $TABLE_FIELDS f " +
                        "WHERE f.$COL_COLLECTION = r.$COL_COLLECTION " +
                        "AND f.$COL_RECORD_ID = r.$COL_ID " +
                        "AND f.$COL_FIELD_KEY = ? AND f.$COL_FIELD_VALUE = ?)"
                )
                args.add(key)
                args.add(value)
            }

            val orderDir = if (query.orderByUpdatedDesc) "DESC" else "ASC"
            val hasPostFilter = query.containsFilters.isNotEmpty() || !query.anyFieldContains.isNullOrBlank()
            val queryLimit = query.limit
            val sqlLimit = if (!hasPostFilter && queryLimit != null && queryLimit > 0) {
                " LIMIT $queryLimit"
            } else {
                ""
            }

            val sql = "SELECT r.$COL_ID, r.$COL_PAYLOAD, r.$COL_UPDATED_AT " +
                "FROM $TABLE_RECORDS r " +
                "WHERE ${whereParts.joinToString(" AND ")} " +
                "ORDER BY r.$COL_UPDATED_AT $orderDir$sqlLimit"

            val rawRecords = mutableListOf<StorageRecord>()
            db.rawQuery(sql, args.toTypedArray()).use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0)
                    val payload = cursor.getString(1)
                    val updatedAt = cursor.getLong(2)
                    val fields = readFields(db, query.collection, id)
                    rawRecords.add(
                        StorageRecord(
                            collection = query.collection,
                            id = id,
                            fields = fields,
                            payload = payload,
                            updatedAt = updatedAt
                        )
                    )
                }
            }

            if (!hasPostFilter) return@withContext rawRecords

            // Unicode-безопасная фильтрация подстрок (в SQLite LOWER() не обрабатывает кириллицу)
            val normContains = query.containsFilters.mapValues { (_, v) -> normalizeForSearch(v) }
            val normAny = query.anyFieldContains?.trim()?.ifBlank { null }?.let(::normalizeForSearch)

            val filtered = rawRecords.filter { rec ->
                val matchesContains = normContains.all { (key, needle) ->
                    if (needle.isEmpty()) true
                    else normalizeForSearch(rec.fields[key].orEmpty()).contains(needle)
                }
                if (!matchesContains) return@filter false
                if (normAny == null) return@filter true
                normalizeForSearch(rec.payload).contains(normAny) ||
                    rec.fields.values.any { normalizeForSearch(it).contains(normAny) }
            }

            val limit = query.limit
            if (limit != null && limit > 0) filtered.take(limit) else filtered
        }
    }

    override suspend fun delete(collection: String, id: String): Boolean = withContext(Dispatchers.IO) {
        synchronized(dbLock) {
            val db = helper.writableDatabase
            db.beginTransaction()
            try {
                db.delete(
                    TABLE_FIELDS,
                    "$COL_COLLECTION = ? AND $COL_RECORD_ID = ?",
                    arrayOf(collection, id)
                )
                val deleted = db.delete(
                    TABLE_RECORDS,
                    "$COL_COLLECTION = ? AND $COL_ID = ?",
                    arrayOf(collection, id)
                )
                db.setTransactionSuccessful()
                deleted > 0
            } finally {
                db.endTransaction()
            }
        }
    }

    private fun readFields(db: SQLiteDatabase, collection: String, recordId: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        db.query(
            TABLE_FIELDS,
            arrayOf(COL_FIELD_KEY, COL_FIELD_VALUE),
            "$COL_COLLECTION = ? AND $COL_RECORD_ID = ?",
            arrayOf(collection, recordId),
            null,
            null,
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result[cursor.getString(0)] = cursor.getString(1)
            }
        }
        return result
    }

    private fun normalizeForSearch(raw: String): String =
        raw.lowercase().replace('ё', 'е')

    private class StorageSqliteHelper(
        context: Context,
        dbName: String?
    ) : SQLiteOpenHelper(context, dbName, null, DB_VERSION) {

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE $TABLE_RECORDS (
                    $COL_COLLECTION TEXT NOT NULL,
                    $COL_ID TEXT NOT NULL,
                    $COL_PAYLOAD TEXT NOT NULL,
                    $COL_UPDATED_AT INTEGER NOT NULL,
                    PRIMARY KEY ($COL_COLLECTION, $COL_ID)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE $TABLE_FIELDS (
                    $COL_COLLECTION TEXT NOT NULL,
                    $COL_RECORD_ID TEXT NOT NULL,
                    $COL_FIELD_KEY TEXT NOT NULL,
                    $COL_FIELD_VALUE TEXT NOT NULL,
                    PRIMARY KEY ($COL_COLLECTION, $COL_RECORD_ID, $COL_FIELD_KEY)
                )
                """.trimIndent()
            )
            db.execSQL(
                "CREATE INDEX idx_storage_records_coll_upd ON $TABLE_RECORDS ($COL_COLLECTION, $COL_UPDATED_AT DESC)"
            )
            db.execSQL(
                "CREATE INDEX idx_storage_fields_lookup ON $TABLE_FIELDS ($COL_COLLECTION, $COL_FIELD_KEY, $COL_FIELD_VALUE)"
            )
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            // Схема v1 — будущие миграции добавляются здесь
        }
    }

    companion object {
        const val PLUGIN_ID = "plugin.storage.sqlite"
        const val DRIVER_ID = "sqlite"
        const val DEFAULT_DB_NAME = "moreader_storage.db"
        private const val DB_VERSION = 1

        private const val TABLE_RECORDS = "storage_records"
        private const val TABLE_FIELDS = "storage_fields"
        private const val COL_COLLECTION = "collection"
        private const val COL_ID = "id"
        private const val COL_RECORD_ID = "record_id"
        private const val COL_PAYLOAD = "payload"
        private const val COL_UPDATED_AT = "updated_at"
        private const val COL_FIELD_KEY = "field_key"
        private const val COL_FIELD_VALUE = "field_value"
    }
}
