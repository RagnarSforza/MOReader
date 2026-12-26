package com.moreader.plugin.catalog.opds

import com.moreader.core.OpdsProxyType
import com.moreader.core.ReaderErrorCode
import com.moreader.core.ReaderException
import com.moreader.core.TorProxySettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketException
import java.net.URI
import java.util.zip.GZIPInputStream
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Pure-JVM HTTP/HTTPS транспорт для OPDS с поддержкой:
 * - прямого соединения (HttpURLConnection),
 * - HTTP-прокси (например, Orbot `127.0.0.1:8118`),
 * - SOCKS5-прокси с remote DNS (`ATYP = 0x03`, например Orbot `127.0.0.1:9050`) —
 *   `.onion`-адреса резолвятся строго внутри Tor без локальных DNS-запросов.
 */
object OpdsHttpTransport {

    private const val REQUEST_TIMEOUT_MS = 60_000
    private const val MAX_REDIRECTS = 5
    private const val USER_AGENT = "MoReader/1.0"
    private const val ACCEPT_HEADER =
        "application/atom+xml, application/opds+json, application/json;q=0.9, application/xml;q=0.8, */*;q=0.5"

    class Response(
        val finalUrl: String,
        val bytes: ByteArray,
        val contentType: String?
    )

    suspend fun fetch(
        url: String,
        proxy: TorProxySettings? = null,
        timeoutMs: Int = REQUEST_TIMEOUT_MS,
        resolveRedirect: (base: String, location: String) -> String = ::defaultResolveRedirect
    ): Response = withContext(Dispatchers.IO) {
        if (proxy != null) {
            if (!proxy.isValid) {
                throw ReaderException(ReaderErrorCode.TOR_PROXY_UNAVAILABLE, listOf(proxy.displayAddress))
            }
            when (proxy.type) {
                OpdsProxyType.SOCKS5 -> fetchViaSocks5(url, proxy, timeoutMs, resolveRedirect)
                OpdsProxyType.HTTP -> fetchViaHttpUrlConnection(url, proxy, timeoutMs, resolveRedirect)
            }
        } else {
            fetchViaHttpUrlConnection(url, null, timeoutMs, resolveRedirect)
        }
    }

