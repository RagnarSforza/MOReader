package com.moreader.plugin.reviews

import com.moreader.core.CoreEvent
import com.moreader.core.PluginHost
import com.moreader.core.ReaderPlugin
import com.moreader.core.ReviewMatchQuery
import com.moreader.core.ReviewRating
import com.moreader.core.ReviewRecord
import com.moreader.core.ReviewTargetType
import com.moreader.core.StoragePlugin
import com.moreader.core.StorageQuery
import com.moreader.core.StorageRecord
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultReviewsPluginTest {

    private class InMemoryStoragePlugin(
        override val driverId: String = "memory"
    ) : ReaderPlugin, StoragePlugin {
        override val id: String = "plugin.storage.$driverId"
        override val name: String = "In-Memory $driverId"
        override val version: String = "1.0"

        private val data = linkedMapOf<Pair<String, String>, StorageRecord>()

        override fun onLoad(context: com.moreader.core.PluginContext) {
            context.registerStorage(this)
        }

        override suspend fun write(record: StorageRecord) {
            data[record.collection to record.id] = record
        }

        override suspend fun read(collection: String, id: String): StorageRecord? =
            data[collection to id]

        override suspend fun search(query: StorageQuery): List<StorageRecord> {
            val all = data.values.filter { it.collection == query.collection }
            val filtered = all.filter { rec ->
                val eqOk = query.equalsFilters.all { (k, v) -> rec.fields[k] == v }
                if (!eqOk) return@filter false
                val containsOk = query.containsFilters.all { (k, v) ->
                    rec.fields[k].orEmpty().lowercase().replace('ё', 'е')
                        .contains(v.lowercase().replace('ё', 'е'))
                }
                if (!containsOk) return@filter false
                val needle = query.anyFieldContains?.trim()?.ifBlank { null }?.lowercase()?.replace('ё', 'е')
                if (needle == null) true
                else rec.payload.lowercase().replace('ё', 'е').contains(needle) ||
                    rec.fields.values.any { it.lowercase().replace('ё', 'е').contains(needle) }
            }
            val sorted = if (query.orderByUpdatedDesc) {
                filtered.sortedByDescending { it.updatedAt }
            } else {
                filtered.sortedBy { it.updatedAt }
            }
            val limit = query.limit
            return if (limit != null && limit > 0) sorted.take(limit) else sorted
        }

        override suspend fun delete(collection: String, id: String): Boolean =
            data.remove(collection to id) != null
    }

    @Test
    fun `saves reads searches deletes reviews via StoragePlugin and emits events`() = runTest {
        val host = PluginHost()
        val storage = InMemoryStoragePlugin()
        val plugin = DefaultReviewsPlugin()
        val events = mutableListOf<CoreEvent>()
        host.subscribe { events.add(it) }
        host.loadPlugin(storage)
        host.loadPlugin(plugin)

        val saved = plugin.saveReview(
            ReviewRecord(
                id = "",
                targetType = ReviewTargetType.BOOK,
                bookId = "hash-123",
                bookTitle = "Ёлка на краю",
                authorName = "Евгений Понарошку",
                rating = ReviewRating.EXCELLENT,
                text = "Потрясающая история!",
                createdAt = 1_000L
            )
        )

        assertTrue(saved.id.isNotBlank())
        assertEquals(1, plugin.getAllReviews().size)
        assertTrue(events.any { it is CoreEvent.ReviewsChanged })

        val found = plugin.searchReviews("елка")
        assertEquals(1, found.size)
        assertEquals(ReviewRating.EXCELLENT, found.first().rating)

        assertTrue(plugin.deleteReview(saved.id))
        assertFalse(plugin.deleteReview(saved.id))
        assertTrue(plugin.getAllReviews().isEmpty())
    }

    @Test
    fun `matches reviews across book series and author with word-order and yo-ye normalization`() = runTest {
        val host = PluginHost()
        host.loadPlugin(InMemoryStoragePlugin())
        val plugin = DefaultReviewsPlugin()
        host.loadPlugin(plugin)

        // 1. Отзыв на конкретную книгу (без оценки — оценка опциональна)
        plugin.saveReview(
            ReviewRecord(
                id = "r-book",
                targetType = ReviewTargetType.BOOK,
                bookId = "hash-book-1",
                bookTitle = "Жорж иномирец",
                authorName = "Понарошку Евгений",
                rating = null,
                text = "Крепкий старт цикла",
                createdAt = 100L
            )
        )

        // 2. Отзыв за всю серию с количеством прочитанных книг
        plugin.saveReview(
            ReviewRecord(
                id = "r-series",
                targetType = ReviewTargetType.SERIES,
                seriesName = "Иномирец",
                authorName = "Евгений Понарошку",
                booksReadCount = 3,
                rating = ReviewRating.GOOD,
                text = "Первые три книги отлично зашли",
                createdAt = 200L
            )
        )

        // 3. Отзыв на автора
        plugin.saveReview(
            ReviewRecord(
                id = "r-author",
                targetType = ReviewTargetType.AUTHOR,
                authorName = "Понарошку Евгений",
                rating = ReviewRating.NORMAL,
                text = "Пишет ровно",
                createdAt = 300L
            )
        )

        // 4. Отзыв на одноимённую серию ДРУГОГО автора — не должен ложно совпасть
        plugin.saveReview(
            ReviewRecord(
                id = "r-other-series",
                targetType = ReviewTargetType.SERIES,
                seriesName = "Иномирец",
                authorName = "Иван Другой",
                rating = ReviewRating.UNREADABLE,
                text = "Не тот цикл",
                createdAt = 400L
            )
        )

        // Поиск из OPDS (без bookId, другой порядок имени и фамилии)
        val matched = plugin.findMatchingReviews(
            ReviewMatchQuery(
                bookTitle = "Жорж иномирец",
                authors = listOf("Евгений Понарошку"),
                seriesName = "Иномирец"
            )
        )

        assertEquals(listOf("r-book"), matched.bookReviews.map { it.id })
        assertEquals(listOf("r-series"), matched.seriesReviews.map { it.id })
        assertEquals(3, matched.seriesReviews.first().booksReadCount)
        assertEquals(listOf("r-author"), matched.authorReviews.map { it.id })
        // Книга без оценки -> primaryRating падает на оценку серии (GOOD), а не автора (NORMAL)
        assertEquals(ReviewRating.GOOD, matched.primaryRating)
        assertEquals(3, matched.totalCount)

        // Поиск только по папке автора в OPDS
        val authorOnly = plugin.findMatchingReviews(
            ReviewMatchQuery(authors = listOf("Евгений Понарошку"))
        )
        assertEquals(listOf("r-author"), authorOnly.authorReviews.map { it.id })
        assertTrue(authorOnly.bookReviews.isEmpty())
        assertTrue(authorOnly.seriesReviews.isEmpty())

        // Несуществующий автор/книга
        val none = plugin.findMatchingReviews(
            ReviewMatchQuery(bookTitle = "Неизвестная", authors = listOf("Кто-то Ещё"))
        )
        assertTrue(none.isEmpty)
        assertNull(none.primaryRating)
    }

    @Test
    fun `switches storage driver dynamically via PluginHost preferredStorageDriver`() = runTest {
        val host = PluginHost()
        val storageA = InMemoryStoragePlugin("sqlite")
        val storageB = InMemoryStoragePlugin("cloud")
        val plugin = DefaultReviewsPlugin()
        host.loadPlugin(storageA)
        host.loadPlugin(storageB)
        host.loadPlugin(plugin)

        host.preferredStorageDriver = "sqlite"
        plugin.saveReview(
            ReviewRecord(
                id = "in-sqlite",
                targetType = ReviewTargetType.AUTHOR,
                authorName = "Author A",
                rating = ReviewRating.BAD,
                text = "Stored in sqlite",
                createdAt = 1L
            )
        )
        assertEquals(1, plugin.getAllReviews().size)

        host.preferredStorageDriver = "cloud"
        assertTrue(plugin.getAllReviews().isEmpty())
        plugin.saveReview(
            ReviewRecord(
                id = "in-cloud",
                targetType = ReviewTargetType.AUTHOR,
                authorName = "Author B",
                rating = ReviewRating.EXCELLENT,
                text = "Stored in cloud",
                createdAt = 2L
            )
        )
        assertEquals(listOf("in-cloud"), plugin.getAllReviews().map { it.id })

        host.preferredStorageDriver = "sqlite"
        assertEquals(listOf("in-sqlite"), plugin.getAllReviews().map { it.id })
    }
}
