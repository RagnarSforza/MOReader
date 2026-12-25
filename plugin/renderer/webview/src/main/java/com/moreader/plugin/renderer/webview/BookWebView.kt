package com.moreader.plugin.renderer.webview

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.moreader.core.BookDocument
import com.moreader.core.ReaderCssCodec
import com.moreader.core.ThemeTokens
import org.json.JSONObject
import java.io.ByteArrayInputStream
import kotlin.math.abs

private data class PendingChapterLoad(
    val index: Int,
    val jumpToLastPage: Boolean,
    val startPage: Int,
    val startFraction: Float?
)

@SuppressLint("SetJavaScriptEnabled")
class BookWebView(context: Context) : WebView(context) {

    private var document: BookDocument? = null
    private var theme: ThemeTokens? = null
    internal var currentChapterIndex: Int = -1
        private set
    internal var isChapterLoading: Boolean = false
        private set
    private var pendingJumpToLastPage: Boolean = false
    private var pendingStartPage: Int = 0
    private var pendingStartFraction: Float? = null
    private var pendingInitialLoad: PendingChapterLoad? = null
    internal var hostedInReaderPager: Boolean = false
    internal var isBackgroundSlot: Boolean = false

    var onBottomCenterTap: (() -> Unit)? = null
    var onPositionChanged: ((chapterIndex: Int, pageIndex: Int, totalPagesInChapter: Int) -> Unit)? = null
    var onInternalChapterLink: ((chapterIndex: Int) -> Unit)? = null
    var onChapterReady: ((chapterIndex: Int, pageIndex: Int, totalPagesInChapter: Int) -> Unit)? = null
    var brightnessSwipeEnabled: Boolean = false
    var onBrightnessDragStart: (() -> Unit)? = null
    var onBrightnessDelta: ((deltaFraction: Float) -> Unit)? = null
    var onBrightnessDragEnd: (() -> Unit)? = null

    // Синхронизируется с window.__moreader
    internal var currentPage: Int = 0
        private set
    internal var totalPages: Int = 1
        private set

