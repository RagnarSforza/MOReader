package com.moreader.core

import com.moreader.core.ReaderCssCodec.toHexString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderCssCodecTest {

    @Test
    fun `buildCss and parseParams round-trip all reader typography and layout fields`() {
        val original = ReaderCssParams(
            backgroundHex = "#FAF8F5",
            textHex = "#1E1E1E",
            linkHex = "#3730A3",
            buttonBgHex = "#4F46E5",
            buttonTextHex = "#FFFFFF",
            bookmarkHighlightHex = "#FDE68A",
            fontFamily = "Georgia",
            fontSizePx = 22,
            lineHeight = 1.75f,
            paddingHorizontalPx = 24,
            paddingVerticalPx = 20,
            paragraphMarginPx = 14,
            paragraphIndentEm = 1.6f,
            textAlign = "left",
            hyphenation = false
        )

        val css = ReaderCssCodec.buildCss(original)
        val parsed = ReaderCssCodec.parseParams(css)

        assertEquals("#FAF8F5", parsed.backgroundHex)
        assertEquals("#1E1E1E", parsed.textHex)
        assertEquals("#3730A3", parsed.linkHex)
        assertEquals("#4F46E5", parsed.buttonBgHex)
        assertEquals("#FFFFFF", parsed.buttonTextHex)
        assertEquals("#FDE68A", parsed.bookmarkHighlightHex)
        assertEquals("Georgia", parsed.fontFamily)
        assertEquals(22, parsed.fontSizePx)
        assertEquals(1.75f, parsed.lineHeight, 0.01f)
        assertEquals(24, parsed.paddingHorizontalPx)
        assertEquals(20, parsed.paddingVerticalPx)
        assertEquals(14, parsed.paragraphMarginPx)
        assertEquals(1.6f, parsed.paragraphIndentEm, 0.01f)
        assertEquals("left", parsed.textAlign)
        assertFalse(parsed.hyphenation)
    }

    @Test
    fun `applyParams updates CSS variables without deleting user custom rules`() {
        val base = ReaderCssCodec.buildCss(ReaderCssParams())
        val withCustom = "$base\n\nblockquote { border-left: 3px solid #999; padding-left: 12px; }"

        val updated = ReaderCssCodec.applyParams(
            withCustom,
            ReaderCssParams(
                backgroundHex = "#000000",
                fontSizePx = 26,
                hyphenation = true,
                textAlign = "justify"
            )
        )

        assertTrue(updated.contains("blockquote { border-left: 3px solid #999; padding-left: 12px; }"))
        val parsed = ReaderCssCodec.parseParams(updated)
        assertEquals("#000000", parsed.backgroundHex)
        assertEquals(26, parsed.fontSizePx)
        assertTrue(parsed.hyphenation)
        assertEquals("justify", parsed.textAlign)
    }

    @Test
    fun `applyParams prepends root block when raw CSS has no root block`() {
        val customOnly = "h1 { letter-spacing: 2px; }"
        val merged = ReaderCssCodec.applyParams(customOnly, ReaderCssParams(fontSizePx = 20))

        assertTrue(merged.contains(":root"))
        assertTrue(merged.contains("h1 { letter-spacing: 2px; }"))
        assertEquals(20, ReaderCssCodec.parseParams(merged).fontSizePx)
    }

    @Test
    fun `parseHexColor handles 6-digit, 8-digit, and rejects invalid strings`() {
        assertEquals(0xFF121212L, ReaderCssCodec.parseHexColor("#121212"))
        assertEquals(0xFFABCDEF, ReaderCssCodec.parseHexColor("abcdef"))
        assertEquals(0x80123456L, ReaderCssCodec.parseHexColor("#80123456"))
        assertEquals("#BB86FC", 0xFFBB86FCL.toHexString())
        assertNull(ReaderCssCodec.parseHexColor("#123"))
        assertNull(ReaderCssCodec.parseHexColor("not-a-color"))
    }
}
