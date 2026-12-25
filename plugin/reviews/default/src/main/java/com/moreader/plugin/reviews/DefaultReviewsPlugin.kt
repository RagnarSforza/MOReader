package com.moreader.plugin.reviews

import com.moreader.core.CoreEvent
import com.moreader.core.MatchedReviews
import com.moreader.core.NavigablePlugin
import com.moreader.core.PluginContext
import com.moreader.core.ReaderPlugin
import com.moreader.core.ReviewMatchQuery
import com.moreader.core.ReviewPlugin
import com.moreader.core.ReviewRating
import com.moreader.core.ReviewRecord
import com.moreader.core.ReviewTargetType
import com.moreader.core.StoragePlugin
import com.moreader.core.StorageQuery
import com.moreader.core.StorageRecord
import java.util.UUID

/**
 * Плагин отзывов на чистом Kotlin/JVM.
 * Хранит данные через активный [StoragePlugin], зарегистрированный в [PluginContext].
 */
class DefaultReviewsPlugin : ReaderPlugin, ReviewPlugin, NavigablePlugin {

    override val id: String = PLUGIN_ID
    override val name: String = "Reviews"
    override val version: String = "1.0.0"
    override val routeId: String = ROUTE_ID
    override val menuTitleKey: String = MENU_TITLE_KEY

    private var pluginContext: PluginContext? = null

    override fun onLoad(context: PluginContext) {
        pluginContext = context
        context.registerReviewPlugin(this)
    }

    override fun onUnload() {
        pluginContext = null
    }

    private fun requireStorage(): StoragePlugin =
        pluginContext?.getActiveStorage()
            ?: error("No StoragePlugin registered in PluginHost")

    override suspend fun saveReview(review: ReviewRecord): ReviewRecord {
        val storage = requireStorage()
        val now = System.currentTimeMillis()
        val finalId = review.id.ifBlank { UUID.randomUUID().toString() }
        val normalized = review.copy(
            id = finalId,
            bookTitle = review.bookTitle?.trim()?.ifBlank { null },
            bookId = review.bookId?.trim()?.ifBlank { null },
            authorName = review.authorName?.trim()?.ifBlank { null },
            seriesName = review.seriesName?.trim()?.ifBlank { null },
            booksReadCount = review.booksReadCount?.takeIf { it > 0 },
            text = review.text.trim(),
            createdAt = if (review.createdAt > 0L) review.createdAt else now,
            updatedAt = now
        )
        storage.write(toStorageRecord(normalized))

        pluginContext?.emit(
            CoreEvent.ReviewSaved(
                authorCanonicalId = ReviewMatcher.normalize(normalized.authorName.orEmpty()),
                title = normalized.bookTitle ?: normalized.seriesName ?: normalized.authorName.orEmpty(),
                text = normalized.text
            )
        )
        pluginContext?.emit(CoreEvent.ReviewsChanged)
        return normalized
    }

    override suspend fun deleteReview(id: String): Boolean {
        val deleted = requireStorage().delete(COLLECTION_REVIEWS, id)
        if (deleted) {
            pluginContext?.emit(CoreEvent.ReviewsChanged)
        }
        return deleted
    }

    override suspend fun getAllReviews(): List<ReviewRecord> =
        requireStorage()
            .listAll(COLLECTION_REVIEWS)
            .mapNotNull(::fromStorageRecord)

