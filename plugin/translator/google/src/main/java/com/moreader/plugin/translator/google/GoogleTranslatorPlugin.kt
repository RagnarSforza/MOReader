package com.moreader.plugin.translator.google

import com.moreader.core.PluginContext
import com.moreader.core.ReaderErrorCode
import com.moreader.core.ReaderException
import com.moreader.core.ReaderPlugin
import com.moreader.core.TranslationResult
import com.moreader.core.TranslatorLanguage
import com.moreader.core.TranslatorPlugin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder

class GoogleTranslatorPlugin(
    private val baseUrl: String = DEFAULT_ENDPOINT,
    private val timeoutMs: Int = 15_000
) : ReaderPlugin, TranslatorPlugin {

    override val id: String = PLUGIN_ID
    override val name: String = "Google Translate"
    override val version: String = "1.0.0"

    override val engineId: String = ENGINE_ID
    override val engineName: String = "Google Translate"
    override val supportsAutoDetect: Boolean = true
    override val supportedLanguages: List<TranslatorLanguage> = SUPPORTED_LANGUAGES

    override fun onLoad(context: PluginContext) {
        context.registerTranslator(this)
    }

    override suspend fun translate(
        text: String,
        sourceLang: String,
        targetLang: String
    ): TranslationResult = withContext(Dispatchers.IO) {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) {
            throw ReaderException(ReaderErrorCode.TRANSLATION_FAILED)
        }
        val sl = sourceLang.trim().ifBlank { "auto" }
        val tl = targetLang.trim().ifBlank { "ru" }

        val encodedQ = URLEncoder.encode(cleanText, "UTF-8")
        val encodedSl = URLEncoder.encode(sl, "UTF-8")
        val encodedTl = URLEncoder.encode(tl, "UTF-8")
        val separator = if (baseUrl.contains('?')) '&' else '?'
        val urlStr = "${baseUrl}${separator}client=gtx&sl=$encodedSl&tl=$encodedTl&dt=t&q=$encodedQ"

        val conn = (URI(urlStr).toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) MOReader/1.0")
            setRequestProperty("Accept", "application/json, text/plain, */*")
        }

        val body = try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw ReaderException(ReaderErrorCode.HTTP_ERROR, listOf(code.toString()))
            }
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }

        val parsed = parseGoogleTranslateJson(body)
            ?: throw ReaderException(ReaderErrorCode.TRANSLATION_FAILED)

        TranslationResult(
            originalText = cleanText,
            translatedText = parsed.first,
            detectedSourceLang = parsed.second,
            sourceLang = sl,
            targetLang = tl,
            engineName = engineName
        )
    }

    companion object {
        const val PLUGIN_ID = "plugin.translator.google"
        const val ENGINE_ID = "google"
        const val DEFAULT_ENDPOINT = "https://translate.googleapis.com/translate_a/single"

        val SUPPORTED_LANGUAGES: List<TranslatorLanguage> = listOf(
            TranslatorLanguage("af", "Afrikaans"),
            TranslatorLanguage("sq", "Albanian"),
            TranslatorLanguage("am", "Amharic"),
            TranslatorLanguage("ar", "Arabic"),
            TranslatorLanguage("hy", "Armenian"),
            TranslatorLanguage("az", "Azerbaijani"),
            TranslatorLanguage("eu", "Basque"),
            TranslatorLanguage("be", "Belarusian"),
            TranslatorLanguage("bn", "Bengali"),
            TranslatorLanguage("bs", "Bosnian"),
            TranslatorLanguage("bg", "Bulgarian"),
            TranslatorLanguage("ca", "Catalan"),
            TranslatorLanguage("ceb", "Cebuano"),
            TranslatorLanguage("zh-CN", "Chinese (Simplified)"),
            TranslatorLanguage("zh-TW", "Chinese (Traditional)"),
            TranslatorLanguage("co", "Corsican"),
            TranslatorLanguage("hr", "Croatian"),
            TranslatorLanguage("cs", "Czech"),
            TranslatorLanguage("da", "Danish"),
            TranslatorLanguage("nl", "Dutch"),
            TranslatorLanguage("en", "English"),
            TranslatorLanguage("eo", "Esperanto"),
            TranslatorLanguage("et", "Estonian"),
            TranslatorLanguage("fi", "Finnish"),
            TranslatorLanguage("fr", "French"),
            TranslatorLanguage("fy", "Frisian"),
            TranslatorLanguage("gl", "Galician"),
            TranslatorLanguage("ka", "Georgian"),
            TranslatorLanguage("de", "German"),
            TranslatorLanguage("el", "Greek"),
            TranslatorLanguage("gu", "Gujarati"),
            TranslatorLanguage("ht", "Haitian Creole"),
            TranslatorLanguage("ha", "Hausa"),
            TranslatorLanguage("haw", "Hawaiian"),
            TranslatorLanguage("he", "Hebrew"),
            TranslatorLanguage("hi", "Hindi"),
            TranslatorLanguage("hmn", "Hmong"),
            TranslatorLanguage("hu", "Hungarian"),
            TranslatorLanguage("is", "Icelandic"),
            TranslatorLanguage("ig", "Igbo"),
            TranslatorLanguage("id", "Indonesian"),
            TranslatorLanguage("ga", "Irish"),
            TranslatorLanguage("it", "Italian"),
            TranslatorLanguage("ja", "Japanese"),
            TranslatorLanguage("jv", "Javanese"),
            TranslatorLanguage("kn", "Kannada"),
            TranslatorLanguage("kk", "Kazakh"),
            TranslatorLanguage("km", "Khmer"),
            TranslatorLanguage("rw", "Kinyarwanda"),
            TranslatorLanguage("ko", "Korean"),
            TranslatorLanguage("ku", "Kurdish"),
            TranslatorLanguage("ky", "Kyrgyz"),
            TranslatorLanguage("lo", "Lao"),
            TranslatorLanguage("la", "Latin"),
            TranslatorLanguage("lv", "Latvian"),
            TranslatorLanguage("lt", "Lithuanian"),
            TranslatorLanguage("lb", "Luxembourgish"),
            TranslatorLanguage("mk", "Macedonian"),
            TranslatorLanguage("mg", "Malagasy"),
            TranslatorLanguage("ms", "Malay"),
            TranslatorLanguage("ml", "Malayalam"),
            TranslatorLanguage("mt", "Maltese"),
            TranslatorLanguage("mi", "Maori"),
            TranslatorLanguage("mr", "Marathi"),
            TranslatorLanguage("mn", "Mongolian"),
            TranslatorLanguage("my", "Myanmar (Burmese)"),
            TranslatorLanguage("ne", "Nepali"),
            TranslatorLanguage("no", "Norwegian"),
            TranslatorLanguage("ny", "Nyanja (Chichewa)"),
            TranslatorLanguage("or", "Odia (Oriya)"),
            TranslatorLanguage("ps", "Pashto"),
            TranslatorLanguage("fa", "Persian"),
            TranslatorLanguage("pl", "Polish"),
            TranslatorLanguage("pt", "Portuguese"),
            TranslatorLanguage("pa", "Punjabi"),
            TranslatorLanguage("ro", "Romanian"),
            TranslatorLanguage("ru", "Russian"),
            TranslatorLanguage("sm", "Samoan"),
            TranslatorLanguage("gd", "Scots Gaelic"),
            TranslatorLanguage("sr", "Serbian"),
            TranslatorLanguage("st", "Sesotho"),
            TranslatorLanguage("sn", "Shona"),
            TranslatorLanguage("sd", "Sindhi"),
            TranslatorLanguage("si", "Sinhala"),
            TranslatorLanguage("sk", "Slovak"),
            TranslatorLanguage("sl", "Slovenian"),
            TranslatorLanguage("so", "Somali"),
            TranslatorLanguage("es", "Spanish"),
            TranslatorLanguage("su", "Sundanese"),
            TranslatorLanguage("sw", "Swahili"),
            TranslatorLanguage("sv", "Swedish"),
            TranslatorLanguage("tl", "Tagalog (Filipino)"),
            TranslatorLanguage("tg", "Tajik"),
            TranslatorLanguage("ta", "Tamil"),
            TranslatorLanguage("tt", "Tatar"),
            TranslatorLanguage("te", "Telugu"),
            TranslatorLanguage("th", "Thai"),
            TranslatorLanguage("tr", "Turkish"),
            TranslatorLanguage("tk", "Turkmen"),
            TranslatorLanguage("uk", "Ukrainian"),
            TranslatorLanguage("ur", "Urdu"),
            TranslatorLanguage("ug", "Uyghur"),
            TranslatorLanguage("uz", "Uzbek"),
            TranslatorLanguage("vi", "Vietnamese"),
            TranslatorLanguage("cy", "Welsh"),
            TranslatorLanguage("xh", "Xhosa"),
            TranslatorLanguage("yi", "Yiddish"),
            TranslatorLanguage("yo", "Yoruba"),
            TranslatorLanguage("zu", "Zulu")
        )

        /**
         * Разбирает массив ответа Google Translate:
         * `[[["Переведённый фрагмент","Оригинал",null,null,10], ...], null, "en", ...]`
         */
        internal fun parseGoogleTranslateJson(json: String): Pair<String, String?>? {
            val parser = SimpleJsonParser(json)
            val root = parser.parseValue() as? List<*> ?: return null
            val sentences = root.getOrNull(0) as? List<*> ?: return null

            val sb = StringBuilder()
            for (item in sentences) {
                val pair = item as? List<*> ?: continue
                val chunk = pair.getOrNull(0) as? String ?: continue
                sb.append(chunk)
            }
            val translated = sb.toString().trim()
            if (translated.isEmpty()) return null
            val detected = (root.getOrNull(2) as? String)?.trim()?.ifBlank { null }
            return translated to detected
        }
    }
}

