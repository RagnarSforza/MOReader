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
