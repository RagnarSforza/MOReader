package com.moreader.core

import java.security.MessageDigest

data class BookResource(
    val mimeType: String,
    val bytes: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as BookResource

        if (mimeType != other.mimeType) return false
        if (!bytes.contentEquals(other.bytes)) return false

        return true
    }

    override fun hashCode(): Int {
        var result = mimeType.hashCode()
        result = 31 * result + bytes.contentHashCode()
        return result
    }
}

data class BookChapter(
    val id: String,
    val title: String?,
    val htmlBody: String // Только содержимое <body>, без <head> и чужих стилей
)

data class BookDocument(
    val title: String,
    val rawAuthors: List<String>,
    val language: String?,
    val coverId: String? = null,
    val chapters: List<BookChapter>,
    val resources: Map<String, BookResource> = emptyMap(),
    val series: String? = null,
    val seriesIndex: String? = null,
    val genres: List<String> = emptyList(),
    val publishedDate: String? = null
) {
    fun contentHash(): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(title.toByteArray())
        rawAuthors.forEach { md.update(it.toByteArray()) }
        chapters.forEach { md.update(it.htmlBody.toByteArray()) }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}

interface FormatParser {
    val supportedExtensions: Set<String>
    fun canParse(extension: String): Boolean = extension.lowercase() in supportedExtensions
    suspend fun parse(bytes: ByteArray): BookDocument
}
