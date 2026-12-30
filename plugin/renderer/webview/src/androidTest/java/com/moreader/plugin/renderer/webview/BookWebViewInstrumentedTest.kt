package com.moreader.plugin.renderer.webview

import android.net.Uri
import android.webkit.WebResourceRequest
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moreader.core.BookChapter
import com.moreader.core.BookDocument
import com.moreader.core.BookResource
import com.moreader.core.ReaderCssCodec
import com.moreader.core.ReaderCssParams
import com.moreader.core.ThemeTokens
import com.moreader.core.UiThemeTokens
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class BookWebViewInstrumentedTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private fun sampleTheme(): ThemeTokens {
        val css = ReaderCssCodec.buildCss(
            ReaderCssParams(
                backgroundHex = "#181818",
                textHex = "#EAEAEA",
                fontSizePx = 24,
                lineHeight = 1.7f,
                hyphenation = true
            )
        )
        return ThemeTokens(
            id = "test-dark",
            name = "Test Dark",
            isDark = true,
            ui = UiThemeTokens(
                background = 0xFF181818L,
                surface = 0xFF222222L,
                textPrimary = 0xFFEAEAEAL,
                textSecondary = 0xFFA0A0A0L,
                buttonBackground = 0xFFBB86FCL,
                buttonText = 0xFF121212L,
                link = 0xFFC4B5FDL
            ),
            readerCss = css
        )
    }

    private fun sampleDoc(): BookDocument = BookDocument(
        title = "WebView Test Book",
        rawAuthors = listOf("Tester"),
        language = "uk",
        chapters = listOf(
            BookChapter(id = "ch1.xhtml", title = "Chapter 1", htmlBody = "<p>First chapter content</p>"),
            BookChapter(id = "ch2.xhtml", title = "Chapter 2", htmlBody = "<p>Second chapter content</p>")
        ),
        resources = mapOf(
            "images/sample.bin" to BookResource("application/octet-stream", byteArrayOf(1, 2, 3, 4))
        )
    )

    private fun fakeRequest(url: String): WebResourceRequest = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(url)
        override fun isForMainFrame(): Boolean = false
        override fun isRedirect(): Boolean = false
        override fun hasGesture(): Boolean = false
        override fun getMethod(): String = "GET"
        override fun getRequestHeaders(): MutableMap<String, String> = mutableMapOf()
    }

    @Test
    fun openBookInjectsThemeCssLangPaginationAndServesInMemoryResources() {
        val webViewRef = AtomicReference<BookWebView>()
        val doc = sampleDoc()
        val theme = sampleTheme()

        instrumentation.runOnMainSync {
            val view = BookWebView(context)
            view.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(1920, android.view.View.MeasureSpec.EXACTLY)
            )
            view.layout(0, 0, 1080, 1920)
            view.openBook(doc, theme)
            webViewRef.set(view)
        }

        val view = webViewRef.get()
        assertNotNull(view)

        // Wait for chapter 1 DOM + JS injection to finish
        val jsResult = evalUntil(view, "(function(){ return document.documentElement.lang + '|' + (!!window.__moreader) + '|' + getComputedStyle(document.documentElement).getPropertyValue('--reader-font-size').trim() + '|' + document.body.innerText; })()") {
            it.contains("First chapter content")
        }
        assertTrue("Expected lang=uk, pagination controller, and 24px font in: $jsResult", jsResult.contains("uk|true|24px|"))

        // Verify in-memory resource interception (200 OK for existing, 404 for missing)
        val okRef = AtomicReference<ByteArray?>()
        val missingCodeRef = AtomicReference<Int>()
        instrumentation.runOnMainSync {
            val okResp = view.webViewClient.shouldInterceptRequest(view, fakeRequest("https://book.local/images/sample.bin"))
            okRef.set(okResp?.data?.readBytes())
            val missingResp = view.webViewClient.shouldInterceptRequest(view, fakeRequest("https://book.local/images/missing.png"))
            missingCodeRef.set(missingResp?.statusCode)
        }
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), okRef.get())
        assertEquals(404, missingCodeRef.get())

        // Switch to chapter 2 and verify content updates and position callback fires
        val reportedChapter = AtomicReference(-1)
        instrumentation.runOnMainSync {
            view.onPositionChanged = { ch, _, _ -> reportedChapter.set(ch) }
            view.loadChapter(1)
        }
        val ch2Result = evalUntil(view, "document.body.innerText") {
            it.contains("Second chapter content")
        }
        assertTrue(ch2Result.contains("Second chapter content"))

        // Wait briefly for onPageFinished -> syncPageState -> onPositionChanged
        val deadline = System.currentTimeMillis() + 3_000L
        while (reportedChapter.get() != 1 && System.currentTimeMillis() < deadline) {
            Thread.sleep(50)
        }
        assertEquals(1, reportedChapter.get())

        instrumentation.runOnMainSync {
            view.destroy()
        }
    }

    @Test
    fun leftEdgeVerticalSwipeAdjustsBrightnessOnlyWhenEnabled() {
        val webViewRef = AtomicReference<BookWebView>()
        val deltas = mutableListOf<Float>()
        var dragStarts = 0
        var dragEnds = 0

        instrumentation.runOnMainSync {
            val view = BookWebView(context)
            view.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(1920, android.view.View.MeasureSpec.EXACTLY)
            )
            view.layout(0, 0, 1080, 1920)
            view.openBook(sampleDoc(), sampleTheme())
            webViewRef.set(view)
        }

        val view = webViewRef.get()
        // Wait for chapter loading to finish so touch events are active
        evalUntil(view, "document.body.innerText") { it.contains("First chapter content") }

        fun dispatchVerticalSwipe(x: Float, startY: Float, endY: Float) {
            instrumentation.runOnMainSync {
                val now = android.os.SystemClock.uptimeMillis()
                val midY = (startY + endY) / 2f
                view.onTouchEvent(android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_DOWN, x, startY, 0))
                view.onTouchEvent(android.view.MotionEvent.obtain(now, now + 30, android.view.MotionEvent.ACTION_MOVE, x, midY, 0))
                view.onTouchEvent(android.view.MotionEvent.obtain(now, now + 60, android.view.MotionEvent.ACTION_MOVE, x, endY, 0))
                view.onTouchEvent(android.view.MotionEvent.obtain(now, now + 90, android.view.MotionEvent.ACTION_UP, x, endY, 0))
            }
        }

        instrumentation.runOnMainSync {
            view.brightnessSwipeEnabled = true
            view.onBrightnessDragStart = { dragStarts++ }
            view.onBrightnessDelta = { deltas.add(it) }
            view.onBrightnessDragEnd = { dragEnds++ }
        }

        // Swipe UP along left edge -> positive brightness delta
        dispatchVerticalSwipe(x = 40f, startY = 1200f, endY = 600f)
        assertEquals(1, dragStarts)
        assertEquals(1, dragEnds)
        assertTrue("Expected positive total delta on swipe up, got $deltas", deltas.sum() > 0.1f)

        // Swipe DOWN along left edge -> negative brightness delta
        deltas.clear()
        dispatchVerticalSwipe(x = 40f, startY = 600f, endY = 1200f)
        assertEquals(2, dragStarts)
        assertEquals(2, dragEnds)
        assertTrue("Expected negative total delta on swipe down, got $deltas", deltas.sum() < -0.1f)

        // Vertical swipe in the center of the screen -> must NOT adjust brightness
        deltas.clear()
        dispatchVerticalSwipe(x = 540f, startY = 1200f, endY = 600f)
        assertEquals(2, dragStarts)
        assertTrue("Expected no brightness changes in center, got $deltas", deltas.isEmpty())

        // Disabled setting -> left-edge swipe must NOT adjust brightness
        instrumentation.runOnMainSync { view.brightnessSwipeEnabled = false }
        dispatchVerticalSwipe(x = 40f, startY = 1200f, endY = 600f)
        assertEquals(2, dragStarts)
        assertTrue("Expected no brightness changes when disabled, got $deltas", deltas.isEmpty())

        instrumentation.runOnMainSync {
            view.destroy()
        }
    }

    @Test
    fun openBookBeforeLayoutLoadsChapterOnceSized() {
        val webViewRef = AtomicReference<BookWebView>()
        val doc = sampleDoc()
        val theme = sampleTheme()

        instrumentation.runOnMainSync {
            val view = BookWebView(context)
            // Mirrors AndroidView(factory = { BookWebView(ctx).apply { openBook(...) } }) before first layout
            view.openBook(doc, theme)
            view.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(1920, android.view.View.MeasureSpec.EXACTLY)
            )
            view.layout(0, 0, 1080, 1920)
            webViewRef.set(view)
        }

        val view = webViewRef.get()
        val text = evalUntil(view, "document.body ? document.body.innerText : ''") {
            it.contains("First chapter content")
        }
        assertTrue("Expected deferred chapter load to render once sized, got: $text", text.contains("First chapter content"))

        instrumentation.runOnMainSync {
            view.destroy()
        }
    }

    @Test
    fun bookReaderViewPreloadsAdjacentChaptersAndRotatesSlotsSeamlessly() {
        val readerRef = AtomicReference<BookReaderView>()
        val reportedChapters = mutableListOf<Int>()
        val doc = sampleDoc()
        val theme = sampleTheme()

        instrumentation.runOnMainSync {
            val reader = BookReaderView(context)
            reader.onPositionChanged = { ch, _, _ -> reportedChapters.add(ch) }
            reader.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(1920, android.view.View.MeasureSpec.EXACTLY)
            )
            reader.layout(0, 0, 1080, 1920)
            reader.openBook(doc, theme)
            readerRef.set(reader)
        }

        val reader = readerRef.get()
        // Wait for chapter 0 to finish loading
        val ch0Text = evalUntil(reader.activeWebViewForTest(), "document.body ? document.body.innerText : ''") {
            it.contains("First chapter content")
        }
        assertTrue(ch0Text.contains("First chapter content"))
        // Give background preload slot a moment to finish loading chapter 1
        Thread.sleep(500)

        // Advance to chapter 1 via nextPage() -> smooth boundary animation rotates preloaded nextView into currentView
        instrumentation.runOnMainSync { reader.nextPage() }
        val deadline = System.currentTimeMillis() + 3_000L
        while (reader.currentChapterForTest() != 1 && System.currentTimeMillis() < deadline) {
            Thread.sleep(50)
        }
        assertEquals(1, reader.currentChapterForTest())

        val ch1Text = evalUntil(reader.activeWebViewForTest(), "document.body ? document.body.innerText : ''") {
            it.contains("Second chapter content")
        }
        assertTrue(ch1Text.contains("Second chapter content"))

        // Go back to chapter 0 via prevPage() -> rotates preloaded prevView back into currentView
        instrumentation.runOnMainSync { reader.prevPage() }
        val backDeadline = System.currentTimeMillis() + 3_000L
        while (reader.currentChapterForTest() != 0 && System.currentTimeMillis() < backDeadline) {
            Thread.sleep(50)
        }
        assertEquals(0, reader.currentChapterForTest())
        assertTrue("Expected chapter 1 and back to 0 in $reportedChapters", reportedChapters.contains(1))

        instrumentation.runOnMainSync {
            reader.destroyViews()
        }
    }

    @Test
    fun wordSnapSelectionAndBookmarkHighlightsWorkInWebView() {
        val webViewRef = AtomicReference<BookWebView>()
        val doc = sampleDoc()
        val theme = sampleTheme()

        instrumentation.runOnMainSync {
            val view = BookWebView(context)
            view.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(1920, android.view.View.MeasureSpec.EXACTLY)
            )
            view.layout(0, 0, 1080, 1920)
            view.openBook(doc, theme)
            webViewRef.set(view)
        }

        val view = webViewRef.get()
        evalUntil(view, "document.body ? document.body.innerText : ''") {
            it.contains("First chapter content")
        }

        // Find visual coordinates of the heading/paragraph text inside the WebView
        val rectJson = evalUntil(
            view,
            "(function(){ var p = document.querySelector('p'); if(!p) return ''; var r = p.getBoundingClientRect(); return r.left + ',' + r.top + ',' + r.width + ',' + r.height; })()"
        ) { it.contains(",") }
        val coords = rectJson.trim('"').split(',').map { it.toFloat() }
        val density = context.resources.displayMetrics.density
        val tapX = (coords[0] + 18f) * density
        val tapY = (coords[1] + coords[3] / 2f) * density

        val selLatch = CountDownLatch(1)
        val selRef = AtomicReference<ReaderTextSelection?>()
        instrumentation.runOnMainSync {
            view.selectWordAt(tapX, tapY) { sel ->
                selRef.set(sel)
                selLatch.countDown()
            }
        }
        assertTrue("Timed out waiting for selectWordAt", selLatch.await(3, TimeUnit.SECONDS))
        val selection = selRef.get()
        assertTrue("Expected snapped word selection, got $selection", selection != null && selection.text.isNotBlank())
        assertTrue("Expected startOffset < endOffset", selection!!.startOffset < selection.endOffset)

        // Apply bookmark highlight for that range and verify DOM span + hitTestBookmark
        instrumentation.runOnMainSync {
            view.applyBookmarkHighlights(
                listOf(ChapterBookmarkRange("bm-test-1", selection.startOffset, selection.endOffset))
            )
        }
        val markCount = evalUntil(view, "String(document.querySelectorAll('.moreader-bookmark').length)") {
            it.trim('"').toIntOrNull()?.let { n -> n >= 1 } == true
        }
        assertTrue("Expected bookmark span in DOM, got $markCount", markCount.trim('"').toInt() >= 1)

        val hitLatch = CountDownLatch(1)
        val hitRef = AtomicReference<BookmarkTapInfo?>()
        instrumentation.runOnMainSync {
            view.hitTestBookmark(selection.anchorCenterX, (selection.anchorTopY + selection.anchorBottomY) / 2f) { hit ->
                hitRef.set(hit)
                hitLatch.countDown()
            }
        }
        assertTrue("Timed out waiting for hitTestBookmark", hitLatch.await(3, TimeUnit.SECONDS))
        assertEquals("bm-test-1", hitRef.get()?.bookmarkId)

        instrumentation.runOnMainSync {
            view.destroy()
        }
    }

    @Test
    fun wordSnapDoesNotCrossAdjacentBlockElementsWithoutWhitespace() {
        val webViewRef = AtomicReference<BookWebView>()
        val tightHtmlDoc = BookDocument(
            title = "Tight Blocks",
            rawAuthors = emptyList(),
            language = "en",
            chapters = listOf(
                BookChapter(
                    id = "ch1",
                    title = "Intro",
                    htmlBody = "<html><body><p>Genres: Fantasy, Survival</p><h2>Description</h2><p id=\"desc\">Drew took a shady deal.</p></body></html>"
                )
            )
        )

        instrumentation.runOnMainSync {
            val view = BookWebView(context)
            view.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(1920, android.view.View.MeasureSpec.EXACTLY)
            )
            view.layout(0, 0, 1080, 1920)
            view.openBook(tightHtmlDoc, sampleTheme())
            webViewRef.set(view)
        }

        val view = webViewRef.get()
        evalUntil(view, "document.body ? document.body.innerText : ''") {
            it.contains("Drew took a shady deal")
        }

        val rectJson = evalUntil(
            view,
            "(function(){ var p = document.getElementById('desc'); if(!p) return ''; var r = document.createRange(); r.setStart(p.firstChild, 0); r.setEnd(p.firstChild, 4); var b = r.getBoundingClientRect(); return b.left + ',' + b.top + ',' + b.width + ',' + b.height; })()"
        ) { it.contains(",") }
        val coords = rectJson.trim('"').split(',').map { it.toFloat() }
        val density = context.resources.displayMetrics.density
        val tapX = (coords[0] + coords[2] / 2f) * density
        val tapY = (coords[1] + coords[3] / 2f) * density

        val latch = CountDownLatch(1)
        val selRef = AtomicReference<ReaderTextSelection?>()
        instrumentation.runOnMainSync {
            view.selectWordAt(tapX, tapY) { sel ->
                selRef.set(sel)
                latch.countDown()
            }
        }
        assertTrue("Timed out waiting for selectWordAt on Drew", latch.await(3, TimeUnit.SECONDS))
        val sel = selRef.get()
        assertEquals("Drew", sel?.text)

        // Verify live CSS dimming updates --reader-brightness and --reader-dim on documentElement
        instrumentation.runOnMainSync {
            view.setCssBrightness(0.25f)
        }
        val cssDimVal = evalUntil(
            view,
            "getComputedStyle(document.documentElement).getPropertyValue('--reader-dim').trim()"
        ) { it.contains("0.750") }
        assertTrue("Expected --reader-dim=0.750, got $cssDimVal", cssDimVal.contains("0.750"))

        instrumentation.runOnMainSync {
            view.destroy()
        }
    }

    @Test
    fun diagonalAndDirectionReversalSwipesTurnPagesReliably() {
        val readerRef = AtomicReference<BookReaderView>()
        val longParagraphs = (1..80).joinToString("\n") { i ->
            "<p>Paragraph $i with enough words to span multiple pages reliably in the test viewport for swipe verification.</p>"
        }
        val multiPageDoc = BookDocument(
            title = "Swipe Test Book",
            rawAuthors = listOf("Tester"),
            language = "en",
            chapters = listOf(
                BookChapter("ch1", "Chapter 1", "<html><body>$longParagraphs</body></html>")
            )
        )

        instrumentation.runOnMainSync {
            val reader = BookReaderView(context)
            reader.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(1920, android.view.View.MeasureSpec.EXACTLY)
            )
            reader.layout(0, 0, 1080, 1920)
            reader.openBook(multiPageDoc, sampleTheme())
            readerRef.set(reader)
        }

        val reader = readerRef.get()
        evalUntil(reader.activeWebViewForTest(), "window.__moreader ? window.__moreader.relayout() : ''") {
            val parts = it.trim('"').split(':')
            parts.size == 2 && (parts[1].toIntOrNull() ?: 0) >= 3
        }
        // Default initial CSS dim on a newly created BookReaderView must be 0.000 (100% brightness), never 0.990
        val initialDim = evalUntil(
            reader.activeWebViewForTest(),
            "getComputedStyle(document.documentElement).getPropertyValue('--reader-dim').trim()"
        ) { it.contains("0.000") }
        assertTrue("Expected initial --reader-dim=0.000, got $initialDim", initialDim.contains("0.000"))

        // 1. Diagonal thumb swipe (~55 degrees from horizontal: dx=-220, dy=-300) must turn to page 1
        instrumentation.runOnMainSync {
            val t0 = android.os.SystemClock.uptimeMillis()
            val down = android.view.MotionEvent.obtain(t0, t0, android.view.MotionEvent.ACTION_DOWN, 760f, 1300f, 0)
            val m1 = android.view.MotionEvent.obtain(t0, t0 + 30, android.view.MotionEvent.ACTION_MOVE, 690f, 1200f, 0)
            val m2 = android.view.MotionEvent.obtain(t0, t0 + 60, android.view.MotionEvent.ACTION_MOVE, 610f, 1100f, 0)
            val m3 = android.view.MotionEvent.obtain(t0, t0 + 90, android.view.MotionEvent.ACTION_MOVE, 540f, 1000f, 0)
            val up = android.view.MotionEvent.obtain(t0, t0 + 110, android.view.MotionEvent.ACTION_UP, 540f, 1000f, 0)
            reader.onTouchEvent(down)
            reader.onTouchEvent(m1)
            reader.onTouchEvent(m2)
            reader.onTouchEvent(m3)
            reader.onTouchEvent(up)
            down.recycle(); m1.recycle(); m2.recycle(); m3.recycle(); up.recycle()
        }
        assertEquals(1, reader.activeWebViewForTest().currentPage)

        // 2. Slight initial wiggle right (+35px), then swipe left (-260px) must NOT stick at 0 and must advance to page 2
        instrumentation.runOnMainSync {
            val t0 = android.os.SystemClock.uptimeMillis()
            val down = android.view.MotionEvent.obtain(t0, t0, android.view.MotionEvent.ACTION_DOWN, 700f, 1000f, 0)
            val m1 = android.view.MotionEvent.obtain(t0, t0 + 20, android.view.MotionEvent.ACTION_MOVE, 735f, 1000f, 0)
            val m2 = android.view.MotionEvent.obtain(t0, t0 + 50, android.view.MotionEvent.ACTION_MOVE, 600f, 1010f, 0)
            val m3 = android.view.MotionEvent.obtain(t0, t0 + 80, android.view.MotionEvent.ACTION_MOVE, 440f, 1015f, 0)
            val up = android.view.MotionEvent.obtain(t0, t0 + 100, android.view.MotionEvent.ACTION_UP, 440f, 1015f, 0)
            reader.onTouchEvent(down)
            reader.onTouchEvent(m1)
            reader.onTouchEvent(m2)
            reader.onTouchEvent(m3)
            reader.onTouchEvent(up)
            down.recycle(); m1.recycle(); m2.recycle(); m3.recycle(); up.recycle()
        }
        assertEquals(2, reader.activeWebViewForTest().currentPage)

        instrumentation.runOnMainSync {
            reader.destroyViews()
        }
    }

    private fun evalUntil(view: BookWebView, script: String, predicate: (String) -> Boolean): String {
        val deadline = System.currentTimeMillis() + 8_000L
        var last = ""
        while (System.currentTimeMillis() < deadline) {
            val latch = CountDownLatch(1)
            val holder = AtomicReference("")
            instrumentation.runOnMainSync {
                view.evaluateJavascript(script) { value ->
                    holder.set(value ?: "")
                    latch.countDown()
                }
            }
            latch.await(2, TimeUnit.SECONDS)
            last = holder.get()
            if (predicate(last)) return last
            Thread.sleep(150)
        }
        return last
    }
}