    // Жесты при автономном использовании (вне BookReaderView)
    private val viewConfig = ViewConfiguration.get(context)
    private val touchSlop: Float = viewConfig.scaledTouchSlop.toFloat()
    private val minFlingVelocity: Float = viewConfig.scaledMinimumFlingVelocity.toFloat()
    private val minBrightnessEdgePx: Float = 56f * resources.displayMetrics.density
    private val bgPaint = Paint()
    private var velocityTracker: VelocityTracker? = null
    private var downX: Float = 0f
    private var downY: Float = 0f
    private var dragOffsetX: Float = 0f
    private var isDragging: Boolean = false
    private var isAdjustingBrightness: Boolean = false
    private var lastBrightnessY: Float = 0f
    private var dragDirection: Int = 0 // 1 = вперёд (палец влево), -1 = назад (палец вправо)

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
                        val handler = onInternalChapterLink
                        if (handler != null) {
                            handler(targetIndex)
                        } else {
                            loadChapter(targetIndex)
                        }
                    }
                }
                return true
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                val goToLast = pendingJumpToLastPage
                val startPage = pendingStartPage
                val startFractionArg = pendingStartFraction?.toString() ?: "null"
                pendingJumpToLastPage = false
                pendingStartPage = 0
                pendingStartFraction = null
                evaluateJavascript("window.__moreader ? window.__moreader.init($goToLast, $startPage, $startFractionArg) : '';") { result ->
                    isChapterLoading = false
                    syncPageState(result, notifyPosition = !isBackgroundSlot)
                    onChapterReady?.invoke(currentChapterIndex, currentPage, totalPages)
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
        if (w > 0 && h > 0) {
            val pending = pendingInitialLoad
            if (pending != null) {
                pendingInitialLoad = null
                loadChapter(
                    index = pending.index,
                    jumpToLastPage = pending.jumpToLastPage,
                    startPage = pending.startPage,
                    startFraction = pending.startFraction
                )
                return
            }
            if (w != oldw || h != oldh) {
                evaluateJavascript("window.__moreader ? window.__moreader.relayout() : '';") { result ->
                    syncPageState(result, notifyPosition = !isBackgroundSlot)
                    invalidate()
                }
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        // Когда слот управляется BookReaderView, все жесты перелистывания/яркости обрабатывает контейнер
        if (hostedInReaderPager) return false
        if (isChapterLoading) return true

        if (velocityTracker == null) {
            velocityTracker = VelocityTracker.obtain()
        }
        velocityTracker?.addMovement(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                isDragging = false
                isAdjustingBrightness = false
                lastBrightnessY = event.y
                dragDirection = 0
                dragOffsetX = 0f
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
                    val w = width.toFloat().coerceAtLeast(1f)
                    dragOffsetX = if (dragDirection == 1) {
                        dx.coerceIn(-w, 0f)
                    } else {
                        dx.coerceIn(0f, w)
                    }
                    if (canMoveInChapter(dragDirection)) {
                        setDragFraction(dragOffsetX / w)
                    }
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val vx = velocityTracker?.let { vt ->
                    vt.computeCurrentVelocity(1000)
                    vt.xVelocity
                } ?: 0f
                recycleVelocityTracker()

                if (isAdjustingBrightness) {
                    isAdjustingBrightness = false
                    onBrightnessDragEnd?.invoke()
                } else if (isDragging) {
                    val w = width.toFloat().coerceAtLeast(1f)
                    val isFlingCommit = (dragDirection == 1 && vx < -minFlingVelocity) ||
                        (dragDirection == -1 && vx > minFlingVelocity)
                    val commit = event.actionMasked == MotionEvent.ACTION_UP &&
                        (abs(dragOffsetX) >= w * 0.2f || isFlingCommit)

                    if (canMoveInChapter(dragDirection)) {
                        val target = if (commit) currentPage + dragDirection else currentPage
                        animateToPageInChapter(target, durationMs = PAGE_TURN_DURATION_MS)
                    } else if (commit) {
                        loadChapter(
                            index = currentChapterIndex + dragDirection,
                            jumpToLastPage = dragDirection == -1
                        )
                    }
                    isDragging = false
                    dragOffsetX = 0f
                    dragDirection = 0
                } else if (
                    event.actionMasked == MotionEvent.ACTION_UP &&
                    abs(event.x - downX) < touchSlop &&
                    abs(event.y - downY) < touchSlop
                ) {
                    val w = width.toFloat()
                    val h = height.toFloat()
                    when {
                        event.x > w * 0.7f -> nextPage()
                        event.x < w * 0.3f -> prevPage()
                        event.y >= h * 0.5f -> onBottomCenterTap?.invoke()
                    }
                }
            }
        }

        return true
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        // Пока грузится новая глава, прячем старую за фоном, чтобы не мигала
        if (isChapterLoading) {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        }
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
        val safeStartPage = startPage.coerceAtLeast(0)
        scheduleChapterLoad(safeChapter, jumpToLastPage = false, startPage = safeStartPage)
    }

    internal fun bindContext(doc: BookDocument, tokens: ThemeTokens) {
        document = doc
        theme = tokens
        applyTheme(tokens)
    }

    internal fun scheduleChapterLoad(
        index: Int,
        jumpToLastPage: Boolean = false,
        startPage: Int = 0,
        startFraction: Float? = null
    ) {
        val doc = document ?: return
        if (index !in doc.chapters.indices) return
        val safeStart = if (jumpToLastPage) 0 else startPage.coerceAtLeast(0)
        val safeFraction = if (jumpToLastPage) null else startFraction?.coerceIn(0f, 1f)
        if (width > 0 && height > 0) {
            pendingInitialLoad = null
            loadChapter(index, jumpToLastPage = jumpToLastPage, startPage = safeStart, startFraction = safeFraction)
        } else {
            pendingInitialLoad = PendingChapterLoad(index, jumpToLastPage, safeStart, safeFraction)
            post {
                val pending = pendingInitialLoad ?: return@post
                if (width > 0 && height > 0) {
                    pendingInitialLoad = null
                    loadChapter(
                        index = pending.index,
                        jumpToLastPage = pending.jumpToLastPage,
                        startPage = pending.startPage,
                        startFraction = pending.startFraction
                    )
                }
            }
        }
    }

    internal fun clearSlot() {
        pendingInitialLoad = null
        currentChapterIndex = -1
        currentPage = 0
        totalPages = 1
        isChapterLoading = false
        loadUrl("about:blank")
    }

    fun applyTheme(tokens: ThemeTokens) {
        theme = tokens
        val readerBg = ReaderCssCodec.parseParams(tokens.readerCss).backgroundHex
        val resolved = ReaderCssCodec.parseHexColor(readerBg) ?: tokens.background
        val bgColor = (resolved or 0xFF000000L).toInt()
        bgPaint.color = bgColor
        setBackgroundColor(bgColor)
    }

    internal fun updateThemeLive(tokens: ThemeTokens, pinToLastPage: Boolean = false) {
        applyTheme(tokens)
        if (currentChapterIndex < 0) return
        if (isChapterLoading) {
            loadChapter(
                index = currentChapterIndex,
                jumpToLastPage = pinToLastPage,
                startPage = currentPage,
                startFraction = pendingStartFraction
            )
            return
        }
        val bg = JSONObject.quote(tokens.background.toCssHex())
        val fg = JSONObject.quote(tokens.textPrimary.toCssHex())
        val link = JSONObject.quote(tokens.link.toCssHex())
        val css = JSONObject.quote(tokens.readerCss.replace("</style>", "", ignoreCase = true))
        val js = """
            (function() {
                var root = document.documentElement;
                if (root) {
                    root.style.setProperty('--theme-fallback-bg', $bg);
                    root.style.setProperty('--theme-fallback-text', $fg);
                    root.style.setProperty('--theme-fallback-link', $link);
                }
                var styleEl = document.getElementById('moreader-theme-css');
                if (styleEl) {
                    styleEl.textContent = $css;
                }
                if (!window.__moreader) return '';
                var res = window.__moreader.relayout();
                ${if (pinToLastPage) "var parts = res.split(':'); if (parts.length === 2) { res = window.__moreader.goToPage(Math.max(0, parseInt(parts[1], 10) - 1)); }" else ""}
                return res;
            })();
        """.trimIndent()
        evaluateJavascript(js) { result ->
            syncPageState(result, notifyPosition = !isBackgroundSlot)
            invalidate()
        }
    }

    fun loadChapter(
        index: Int,
        jumpToLastPage: Boolean = false,
        startPage: Int = 0,
        startFraction: Float? = null
    ) {
        val doc = document ?: return
        val tokens = theme ?: return

        if (index !in doc.chapters.indices) return
        dragOffsetX = 0f
        isDragging = false
        isAdjustingBrightness = false

        currentChapterIndex = index
        currentPage = 0
        totalPages = 1
        isChapterLoading = true
        pendingJumpToLastPage = jumpToLastPage
        pendingStartPage = if (jumpToLastPage) 0 else startPage.coerceAtLeast(0)
        pendingStartFraction = if (jumpToLastPage) null else startFraction?.coerceIn(0f, 1f)

        val chapter = doc.chapters[index]
        val html = injectPaginationAndTheme(
            rawHtml = chapter.htmlBody,
            tokens = tokens,
            jumpToLastPage = jumpToLastPage,
            startPage = pendingStartPage,
            startFraction = pendingStartFraction
        )
        val baseUrl = "https://book.local/${chapter.id}"

        loadDataWithBaseURL(baseUrl, html, "text/html", "UTF-8", null)
        // Страховка от залипания фонового оверлея загрузки, если WebView не прислал onPageFinished
        postDelayed({
            if (isChapterLoading) {
                isChapterLoading = false
                invalidate()
            }
        }, 2_000L)
    }

    fun nextPage() {
        if (isChapterLoading) return
        if (canMoveInChapter(1)) {
            animateToPageInChapter(currentPage + 1, PAGE_TURN_DURATION_MS)
        } else if (canMove(1)) {
            loadChapter(currentChapterIndex + 1, jumpToLastPage = false, startPage = 0)
        }
    }

    fun prevPage() {
        if (isChapterLoading) return
        if (canMoveInChapter(-1)) {
            animateToPageInChapter(currentPage - 1, PAGE_TURN_DURATION_MS)
        } else if (canMove(-1)) {
            loadChapter(currentChapterIndex - 1, jumpToLastPage = true)
        }
    }

    internal fun canMoveInChapter(dir: Int): Boolean =
        if (dir == 1) currentPage + 1 < totalPages else currentPage > 0

    internal fun setDragFraction(fraction: Float) {
        evaluateJavascript("window.__moreader && window.__moreader.setDrag($fraction);", null)
    }

    internal fun animateToPageInChapter(targetPage: Int, durationMs: Int = PAGE_TURN_DURATION_MS) {
        val clamped = targetPage.coerceIn(0, (totalPages - 1).coerceAtLeast(0))
        val changed = clamped != currentPage
        currentPage = clamped
        evaluateJavascript(
            "window.__moreader ? window.__moreader.animateToPage($clamped, $durationMs) : '';"
        ) { result ->
            syncPageState(result, notifyPosition = false)
        }
        if (changed && !isBackgroundSlot) {
            onPositionChanged?.invoke(currentChapterIndex, currentPage, totalPages)
        }
    }

    internal fun jumpToEdgeImmediate(lastPage: Boolean) {
        val target = if (lastPage) (totalPages - 1).coerceAtLeast(0) else 0
        currentPage = target
        evaluateJavascript(
            "window.__moreader ? window.__moreader.animateToPage($target, 0) : '';"
        ) { result ->
            syncPageState(result, notifyPosition = false)
        }
    }

    private fun canMove(dir: Int): Boolean {
        val doc = document ?: return false
        return if (dir == 1) {
            currentPage + 1 < totalPages || currentChapterIndex + 1 < doc.chapters.size
        } else {
            currentPage > 0 || currentChapterIndex > 0
        }
    }

    private fun syncPageState(rawResult: String?, notifyPosition: Boolean) {
        val parts = rawResult?.trim('"')?.split(':') ?: return
        if (parts.size == 2) {
            currentPage = parts[0].toIntOrNull() ?: currentPage
            totalPages = parts[1].toIntOrNull()?.coerceAtLeast(1) ?: totalPages
            if (notifyPosition && currentChapterIndex >= 0) {
                onPositionChanged?.invoke(currentChapterIndex, currentPage, totalPages)
            }
        }
    }

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    override fun onDetachedFromWindow() {
        isAdjustingBrightness = false
        recycleVelocityTracker()
        super.onDetachedFromWindow()
    }

    private fun injectPaginationAndTheme(
        rawHtml: String,
        tokens: ThemeTokens,
        jumpToLastPage: Boolean,
        startPage: Int,
        startFraction: Float? = null
    ): String {
        val bg = tokens.background.toCssHex()
        val fg = tokens.textPrimary.toCssHex()
        val link = tokens.link.toCssHex()
        val themeCss = tokens.readerCss.replace("</style>", "", ignoreCase = true)
        val startFractionJs = startFraction?.toString() ?: "null"

        val headInjection = """
            <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
            <style id="moreader-pagination-style">
                html {
                    margin: 0 !important;
                    padding: 0 !important;
                    width: 100% !important;
                    height: 100% !important;
                    overflow: hidden !important;
                    background-color: var(--reader-bg, var(--theme-fallback-bg, $bg)) !important;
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
                    background-color: var(--reader-bg, var(--theme-fallback-bg, $bg)) !important;
                    color: var(--reader-text, var(--theme-fallback-text, $fg)) !important;
                    overflow-wrap: break-word;
                    word-wrap: break-word;
                    will-change: transform;
                    transform: translate3d(0, 0, 0);
                }
                a, a:link, a:visited {
                    color: var(--reader-link, var(--theme-fallback-link, $link)) !important;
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
                        applyTransform(-page * pageWidth, 0);
                        return true;
                    }

                    function applyTransform(txPx, durationMs) {
                        var body = document.body;
                        if (!body) return;
                        if (durationMs > 0) {
                            body.style.transition = 'transform ' + durationMs + 'ms cubic-bezier(0.22, 1, 0.36, 1)';
                        } else {
                            body.style.transition = 'none';
                        }
                        body.style.transform = 'translate3d(' + txPx + 'px, 0, 0)';
                    }

                    function state() {
                        return page + ':' + totalPages;
                    }

                    window.__moreader = {
                        init: function(goToLast, startPage, startFraction) {
                            if (!layout(false)) return state();
                            if (!userNavigated) {
                                if (goToLast) {
                                    page = Math.max(0, totalPages - 1);
                                } else if (typeof startFraction === 'number' && startFraction >= 0) {
                                    page = Math.max(0, Math.min(totalPages - 1, Math.round(startFraction * Math.max(0, totalPages - 1))));
                                } else if (typeof startPage === 'number' && startPage > 0) {
                                    page = Math.max(0, Math.min(totalPages - 1, startPage));
                                }
                                applyTransform(-page * pageWidth, 0);
                            }
                            return state();
                        },
                        relayout: function() {
                            layout(true);
                            return state();
                        },
                        setDrag: function(offsetFraction) {
                            if (pageWidth <= 0) layout(false);
                            applyTransform((-page + offsetFraction) * pageWidth, 0);
                        },
                        animateToPage: function(p, durationMs) {
                            if (pageWidth <= 0) layout(false);
                            userNavigated = true;
                            page = Math.max(0, Math.min(totalPages - 1, p));
                            applyTransform(-page * pageWidth, durationMs || 0);
                            return state();
                        },
                        goToPage: function(p) {
                            return this.animateToPage(p, 0);
                        }
                    };

                    document.addEventListener('DOMContentLoaded', function() {
                        var docLang = '${document?.language?.trim()?.takeIf { it.matches(Regex("[A-Za-z0-9-]+")) }.orEmpty()}';
                        if (!document.documentElement.lang && docLang) {
                            document.documentElement.lang = docLang;
                        }
                        window.__moreader.init($jumpToLastPage, $startPage, $startFractionJs);
                    });
                    window.addEventListener('load', function() {
                        layout(true);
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

    companion object {
        const val PAGE_TURN_DURATION_MS = 220
    }
}
