package com.moreader.core

enum class ReaderErrorCode {
    HTTP_ERROR,
    EMPTY_RESPONSE,
    INVALID_XML,
    NOT_OPDS_FEED,
    TOO_MANY_REDIRECTS,
    NO_DOWNLOAD_LINK,
    EMPTY_FILE,
    EPUB_OPEN_FAILED,
    EPUB_PARSE_FAILED,
    FB2_EMPTY_ARCHIVE,
    TRANSLATOR_UNAVAILABLE,
    TRANSLATION_FAILED,
    TOR_PROXY_UNAVAILABLE
}

class ReaderException(
    val code: ReaderErrorCode,
    val args: List<String> = emptyList(),
    cause: Throwable? = null
) : RuntimeException(
    if (args.isEmpty()) code.name else "${code.name}: ${args.joinToString(", ")}",
    cause
)
