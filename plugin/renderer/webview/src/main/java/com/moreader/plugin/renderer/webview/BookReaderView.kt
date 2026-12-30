package com.moreader.plugin.renderer.webview

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.HapticFeedbackConstants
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
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * 3-слотовый контейнер читалки (prev / current / next [BookWebView]):
 * - Внутри главы: плавный GPU-сдвиг (translate3d + CSS transition) без снятия Bitmap-снимков.
 * - На стыке глав: предзагруженные соседние главы плавно выезжают синхронно по translationX,
 *   после чего слоты проворачиваются без перезагрузки видимой страницы.
 * - Поддерживает выделение текста длинным тапом (снап по слову + перетягиваемые маркеры)
 *   и подсветку/тап по закладкам.
 */
class BookReaderView(context: Context) : FrameLayout(context) {

    private enum class DraggingHandle { NONE, START, END }

    private var document: BookDocument? = null
    private var theme: ThemeTokens? = null
    private var cssBrightness: Float = 1.0f
    private var currentChapterIndex: Int = 0

    private var prevView: BookWebView = createSlot()
    private var currentView: BookWebView = createSlot()
    private var nextView: BookWebView = createSlot()

    var onBottomCenterTap: (() -> Unit)? = null
    var onPositionChanged: ((chapterIndex: Int, pageIndex: Int, totalPagesInChapter: Int) -> Unit)? = null
    var brightnessSwipeEnabled: Boolean = false
    var onBrightnessDragStart: (() -> Unit)? = null
    var onBrightnessDelta: ((deltaFraction: Float) -> Unit)? = null
    var onBrightnessDragEnd: (() -> Unit)? = null
    var onSelectionChanged: ((ReaderTextSelection?) -> Unit)? = null
    var onBookmarkTapped: ((BookmarkTapInfo) -> Unit)? = null
    var chapterBookmarksProvider: ((chapterIndex: Int) -> List<ChapterBookmarkRange>)? = null

    private val density: Float = resources.displayMetrics.density
    private val viewConfig = ViewConfiguration.get(context)
    private val touchSlop: Float = viewConfig.scaledTouchSlop.toFloat()
    private val pageDragSlop: Float = (touchSlop * 0.65f).coerceAtLeast(6f * density)
    private val longPressCancelSlop: Float = (touchSlop * 0.6f).coerceAtLeast(5f * density)
    private val minFlingVelocity: Float = viewConfig.scaledMinimumFlingVelocity.toFloat()
    private val minBrightnessEdgePx: Float = 56f * density
    private val longPressTimeoutMs: Long = ViewConfiguration.getLongPressTimeout().toLong()
    private val handleRadiusPx: Float = 8.5f * density
    private val handleTouchRadiusPx: Float = 30f * density
    private val handleCornerRadiusPx: Float = 3f * density

    private val selectionFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val selectionHandlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val selectionLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val tempRectF = RectF()

    private var velocityTracker: VelocityTracker? = null
    private var activePointerId: Int = MotionEvent.INVALID_POINTER_ID
    private var downX: Float = 0f
    private var downY: Float = 0f
    private var downTimeMs: Long = 0L
    private var dragAnchorX: Float = 0f
    private var dragOffsetX: Float = 0f
    private var dragDirection: Int = 0 // 1 = вперёд (палец влево), -1 = назад (палец вправо)
    private var isDraggingPage: Boolean = false
    private var isChapterBoundaryDrag: Boolean = false
    private var isAdjustingBrightness: Boolean = false
    private var lastBrightnessY: Float = 0f
    private var chapterAnimator: ValueAnimator? = null

    private var activeSelection: ReaderTextSelection? = null
    private var draggingHandle: DraggingHandle = DraggingHandle.NONE
    private var longPressTriggered: Boolean = false
    private var pendingSelectionClearTap: Boolean = false
    private var lastHandleUpdateAtMs: Long = 0L

    private val longPressRunnable = Runnable {
        if (isDraggingPage || isAdjustingBrightness || chapterAnimator?.isRunning == true || currentView.isChapterLoading) {
            return@Runnable
        }
        longPressTriggered = true
        val targetX = downX
        val targetY = downY
        currentView.selectWordAt(targetX, targetY) { selection ->
            if (selection != null) {
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                activeSelection = selection
                onSelectionChanged?.invoke(selection)
                invalidate()
            }
        }
    }