/**
 * Компактный pure-JVM парсер JSON (без зависимости от org.json / Android SDK).
 */
private class SimpleJsonParser(private val src: String) {
    private var pos = 0

    fun parseValue(): Any? {
        skipWs()
        if (pos >= src.length) return null
        return when (src[pos]) {
            '[' -> parseArray()
            '{' -> parseObject()
            '"' -> parseString()
            't' -> if (src.startsWith("true", pos)) { pos += 4; true } else null
            'f' -> if (src.startsWith("false", pos)) { pos += 5; false } else null
            'n' -> if (src.startsWith("null", pos)) { pos += 4; null } else null
            else -> parseNumber()
        }
    }

    private fun parseArray(): List<Any?> {
        pos++ // '['
        val list = mutableListOf<Any?>()
        skipWs()
        if (pos < src.length && src[pos] == ']') {
            pos++
            return list
        }
        while (pos < src.length) {
            list.add(parseValue())
            skipWs()
            if (pos < src.length && src[pos] == ',') {
                pos++
            } else if (pos < src.length && src[pos] == ']') {
                pos++
                break
            } else {
                break
            }
        }
        return list
    }

    private fun parseObject(): Map<String, Any?> {
        pos++ // '{'
        val map = linkedMapOf<String, Any?>()
        skipWs()
        if (pos < src.length && src[pos] == '}') {
            pos++
            return map
        }
        while (pos < src.length) {
            skipWs()
            val key = if (pos < src.length && src[pos] == '"') parseString() else break
            skipWs()
            if (pos < src.length && src[pos] == ':') pos++ else break
            val value = parseValue()
            map[key] = value
            skipWs()
            if (pos < src.length && src[pos] == ',') {
                pos++
            } else if (pos < src.length && src[pos] == '}') {
                pos++
                break
            } else {
                break
            }
        }
        return map
    }

    private fun parseString(): String {
        pos++ // '"'
        val sb = StringBuilder()
        while (pos < src.length) {
            val ch = src[pos++]
            when (ch) {
                '"' -> return sb.toString()
                '\\' -> {
                    if (pos >= src.length) break
                    when (val esc = src[pos++]) {
                        '"', '\\', '/' -> sb.append(esc)
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 <= src.length) {
                                val hex = src.substring(pos, pos + 4)
                                hex.toIntOrNull(16)?.let { sb.append(it.toChar()) }
                                pos += 4
                            }
                        }
                        else -> sb.append(esc)
                    }
                }
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun parseNumber(): Number? {
        val start = pos
        if (pos < src.length && src[pos] == '-') pos++
        while (pos < src.length && (src[pos].isDigit() || src[pos] in ".eE+-")) pos++
        val token = src.substring(start, pos)
        return token.toLongOrNull() ?: token.toDoubleOrNull()
    }

    private fun skipWs() {
        while (pos < src.length && src[pos].isWhitespace()) pos++
    }
}
