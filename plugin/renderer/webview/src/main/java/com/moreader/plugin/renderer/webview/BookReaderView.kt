package com.moreader.plugin.renderer.webview

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import com.moreader.core.BookDocument
import com.moreader.core.ReaderCssCodec
import com.moreader.core.ThemeTokens
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 3-слотовый контейнер читалки (prev / current / next [BookWebView]):
 * - Внутри главы: плавный GPU-сдвиг (translate3d + CSS transition) без снятия Bitmap-снимков.
 * - На стыке глав: предзагруженные соседние главы плавно выезжают синхронно по translationX,
 *   после чего слоты проворачиваются без перезагрузки видимой страницы.
 */
class BookReaderView(context: Context) : FrameLayout(context) {

    private var prevView: BookWebView = createSlot()
    private var currentView: BookWebView = createSlot()
    private var nextView: BookWebView = createSlot()

    private var document: BookDocument? = null
    private var theme: ThemeTokens? = null
    private var currentChapterIndex: Int = 0

    var onBottomCenterTap: (() -> Unit)? = null
    var onPositionChanged: ((chapterIndex: Int, pageIndex: Int, totalPagesInChapter: Int) -> Unit)? = null
    var brightnessSwipeEnabled: Boolean = false
    var onBrightnessDragStart: (() -> Unit)? = null
    var onBrightnessDelta: ((deltaFraction: Float) -> Unit)? = null
    var onBrightnessDragEnd: (() -> Unit)? = null

    private val viewConfig = ViewConfiguration.get(context)
    private val touchSlop: Float = viewConfig.scaledTouchSlop.toFloat()
    private val minFlingVelocity: Float = viewConfig.scaledMinimumFlingVelocity.toFloat()
    private val minBrightnessEdgePx: Float = 56f * resources.displayMetrics.density

    private var velocityTracker: VelocityTracker? = null
    private var downX: Float = 0f
    private var downY: Float = 0f
    private var dragOffsetX: Float = 0f
    private var dragDirection: Int = 0 // 1 = вперёд (палец влево), -1 = назад (палец вправо)
    private var isDraggingPage: Boolean = false
    private var isChapterBoundaryDrag: Boolean = false
    private var isAdjustingBrightness: Boolean = false
    private var lastBrightnessY: Float = 0f
    private var chapterAnimator: ValueAnimator? = null