    override suspend fun searchReviews(query: String): List<ReviewRecord> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return getAllReviews()
        return requireStorage()
            .search(
                StorageQuery(
                    collection = COLLECTION_REVIEWS,
                    anyFieldContains = trimmed
                )
            )
            .mapNotNull(::fromStorageRecord)
    }

    override suspend fun findMatchingReviews(query: ReviewMatchQuery): MatchedReviews {
        val storage = requireStorage()
        val normTitle = ReviewMatcher.normalize(query.bookTitle.orEmpty())
        val normSeries = ReviewMatcher.normalize(query.seriesName.orEmpty())
        val queryAuthors = query.authors.map { it.trim() }.filter { it.isNotEmpty() }
        val bookId = query.bookId?.trim()?.ifBlank { null }

        // 1. Отзывы на конкретную книгу (по bookId ИЛИ по названию + автору)
        val matchedBooks = linkedMapOf<String, ReviewRecord>()
        if (bookId != null) {
            storage.search(
                StorageQuery(
                    collection = COLLECTION_REVIEWS,
                    equalsFilters = mapOf(
                        FIELD_TARGET_TYPE to ReviewTargetType.BOOK.name,
                        FIELD_BOOK_ID to bookId
                    )
                )
            ).mapNotNull(::fromStorageRecord).forEach { matchedBooks[it.id] = it }
        }
        if (normTitle.isNotEmpty()) {
            storage.search(
                StorageQuery(
                    collection = COLLECTION_REVIEWS,
                    equalsFilters = mapOf(
                        FIELD_TARGET_TYPE to ReviewTargetType.BOOK.name,
                        FIELD_NORM_TITLE to normTitle
                    )
                )
            ).mapNotNull(::fromStorageRecord).forEach { review ->
                if (ReviewMatcher.isBookAuthorCompatible(review.authorName, queryAuthors, normTitle)) {
                    matchedBooks[review.id] = review
                }
            }
        }

        // 2. Отзывы на серию
        val matchedSeries = if (normSeries.isNotEmpty()) {
            storage.search(
                StorageQuery(
                    collection = COLLECTION_REVIEWS,
                    equalsFilters = mapOf(
                        FIELD_TARGET_TYPE to ReviewTargetType.SERIES.name,
                        FIELD_NORM_SERIES to normSeries
                    )
                )
            ).mapNotNull(::fromStorageRecord).filter { review ->
                ReviewMatcher.isSeriesAuthorCompatible(review.authorName, queryAuthors)
            }
        } else {
            emptyList()
        }

        // 3. Отзывы на автора(ов)
        val matchedAuthors = if (queryAuthors.isNotEmpty()) {
            storage.search(
                StorageQuery(
                    collection = COLLECTION_REVIEWS,
                    equalsFilters = mapOf(FIELD_TARGET_TYPE to ReviewTargetType.AUTHOR.name)
                )
            ).mapNotNull(::fromStorageRecord).filter { review ->
                val reviewAuthor = review.authorName.orEmpty()
                reviewAuthor.isNotBlank() && ReviewMatcher.authorsMatch(reviewAuthor, queryAuthors)
            }
        } else {
            emptyList()
        }

        return MatchedReviews(
            bookReviews = matchedBooks.values.sortedByDescending { it.updatedAt },
            seriesReviews = matchedSeries.sortedByDescending { it.updatedAt },
            authorReviews = matchedAuthors.sortedByDescending { it.updatedAt }
        )
    }

    private fun toStorageRecord(review: ReviewRecord): StorageRecord {
        val fields = buildMap {
            put(FIELD_TARGET_TYPE, review.targetType.name)
            review.bookId?.let { put(FIELD_BOOK_ID, it) }
            review.bookTitle?.let {
                put(FIELD_BOOK_TITLE, it)
                val norm = ReviewMatcher.normalize(it)
                if (norm.isNotEmpty()) put(FIELD_NORM_TITLE, norm)
            }
            review.authorName?.let {
                put(FIELD_AUTHOR_NAME, it)
                val norm = ReviewMatcher.normalize(it)
                if (norm.isNotEmpty()) put(FIELD_NORM_AUTHOR, norm)
            }
            review.seriesName?.let {
                put(FIELD_SERIES_NAME, it)
                val norm = ReviewMatcher.normalize(it)
                if (norm.isNotEmpty()) put(FIELD_NORM_SERIES, norm)
            }
            review.booksReadCount?.let { put(FIELD_BOOKS_READ, it.toString()) }
            review.rating?.let { put(FIELD_RATING, it.score.toString()) }
            put(FIELD_CREATED_AT, review.createdAt.toString())
        }
        return StorageRecord(
            collection = COLLECTION_REVIEWS,
            id = review.id,
            fields = fields,
            payload = review.text,
            updatedAt = review.updatedAt
        )
    }

    private fun fromStorageRecord(record: StorageRecord): ReviewRecord? {
        val typeName = record.fields[FIELD_TARGET_TYPE] ?: return null
        val targetType = runCatching { ReviewTargetType.valueOf(typeName) }.getOrNull() ?: return null
        return ReviewRecord(
            id = record.id,
            targetType = targetType,
            bookTitle = record.fields[FIELD_BOOK_TITLE]?.ifBlank { null },
            bookId = record.fields[FIELD_BOOK_ID]?.ifBlank { null },
            authorName = record.fields[FIELD_AUTHOR_NAME]?.ifBlank { null },
            seriesName = record.fields[FIELD_SERIES_NAME]?.ifBlank { null },
            booksReadCount = record.fields[FIELD_BOOKS_READ]?.toIntOrNull(),
            rating = ReviewRating.fromScore(record.fields[FIELD_RATING]?.toIntOrNull()),
            text = record.payload,
            createdAt = record.fields[FIELD_CREATED_AT]?.toLongOrNull() ?: record.updatedAt,
            updatedAt = record.updatedAt
        )
    }

    companion object {
        const val PLUGIN_ID = "plugin.reviews.default"
        const val ROUTE_ID = "reviews"
        const val MENU_TITLE_KEY = "menu_reviews"
        const val COLLECTION_REVIEWS = "reviews"

        private const val FIELD_TARGET_TYPE = "targetType"
        private const val FIELD_BOOK_ID = "bookId"
        private const val FIELD_BOOK_TITLE = "bookTitle"
        private const val FIELD_NORM_TITLE = "normTitle"
        private const val FIELD_AUTHOR_NAME = "authorName"
        private const val FIELD_NORM_AUTHOR = "normAuthor"
        private const val FIELD_SERIES_NAME = "seriesName"
        private const val FIELD_NORM_SERIES = "normSeries"
        private const val FIELD_BOOKS_READ = "booksReadCount"
        private const val FIELD_RATING = "rating"
        private const val FIELD_CREATED_AT = "createdAt"
    }
}

