package com.moreader.core

data class TextSelectionContext(
    val bookId: String,
    val bookTitle: String,
    val chapterIndex: Int,
    val pageIndex: Int,
    val totalPagesInChapter: Int,
    val selectedText: String,
    val startOffset: Int,
    val endOffset: Int,
    val bookLanguage: String? = null
)

sealed interface TextActionOutcome {
    data class CopyToClipboard(val text: String) : TextActionOutcome
    data class BookmarkSaved(val bookmark: BookmarkRecord) : TextActionOutcome
    data class TranslationReady(val result: TranslationResult) : TextActionOutcome
    data class Message(val text: String, val isError: Boolean = false) : TextActionOutcome
    data object Done : TextActionOutcome
}

/**
 * Общий интерфейс плагинов работы с выделенным текстом.
 * Все зарегистрированные в PluginHost реализации автоматически попадают
 * в контекстное меню выделения в режиме чтения.
 */
interface TextActionPlugin : ReaderPlugin {
    val actionId: String
    val labelKey: String
    val iconKey: String
    val order: Int get() = 100

    fun isAvailable(selection: TextSelectionContext): Boolean =
        selection.selectedText.isNotBlank()

    suspend fun execute(
        selection: TextSelectionContext,
        settings: Map<String, String> = emptyMap()
    ): TextActionOutcome
}
