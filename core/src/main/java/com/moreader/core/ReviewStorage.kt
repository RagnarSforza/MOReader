package com.moreader.core

data class AuthorRecord(
    val canonicalId: String,
    val canonicalName: String,
    val aliases: List<String>
)

data class BookReview(
    val authorCanonicalId: String,
    val bookTitle: String,
    val text: String,
    val createdAt: Long
)

interface ReviewStorage {
    suspend fun findAuthorByAlias(rawName: String): AuthorRecord?
    suspend fun saveAuthor(author: AuthorRecord)
    suspend fun mergeAuthors(sourceId: String, targetId: String)

    suspend fun saveReview(review: BookReview)
    suspend fun getReviewsByAuthor(authorCanonicalId: String): List<BookReview>
}
