package com.moreader

import android.content.Context
import com.moreader.core.ReaderErrorCode
import com.moreader.core.ReaderException
import org.xml.sax.SAXException
import java.net.ConnectException
import java.net.MalformedURLException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

object ErrorLocalizer {

    fun format(context: Context, error: Throwable): String {
        val cause = (error as? ReaderException) ?: (error.cause as? ReaderException)
        if (cause != null) {
            return formatCode(context, cause.code, cause.args)
        }

        if (isCleartextBlocked(error)) {
            return context.getString(R.string.err_insecure_http)
        }

        return when (error) {
            is SocketTimeoutException -> context.getString(R.string.err_timeout)
            is UnknownHostException, is ConnectException -> context.getString(R.string.err_no_connection)
            is SSLException -> context.getString(R.string.err_ssl)
            is MalformedURLException, is IllegalArgumentException ->
                error.message?.ifBlank { null } ?: context.getString(R.string.err_invalid_url)
            is SAXException -> context.getString(R.string.err_invalid_xml)
            else -> error.message?.ifBlank { null } ?: context.getString(R.string.err_unknown)
        }
    }

    private fun isCleartextBlocked(error: Throwable): Boolean {
        var current: Throwable? = error
        repeat(5) {
            val msg = current?.message
            if (msg != null && msg.contains("cleartext", ignoreCase = true)) {
                return true
            }
            current = current?.cause ?: return false
        }
        return false
    }

    private fun formatCode(context: Context, code: ReaderErrorCode, args: List<String>): String =
        when (code) {
            ReaderErrorCode.HTTP_ERROR -> {
                val httpCode = args.firstOrNull().orEmpty()
                val numeric = httpCode.toIntOrNull()
                if (numeric != null && numeric in 500..599) {
                    context.getString(R.string.err_http_server, httpCode)
                } else {
                    context.getString(R.string.err_http, httpCode)
                }
            }
            ReaderErrorCode.EMPTY_RESPONSE -> context.getString(R.string.err_empty_response)
            ReaderErrorCode.INVALID_XML -> context.getString(R.string.err_invalid_xml)
            ReaderErrorCode.NOT_OPDS_FEED -> context.getString(R.string.err_not_opds_feed, args.firstOrNull().orEmpty())
            ReaderErrorCode.TOO_MANY_REDIRECTS -> context.getString(R.string.err_too_many_redirects)
            ReaderErrorCode.NO_DOWNLOAD_LINK -> context.getString(R.string.err_no_download_link)
            ReaderErrorCode.EMPTY_FILE -> context.getString(R.string.err_empty_file)
            ReaderErrorCode.EPUB_OPEN_FAILED -> context.getString(R.string.err_epub_open_failed)
            ReaderErrorCode.EPUB_PARSE_FAILED -> context.getString(R.string.err_epub_parse_failed)
            ReaderErrorCode.FB2_EMPTY_ARCHIVE -> context.getString(R.string.err_fb2_empty_archive)
            ReaderErrorCode.TRANSLATOR_UNAVAILABLE -> context.getString(R.string.err_translator_unavailable)
            ReaderErrorCode.TRANSLATION_FAILED -> context.getString(R.string.err_translation_failed)
            ReaderErrorCode.TOR_PROXY_UNAVAILABLE -> context.getString(R.string.err_tor_proxy_unavailable, args.firstOrNull().orEmpty())
        }
}
