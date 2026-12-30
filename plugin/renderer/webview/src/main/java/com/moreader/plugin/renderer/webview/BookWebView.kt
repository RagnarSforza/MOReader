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
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private data class PendingChapterLoad(
    val index: Int,
    val jumpToLastPage: Boolean,
    val startPage: Int,
    val startFraction: Float?,
    val startOffset: Int?
)

@SuppressLint("SetJavaScriptEnabled")
class BookWebView(context: Context) : WebView(context) {

    private var document: BookDocument? = null
    private var theme: ThemeTokens? = null
    private var cssBrightness: Float = 1.0f
    private var baseBgColor: Int = 0xFF000000.toInt()
    internal var currentChapterIndex: Int = -1
        private set
    internal var isChapterLoading: Boolean = false
        private set
    private var pendingJumpToLastPage: Boolean = false
    private var pendingStartPage: Int = 0
    private var pendingStartFraction: Float? = null
    private var pendingStartOffset: Int? = null
    private var pendingInitialLoad: PendingChapterLoad? = null
    internal var hostedInReaderPager: Boolean = false
    internal var isBackgroundSlot: Boolean = false
    internal var hasBookmarks: Boolean = false
        private set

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
    private var pendingDragFraction: Float? = null
    private var dragFrameScheduled: Boolean = false
    private val dragFrameRunnable = Runnable {
        dragFrameScheduled = false
        val fraction = pendingDragFraction ?: return@Runnable
        pendingDragFraction = null
        val formatted = String.format(Locale.US, "%.4f", fraction)
        evaluateJavascript("window.__moreader&&window.__moreader.setDrag($formatted);", null)
    }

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
        isLongClickable = false
        setOnLongClickListener { true }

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
                val startOffsetArg = pendingStartOffset?.toString() ?: "null"
                pendingJumpToLastPage = false
                pendingStartPage = 0
                pendingStartFraction = null
                pendingStartOffset = null
                evaluateJavascript(
                    "window.__moreader ? window.__moreader.init($goToLast, $startPage, $startFractionArg, $startOffsetArg) : '';"
                ) { result ->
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
                    startFraction = pending.startFraction,
                    startOffset = pending.startOffset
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
        // Когда слот управляется BookReaderView, все жесты перелистывания/яркости/выделения обрабатывает контейнер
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
        startFraction: Float? = null,
        startOffset: Int? = null
    ) {
        val doc = document ?: return
        if (index !in doc.chapters.indices) return
        val safeStart = if (jumpToLastPage) 0 else startPage.coerceAtLeast(0)
        val safeFraction = if (jumpToLastPage) null else startFraction?.coerceIn(0f, 1f)
        val safeOffset = if (jumpToLastPage) null else startOffset?.coerceAtLeast(0)
        if (width > 0 && height > 0) {
            pendingInitialLoad = null
            loadChapter(
                index = index,
                jumpToLastPage = jumpToLastPage,
                startPage = safeStart,
                startFraction = safeFraction,
                startOffset = safeOffset
            )
        } else {
            pendingInitialLoad = PendingChapterLoad(index, jumpToLastPage, safeStart, safeFraction, safeOffset)
            post {
                val pending = pendingInitialLoad ?: return@post
                if (width > 0 && height > 0) {
                    pendingInitialLoad = null
                    loadChapter(
                        index = pending.index,
                        jumpToLastPage = pending.jumpToLastPage,
                        startPage = pending.startPage,
                        startFraction = pending.startFraction,
                        startOffset = pending.startOffset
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
        hasBookmarks = false
        isChapterLoading = false
        loadUrl("about:blank")
    }

    fun applyTheme(tokens: ThemeTokens) {
        theme = tokens
        val readerBg = ReaderCssCodec.parseParams(tokens.readerCss).backgroundHex
        val resolved = ReaderCssCodec.parseHexColor(readerBg) ?: tokens.background
        baseBgColor = (resolved or 0xFF000000L).toInt()
        applyDimmedNativeBackground()
    }

    fun setCssBrightness(factor: Float) {
        val clamped = factor.coerceIn(0.01f, 1.0f)
        if (abs(cssBrightness - clamped) < 0.0005f) return
        cssBrightness = clamped
        applyDimmedNativeBackground()
        val brightnessCss = String.format(Locale.US, "%.3f", clamped)
        val dimCss = String.format(Locale.US, "%.3f", (1.0f - clamped).coerceIn(0f, 0.99f))
        evaluateJavascript(
            "(function(){var r=document.documentElement;if(r){r.style.setProperty('--reader-brightness','$brightnessCss');r.style.setProperty('--reader-dim','$dimCss');}})();",
            null
        )
    }

    private fun applyDimmedNativeBackground() {
        val dimmed = dimArgbColor(baseBgColor, cssBrightness)
        bgPaint.color = dimmed
        setBackgroundColor(dimmed)
    }

    private fun dimArgbColor(color: Int, factor: Float): Int {
        if (factor >= 0.999f) return color
        val a = color ushr 24
        val r = (((color shr 16) and 0xFF) * factor).roundToInt().coerceIn(0, 255)
        val g = (((color shr 8) and 0xFF) * factor).roundToInt().coerceIn(0, 255)
        val b = ((color and 0xFF) * factor).roundToInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    internal fun updateThemeLive(tokens: ThemeTokens, pinToLastPage: Boolean = false) {
        applyTheme(tokens)
        if (currentChapterIndex < 0) return
        if (isChapterLoading) {
            loadChapter(
                index = currentChapterIndex,
                jumpToLastPage = pinToLastPage,
                startPage = currentPage,
                startFraction = pendingStartFraction,
                startOffset = pendingStartOffset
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
        startFraction: Float? = null,
        startOffset: Int? = null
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
        hasBookmarks = false
        isChapterLoading = true
        pendingJumpToLastPage = jumpToLastPage
        pendingStartPage = if (jumpToLastPage) 0 else startPage.coerceAtLeast(0)
        pendingStartFraction = if (jumpToLastPage) null else startFraction?.coerceIn(0f, 1f)
        pendingStartOffset = if (jumpToLastPage) null else startOffset?.coerceAtLeast(0)

        val chapter = doc.chapters[index]
        val html = injectPaginationAndTheme(
            rawHtml = chapter.htmlBody,
            tokens = tokens,
            jumpToLastPage = jumpToLastPage,
            startPage = pendingStartPage,
            startFraction = pendingStartFraction,
            startOffset = pendingStartOffset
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
        pendingDragFraction = fraction
        if (!dragFrameScheduled) {
            dragFrameScheduled = true
            postOnAnimation(dragFrameRunnable)
        }
    }

    internal fun cancelPendingDrag() {
        pendingDragFraction = null
        if (dragFrameScheduled) {
            dragFrameScheduled = false
            removeCallbacks(dragFrameRunnable)
        }
    }

    internal fun animateToPageInChapter(targetPage: Int, durationMs: Int = PAGE_TURN_DURATION_MS) {
        cancelPendingDrag()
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

    internal fun jumpToOffsetImmediate(charOffset: Int) {
        if (isChapterLoading || currentChapterIndex < 0) return
        evaluateJavascript(
            "window.__moreader ? window.__moreader.goToOffset(${charOffset.coerceAtLeast(0)}) : '';"
        ) { result ->
            syncPageState(result, notifyPosition = !isBackgroundSlot)
        }
    }

    internal fun selectWordAt(viewX: Float, viewY: Float, callback: (ReaderTextSelection?) -> Unit) {
        if (isChapterLoading || currentChapterIndex < 0) {
            callback(null)
            return
        }
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        val cssX = viewX / density
        val cssY = viewY / density
        evaluateJavascript(
            "window.__moreader ? window.__moreader.selectWordAt($cssX, $cssY) : '';"
        ) { raw ->
            callback(parseSelectionJson(raw, density))
        }
    }

    internal fun updateSelectionHandle(
        isStart: Boolean,
        viewX: Float,
        viewY: Float,
        callback: (ReaderTextSelection?) -> Unit
    ) {
        if (isChapterLoading || currentChapterIndex < 0) {
            callback(null)
            return
        }
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        val cssX = viewX / density
        val cssY = viewY / density
        evaluateJavascript(
            "window.__moreader ? window.__moreader.updateSelectionHandle($isStart, $cssX, $cssY) : '';"
        ) { raw ->
            callback(parseSelectionJson(raw, density))
        }
    }

    internal fun clearJsSelection() {
        if (currentChapterIndex < 0) return
        evaluateJavascript("window.__moreader && window.__moreader.clearSelection();", null)
    }

    internal fun applyBookmarkHighlights(bookmarks: List<ChapterBookmarkRange>) {
        hasBookmarks = bookmarks.isNotEmpty()
        if (currentChapterIndex < 0 || isChapterLoading) return
        val arr = JSONArray()
        bookmarks.forEach { b ->
            arr.put(JSONObject().apply {
                put("id", b.id)
                put("start", b.startOffset)
                put("end", b.endOffset)
            })
        }
        val quoted = JSONObject.quote(arr.toString())
        evaluateJavascript(
            "window.__moreader && window.__moreader.applyBookmarks(JSON.parse($quoted));",
            null
        )
    }

    internal fun hitTestBookmark(viewX: Float, viewY: Float, callback: (BookmarkTapInfo?) -> Unit) {
        if (isChapterLoading || currentChapterIndex < 0 || !hasBookmarks) {
            callback(null)
            return
        }
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        val cssX = viewX / density
        val cssY = viewY / density
        evaluateJavascript(
            "window.__moreader ? window.__moreader.hitTestBookmark($cssX, $cssY) : '';"
        ) { raw ->
            callback(parseBookmarkTapJson(raw, density))
        }
    }

    private fun parseSelectionJson(raw: String?, density: Float): ReaderTextSelection? {
        val unquoted = decodeJsStringResult(raw) ?: return null
        if (unquoted.isBlank()) return null
        return runCatching {
            val obj = JSONObject(unquoted)
            val text = obj.optString("text").trim()
            if (text.isEmpty()) return null
            val startOffset = obj.optInt("startOffset", 0)
            val endOffset = obj.optInt("endOffset", 0)
            val rectsArr = obj.optJSONArray("rects") ?: return null
            val rects = mutableListOf<ReaderHighlightRect>()
            for (i in 0 until rectsArr.length()) {
                val r = rectsArr.optJSONObject(i) ?: continue
                rects.add(
                    ReaderHighlightRect(
                        left = r.optDouble("l").toFloat() * density,
                        top = r.optDouble("t").toFloat() * density,
                        right = r.optDouble("r").toFloat() * density,
                        bottom = r.optDouble("b").toFloat() * density
                    )
                )
            }
            if (rects.isEmpty()) return null
            val sh = obj.optJSONObject("startHandle")
            val eh = obj.optJSONObject("endHandle")
            ReaderTextSelection(
                chapterIndex = currentChapterIndex,
                pageIndex = currentPage,
                totalPagesInChapter = totalPages,
                text = text,
                startOffset = startOffset,
                endOffset = endOffset,
                rects = rects,
                startHandleX = (sh?.optDouble("x")?.toFloat() ?: (rects.first().left / density)) * density,
                startHandleY = (sh?.optDouble("y")?.toFloat() ?: (rects.first().bottom / density)) * density,
                startHandleHeight = (sh?.optDouble("h")?.toFloat() ?: ((rects.first().bottom - rects.first().top) / density)) * density,
                endHandleX = (eh?.optDouble("x")?.toFloat() ?: (rects.last().right / density)) * density,
                endHandleY = (eh?.optDouble("y")?.toFloat() ?: (rects.last().bottom / density)) * density,
                endHandleHeight = (eh?.optDouble("h")?.toFloat() ?: ((rects.last().bottom - rects.last().top) / density)) * density
            )
        }.getOrNull()
    }

    private fun parseBookmarkTapJson(raw: String?, density: Float): BookmarkTapInfo? {
        val unquoted = decodeJsStringResult(raw) ?: return null
        if (unquoted.isBlank()) return null
        return runCatching {
            val obj = JSONObject(unquoted)
            val id = obj.optString("id").trim()
            if (id.isEmpty()) return null
            BookmarkTapInfo(
                bookmarkId = id,
                anchorX = obj.optDouble("x").toFloat() * density,
                anchorY = obj.optDouble("y").toFloat() * density
            )
        }.getOrNull()
    }

    private fun decodeJsStringResult(raw: String?): String? {
        if (raw.isNullOrBlank() || raw == "null" || raw == "\"\"") return null
        return runCatching {
            JSONArray("[$raw]").optString(0)
        }.getOrNull()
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
        cancelPendingDrag()
        isAdjustingBrightness = false
        recycleVelocityTracker()
        super.onDetachedFromWindow()
    }

    private fun injectPaginationAndTheme(
        rawHtml: String,
        tokens: ThemeTokens,
        jumpToLastPage: Boolean,
        startPage: Int,
        startFraction: Float? = null,
        startOffset: Int? = null
    ): String {
        val bg = tokens.background.toCssHex()
        val fg = tokens.textPrimary.toCssHex()
        val link = tokens.link.toCssHex()
        val themeCss = tokens.readerCss.replace("</style>", "", ignoreCase = true)
        val safeBrightness = cssBrightness.coerceIn(0.01f, 1.0f)
        val initialBrightness = String.format(Locale.US, "%.3f", safeBrightness)
        val initialDim = String.format(Locale.US, "%.3f", (1.0f - safeBrightness).coerceIn(0f, 0.99f))
        val startFractionJs = startFraction?.toString() ?: "null"
        val startOffsetJs = startOffset?.toString() ?: "null"

        val headInjection = """
            <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
            <style id="moreader-pagination-style">
                html {
                    margin: 0 !important;
                    padding: 0 !important;
                    width: 100% !important;
                    height: 100% !important;
                    overflow: hidden !important;
                    --reader-brightness: $initialBrightness;
                    --reader-dim: $initialDim;
                    background-color: var(--reader-bg, var(--theme-fallback-bg, $bg)) !important;
                    -webkit-text-size-adjust: 100% !important;
                    -webkit-user-select: none !important;
                    user-select: none !important;
                    -webkit-touch-callout: none !important;
                }
                html::after {
                    content: "" !important;
                    position: fixed !important;
                    top: 0 !important;
                    right: 0 !important;
                    bottom: 0 !important;
                    left: 0 !important;
                    background-color: #000000 !important;
                    opacity: var(--reader-dim, 0) !important;
                    pointer-events: none !important;
                    z-index: 2147483647 !important;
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
                    -webkit-user-select: none !important;
                    user-select: none !important;
                    -webkit-touch-callout: none !important;
                }
                a, a:link, a:visited {
                    color: var(--reader-link, var(--theme-fallback-link, $link)) !important;
                    overflow-wrap: anywhere;
                }
                .moreader-bookmark {
                    background-color: var(--reader-bookmark-bg, #2E5936) !important;
                    border-radius: 3px;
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
                    var pageHeight = 0;
                    var userNavigated = false;
                    var selStart = -1;
                    var selEnd = -1;
                    var wordCharRegex = /[\p{L}\p{N}_'-]/u;

                    function layout(keepProgress) {
                        var oldTotal = totalPages;
                        var oldPage = page;
                        var root = document.documentElement;
                        var w = Math.floor(root.clientWidth || window.innerWidth);
                        var h = Math.floor(root.clientHeight || window.innerHeight);
                        if (w <= 0 || h <= 0) return false;

                        pageWidth = w;
                        pageHeight = h;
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
                            // Фиксируем текущую позицию драга до включения transition,
                            // чтобы Chromium всегда анимировал плавно от точки отпускания пальца
                            if (!body.style.transition || body.style.transition.indexOf('none') === 0) {
                                void window.getComputedStyle(body).transform;
                            }
                            body.style.transition = 'transform ' + durationMs + 'ms cubic-bezier(0.22, 1, 0.36, 1)';
                        } else {
                            body.style.transition = 'none';
                        }
                        body.style.transform = 'translate3d(' + txPx + 'px, 0, 0)';
                    }

                    function state() {
                        return page + ':' + totalPages;
                    }

                    var blockTags = {
                        P: 1, DIV: 1, H1: 1, H2: 1, H3: 1, H4: 1, H5: 1, H6: 1,
                        LI: 1, UL: 1, OL: 1, BLOCKQUOTE: 1, PRE: 1, SECTION: 1,
                        ARTICLE: 1, HEADER: 1, FOOTER: 1, ASIDE: 1, MAIN: 1,
                        TR: 1, TD: 1, TH: 1, DD: 1, DT: 1, FIGCAPTION: 1, FIGURE: 1,
                        ADDRESS: 1, HR: 1, TABLE: 1, BODY: 1
                    };

                    function findBlockAncestor(node) {
                        var el = node.parentElement;
                        while (el && el !== document.body) {
                            if (blockTags[el.tagName]) return el;
                            el = el.parentElement;
                        }
                        return document.body;
                    }

                    function hasLineBreakBefore(node, blockRoot) {
                        var cur = node;
                        while (cur && cur !== blockRoot) {
                            var prev = cur.previousSibling;
                            while (prev) {
                                if (prev.nodeType === Node.ELEMENT_NODE) {
                                    if (prev.tagName === 'BR' || blockTags[prev.tagName]) return true;
                                    if (prev.textContent && prev.textContent.length > 0) return false;
                                } else if (prev.nodeType === Node.TEXT_NODE && prev.nodeValue && prev.nodeValue.length > 0) {
                                    return false;
                                }
                                prev = prev.previousSibling;
                            }
                            cur = cur.parentNode;
                        }
                        return false;
                    }

                    function collectTextNodes() {
                        var nodes = [];
                        if (!document.body) return { nodes: nodes, fullText: '' };
                        var walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, {
                            acceptNode: function(node) {
                                var p = node.parentElement;
                                if (!p) return NodeFilter.FILTER_REJECT;
                                var tag = p.tagName;
                                if (tag === 'SCRIPT' || tag === 'STYLE' || tag === 'NOSCRIPT') {
                                    return NodeFilter.FILTER_REJECT;
                                }
                                return node.nodeValue && node.nodeValue.length > 0
                                    ? NodeFilter.FILTER_ACCEPT
                                    : NodeFilter.FILTER_SKIP;
                            }
                        });
                        var offset = 0;
                        var parts = [];
                        var lastBlockEl = null;
                        var blockId = 0;
                        var n;
                        while ((n = walker.nextNode())) {
                            var val = n.nodeValue;
                            var len = val.length;
                            var blockEl = findBlockAncestor(n);
                            if (lastBlockEl !== null && (blockEl !== lastBlockEl || hasLineBreakBefore(n, blockEl))) {
                                blockId++;
                            }
                            lastBlockEl = blockEl;
                            nodes.push({ node: n, start: offset, end: offset + len, blockId: blockId });
                            parts.push(val);
                            offset += len;
                        }
                        return { nodes: nodes, fullText: parts.join('') };
                    }

                    function getBlockBoundsForOffset(nodes, idx) {
                        var targetBlock = -1;
                        for (var i = 0; i < nodes.length; i++) {
                            if (idx >= nodes[i].start && idx < nodes[i].end) {
                                targetBlock = nodes[i].blockId;
                                break;
                            }
                        }
                        if (targetBlock < 0) return { start: 0, end: nodes.length ? nodes[nodes.length - 1].end : 0 };
                        var blockStart = -1;
                        var blockEnd = 0;
                        for (var j = 0; j < nodes.length; j++) {
                            if (nodes[j].blockId === targetBlock) {
                                if (blockStart < 0) blockStart = nodes[j].start;
                                blockEnd = nodes[j].end;
                            }
                        }
                        return { start: blockStart < 0 ? 0 : blockStart, end: blockEnd };
                    }

                    function locatePosition(nodes, offset, preferEnd) {
                        if (!nodes.length) return null;
                        var clamped = Math.max(0, offset);
                        for (var i = 0; i < nodes.length; i++) {
                            var entry = nodes[i];
                            if (preferEnd ? (clamped <= entry.end) : (clamped < entry.end)) {
                                return {
                                    node: entry.node,
                                    offset: Math.max(0, Math.min(entry.node.nodeValue.length, clamped - entry.start))
                                };
                            }
                        }
                        var last = nodes[nodes.length - 1];
                        return { node: last.node, offset: last.node.nodeValue.length };
                    }

                    function caretOffsetAtPoint(x, y, collected) {
                        var range = null;
                        if (document.caretRangeFromPoint) {
                            range = document.caretRangeFromPoint(x, y);
                        } else if (document.caretPositionFromPoint) {
                            var pos = document.caretPositionFromPoint(x, y);
                            if (pos) {
                                range = document.createRange();
                                range.setStart(pos.offsetNode, pos.offset);
                            }
                        }
                        if (!range) return -1;

                        var container = range.startContainer;
                        var localOffset = range.startOffset;
                        var nodes = collected.nodes;

                        if (container && container.nodeType === Node.TEXT_NODE) {
                            for (var i = 0; i < nodes.length; i++) {
                                if (nodes[i].node === container) {
                                    return nodes[i].start + Math.min(localOffset, container.nodeValue.length);
                                }
                            }
                        }

                        // Fallback: ближайший текстовый узел в пределах строки
                        var bestDist = 48;
                        var bestOffset = -1;
                        for (var j = 0; j < nodes.length; j++) {
                            var r = document.createRange();
                            r.selectNodeContents(nodes[j].node);
                            var rect = r.getBoundingClientRect();
                            if (rect.width <= 0 || rect.height <= 0) continue;
                            if (rect.right < 0 || rect.left > pageWidth) continue;
                            var dy = y < rect.top ? (rect.top - y) : (y > rect.bottom ? (y - rect.bottom) : 0);
                            var dx = x < rect.left ? (rect.left - x) : (x > rect.right ? (x - rect.right) : 0);
                            var dist = Math.hypot(dx, dy);
                            if (dist < bestDist) {
                                bestDist = dist;
                                var frac = rect.width > 0 ? Math.max(0, Math.min(1, (x - rect.left) / rect.width)) : 0;
                                bestOffset = nodes[j].start + Math.round(frac * nodes[j].node.nodeValue.length);
                            }
                        }
                        return bestOffset;
                    }

                    function buildSelectionJson(startOff, endOff, collected) {
                        var nodes = collected.nodes;
                        var totalLen = collected.fullText.length;
                        if (!nodes.length || totalLen === 0) return '';
                        var s = Math.max(0, Math.min(totalLen - 1, startOff));
                        var e = Math.max(s + 1, Math.min(totalLen, endOff));

                        var textParts = [];
                        var prevBlockId = -1;
                        var rects = [];
                        for (var i = 0; i < nodes.length; i++) {
                            var entry = nodes[i];
                            if (entry.end <= s || entry.start >= e) continue;
                            var localStart = Math.max(0, s - entry.start);
                            var localEnd = Math.min(entry.node.nodeValue.length, e - entry.start);
                            if (localEnd <= localStart) continue;

                            var sliceText = entry.node.nodeValue.substring(localStart, localEnd);
                            if (prevBlockId >= 0 && entry.blockId !== prevBlockId) {
                                textParts.push('\n');
                            }
                            textParts.push(sliceText);
                            prevBlockId = entry.blockId;

                            var nodeRange = document.createRange();
                            nodeRange.setStart(entry.node, localStart);
                            nodeRange.setEnd(entry.node, localEnd);
                            var clientRects = nodeRange.getClientRects();
                            for (var j = 0; j < clientRects.length; j++) {
                                var r = clientRects[j];
                                if (r.width < 1 || r.height < 1) continue;
                                if (r.right <= 0 || r.left >= pageWidth || r.bottom <= 0 || r.top >= pageHeight) continue;
                                rects.push({
                                    l: Math.max(0, r.left),
                                    t: Math.max(0, r.top),
                                    r: Math.min(pageWidth, r.right),
                                    b: Math.min(pageHeight, r.bottom)
                                });
                            }
                        }

                        var text = textParts.join('');
                        if (!text || !text.trim() || !rects.length) return '';

                        selStart = s;
                        selEnd = e;
                        var first = rects[0];
                        var last = rects[rects.length - 1];
                        return JSON.stringify({
                            text: text,
                            startOffset: s,
                            endOffset: e,
                            rects: rects,
                            startHandle: { x: first.l, y: first.b, h: first.b - first.t },
                            endHandle: { x: last.r, y: last.b, h: last.b - last.t }
                        });
                    }

                    function goToOffsetInternal(charOffset) {
                        if (pageWidth <= 0) layout(false);
                        var collected = collectTextNodes();
                        var totalLen = collected.fullText.length;
                        if (!collected.nodes.length || totalLen === 0) return state();
                        var s = Math.max(0, Math.min(totalLen - 1, charOffset));
                        var e = Math.min(totalLen, s + 1);
                        var startPos = locatePosition(collected.nodes, s, false);
                        var endPos = locatePosition(collected.nodes, e, true);
                        if (!startPos || !endPos) return state();
                        var range = document.createRange();
                        range.setStart(startPos.node, startPos.offset);
                        range.setEnd(endPos.node, endPos.offset);
                        var rects = range.getClientRects();
                        var rect = rects.length > 0 ? rects[0] : range.getBoundingClientRect();
                        if (rect && (rect.width > 0 || rect.height > 0)) {
                            var absX = rect.left + page * pageWidth;
                            var target = Math.max(0, Math.min(totalPages - 1, Math.floor((absX + 2) / pageWidth)));
                            page = target;
                            applyTransform(-page * pageWidth, 0);
                        }
                        return state();
                    }

                    function unwrapBookmarks() {
                        var marks = document.querySelectorAll('span.moreader-bookmark');
                        for (var i = 0; i < marks.length; i++) {
                            var span = marks[i];
                            var parent = span.parentNode;
                            if (!parent) continue;
                            while (span.firstChild) {
                                parent.insertBefore(span.firstChild, span);
                            }
                            parent.removeChild(span);
                            parent.normalize();
                        }
                    }

                    window.__moreader = {
                        init: function(goToLast, startPage, startFraction, startOffset) {
                            if (!layout(false)) return state();
                            if (!userNavigated) {
                                if (goToLast) {
                                    page = Math.max(0, totalPages - 1);
                                    applyTransform(-page * pageWidth, 0);
                                } else if (typeof startOffset === 'number' && startOffset >= 0) {
                                    return goToOffsetInternal(startOffset);
                                } else if (typeof startFraction === 'number' && startFraction >= 0) {
                                    page = Math.max(0, Math.min(totalPages - 1, Math.round(startFraction * Math.max(0, totalPages - 1))));
                                    applyTransform(-page * pageWidth, 0);
                                } else if (typeof startPage === 'number' && startPage > 0) {
                                    page = Math.max(0, Math.min(totalPages - 1, startPage));
                                    applyTransform(-page * pageWidth, 0);
                                }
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
                        },
                        goToOffset: function(charOffset) {
                            userNavigated = true;
                            return goToOffsetInternal(charOffset);
                        },
                        selectWordAt: function(x, y) {
                            if (pageWidth <= 0) layout(false);
                            var collected = collectTextNodes();
                            var full = collected.fullText;
                            if (!full.length) return '';
                            var off = caretOffsetAtPoint(x, y, collected);
                            if (off < 0) return '';
                            var idx = Math.max(0, Math.min(full.length - 1, off));
                            var bounds = getBlockBoundsForOffset(collected.nodes, idx);
                            if (!wordCharRegex.test(full[idx])) {
                                if (idx > bounds.start && wordCharRegex.test(full[idx - 1])) {
                                    idx = idx - 1;
                                } else {
                                    var found = -1;
                                    for (var d = 1; d <= 12; d++) {
                                        if (idx + d < bounds.end && wordCharRegex.test(full[idx + d])) { found = idx + d; break; }
                                        if (idx - d >= bounds.start && wordCharRegex.test(full[idx - d])) { found = idx - d; break; }
                                    }
                                    if (found < 0) return '';
                                    idx = found;
                                }
                            }
                            var s = idx;
                            var e = idx + 1;
                            while (s > bounds.start && wordCharRegex.test(full[s - 1])) s--;
                            while (e < bounds.end && wordCharRegex.test(full[e])) e++;
                            return buildSelectionJson(s, e, collected);
                        },
                        updateSelectionHandle: function(isStart, x, y) {
                            if (selStart < 0 || selEnd <= selStart) return '';
                            var collected = collectTextNodes();
                            var full = collected.fullText;
                            if (!full.length) return '';
                            var off = caretOffsetAtPoint(x, y, collected);
                            if (off < 0) return buildSelectionJson(selStart, selEnd, collected);
                            var s = selStart;
                            var e = selEnd;
                            if (isStart) {
                                s = Math.max(0, Math.min(off, e - 1));
                            } else {
                                e = Math.min(full.length, Math.max(off, s + 1));
                            }
                            return buildSelectionJson(s, e, collected);
                        },
                        clearSelection: function() {
                            selStart = -1;
                            selEnd = -1;
                        },
                        applyBookmarks: function(list) {
                            unwrapBookmarks();
                            if (!list || !list.length) return;
                            var sorted = list.slice().sort(function(a, b) { return b.start - a.start; });
                            var collected = collectTextNodes();
                            var nodes = collected.nodes;
                            for (var k = 0; k < sorted.length; k++) {
                                var bm = sorted[k];
                                var bs = Math.max(0, bm.start);
                                var be = Math.max(bs, bm.end);
                                if (be <= bs) continue;
                                for (var i = nodes.length - 1; i >= 0; i--) {
                                    var entry = nodes[i];
                                    if (entry.end <= bs || entry.start >= be) continue;
                                    var localStart = Math.max(0, bs - entry.start);
                                    var localEnd = Math.min(entry.node.nodeValue.length, be - entry.start);
                                    if (localEnd <= localStart) continue;
                                    var textNode = entry.node;
                                    if (localEnd < textNode.nodeValue.length) {
                                        textNode.splitText(localEnd);
                                    }
                                    var targetNode = localStart > 0 ? textNode.splitText(localStart) : textNode;
                                    var span = document.createElement('span');
                                    span.className = 'moreader-bookmark';
                                    span.setAttribute('data-bookmark-id', bm.id);
                                    targetNode.parentNode.insertBefore(span, targetNode);
                                    span.appendChild(targetNode);
                                }
                                // Обновляем карту узлов для следующих (более ранних) закладок, если нужно
                                collected = collectTextNodes();
                                nodes = collected.nodes;
                            }
                        },
                        hitTestBookmark: function(x, y) {
                            var el = document.elementFromPoint(x, y);
                            var mark = el && el.closest ? el.closest('.moreader-bookmark') : null;
                            if (!mark) return '';
                            var rect = mark.getBoundingClientRect();
                            return JSON.stringify({
                                id: mark.getAttribute('data-bookmark-id') || '',
                                x: rect.left + rect.width / 2,
                                y: rect.top
                            });
                        }
                    };

                    document.addEventListener('DOMContentLoaded', function() {
                        var docLang = '${document?.language?.trim()?.takeIf { it.matches(Regex("[A-Za-z0-9-]+")) }.orEmpty()}';
                        if (!document.documentElement.lang && docLang) {
                            document.documentElement.lang = docLang;
                        }
                        window.__moreader.init($jumpToLastPage, $startPage, $startFractionJs, $startOffsetJs);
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
