package com.moreader.plugin.renderer.webview

data class ReaderHighlightRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
)

data class ReaderTextSelection(
    val chapterIndex: Int,
    val pageIndex: Int,
    val totalPagesInChapter: Int,
    val text: String,
    val startOffset: Int,
    val endOffset: Int,
    val rects: List<ReaderHighlightRect>,
    val startHandleX: Float,
    val startHandleY: Float,
    val startHandleHeight: Float,
    val endHandleX: Float,
    val endHandleY: Float,
    val endHandleHeight: Float
) {
    val anchorTopY: Float get() = rects.minOfOrNull { it.top } ?: startHandleY
    val anchorBottomY: Float get() = rects.maxOfOrNull { it.bottom } ?: endHandleY
    val anchorCenterX: Float
        get() = if (rects.isEmpty()) {
            (startHandleX + endHandleX) / 2f
        } else {
            (rects.minOf { it.left } + rects.maxOf { it.right }) / 2f
        }
}

data class ChapterBookmarkRange(
    val id: String,
    val startOffset: Int,
    val endOffset: Int
)

data class BookmarkTapInfo(
    val bookmarkId: String,
    val anchorX: Float,
    val anchorY: Float
)
