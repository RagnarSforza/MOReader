package com.moreader.plugin.translator.google

import com.moreader.core.ReaderErrorCode
import com.moreader.core.ReaderException
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetSocketAddress

class GoogleTranslatorPluginTest {

    @Test
    fun parsesMultiChunkGoogleTranslateJsonWithUnicodeEscapes() {
        val sample = """[[["Привет, мир! ","Hello, world! ",null,null,10],["Как \u0434\u0435\u043b\u0430?","How are you?",null,null,10]],null,"en",null,null,null,1.0]"""
        val parsed = GoogleTranslatorPlugin.parseGoogleTranslateJson(sample)
        assertEquals("Привет, мир! Как дела?", parsed?.first)
        assertEquals("en", parsed?.second)
    }

    @Test
    fun translatesOverHttpAndHandlesServerErrors() = runTest {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var lastQuery = ""
        server.createContext("/ok") { exchange ->
            lastQuery = exchange.requestURI.rawQuery.orEmpty()
            val body = """[[["Здравствуй, читатель","Hello reader",null,null,10]],null,"en"]""".toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/fail") { exchange ->
            exchange.sendResponseHeaders(503, -1)
            exchange.close()
        }
        server.start()
        try {
            val port = server.address.port
            val okPlugin = GoogleTranslatorPlugin(baseUrl = "http://127.0.0.1:$port/ok")
            val result = okPlugin.translate("Hello reader", sourceLang = "auto", targetLang = "ru")
            assertEquals("Здравствуй, читатель", result.translatedText)
            assertEquals("en", result.detectedSourceLang)
            assertEquals("Google Translate", result.engineName)
            assertTrue(lastQuery.contains("sl=auto"))
            assertTrue(lastQuery.contains("tl=ru"))

            val failPlugin = GoogleTranslatorPlugin(baseUrl = "http://127.0.0.1:$port/fail")
            try {
                failPlugin.translate("Hello", sourceLang = "en", targetLang = "ru")
                fail("Expected HTTP_ERROR")
            } catch (e: ReaderException) {
                assertEquals(ReaderErrorCode.HTTP_ERROR, e.code)
                assertEquals(listOf("503"), e.args)
            }
        } finally {
            server.stop(0)
        }
    }
}
