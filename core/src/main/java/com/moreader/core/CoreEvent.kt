package com.moreader.core

sealed interface CoreEvent {
    data class BookOpened(
        val filePath: String,
        val title: String,
        val rawAuthors: List<String>
    ) : CoreEvent

    data class ReviewSaved(
        val authorCanonicalId: String,
        val title: String,
        val text: String
    ) : CoreEvent

    data class BookDeleted(
        val filePath: String
    ) : CoreEvent

    data class ThemeChanged(
        val themeId: String
    ) : CoreEvent

    data object ReviewsChanged : CoreEvent
}
