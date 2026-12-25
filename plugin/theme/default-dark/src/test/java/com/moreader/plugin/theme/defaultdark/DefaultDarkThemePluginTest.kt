package com.moreader.plugin.theme.defaultdark

import com.moreader.core.PluginHost
import com.moreader.core.ReaderCssCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultDarkThemePluginTest {

    @Test
    fun `registers dark theme in PluginHost with valid UI and Reader CSS tokens`() {
        val host = PluginHost()
        val plugin = DefaultDarkThemePlugin()
        host.loadPlugin(plugin)

        val registered = host.getTheme("dark")
        assertNotNull(registered)

        val tokens = registered!!.getTokens()
        assertEquals("dark", tokens.id)
        assertTrue(tokens.isDark)
        assertEquals(0xFF4CAF50L, tokens.ui.buttonBackground)
        assertEquals(0xFF86EFACL, tokens.ui.link)
        assertTrue(tokens.readerCss.contains("--reader-bg"))
        assertTrue(tokens.readerCss.contains("--reader-hyphens"))

        val parsed = ReaderCssCodec.parseParams(tokens.readerCss)
        assertEquals("#121212", parsed.backgroundHex)
        assertEquals("#4CAF50", parsed.buttonBgHex)
        assertEquals("#86EFAC", parsed.linkHex)
        assertEquals("Roboto", parsed.fontFamily)
        assertEquals(15, parsed.fontSizePx)
        assertEquals(1.2f, parsed.lineHeight, 0.01f)
        assertTrue(parsed.hyphenation)
        assertEquals("justify", parsed.textAlign)
    }
}