    init {
        layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)
        addView(prevView, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        addView(nextView, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        addView(currentView, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        syncSlotRolesAndVisibility()
    }

    private fun createSlot(): BookWebView = BookWebView(context).apply {
        hostedInReaderPager = true
        setCssBrightness(cssBrightness)
        onPositionChanged = { ch, page, total ->
            if (this === currentView) {
                this@BookReaderView.onPositionChanged?.invoke(ch, page, total)
            }
        }
        onChapterReady = { ch, _, _ ->
            val bookmarks = chapterBookmarksProvider?.invoke(ch).orEmpty()
            applyBookmarkHighlights(bookmarks)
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
        clearSelection()
        chapterAnimator?.cancel()
        document = doc
        theme = tokens
        applyThemeColors(tokens)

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
        clearSelection()
        chapterAnimator?.cancel()
        currentChapterIndex = chapterIndex
        currentView.bindContext(doc, tokens)
        syncSlotRolesAndVisibility()
        currentView.scheduleChapterLoad(chapterIndex, jumpToLastPage = false, startPage = startPage.coerceAtLeast(0))
        preloadAdjacentChapters()
    }

    fun jumpToBookmark(chapterIndex: Int, startOffset: Int, fallbackPage: Int = 0) {
        val doc = document ?: return
        val tokens = theme ?: return
        if (doc.chapters.isEmpty()) return
        val safeChapter = chapterIndex.coerceIn(0, doc.chapters.lastIndex)
        clearSelection()
        chapterAnimator?.cancel()

        if (safeChapter == currentChapterIndex && !currentView.isChapterLoading) {
            if (startOffset >= 0) {
                currentView.jumpToOffsetImmediate(startOffset)
            } else {
                currentView.animateToPageInChapter(fallbackPage, durationMs = 0)
            }
            return
        }

        currentChapterIndex = safeChapter
        currentView.bindContext(doc, tokens)
        syncSlotRolesAndVisibility()
        currentView.scheduleChapterLoad(
            index = safeChapter,
            jumpToLastPage = false,
            startPage = fallbackPage.coerceAtLeast(0),
            startOffset = startOffset.coerceAtLeast(0)
        )
        preloadAdjacentChapters()
    }

    fun seekToPosition(chapterIndex: Int, pageFraction: Float) {
        val doc = document ?: return
        val tokens = theme ?: return
        if (doc.chapters.isEmpty()) return
        val safeChapter = chapterIndex.coerceIn(0, doc.chapters.lastIndex)
        val safeFraction = pageFraction.coerceIn(0f, 1f)
        clearSelection()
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
        clearSelection()
        theme = newTokens
        applyThemeColors(newTokens)
        currentView.updateThemeLive(newTokens, pinToLastPage = false)
        prevView.updateThemeLive(newTokens, pinToLastPage = true)
        nextView.updateThemeLive(newTokens, pinToLastPage = false)
    }

    fun setCssBrightness(factor: Float) {
        val clamped = factor.coerceIn(0.01f, 1.0f)
        cssBrightness = clamped
        prevView.setCssBrightness(clamped)
        currentView.setCssBrightness(clamped)
        nextView.setCssBrightness(clamped)
    }

    fun refreshBookmarks() {
        val provider = chapterBookmarksProvider ?: return
        listOf(currentView, prevView, nextView).forEach { slot ->
            val ch = slot.currentChapterIndex
            if (ch >= 0 && !slot.isChapterLoading) {
                slot.applyBookmarkHighlights(provider(ch))
            }
        }
    }

    fun clearSelection() {
        val hadSelection = activeSelection != null
        activeSelection = null
        draggingHandle = DraggingHandle.NONE
        pendingSelectionClearTap = false
        currentView.clearJsSelection()
        if (hadSelection) {
            onSelectionChanged?.invoke(null)
            invalidate()
        }
    }

    fun nextPage() {
        if (chapterAnimator?.isRunning == true || currentView.isChapterLoading) return
        clearSelection()
        if (currentView.canMoveInChapter(1)) {
            currentView.animateToPageInChapter(currentView.currentPage + 1, BookWebView.PAGE_TURN_DURATION_MS)
        } else if (hasChapter(currentChapterIndex + 1)) {
            animateChapterBoundary(dir = 1, startOffsetX = 0f, commit = true)
        }
    }

    fun prevPage() {
        if (chapterAnimator?.isRunning == true || currentView.isChapterLoading) return
        clearSelection()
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
        if (w != oldw || h != oldh) {
            clearSelection()
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val sel = activeSelection ?: return

        for (r in sel.rects) {
            tempRectF.set(r.left, r.top, r.right, r.bottom)
            canvas.drawRoundRect(tempRectF, handleCornerRadiusPx, handleCornerRadiusPx, selectionFillPaint)
        }

        // Левый маркер начала выделения (вертикальная линия + капля снизу слева)
        val startTop = (sel.startHandleY - sel.startHandleHeight).coerceAtLeast(0f)
        canvas.drawLine(sel.startHandleX, startTop, sel.startHandleX, sel.startHandleY, selectionLinePaint)
        val startKnobX = sel.startHandleX - handleRadiusPx * 0.65f
        val startKnobY = sel.startHandleY + handleRadiusPx * 0.9f
        canvas.drawCircle(startKnobX, startKnobY, handleRadiusPx, selectionHandlePaint)

        // Правый маркер конца выделения (вертикальная линия + капля снизу справа)
        val endTop = (sel.endHandleY - sel.endHandleHeight).coerceAtLeast(0f)
        canvas.drawLine(sel.endHandleX, endTop, sel.endHandleX, sel.endHandleY, selectionLinePaint)
        val endKnobX = sel.endHandleX + handleRadiusPx * 0.65f
        val endKnobY = sel.endHandleY + handleRadiusPx * 0.9f
        canvas.drawCircle(endKnobX, endKnobY, handleRadiusPx, selectionHandlePaint)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = true

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (chapterAnimator?.isRunning == true || currentView.isChapterLoading) return true

        // Обработка жестов в активном режиме выделения текста
        val currentSel = activeSelection
        if (currentSel != null) {
            return handleSelectionTouchEvent(event, currentSel)
        }

        if (velocityTracker == null) {
            velocityTracker = VelocityTracker.obtain()
        }
        velocityTracker?.addMovement(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                downX = event.getX(0)
                downY = event.getY(0)
                downTimeMs = event.eventTime
                dragAnchorX = downX
                dragOffsetX = 0f
                dragDirection = 0
                isDraggingPage = false
                isChapterBoundaryDrag = false
                isAdjustingBrightness = false
                longPressTriggered = false
                lastBrightnessY = downY
                removeCallbacks(longPressRunnable)
                postDelayed(longPressRunnable, longPressTimeoutMs)
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                // Случайное касание вторым пальцем/ладонью отменяет лонгтап, но не сбивает активный свайп
                removeCallbacks(longPressRunnable)
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val pointerIndex = event.actionIndex
                val pointerId = event.getPointerId(pointerIndex)
                if (pointerId == activePointerId) {
                    val newIndex = if (pointerIndex == 0) 1 else 0
                    if (newIndex < event.pointerCount) {
                        val oldX = event.getX(pointerIndex)
                        val newX = event.getX(newIndex)
                        activePointerId = event.getPointerId(newIndex)
                        dragAnchorX += (newX - oldX)
                        lastBrightnessY = event.getY(newIndex)
                    }
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (longPressTriggered) return true
                val pointerIndex = if (activePointerId != MotionEvent.INVALID_POINTER_ID) {
                    event.findPointerIndex(activePointerId)
                } else {
                    0
                }
                if (pointerIndex < 0 || pointerIndex >= event.pointerCount) return true

                val x = event.getX(pointerIndex)
                val y = event.getY(pointerIndex)
                val dx = x - downX
                val dy = y - downY

                if (abs(dx) > longPressCancelSlop || abs(dy) > longPressCancelSlop) {
                    removeCallbacks(longPressRunnable)
                }

                if (!isDraggingPage && !isAdjustingBrightness) {
                    val brightnessEdgeWidth = maxOf(minBrightnessEdgePx, width * 0.15f)
                    val inBrightnessEdge = brightnessSwipeEnabled && downX <= brightnessEdgeWidth
                    if (inBrightnessEdge &&
                        abs(dy) > touchSlop &&
                        abs(dy) > abs(dx) * 1.25f
                    ) {
                        parent?.requestDisallowInterceptTouchEvent(true)
                        isAdjustingBrightness = true
                        lastBrightnessY = y
                        onBrightnessDragStart?.invoke()
                    } else {
                        // Вне полосы яркости нет вертикального скролла — принимаем диагональные
                        // свайпы большим пальцем до ~66° от горизонтали, без пропуска жеста
                        val slopeRatio = if (inBrightnessEdge) 0.8f else 0.45f
                        if (abs(dx) >= pageDragSlop && abs(dx) >= abs(dy) * slopeRatio) {
                            val dir = if (dx < 0f) 1 else -1
                            val canInChapter = currentView.canMoveInChapter(dir)
                            val canCrossChapter = !canInChapter && hasChapter(currentChapterIndex + dir)
                            val canOpposite = currentView.canMoveInChapter(-dir) || hasChapter(currentChapterIndex - dir)
                            if (!canInChapter && !canCrossChapter && !canOpposite) return true

                            parent?.requestDisallowInterceptTouchEvent(true)
                            isDraggingPage = true
                            // Начинаем сдвиг плавно от текущей точки пальца (без рывка на накопленный dx)
                            dragAnchorX = x
                            dragOffsetX = 0f
                            dragDirection = dir
                            isChapterBoundaryDrag = canCrossChapter
                            if (isChapterBoundaryDrag) {
                                prepareBoundaryVisuals(dir)
                            }
                        }
                    }
                }

                if (isAdjustingBrightness) {
                    val dragSpan = (height * 0.65f).coerceAtLeast(1f)
                    val stepDelta = (lastBrightnessY - y) / dragSpan
                    lastBrightnessY = y
                    if (stepDelta != 0f) {
                        onBrightnessDelta?.invoke(stepDelta)
                    }
                } else if (isDraggingPage) {
                    val w = width.toFloat().coerceAtLeast(1f)
                    val rawOffset = (x - dragAnchorX).coerceIn(-w, w)
                    val currentDir = when {
                        rawOffset < -0.5f -> 1
                        rawOffset > 0.5f -> -1
                        else -> dragDirection
                    }
                    val canInChapter = currentView.canMoveInChapter(currentDir)
                    val canCrossChapter = !canInChapter && hasChapter(currentChapterIndex + currentDir)

                    // Если пользователь развернул палец через ноль — перестраиваем режим без залипания
                    if (currentDir != dragDirection) {
                        if (isChapterBoundaryDrag) {
                            resetSlotTranslations()
                            syncSlotRolesAndVisibility()
                        } else {
                            currentView.cancelPendingDrag()
                            currentView.setDragFraction(0f)
                        }
                        dragDirection = currentDir
                        isChapterBoundaryDrag = canCrossChapter
                        if (isChapterBoundaryDrag) {
                            prepareBoundaryVisuals(currentDir)
                        }
                    } else if (!isChapterBoundaryDrag && canCrossChapter) {
                        currentView.cancelPendingDrag()
                        isChapterBoundaryDrag = true
                        prepareBoundaryVisuals(currentDir)
                    }

                    if (!canInChapter && !canCrossChapter) {
                        dragOffsetX = 0f
                        if (isChapterBoundaryDrag) {
                            applyBoundaryTranslations(dragDirection, 0f)
                        } else {
                            currentView.setDragFraction(0f)
                        }
                    } else {
                        dragOffsetX = rawOffset
                        if (isChapterBoundaryDrag) {
                            applyBoundaryTranslations(dragDirection, dragOffsetX)
                        } else {
                            currentView.setDragFraction(dragOffsetX / w)
                        }
                    }
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressRunnable)
                val pointerIndex = if (activePointerId != MotionEvent.INVALID_POINTER_ID) {
                    event.findPointerIndex(activePointerId)
                } else {
                    0
                }
                val endX = if (pointerIndex in 0 until event.pointerCount) event.getX(pointerIndex) else event.x
                val endY = if (pointerIndex in 0 until event.pointerCount) event.getY(pointerIndex) else event.y
                val elapsedMs = (event.eventTime - downTimeMs).coerceAtLeast(1L)
                val vx = velocityTracker?.let { vt ->
                    vt.computeCurrentVelocity(1000)
                    if (activePointerId != MotionEvent.INVALID_POINTER_ID) {
                        vt.getXVelocity(activePointerId)
                    } else {
                        vt.xVelocity
                    }
                } ?: 0f
                recycleVelocityTracker()
                activePointerId = MotionEvent.INVALID_POINTER_ID

                if (longPressTriggered) {
                    longPressTriggered = false
                    return true
                }

                if (isAdjustingBrightness) {
                    isAdjustingBrightness = false
                    onBrightnessDragEnd?.invoke()
                } else if (isDraggingPage) {
                    val w = width.toFloat().coerceAtLeast(1f)
                    val totalDx = endX - downX
                    val avgVx = totalDx * 1000f / elapsedMs
                    val effectiveDir = when {
                        dragOffsetX < -0.5f -> 1
                        dragOffsetX > 0.5f -> -1
                        totalDx < -pageDragSlop -> 1
                        totalDx > pageDragSlop -> -1
                        else -> dragDirection
                    }
                    val canCommitDir = effectiveDir != 0 &&
                        (currentView.canMoveInChapter(effectiveDir) || hasChapter(currentChapterIndex + effectiveDir))
                    val fastFlingThreshold = minFlingVelocity * 0.75f
                    val isFlingCommit = (effectiveDir == 1 && (vx < -fastFlingThreshold || (elapsedMs <= 280L && avgVx < -minFlingVelocity * 0.8f))) ||
                        (effectiveDir == -1 && (vx > fastFlingThreshold || (elapsedMs <= 280L && avgVx > minFlingVelocity * 0.8f)))
                    val commit = event.actionMasked == MotionEvent.ACTION_UP &&
                        canCommitDir &&
                        (abs(dragOffsetX) >= w * 0.14f || (abs(totalDx) >= pageDragSlop && isFlingCommit))

                    if (isChapterBoundaryDrag) {
                        animateChapterBoundary(effectiveDir, dragOffsetX, commit)
                    } else {
                        val target = if (commit) currentView.currentPage + effectiveDir else currentView.currentPage
                        val remainingFraction = if (commit) {
                            (1f - abs(dragOffsetX) / w).coerceIn(0.22f, 1f)
                        } else {
                            (abs(dragOffsetX) / w).coerceIn(0.22f, 1f)
                        }
                        val speedScale = if (abs(vx) > minFlingVelocity * 2f) 0.75f else 1f
                        val duration = (BookWebView.PAGE_TURN_DURATION_MS * remainingFraction * speedScale)
                            .roundToInt()
                            .coerceIn(100, BookWebView.PAGE_TURN_DURATION_MS)
                        currentView.animateToPageInChapter(target, duration)
                    }
                    isDraggingPage = false
                    isChapterBoundaryDrag = false
                    dragOffsetX = 0f
                    dragDirection = 0
                } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                    val totalDx = endX - downX
                    val totalDy = endY - downY
                    if (abs(totalDx) < touchSlop && abs(totalDy) < touchSlop) {
                        if (currentView.hasBookmarks && onBookmarkTapped != null) {
                            currentView.hitTestBookmark(endX, endY) { hit ->
                                if (hit != null) {
                                    onBookmarkTapped?.invoke(hit)
                                } else {
                                    dispatchStandardTap(endX, endY)
                                }
                            }
                        } else {
                            dispatchStandardTap(endX, endY)
                        }
                    } else if (abs(totalDx) >= pageDragSlop && abs(totalDx) >= abs(totalDy) * 0.55f) {
                        // Сверхкороткий быстрый флик, завершившийся до старта drag — не игнорируем
                        if (totalDx < 0f) nextPage() else prevPage()
                    }
                }
            }
        }

        return true
    }

    private fun handleSelectionTouchEvent(event: MotionEvent, sel: ReaderTextSelection): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                pendingSelectionClearTap = false

                val startKnobX = sel.startHandleX - handleRadiusPx * 0.65f
                val startKnobY = sel.startHandleY + handleRadiusPx * 0.9f
                val endKnobX = sel.endHandleX + handleRadiusPx * 0.65f
                val endKnobY = sel.endHandleY + handleRadiusPx * 0.9f

                val distStart = minOf(
                    hypot(event.x - startKnobX, event.y - startKnobY),
                    hypot(event.x - sel.startHandleX, event.y - sel.startHandleY)
                )
                val distEnd = minOf(
                    hypot(event.x - endKnobX, event.y - endKnobY),
                    hypot(event.x - sel.endHandleX, event.y - sel.endHandleY)
                )

                draggingHandle = when {
                    distStart <= handleTouchRadiusPx && distStart <= distEnd -> DraggingHandle.START
                    distEnd <= handleTouchRadiusPx -> DraggingHandle.END
                    else -> DraggingHandle.NONE
                }
                if (draggingHandle != DraggingHandle.NONE) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                } else {
                    pendingSelectionClearTap = true
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (draggingHandle != DraggingHandle.NONE) {
                    val now = SystemClock.uptimeMillis()
                    if (now - lastHandleUpdateAtMs >= 24L) {
                        lastHandleUpdateAtMs = now
                        updateActiveSelectionHandle(draggingHandle == DraggingHandle.START, event.x, event.y)
                    }
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (draggingHandle != DraggingHandle.NONE) {
                    val wasStart = draggingHandle == DraggingHandle.START
                    draggingHandle = DraggingHandle.NONE
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        updateActiveSelectionHandle(wasStart, event.x, event.y)
                    }
                } else if (
                    pendingSelectionClearTap &&
                    event.actionMasked == MotionEvent.ACTION_UP &&
                    abs(event.x - downX) < touchSlop &&
                    abs(event.y - downY) < touchSlop
                ) {
                    clearSelection()
                }
                pendingSelectionClearTap = false
            }
        }
        return true
    }