    init {
        layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)
        addView(prevView, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        addView(nextView, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        addView(currentView, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        syncSlotRolesAndVisibility()
    }

    private fun createSlot(): BookWebView = BookWebView(context).apply {
        hostedInReaderPager = true
        onPositionChanged = { ch, page, total ->
            if (this === currentView) {
                this@BookReaderView.onPositionChanged?.invoke(ch, page, total)
            }
        }
        onInternalChapterLink = { targetChapter ->
            jumpToChapter(targetChapter, startPage = 0)
        }
    }

    fun openBook(
        doc: BookDocument,
        tokens: ThemeTokens,
        startChapter: Int = 0,
        startPage: Int = 0
    ) {
        chapterAnimator?.cancel()
        document = doc
        theme = tokens
        applyBackgroundColor(tokens)

        prevView.bindContext(doc, tokens)
        currentView.bindContext(doc, tokens)
        nextView.bindContext(doc, tokens)

        val safeChapter = if (doc.chapters.isEmpty()) 0 else startChapter.coerceIn(0, doc.chapters.lastIndex)
        currentChapterIndex = safeChapter
        syncSlotRolesAndVisibility()

        currentView.scheduleChapterLoad(safeChapter, jumpToLastPage = false, startPage = startPage.coerceAtLeast(0))
        preloadAdjacentChapters()
    }

    fun jumpToChapter(chapterIndex: Int, startPage: Int = 0) {
        val doc = document ?: return
        val tokens = theme ?: return
        if (chapterIndex !in doc.chapters.indices) return
        chapterAnimator?.cancel()
        currentChapterIndex = chapterIndex
        currentView.bindContext(doc, tokens)
        syncSlotRolesAndVisibility()
        currentView.scheduleChapterLoad(chapterIndex, jumpToLastPage = false, startPage = startPage.coerceAtLeast(0))
        preloadAdjacentChapters()
    }

    fun seekToPosition(chapterIndex: Int, pageFraction: Float) {
        val doc = document ?: return
        val tokens = theme ?: return
        if (doc.chapters.isEmpty()) return
        val safeChapter = chapterIndex.coerceIn(0, doc.chapters.lastIndex)
        val safeFraction = pageFraction.coerceIn(0f, 1f)
        chapterAnimator?.cancel()

        if (safeChapter == currentChapterIndex && !currentView.isChapterLoading) {
            val maxPage = (currentView.totalPages - 1).coerceAtLeast(0)
            val targetPage = (safeFraction * maxPage).roundToInt().coerceIn(0, maxPage)
            currentView.animateToPageInChapter(targetPage, durationMs = 0)
            return
        }

        currentChapterIndex = safeChapter
        currentView.bindContext(doc, tokens)
        syncSlotRolesAndVisibility()
        currentView.scheduleChapterLoad(
            index = safeChapter,
            jumpToLastPage = false,
            startPage = 0,
            startFraction = safeFraction
        )
        preloadAdjacentChapters()
    }

    fun updateTheme(newTokens: ThemeTokens) {
        if (theme == newTokens) return
        theme = newTokens
        applyBackgroundColor(newTokens)
        currentView.updateThemeLive(newTokens, pinToLastPage = false)
        prevView.updateThemeLive(newTokens, pinToLastPage = true)
        nextView.updateThemeLive(newTokens, pinToLastPage = false)
    }

    fun nextPage() {
        if (chapterAnimator?.isRunning == true || currentView.isChapterLoading) return
        if (currentView.canMoveInChapter(1)) {
            currentView.animateToPageInChapter(currentView.currentPage + 1, BookWebView.PAGE_TURN_DURATION_MS)
        } else if (hasChapter(currentChapterIndex + 1)) {
            animateChapterBoundary(dir = 1, startOffsetX = 0f, commit = true)
        }
    }

    fun prevPage() {
        if (chapterAnimator?.isRunning == true || currentView.isChapterLoading) return
        if (currentView.canMoveInChapter(-1)) {
            currentView.animateToPageInChapter(currentView.currentPage - 1, BookWebView.PAGE_TURN_DURATION_MS)
        } else if (hasChapter(currentChapterIndex - 1)) {
            animateChapterBoundary(dir = -1, startOffsetX = 0f, commit = true)
        }
    }

    internal fun activeWebViewForTest(): BookWebView = currentView
    internal fun currentChapterForTest(): Int = currentChapterIndex

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && !isChapterBoundaryDrag && chapterAnimator?.isRunning != true) {
            resetSlotTranslations()
        }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = true

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (chapterAnimator?.isRunning == true || currentView.isChapterLoading) return true

        if (velocityTracker == null) {
            velocityTracker = VelocityTracker.obtain()
        }
        velocityTracker?.addMovement(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                dragOffsetX = 0f
                dragDirection = 0
                isDraggingPage = false
                isChapterBoundaryDrag = false
                isAdjustingBrightness = false
                lastBrightnessY = event.y
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - downX
                val dy = event.y - downY

                if (!isDraggingPage && !isAdjustingBrightness) {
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
                        val canInChapter = currentView.canMoveInChapter(dir)
                        val canCrossChapter = !canInChapter && hasChapter(currentChapterIndex + dir)
                        if (!canInChapter && !canCrossChapter) return true

                        parent?.requestDisallowInterceptTouchEvent(true)
                        isDraggingPage = true
                        dragDirection = dir
                        isChapterBoundaryDrag = canCrossChapter
                        if (isChapterBoundaryDrag) {
                            prepareBoundaryVisuals(dir)
                        }
                    }
                }

                if (isAdjustingBrightness) {
                    val dragSpan = (height * 0.65f).coerceAtLeast(1f)
                    val stepDelta = (lastBrightnessY - event.y) / dragSpan
                    lastBrightnessY = event.y
                    if (stepDelta != 0f) {
                        onBrightnessDelta?.invoke(stepDelta)
                    }
                } else if (isDraggingPage) {
                    val w = width.toFloat().coerceAtLeast(1f)
                    dragOffsetX = if (dragDirection == 1) {
                        dx.coerceIn(-w, 0f)
                    } else {
                        dx.coerceIn(0f, w)
                    }
                    if (isChapterBoundaryDrag) {
                        applyBoundaryTranslations(dragDirection, dragOffsetX)
                    } else {
                        currentView.setDragFraction(dragOffsetX / w)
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
                } else if (isDraggingPage) {
                    val w = width.toFloat().coerceAtLeast(1f)
                    val isFlingCommit = (dragDirection == 1 && vx < -minFlingVelocity) ||
                        (dragDirection == -1 && vx > minFlingVelocity)
                    val commit = event.actionMasked == MotionEvent.ACTION_UP &&
                        (abs(dragOffsetX) >= w * 0.2f || isFlingCommit)

                    if (isChapterBoundaryDrag) {
                        animateChapterBoundary(dragDirection, dragOffsetX, commit)
                    } else {
                        val target = if (commit) currentView.currentPage + dragDirection else currentView.currentPage
                        val remainingFraction = if (commit) {
                            (1f - abs(dragOffsetX) / w).coerceIn(0.25f, 1f)
                        } else {
                            (abs(dragOffsetX) / w).coerceIn(0.25f, 1f)
                        }
                        val duration = (BookWebView.PAGE_TURN_DURATION_MS * remainingFraction).toInt().coerceAtLeast(90)
                        currentView.animateToPageInChapter(target, duration)
                    }
                    isDraggingPage = false
                    isChapterBoundaryDrag = false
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

    private fun prepareBoundaryVisuals(dir: Int) {
        val neighbor = if (dir == 1) nextView else prevView
        val targetChapter = currentChapterIndex + dir
        if (neighbor.currentChapterIndex != targetChapter) {
            neighbor.scheduleChapterLoad(targetChapter, jumpToLastPage = dir == -1, startPage = 0)
        }
        neighbor.visibility = VISIBLE
        neighbor.bringToFront()
        currentView.bringToFront()
        applyBoundaryTranslations(dir, 0f)
    }

    private fun applyBoundaryTranslations(dir: Int, offsetX: Float) {
        val w = width.toFloat().coerceAtLeast(1f)
        currentView.translationX = offsetX
        if (dir == 1) {
            nextView.translationX = w + offsetX
        } else {
            prevView.translationX = -w + offsetX
        }
    }

    private fun animateChapterBoundary(dir: Int, startOffsetX: Float, commit: Boolean) {
        val w = width.toFloat().coerceAtLeast(1f)
        prepareBoundaryVisuals(dir)
        applyBoundaryTranslations(dir, startOffsetX)

        val targetOffsetX = if (commit) -dir * w else 0f
        val remainingFraction = (abs(targetOffsetX - startOffsetX) / w).coerceIn(0.25f, 1f)
        val duration = (BookWebView.PAGE_TURN_DURATION_MS * remainingFraction).toLong().coerceAtLeast(100L)

        chapterAnimator?.cancel()
        chapterAnimator = ValueAnimator.ofFloat(startOffsetX, targetOffsetX).apply {
            this.duration = duration
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                applyBoundaryTranslations(dir, anim.animatedValue as Float)
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false

                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled) return
                    if (commit) {
                        rotateSlotsAfterCommit(dir)
                    } else {
                        syncSlotRolesAndVisibility()
                    }
                }
            })
            start()
        }
    }

    private fun rotateSlotsAfterCommit(dir: Int) {
        if (dir == 1) {
            // Бывший nextView уже на экране и стал currentView!
            val recycled = prevView
            prevView = currentView
            currentView = nextView
            nextView = recycled
            currentChapterIndex++
        } else {
            // Бывший prevView уже на экране и стал currentView!
            val recycled = nextView
            nextView = currentView
            currentView = prevView
            prevView = recycled
            currentChapterIndex--
        }

        syncSlotRolesAndVisibility()
        currentView.bringToFront()

        // Уведомляем о новой позиции немедленно
        onPositionChanged?.invoke(currentChapterIndex, currentView.currentPage, currentView.totalPages)

        // Бывший currentView (теперь сосед) уже загружен нужной главой — просто подгоняем край при необходимости,
        // а освободившийся слот тихо предзагружает следующую соседнюю главу в фоне.
        preloadAdjacentChapters()
    }

    private fun preloadAdjacentChapters() {
        val prevIdx = currentChapterIndex - 1
        if (hasChapter(prevIdx)) {
            if (prevView.currentChapterIndex != prevIdx) {
                prevView.scheduleChapterLoad(prevIdx, jumpToLastPage = true, startPage = 0)
            } else {
                prevView.jumpToEdgeImmediate(lastPage = true)
            }
        } else {
            prevView.clearSlot()
        }

        val nextIdx = currentChapterIndex + 1
        if (hasChapter(nextIdx)) {
            if (nextView.currentChapterIndex != nextIdx) {
                nextView.scheduleChapterLoad(nextIdx, jumpToLastPage = false, startPage = 0)
            } else {
                nextView.jumpToEdgeImmediate(lastPage = false)
            }
        } else {
            nextView.clearSlot()
        }
    }

    private fun syncSlotRolesAndVisibility() {
        currentView.isBackgroundSlot = false
        prevView.isBackgroundSlot = true
        nextView.isBackgroundSlot = true

        currentView.visibility = VISIBLE
        prevView.visibility = INVISIBLE
        nextView.visibility = INVISIBLE
        resetSlotTranslations()
    }

    private fun resetSlotTranslations() {
        val w = width.toFloat()
        currentView.translationX = 0f
        prevView.translationX = -w
        nextView.translationX = w
    }

    private fun hasChapter(index: Int): Boolean {
        val doc = document ?: return false
        return index in doc.chapters.indices
    }

    private fun applyBackgroundColor(tokens: ThemeTokens) {
        val readerBg = ReaderCssCodec.parseParams(tokens.readerCss).backgroundHex
        val resolved = ReaderCssCodec.parseHexColor(readerBg) ?: tokens.background
        setBackgroundColor((resolved or 0xFF000000L).toInt())
    }

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    fun destroyViews() {
        chapterAnimator?.cancel()
        recycleVelocityTracker()
        prevView.destroy()
        currentView.destroy()
        nextView.destroy()
    }

    override fun onDetachedFromWindow() {
        chapterAnimator?.cancel()
        isAdjustingBrightness = false
        recycleVelocityTracker()
        super.onDetachedFromWindow()
    }
}
