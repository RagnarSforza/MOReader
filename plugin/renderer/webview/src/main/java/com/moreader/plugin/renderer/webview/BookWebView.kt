package com.moreader.plugin.renderer.webview

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.animation.DecelerateInterpolator
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.moreader.core.BookDocument
import com.moreader.core.ReaderCssCodec
import com.moreader.core.ThemeTokens
import java.io.ByteArrayInputStream
import kotlin.math.abs
import androidx.core.graphics.createBitmap

@SuppressLint("SetJavaScriptEnabled")
class BookWebView(context: Context) : WebView(context) {

    private var document: BookDocument? = null
    private var theme: ThemeTokens? = null
    private var currentChapterIndex: Int = 0
    private var isChapterLoading: Boolean = false
    private var pendingJumpToLastPage: Boolean = false
    private var pendingStartPage: Int = 0
    var onBottomCenterTap: (() -> Unit)? = null
    var onPositionChanged: ((chapterIndex: Int, pageIndex: Int, totalPagesInChapter: Int) -> Unit)? = null
    var brightnessSwipeEnabled: Boolean = false
    var onBrightnessDragStart: (() -> Unit)? = null
    var onBrightnessDelta: ((deltaFraction: Float) -> Unit)? = null
    var onBrightnessDragEnd: (() -> Unit)? = null

    // Синхронизируется с window.__moreader
    private var currentPage: Int = 0
    private var totalPages: Int = 1

    // Состояние плавного свайпа и анимации
    private val touchSlop: Float = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val minBrightnessEdgePx: Float = 56f * resources.displayMetrics.density
    private val snapshotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bgPaint = Paint()
    private var pageSnapshot: Bitmap? = null
    private var downX: Float = 0f
    private var downY: Float = 0f
    private var dragOffsetX: Float = 0f
    private var isDragging: Boolean = false
    private var isAdjustingBrightness: Boolean = false
    private var lastBrightnessY: Float = 0f
    private var dragDirection: Int = 0 // 1 = вперёд (палец влево), -1 = назад (палец вправо)
    private var shiftedInChapter: Boolean = false
    private var activeAnimator: ValueAnimator? = null

    init {
        // Без MATCH_PARENT Compose AndroidView отдаёт WRAP_CONTENT, из-за чего в Chromium 100vh == 0px
        layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)
        settings.javaScriptEnabled = true
        settings.allowFileAccess = false
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = false
        settings.setSupportZoom(false)
        settings.builtInZoomControls = false
        isHorizontalScrollBarEnabled = false
        isVerticalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER

