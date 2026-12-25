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
        assertTrue(tokens.readerCss.contains("--reader-bg"))
        assertTrue(tokens.readerCss.contains("--reader-hyphens"))

        val parsed = ReaderCssCodec.parseParams(tokens.readerCss)
        assertEquals("#121212", parsed.backgroundHex)
        assertTrue(parsed.hyphenation)
        assertEquals("justify", parsed.textAlign)
    }
}