object ReviewMatcher {

    fun normalize(raw: String): String =
        raw.lowercase()
            .replace('ё', 'е')
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()

    fun authorTokens(raw: String): Set<String> =
        normalize(raw)
            .split(' ')
            .filter { it.length >= 3 }
            .toSet()

    /**
     * Проверяет совпадение имени автора с любым из авторов запроса независимо от порядка слов
     * («Евгений Понарошку» == «Понарошку Евгений») и буквы ё/е.
     */
    fun authorsMatch(reviewAuthor: String, queryAuthors: List<String>): Boolean {
        val revNorm = normalize(reviewAuthor)
        if (revNorm.isEmpty()) return false
        val revTokens = authorTokens(reviewAuthor)

        return queryAuthors.any { candidate ->
            val candNorm = normalize(candidate)
            if (candNorm.isEmpty()) return@any false
            if (revNorm == candNorm) return@any true
            val candTokens = authorTokens(candidate)
            if (revTokens.isEmpty() || candTokens.isEmpty()) return@any false
            // Если у обеих сторон >= 2 токенов (Имя + Фамилия), все токены меньшего набора должны входить в больший
            val smaller = if (revTokens.size <= candTokens.size) revTokens else candTokens
            val larger = if (revTokens.size <= candTokens.size) candTokens else revTokens
            smaller.all { it in larger }
        }
    }

    fun isBookAuthorCompatible(
        reviewAuthor: String?,
        queryAuthors: List<String>,
        normTitle: String
    ): Boolean {
        val revTokens = authorTokens(reviewAuthor.orEmpty())
        val queryTokens = queryAuthors.flatMap { authorTokens(it) }.toSet()
        return when {
            revTokens.isNotEmpty() && queryTokens.isNotEmpty() -> revTokens.any { it in queryTokens }
            else -> normTitle.length >= 4
        }
    }

    fun isSeriesAuthorCompatible(reviewAuthor: String?, queryAuthors: List<String>): Boolean {
        val revTokens = authorTokens(reviewAuthor.orEmpty())
        val queryTokens = queryAuthors.flatMap { authorTokens(it) }.toSet()
        return when {
            revTokens.isNotEmpty() && queryTokens.isNotEmpty() -> revTokens.any { it in queryTokens }
            else -> true
        }
    }
}