        // Перехватываем запросы к https://book.local/... и отдаём картинки/CSS прямо из памяти
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? {
                val url = request.url
                if (url.host != "book.local") return super.shouldInterceptRequest(view, request)

                val decodedPath = url.path?.trimStart('/') ?: ""
                val encodedPath = url.encodedPath?.trimStart('/') ?: ""
                val resourcesMap = document?.resources
                val res = resourcesMap?.get(decodedPath) ?: resourcesMap?.get(encodedPath)
                ?: return WebResourceResponse(
                    "text/plain",
                    "UTF-8",
                    404,
                    "Not Found",
                    null,
                    ByteArrayInputStream(ByteArray(0))
                )

                val mimeType = res.mimeType.substringBefore(';').trim().ifEmpty { "application/octet-stream" }
                return WebResourceResponse(mimeType, "UTF-8", ByteArrayInputStream(res.bytes))
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                if (url.host == "book.local") {
                    val path = url.path?.trimStart('/') ?: return true
                    val targetIndex = document?.chapters?.indexOfFirst { it.id == path } ?: -1
                    if (targetIndex >= 0) {
                        loadChapter(targetIndex)
                    }
                }
                return true
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                isChapterLoading = false
                invalidate()
                val goToLast = pendingJumpToLastPage
                val startPage = pendingStartPage
                pendingJumpToLastPage = false
                pendingStartPage = 0
                evaluateJavascript("window.__moreader ? window.__moreader.init($goToLast, $startPage) : '';") { result ->
                    syncPageState(result)
                    invalidate()
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame == true) {
                    isChapterLoading = false
                    invalidate()
                }
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0 && (w != oldw || h != oldh)) {
            evaluateJavascript("window.__moreader ? window.__moreader.relayout() : '';") { result ->
                syncPageState(result)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isChapterLoading || activeAnimator?.isRunning == true) return true

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                isDragging = false
                isAdjustingBrightness = false
                lastBrightnessY = event.y
                dragDirection = 0
                dragOffsetX = 0f
                shiftedInChapter = false
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - downX
                val dy = event.y - downY

                if (!isDragging && !isAdjustingBrightness) {
                    val brightnessEdgeWidth = maxOf(minBrightnessEdgePx, width * 0.15f)
                    if (brightnessSwipeEnabled &&
                        downX <= brightnessEdgeWidth &&
                        abs(dy) > touchSlop &&
                        abs(dy) > abs(dx)
                    ) {
                        parent?.requestDisallowInterceptTouchEvent(true)
                        isAdjustingBrightness = true
                        lastBrightnessY = event.y
                        onBrightnessDragStart?.invoke()
                    } else if (abs(dx) > touchSlop && abs(dx) > abs(dy)) {
                        val dir = if (dx < 0) 1 else -1
                        if (!canMove(dir)) return true

                        parent?.requestDisallowInterceptTouchEvent(true)
                        isDragging = true
                        dragDirection = dir
                        prepareTransition(dir)
                    }
                }

                if (isAdjustingBrightness) {
                    val dragSpan = (height * 0.65f).coerceAtLeast(1f)
                    val stepDelta = (lastBrightnessY - event.y) / dragSpan
                    lastBrightnessY = event.y
                    if (stepDelta != 0f) {
                        onBrightnessDelta?.invoke(stepDelta)
                    }
                } else if (isDragging) {
                    val w = width.toFloat()
                    dragOffsetX = if (dragDirection == 1) {
                        dx.coerceIn(-w, 0f)
                    } else {
                        dx.coerceIn(0f, w)
                    }
                    invalidate()
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isAdjustingBrightness) {
                    isAdjustingBrightness = false
                    onBrightnessDragEnd?.invoke()
                } else if (isDragging) {
                    val threshold = width * 0.25f
                    val shouldCommit = event.actionMasked == MotionEvent.ACTION_UP && abs(dragOffsetX) >= threshold
                    finishTransition(shouldCommit)
                } else if (
                    event.actionMasked == MotionEvent.ACTION_UP &&
                    abs(event.x - downX) < touchSlop &&
                    abs(event.y - downY) < touchSlop
                ) {
                    val w = width.toFloat()
                    val h = height.toFloat()
                    when {
                        event.x > w * 0.7f -> animateTapTurn(1)
                        event.x < w * 0.3f -> animateTapTurn(-1)
                        event.y >= h * 0.72f -> onBottomCenterTap?.invoke()
                    }
                }
            }
        }

        // Блокируем нативный скролл браузера, листаем строго постранично
        return true
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)

        // Пока грузится новая глава, прячем старую за фоном, чтобы не мигала
        if (isChapterLoading) {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
            return
        }

        val bmp = pageSnapshot ?: return
        val w = width.toFloat().coerceAtLeast(1f)
        val progress = (abs(dragOffsetX) / w).coerceIn(0f, 1f)

        // На стыке глав под снимком рисуем чистый фон, а не дубль той же страницы
        if (!shiftedInChapter) {
            canvas.drawRect(0f, 0f, w, height.toFloat(), bgPaint)
        }

        snapshotPaint.alpha = ((1f - progress) * 255).toInt()
        canvas.drawBitmap(bmp, dragOffsetX, 0f, snapshotPaint)
    }

    fun openBook(
        doc: BookDocument,
        tokens: ThemeTokens,
        startChapter: Int = 0,
        startPage: Int = 0
    ) {
        document = doc
        theme = tokens
        applyTheme(tokens)
        val safeChapter = if (doc.chapters.isEmpty()) 0 else startChapter.coerceIn(0, doc.chapters.lastIndex)
        loadChapter(safeChapter, jumpToLastPage = false, startPage = startPage.coerceAtLeast(0))
    }

    fun applyTheme(tokens: ThemeTokens) {
        theme = tokens
        val readerBg = ReaderCssCodec.parseParams(tokens.readerCss).backgroundHex
        val resolved = ReaderCssCodec.parseHexColor(readerBg) ?: tokens.background
        val bgColor = (resolved or 0xFF000000L).toInt()
        bgPaint.color = bgColor
        setBackgroundColor(bgColor)
    }

    fun loadChapter(index: Int, jumpToLastPage: Boolean = false, startPage: Int = 0) {
        val doc = document ?: return
        val tokens = theme ?: return

        if (index !in doc.chapters.indices) return
        activeAnimator?.cancel()
        clearSnapshot()
        dragOffsetX = 0f
        isDragging = false
        isAdjustingBrightness = false
        shiftedInChapter = false

        currentChapterIndex = index
        currentPage = 0
        totalPages = 1
        isChapterLoading = true
        pendingJumpToLastPage = jumpToLastPage
        pendingStartPage = if (jumpToLastPage) 0 else startPage.coerceAtLeast(0)

        val chapter = doc.chapters[index]
        val html = injectPaginationAndTheme(chapter.htmlBody, tokens, jumpToLastPage, pendingStartPage)
        val baseUrl = "https://book.local/${chapter.id}"

        loadDataWithBaseURL(baseUrl, html, "text/html", "UTF-8", null)
        // Страховка от залипания чёрного оверлея загрузки, если WebView не прислал onPageFinished
        postDelayed({
            if (isChapterLoading) {
                isChapterLoading = false
                invalidate()
            }
        }, 2_000L)
    }

    fun nextPage() {
        if (!isChapterLoading) animateTapTurn(1)
    }

    fun prevPage() {
        if (!isChapterLoading) animateTapTurn(-1)
    }

    private fun canMove(dir: Int): Boolean {
        val doc = document ?: return false
        return if (dir == 1) {
            currentPage + 1 < totalPages || currentChapterIndex + 1 < doc.chapters.size
        } else {
            currentPage > 0 || currentChapterIndex > 0
        }
    }

    private fun prepareTransition(dir: Int) {
        captureSnapshot()
        val targetPage = currentPage + dir
        if (targetPage in 0 until totalPages) {
            jsGoToPage(targetPage)
            shiftedInChapter = true
        } else {
            shiftedInChapter = false
        }
    }

    private fun animateTapTurn(dir: Int) {
        if (activeAnimator?.isRunning == true || !canMove(dir)) return
        dragDirection = dir
        dragOffsetX = 0f
        prepareTransition(dir)
        finishTransition(commit = true)
    }

    private fun finishTransition(commit: Boolean) {
        val targetX = if (commit) -dragDirection * width.toFloat() else 0f
        activeAnimator?.cancel()
        activeAnimator = ValueAnimator.ofFloat(dragOffsetX, targetX).apply {
            duration = 220L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                dragOffsetX = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (commit) {
                        if (shiftedInChapter) {
                            currentPage += dragDirection
                            onPositionChanged?.invoke(currentChapterIndex, currentPage, totalPages)
                        } else {
                            loadChapter(
                                index = currentChapterIndex + dragDirection,
                                jumpToLastPage = dragDirection == -1
                            )
                        }
                    } else if (shiftedInChapter) {
                        // Возврат: откатываем WebView обратно на исходную страницу
                        jsGoToPage(currentPage)
                    }
                    clearSnapshot()
                    dragOffsetX = 0f
                    isDragging = false
                    shiftedInChapter = false
                    invalidate()
                }
            })
            start()
        }
    }

    private fun jsGoToPage(page: Int) {
        evaluateJavascript("window.__moreader && window.__moreader.goToPage($page);", null)
    }

    private fun syncPageState(rawResult: String?) {
        val parts = rawResult?.trim('"')?.split(':') ?: return
        if (parts.size == 2) {
            currentPage = parts[0].toIntOrNull() ?: currentPage
            totalPages = parts[1].toIntOrNull()?.coerceAtLeast(1) ?: totalPages
            onPositionChanged?.invoke(currentChapterIndex, currentPage, totalPages)
        }
    }

    private fun captureSnapshot() {
        if (width <= 0 || height <= 0) return
        clearSnapshot()
        val bmp = createBitmap(width, height)
        val canvas = Canvas(bmp)
        super.draw(canvas)
        pageSnapshot = bmp
    }

    private fun clearSnapshot() {
        pageSnapshot?.recycle()
        pageSnapshot = null
    }

    override fun onDetachedFromWindow() {
        activeAnimator?.cancel()
        isAdjustingBrightness = false
        clearSnapshot()
        super.onDetachedFromWindow()
    }

    private fun injectPaginationAndTheme(
        rawHtml: String,
        tokens: ThemeTokens,
        jumpToLastPage: Boolean,
        startPage: Int
    ): String {
        val bg = tokens.background.toCssHex()
        val fg = tokens.textPrimary.toCssHex()
        val link = tokens.link.toCssHex()
        val themeCss = tokens.readerCss.replace("</style>", "", ignoreCase = true)

        val headInjection = """
            <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
            <style id="moreader-pagination-style">
                html {
                    margin: 0 !important;
                    padding: 0 !important;
                    width: 100% !important;
                    height: 100% !important;
                    overflow: hidden !important;
                    background-color: var(--reader-bg, $bg) !important;
                    -webkit-text-size-adjust: 100% !important;
                }
                body {
                    margin: 0 !important;
                    padding: var(--reader-padding-v, 16px) var(--reader-padding-h, 18px) !important;
                    box-sizing: border-box !important;
                    width: var(--page-w, 100vw) !important;
                    height: var(--page-h, 100vh) !important;
                    min-height: 0 !important;
                    column-width: calc(var(--page-w, 100vw) - 2 * var(--reader-padding-h, 18px)) !important;
                    column-gap: calc(2 * var(--reader-padding-h, 18px)) !important;
                    column-fill: auto !important;
                    overflow: visible !important;
                    background-color: var(--reader-bg, $bg) !important;
                    color: var(--reader-text, $fg) !important;
                    overflow-wrap: break-word;
                    word-wrap: break-word;
                }
                a, a:link, a:visited {
                    color: var(--reader-link, $link) !important;
                    overflow-wrap: anywhere;
                }
                img {
                    display: block !important;
                    width: auto !important;
                    height: auto !important;
                    max-width: 100% !important;
                    max-height: calc(var(--page-h, 100vh) - 2 * var(--reader-padding-v, 16px)) !important;
                    margin: 0 auto !important;
                    break-inside: avoid !important;
                }
                svg {
                    display: block !important;
                    max-width: 100% !important;
                    max-height: calc(var(--page-h, 100vh) - 2 * var(--reader-padding-v, 16px)) !important;
                    margin: 0 auto !important;
                    break-inside: avoid !important;
                }
                table, pre {
                    max-width: 100% !important;
                    box-sizing: border-box !important;
                }
            </style>
            <style id="moreader-theme-css">
$themeCss
            </style>
            <script id="moreader-pagination">
                (function() {
                    var page = 0;
                    var totalPages = 1;
                    var pageWidth = 0;
                    var userNavigated = false;

                    function layout(keepProgress) {
                        var oldTotal = totalPages;
                        var oldPage = page;
                        var root = document.documentElement;
                        var w = Math.floor(root.clientWidth || window.innerWidth);
                        var h = Math.floor(root.clientHeight || window.innerHeight);
                        if (w <= 0 || h <= 0) return false;

                        pageWidth = w;
                        root.style.setProperty('--page-w', w + 'px');
                        root.style.setProperty('--page-h', h + 'px');

                        var body = document.body;
                        if (!body) return false;

                        var sw = body.scrollWidth;
                        totalPages = Math.max(1, Math.ceil((sw - 4) / w));

                        if (keepProgress && oldTotal > 1) {
                            page = Math.min(totalPages - 1, Math.round((oldPage / (oldTotal - 1)) * (totalPages - 1)));
                        } else {
                            page = Math.min(page, totalPages - 1);
                        }
                        applyPage();
                        return true;
                    }

                    function applyPage() {
                        var body = document.body;
                        if (body) {
                            body.style.transform = 'translateX(' + (-page * pageWidth) + 'px)';
                        }
                    }

                    function state() {
                        return page + ':' + totalPages;
                    }

                    window.__moreader = {
                        init: function(goToLast, startPage) {
                            if (!layout(false)) return state();
                            if (!userNavigated) {
                                if (goToLast) {
                                    page = Math.max(0, totalPages - 1);
                                } else if (typeof startPage === 'number' && startPage > 0) {
                                    page = Math.max(0, Math.min(totalPages - 1, startPage));
                                }
                                applyPage();
                            }
                            return state();
                        },
                        relayout: function() {
                            layout(true);
                            return state();
                        },
                        goToPage: function(p) {
                            if (pageWidth <= 0) layout(false);
                            userNavigated = true;
                            page = Math.max(0, Math.min(totalPages - 1, p));
                            applyPage();
                            return state();
                        }
                    };

                    document.addEventListener('DOMContentLoaded', function() {
                        var docLang = '${document?.language?.trim()?.takeIf { it.matches(Regex("[A-Za-z0-9-]+")) }.orEmpty()}';
                        if (!document.documentElement.lang && docLang) {
                            document.documentElement.lang = docLang;
                        }
                        window.__moreader.init($jumpToLastPage, $startPage);
                    });
                    window.addEventListener('resize', function() {
                        layout(true);
                    });
                })();
            </script>
        """.trimIndent()

        return if (rawHtml.contains("</head>", ignoreCase = true)) {
            rawHtml.replaceFirst(
                Regex("</head>", RegexOption.IGNORE_CASE),
                Regex.escapeReplacement("$headInjection</head>")
            )
        } else {
            "$headInjection$rawHtml"
        }
    }

    private fun Long.toCssHex(): String = String.format("#%06X", this and 0xFFFFFF)
}