    private fun updateActiveSelectionHandle(isStart: Boolean, touchX: Float, touchY: Float) {
        // Поднимаем целевую точку чуть выше пальца, чтобы палец не перекрывал строку текста
        val adjustedY = (touchY - handleRadiusPx * 1.4f).coerceIn(0f, height.toFloat())
        val adjustedX = touchX.coerceIn(0f, width.toFloat())
        currentView.updateSelectionHandle(isStart, adjustedX, adjustedY) { updated ->
            if (updated != null && activeSelection != null) {
                activeSelection = updated
                onSelectionChanged?.invoke(updated)
                invalidate()
            }
        }
    }

    private fun dispatchStandardTap(x: Float, y: Float) {
        val w = width.toFloat()
        val h = height.toFloat()
        when {
            x > w * 0.7f -> nextPage()
            x < w * 0.3f -> prevPage()
            y >= h * 0.5f -> onBottomCenterTap?.invoke()
        }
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
            val recycled = prevView
            prevView = currentView
            currentView = nextView
            nextView = recycled
            currentChapterIndex++
        } else {
            val recycled = nextView
            nextView = currentView
            currentView = prevView
            prevView = recycled
            currentChapterIndex--
        }

        syncSlotRolesAndVisibility()
        currentView.bringToFront()

        onPositionChanged?.invoke(currentChapterIndex, currentView.currentPage, currentView.totalPages)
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

    private fun applyThemeColors(tokens: ThemeTokens) {
        val readerBg = ReaderCssCodec.parseParams(tokens.readerCss).backgroundHex
        val resolvedBg = ReaderCssCodec.parseHexColor(readerBg) ?: tokens.background
        setBackgroundColor((resolvedBg or 0xFF000000L).toInt())

        val accentRgb = (tokens.accent and 0x00FFFFFFL).toInt()
        selectionFillPaint.color = (0x4A shl 24) or accentRgb
        selectionHandlePaint.color = (0xFF shl 24) or accentRgb
        selectionLinePaint.color = (0xFF shl 24) or accentRgb
    }

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    fun destroyViews() {
        removeCallbacks(longPressRunnable)
        chapterAnimator?.cancel()
        recycleVelocityTracker()
        prevView.destroy()
        currentView.destroy()
        nextView.destroy()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(longPressRunnable)
        chapterAnimator?.cancel()
        isAdjustingBrightness = false
        recycleVelocityTracker()
        super.onDetachedFromWindow()
    }
}
