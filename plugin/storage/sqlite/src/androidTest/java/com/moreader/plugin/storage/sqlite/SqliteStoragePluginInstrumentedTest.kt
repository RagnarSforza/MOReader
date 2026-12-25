package com.moreader.plugin.storage.sqlite

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moreader.core.PluginHost
import com.moreader.core.StorageQuery
import com.moreader.core.StorageRecord
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SqliteStoragePluginInstrumentedTest {

    private lateinit var storage: SqliteStoragePlugin

    @Before
    fun setUp() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        storage = SqliteStoragePlugin(ctx, dbName = null) // in-memory SQLite
    }

    @After
    fun tearDown() {
        storage.onUnload()
    }

    @Test
    fun writeReadUpdateSearchUnicodeAndDelete() = runBlocking {
        val host = PluginHost()
        host.loadPlugin(storage)
        assertEquals(storage, host.getActiveStorage("sqlite"))

        storage.write(
            StorageRecord(
                collection = "reviews",
                id = "r1",
                fields = mapOf(
                    "targetType" to "BOOK",
                    "authorName" to "Евгений Понарошку",
                    "bookTitle" to "Ёлка в степи"
                ),
                payload = "Отличная книга, читается на одном дыхании",
                updatedAt = 1_000L
            )
        )
        storage.write(
            StorageRecord(
                collection = "reviews",
                id = "r2",
                fields = mapOf(
                    "targetType" to "SERIES",
                    "authorName" to "Тарас Шевченко",
                    "seriesName" to "Кобзар"
                ),
                payload = "Класика української літератури",
                updatedAt = 2_000L
            )
        )

        val read1 = storage.read("reviews", "r1")
        assertNotNull(read1)
        assertEquals("Ёлка в степи", read1!!.fields["bookTitle"])
        assertEquals("Отличная книга, читается на одном дыхании", read1.payload)

        // Exact filter by field
        val seriesOnly = storage.search(
            StorageQuery(
                collection = "reviews",
                equalsFilters = mapOf("targetType" to "SERIES")
            )
        )
        assertEquals(listOf("r2"), seriesOnly.map { it.id })

        // Case-insensitive Cyrillic + ё/е contains search
        val byYo = storage.search(
            StorageQuery(
                collection = "reviews",
                anyFieldContains = "ЕЛКА"
            )
        )
        assertEquals(listOf("r1"), byYo.map { it.id })

        val byUk = storage.search(
            StorageQuery(
                collection = "reviews",
                containsFilters = mapOf("seriesName" to "кобз")
            )
        )
        assertEquals(listOf("r2"), byUk.map { it.id })

        // Ordering (DESC by updatedAt) + limit
        val topOne = storage.search(StorageQuery(collection = "reviews", orderByUpdatedDesc = true, limit = 1))
        assertEquals(listOf("r2"), topOne.map { it.id })

        // Upsert updates fields and payload
        storage.write(
            StorageRecord(
                collection = "reviews",
                id = "r1",
                fields = mapOf("targetType" to "BOOK", "bookTitle" to "Обновлённое название"),
                payload = "Новый текст",
                updatedAt = 5_000L
            )
        )
        val updated = storage.read("reviews", "r1")
        assertEquals("Обновлённое название", updated?.fields?.get("bookTitle"))
        assertNull(updated?.fields?.get("authorName"))
        assertEquals("Новый текст", updated?.payload)

        // Delete
        assertTrue(storage.delete("reviews", "r1"))
        assertFalse(storage.delete("reviews", "r1"))
        assertNull(storage.read("reviews", "r1"))
        assertEquals(1, storage.listAll("reviews").size)
    }
}