    private suspend fun fetchViaHttpUrlConnection(
        startUrl: String,
        httpProxy: TorProxySettings?,
        timeoutMs: Int,
        resolveRedirect: (String, String) -> String
    ): Response {
        var activeConn: HttpURLConnection? = null
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                try { activeConn?.disconnect() } catch (_: Throwable) {}
            }
        }
        return try {
            var currentUrl = startUrl
            var finalConn: HttpURLConnection? = null
            var redirected = false

            for (attempt in 0..MAX_REDIRECTS) {
                val conn = try {
                    openUrlConnection(currentUrl, httpProxy, timeoutMs)
                } catch (e: IOException) {
                    if (httpProxy != null) {
                        throw ReaderException(
                            ReaderErrorCode.TOR_PROXY_UNAVAILABLE,
                            listOf(httpProxy.displayAddress),
                            cause = e
                        )
                    }
                    throw e
                }
                activeConn = conn
                val code = try {
                    conn.responseCode
                } catch (e: ConnectException) {
                    conn.disconnect()
                    if (httpProxy != null) {
                        throw ReaderException(
                            ReaderErrorCode.TOR_PROXY_UNAVAILABLE,
                            listOf(httpProxy.displayAddress),
                            cause = e
                        )
                    }
                    throw e
                } catch (e: SocketException) {
                    conn.disconnect()
                    if (httpProxy != null) {
                        throw ReaderException(
                            ReaderErrorCode.TOR_PROXY_UNAVAILABLE,
                            listOf(httpProxy.displayAddress),
                            cause = e
                        )
                    }
                    throw e
                }

                if (isRedirectCode(code)) {
                    val location = conn.getHeaderField("Location")
                    drainErrorStream(conn)
                    conn.disconnect()
                    if (location.isNullOrBlank()) {
                        throw ReaderException(ReaderErrorCode.HTTP_ERROR, listOf(code.toString()))
                    }
                    currentUrl = resolveRedirect(currentUrl, location)
                    redirected = true
                    if (attempt == MAX_REDIRECTS) {
                        throw ReaderException(ReaderErrorCode.TOO_MANY_REDIRECTS)
                    }
                } else {
                    finalConn = conn
                    redirected = false
                    break
                }
            }

            if (redirected || finalConn == null) {
                throw ReaderException(ReaderErrorCode.TOO_MANY_REDIRECTS)
            }

            val code = finalConn.responseCode
            if (code !in 200..299) {
                drainErrorStream(finalConn)
                throw ReaderException(ReaderErrorCode.HTTP_ERROR, listOf(code.toString()))
            }

            val bodyBytes = finalConn.inputStream?.use { it.readBytes() }
                ?: throw ReaderException(ReaderErrorCode.EMPTY_RESPONSE)
            if (bodyBytes.isEmpty()) {
                throw ReaderException(ReaderErrorCode.EMPTY_RESPONSE)
            }

            Response(
                finalUrl = currentUrl,
                bytes = bodyBytes,
                contentType = finalConn.contentType
            )
        } finally {
            cancelHandle.dispose()
            try { activeConn?.disconnect() } catch (_: Throwable) {}
        }
    }

    private fun openUrlConnection(
        url: String,
        httpProxy: TorProxySettings?,
        timeoutMs: Int
    ): HttpURLConnection {
        val targetUrl = URI.create(url).toURL()
        val conn = if (httpProxy != null) {
            val javaProxy = Proxy(Proxy.Type.HTTP, InetSocketAddress(httpProxy.host.trim(), httpProxy.port))
            targetUrl.openConnection(javaProxy) as HttpURLConnection
        } else {
            targetUrl.openConnection() as HttpURLConnection
        }
        return conn.apply {
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            useCaches = false
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", ACCEPT_HEADER)
            setRequestProperty("Cache-Control", "no-cache")
            setRequestProperty("Pragma", "no-cache")
        }
    }

    private suspend fun fetchViaSocks5(
        startUrl: String,
        proxy: TorProxySettings,
        timeoutMs: Int,
        resolveRedirect: (String, String) -> String
    ): Response {
        var activeSocket: Socket? = null
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                try { activeSocket?.close() } catch (_: Throwable) {}
            }
        }

        try {
            var currentUrl = startUrl
            for (attempt in 0..MAX_REDIRECTS) {
                val uri = URI.create(currentUrl)
                val scheme = uri.scheme?.lowercase()
                    ?: throw IllegalArgumentException("Missing scheme in URL: $currentUrl")
                if (scheme != "http" && scheme != "https") {
                    throw IllegalArgumentException("Unsupported scheme '$scheme'")
                }
                val isHttps = scheme == "https"
                val host = uri.host?.takeIf { it.isNotBlank() }
                    ?: throw IllegalArgumentException("Missing host in URL: $currentUrl")
                val port = if (uri.port > 0) uri.port else if (isHttps) 443 else 80

                val socket = connectSocks5Tunnel(
                    proxy = proxy,
                    targetHost = host,
                    targetPort = port,
                    useTls = isHttps,
                    timeoutMs = timeoutMs,
                    onSocketCreated = { activeSocket = it }
                )

                val httpResponse = try {
                    executeHttp11Get(socket, uri, host, port, isHttps)
                } finally {
                    try { socket.close() } catch (_: Throwable) {}
                    activeSocket = null
                }

                if (isRedirectCode(httpResponse.statusCode)) {
                    val location = httpResponse.headers["location"]
                    if (location.isNullOrBlank()) {
                        throw ReaderException(
                            ReaderErrorCode.HTTP_ERROR,
                            listOf(httpResponse.statusCode.toString())
                        )
                    }
                    currentUrl = resolveRedirect(currentUrl, location)
                    if (attempt == MAX_REDIRECTS) {
                        throw ReaderException(ReaderErrorCode.TOO_MANY_REDIRECTS)
                    }
                    continue
                }

                if (httpResponse.statusCode !in 200..299) {
                    throw ReaderException(
                        ReaderErrorCode.HTTP_ERROR,
                        listOf(httpResponse.statusCode.toString())
                    )
                }

                if (httpResponse.body.isEmpty()) {
                    throw ReaderException(ReaderErrorCode.EMPTY_RESPONSE)
                }

                return Response(
                    finalUrl = currentUrl,
                    bytes = httpResponse.body,
                    contentType = httpResponse.headers["content-type"]
                )
            }
            throw ReaderException(ReaderErrorCode.TOO_MANY_REDIRECTS)
        } finally {
            cancelHandle.dispose()
            try { activeSocket?.close() } catch (_: Throwable) {}
        }
    }

    private fun connectSocks5Tunnel(
        proxy: TorProxySettings,
        targetHost: String,
        targetPort: Int,
        useTls: Boolean,
        timeoutMs: Int,
        onSocketCreated: (Socket) -> Unit
    ): Socket {
        val rawSocket = Socket()
        onSocketCreated(rawSocket)
        try {
            rawSocket.soTimeout = timeoutMs
            try {
                rawSocket.connect(InetSocketAddress(proxy.host.trim(), proxy.port), timeoutMs)
            } catch (e: IOException) {
                throw ReaderException(
                    ReaderErrorCode.TOR_PROXY_UNAVAILABLE,
                    listOf(proxy.displayAddress),
                    cause = e
                )
            }

            val out = rawSocket.getOutputStream()
            val input = rawSocket.getInputStream()

            // 1. SOCKS5 greeting: version 5, 1 auth method, 0x00 (No Authentication)
            out.write(byteArrayOf(0x05, 0x01, 0x00))
            out.flush()

            val greetingReply = readExactBytes(input, 2)
            if (greetingReply[0].toInt() != 0x05 || greetingReply[1].toInt() != 0x00) {
                throw ReaderException(
                    ReaderErrorCode.TOR_PROXY_UNAVAILABLE,
                    listOf(proxy.displayAddress)
                )
            }

            // 2. SOCKS5 CONNECT с ATYP = 0x03 (domain name -> remote DNS внутри Tor)
            val hostBytes = targetHost.toByteArray(Charsets.UTF_8)
            if (hostBytes.size > 255) {
                throw IllegalArgumentException("Host name too long for SOCKS5: $targetHost")
            }
            val connectReq = ByteArray(7 + hostBytes.size)
            connectReq[0] = 0x05 // VER
            connectReq[1] = 0x01 // CMD = CONNECT
            connectReq[2] = 0x00 // RSV
            connectReq[3] = 0x03 // ATYP = DOMAINNAME
            connectReq[4] = hostBytes.size.toByte()
            System.arraycopy(hostBytes, 0, connectReq, 5, hostBytes.size)
            connectReq[5 + hostBytes.size] = ((targetPort shr 8) and 0xFF).toByte()
            connectReq[6 + hostBytes.size] = (targetPort and 0xFF).toByte()
            out.write(connectReq)
            out.flush()

            val header = readExactBytes(input, 4)
            if (header[0].toInt() != 0x05) {
                throw ReaderException(
                    ReaderErrorCode.TOR_PROXY_UNAVAILABLE,
                    listOf(proxy.displayAddress)
                )
            }
            val replyCode = header[1].toInt() and 0xFF
            if (replyCode != 0x00) {
                throw ReaderException(
                    ReaderErrorCode.TOR_PROXY_UNAVAILABLE,
                    listOf("${proxy.displayAddress} (SOCKS5 #$replyCode)")
                )
            }

            // Вычитываем BND.ADDR + BND.PORT из ответа SOCKS5
            when (header[3].toInt() and 0xFF) {
                0x01 -> readExactBytes(input, 4 + 2) // IPv4
                0x03 -> {
                    val domainLen = readExactBytes(input, 1)[0].toInt() and 0xFF
                    readExactBytes(input, domainLen + 2)
                }
                0x04 -> readExactBytes(input, 16 + 2) // IPv6
                else -> throw ReaderException(
                    ReaderErrorCode.TOR_PROXY_UNAVAILABLE,
                    listOf(proxy.displayAddress)
                )
            }

            if (!useTls) return rawSocket

            val sslFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val sslSocket = sslFactory.createSocket(rawSocket, targetHost, targetPort, true) as SSLSocket
            sslSocket.soTimeout = timeoutMs
            val params: SSLParameters = sslSocket.sslParameters
            params.endpointIdentificationAlgorithm = "HTTPS"
            sslSocket.sslParameters = params
            onSocketCreated(sslSocket)
            sslSocket.startHandshake()
            return sslSocket
        } catch (e: Throwable) {
            try { rawSocket.close() } catch (_: Throwable) {}
            throw e
        }
    }

    private class RawHttpResponse(
        val statusCode: Int,
        val headers: Map<String, String>,
        val body: ByteArray
    )

    private fun executeHttp11Get(
        socket: Socket,
        uri: URI,
        host: String,
        port: Int,
        isHttps: Boolean
    ): RawHttpResponse {
        val rawPath = uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/"
        val rawQuery = uri.rawQuery?.takeIf { it.isNotEmpty() }
        val requestTarget = if (rawQuery != null) "$rawPath?$rawQuery" else rawPath
        val defaultPort = if (isHttps) 443 else 80
        val hostHeader = if (port != defaultPort) "$host:$port" else host

        val request = buildString {
            append("GET ").append(requestTarget).append(" HTTP/1.1\r\n")
            append("Host: ").append(hostHeader).append("\r\n")
            append("User-Agent: ").append(USER_AGENT).append("\r\n")
            append("Accept: ").append(ACCEPT_HEADER).append("\r\n")
            append("Accept-Encoding: gzip\r\n")
            append("Cache-Control: no-cache\r\n")
            append("Pragma: no-cache\r\n")
            append("Connection: close\r\n")
            append("\r\n")
        }

        val out = socket.getOutputStream()
        out.write(request.toByteArray(Charsets.US_ASCII))
        out.flush()

        val input = BufferedInputStream(socket.getInputStream(), 16 * 1024)
        val statusLine = readAsciiLine(input)
            ?: throw ReaderException(ReaderErrorCode.EMPTY_RESPONSE)
        val statusParts = statusLine.split(' ', limit = 3)
        val statusCode = statusParts.getOrNull(1)?.toIntOrNull()
            ?: throw IOException("Malformed HTTP status line: $statusLine")

        val headers = LinkedHashMap<String, String>()
        while (true) {
            val line = readAsciiLine(input) ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) {
                val name = line.substring(0, colon).trim().lowercase()
                val value = line.substring(colon + 1).trim()
                headers[name] = value
            }
        }

        val transferEncoding = headers["transfer-encoding"]?.lowercase().orEmpty()
        val contentLength = headers["content-length"]?.toLongOrNull()

        val rawBody = when {
            statusCode == 204 || statusCode == 304 -> ByteArray(0)
            transferEncoding.contains("chunked") -> readChunkedBody(input)
            contentLength != null && contentLength >= 0 -> readFixedLengthBody(input, contentLength)
            else -> input.readBytes()
        }

        val contentEncoding = headers["content-encoding"]?.lowercase().orEmpty()
        val decodedBody = if (rawBody.isNotEmpty() && contentEncoding.contains("gzip")) {
            GZIPInputStream(ByteArrayInputStream(rawBody)).use { it.readBytes() }
        } else {
            rawBody
        }

        return RawHttpResponse(statusCode = statusCode, headers = headers, body = decodedBody)
    }

    private fun readChunkedBody(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readAsciiLine(input) ?: break
            val hex = sizeLine.substringBefore(';').trim()
            if (hex.isEmpty()) continue
            val chunkSize = hex.toIntOrNull(16)
                ?: throw IOException("Invalid chunk size: $sizeLine")
            if (chunkSize == 0) {
                // Пропускаем возможные трейлеры до пустой строки
                while (true) {
                    val trailer = readAsciiLine(input) ?: break
                    if (trailer.isEmpty()) break
                }
                break
            }
            val buf = readExactBytes(input, chunkSize)
            out.write(buf)
            // Пропускаем завершающий CRLF после чанка
            readAsciiLine(input)
        }
        return out.toByteArray()
    }

    private fun readFixedLengthBody(input: InputStream, length: Long): ByteArray {
        if (length == 0L) return ByteArray(0)
        val out = ByteArrayOutputStream(length.coerceAtMost(1024 * 1024).toInt())
        val buf = ByteArray(16 * 1024)
        var remaining = length
        while (remaining > 0) {
            val toRead = minOf(buf.size.toLong(), remaining).toInt()
            val n = input.read(buf, 0, toRead)
            if (n < 0) break
            out.write(buf, 0, n)
            remaining -= n
        }
        return out.toByteArray()
    }

    private fun readAsciiLine(input: InputStream): String? {
        val sb = StringBuilder()
        var any = false
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (any) sb.toString() else null
            }
            any = true
            if (b == '\n'.code) {
                if (sb.isNotEmpty() && sb[sb.length - 1] == '\r') {
                    sb.setLength(sb.length - 1)
                }
                return sb.toString()
            }
            sb.append(b.toChar())
        }
    }

    private fun readExactBytes(input: InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val n = input.read(buf, offset, count - offset)
            if (n < 0) throw EOFException("Unexpected EOF while reading $count bytes")
            offset += n
        }
        return buf
    }

    private fun isRedirectCode(code: Int): Boolean =
        code == HttpURLConnection.HTTP_MOVED_PERM ||
            code == HttpURLConnection.HTTP_MOVED_TEMP ||
            code == HttpURLConnection.HTTP_SEE_OTHER ||
            code == 307 ||
            code == 308

    private fun drainErrorStream(conn: HttpURLConnection) {
        try {
            conn.errorStream?.use { it.skip(Long.MAX_VALUE) }
        } catch (_: Throwable) {}
    }

    private fun defaultResolveRedirect(base: String, location: String): String =
        runCatching { URI.create(base).resolve(location.trim()).toString() }.getOrDefault(location.trim())
}
