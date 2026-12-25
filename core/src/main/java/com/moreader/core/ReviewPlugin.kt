package com.moreader.core

enum class ReviewTargetType {
    BOOK,
    SERIES,
    AUTHOR
}

/**
 * 5-балльная шкала оценки:
 * 5 — Отлично, 4 — Хорошо, 3 — Нормально, 2 — Плохо, 1 — Нечитаемо.
 */
enum class ReviewRating(val score: Int) {
    EXCELLENT(5),
    GOOD(4),
    NORMAL(3),
    BAD(2),
    UNREADABLE(1);

    companion object {
        fun fromScore(score: Int?): ReviewRating? =
            if (score == null) null else entries.firstOrNull { it.score == score }
    }
}

data class ReviewRecord(
    val id: String,
    val targetType: ReviewTargetType,
    val bookTitle: String? = null,
    val bookId: String? = null,
    val authorName: String? = null,
    val seriesName: String? = null,
    val booksReadCount: Int? = null,
    val rating: ReviewRating? = null,
    val text: String,
    val createdAt: Long,
    val updatedAt: Long = createdAt
)

data class ReviewMatchQuery(
    val bookId: String? = null,
    val bookTitle: String? = null,
    val authors: List<String> = emptyList(),
    val seriesName: String? = null
)

data class MatchedReviews(
    val bookReviews: List<ReviewRecord> = emptyList(),
    val seriesReviews: List<ReviewRecord> = emptyList(),
    val authorReviews: List<ReviewRecord> = emptyList()
) {
    val all: List<ReviewRecord> get() = bookReviews + seriesReviews + authorReviews
    val isEmpty: Boolean get() = bookReviews.isEmpty() && seriesReviews.isEmpty() && authorReviews.isEmpty()
    val totalCount: Int get() = bookReviews.size + seriesReviews.size + authorReviews.size

    /**
     * Наиболее релевантная оценка для отображения и сортировки:
     * приоритет — книга, затем серия, затем автор.
     */
    val primaryRating: ReviewRating?
        get() = bookReviews.firstOrNull { it.rating != null }?.rating
            ?: seriesReviews.firstOrNull { it.rating != null }?.rating
            ?: authorReviews.firstOrNull { it.rating != null }?.rating
}

interface ReviewPlugin {
    suspend fun saveReview(review: ReviewRecord): ReviewRecord
    suspend fun deleteReview(id: String): Boolean
    suspend fun getAllReviews(): List<ReviewRecord>
    suspend fun searchReviews(query: String): List<ReviewRecord>
    suspend fun findMatchingReviews(query: ReviewMatchQuery): MatchedReviews
}
