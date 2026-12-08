package tech.musxi.accounts

import org.json.JSONException
import org.json.JSONObject
import tech.musxi.core.account.Platform
import tech.musxi.core.pairing.PcPairingOutcome
import tech.musxi.core.pairing.PcPairingPlatformResult
import tech.musxi.core.pairing.PcPairingRequest
import tech.musxi.core.pairing.PcPairingUriParser
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets

/**
 * Direct RFC1918 LAN HTTP/1.1 client for sending encrypted pairing envelopes to Musxi PC.
 * Uses raw numeric-IP Socket (no DNS resolution, no cleartext Android HTTP stack, no redirects).
 */
internal class PcPairingClient(
    private val transport: Transport = SocketTransport,
) {
    internal data class HttpResponse(val statusCode: Int, val body: String)
    internal class ConnectFailure(cause: IOException) : IOException(cause)

    private class DeliveryUnknown : IOException("请求可能已送达，请先在电脑端查看配对结果")

    internal fun interface Transport {
        fun post(host: String, port: Int, path: String, jsonBody: String): HttpResponse

        fun post(host: String, port: Int, path: String, jsonBody: String, beforeSend: () -> Unit): HttpResponse {
            beforeSend()
            return try { post(host, port, path, jsonBody) }
            catch (error: ConnectFailure) { throw error }
            catch (_: IOException) { throw DeliveryUnknown() }
        }
    }

    fun submit(request: PcPairingRequest, envelope: JSONObject, allowLoopback: Boolean = false,
        beforeSend: () -> Unit = {}): PcPairingOutcome {
        val body = envelope.toString()

        for (host in request.hosts) {
            val allowed = PcPairingUriParser.isPrivateLanIpv4(host) || (allowLoopback && host == "127.0.0.1")
            if (!allowed || request.port !in 1024..65535) {
                throw IOException("目标地址不在局域网允许范围内")
            }
            val response = try {
                transport.post(host, request.port, "/v1/pair", body, beforeSend)
            } catch (_: ConnectFailure) { continue }
            return parseReply(response)
        }
        throw IOException("无法连接电脑端，请确认两台设备在同一局域网且电脑二维码未关闭")
    }

    private fun parseReply(reply: HttpResponse): PcPairingOutcome {
        val json = try {
            JSONObject(reply.body)
        } catch (_: JSONException) {
            throw DeliveryUnknown()
        }
        val errorText = json.optString("error", "").take(160)
        if (reply.statusCode == 410) {
            throw IOException(errorText.ifEmpty { "电脑端配对二维码已过期或已使用，请刷新后重试" })
        }
        if (reply.statusCode == 403 || reply.statusCode == 400 || reply.statusCode == 413) {
            throw IOException(errorText.ifEmpty { "配对校验未通过，请重新扫码并核对验证码" })
        }
        if (reply.statusCode !in 200..299 && reply.statusCode != 422) throw DeliveryUnknown()

        val ok = json.optBoolean("ok", false)
        val rawResults = json.optJSONArray("results")
        val results = ArrayList<PcPairingPlatformResult>()
        if (rawResults != null) {
            for (i in 0 until minOf(rawResults.length(), 3)) {
                val item = rawResults.optJSONObject(i) ?: continue
                val platform = when (item.optString("platform", "")) {
                    "netease" -> Platform.NETEASE
                    "kugou" -> Platform.KUGOU
                    "qq" -> Platform.QQ
                    else -> continue
                }
                results += PcPairingPlatformResult(
                    platform = platform,
                    ok = item.optBoolean("ok", false),
                    user = item.optString("user", "").take(80),
                    error = item.optString("error", "").take(160),
                )
            }
        }
        if (!ok && results.isEmpty()) {
            throw IOException(errorText.ifEmpty { "电脑端未验证通过任何账号，请重试" })
        }
        return PcPairingOutcome(ok = ok, results = results, error = errorText)
    }

    internal object SocketTransport : Transport {
        private const val CONNECT_TIMEOUT_MS = 2_500
        private const val READ_TIMEOUT_MS = 25_000
        private const val MAX_RESPONSE_BYTES = 32 * 1024

        override fun post(host: String, port: Int, path: String, jsonBody: String): HttpResponse {
            return post(host, port, path, jsonBody) {}
        }

        override fun post(host: String, port: Int, path: String, jsonBody: String, beforeSend: () -> Unit): HttpResponse {
            val payload = jsonBody.toByteArray(StandardCharsets.UTF_8)
            val addrBytes = parseNumericIpv4(host)
            val inet = InetAddress.getByAddress(host, addrBytes)
            Socket().use { socket ->
                try {
                    socket.soTimeout = READ_TIMEOUT_MS
                    socket.connect(InetSocketAddress(inet, port), CONNECT_TIMEOUT_MS)
                } catch (error: IOException) { throw ConnectFailure(error) }
                val header = buildString {
                    append("POST ").append(path).append(" HTTP/1.1\r\n")
                    append("Host: ").append(host).append(':').append(port).append("\r\n")
                    append("Content-Type: application/json; charset=utf-8\r\n")
                    append("Content-Length: ").append(payload.size).append("\r\n")
                    append("Connection: close\r\n\r\n")
                }.toByteArray(StandardCharsets.US_ASCII)

                beforeSend()
                try {
                    val out = socket.getOutputStream()
                    out.write(header)
                    out.write(payload)
                    out.flush()
                    return parseHttp1Response(readBounded(socket.getInputStream(), MAX_RESPONSE_BYTES))
                } catch (_: IOException) { throw DeliveryUnknown() }
            }
        }

        private fun parseNumericIpv4(host: String): ByteArray {
            val parts = host.split('.')
            require(parts.size == 4) { "Invalid IPv4" }
            return ByteArray(4) { i -> parts[i].toInt().toByte() }
        }

        private fun readBounded(input: java.io.InputStream, limit: Int): ByteArray {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(2048)
            while (true) {
                val n = input.read(buf)
                if (n == -1) break
                if (n > limit - out.size()) throw IOException("电脑端响应超过大小限制")
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }

        internal fun parseHttp1Response(raw: ByteArray): HttpResponse {
            val sep4 = indexOfBytes(raw, byteArrayOf('\r'.code.toByte(), '\n'.code.toByte(), '\r'.code.toByte(), '\n'.code.toByte()))
            val sep2 = indexOfBytes(raw, byteArrayOf('\n'.code.toByte(), '\n'.code.toByte()))
            val (headerEnd, sepLen) = when {
                sep4 >= 0 -> sep4 to 4
                sep2 >= 0 -> sep2 to 2
                else -> throw IOException("电脑端响应格式无效")
            }
            val head = String(raw, 0, headerEnd, StandardCharsets.US_ASCII)
            val statusLine = head.lineSequence().firstOrNull() ?: throw IOException("电脑端响应缺少状态行")
            val statusParts = statusLine.split(' ')
            val code = statusParts.getOrNull(1)?.toIntOrNull() ?: throw IOException("电脑端响应状态码无效")
            val bodyStart = headerEnd + sepLen
            val body = if (head.lines().any { it.equals("Transfer-Encoding: chunked", ignoreCase = true) }) {
                decodeChunked(raw, bodyStart)
            } else {
                String(raw, bodyStart, raw.size - bodyStart, StandardCharsets.UTF_8)
            }
            return HttpResponse(code, body)
        }

        private fun indexOfBytes(haystack: ByteArray, needle: ByteArray, start: Int = 0): Int {
            outer@ for (i in start..(haystack.size - needle.size)) {
                for (j in needle.indices) {
                    if (haystack[i + j] != needle[j]) continue@outer
                }
                return i
            }
            return -1
        }

        private fun decodeChunked(raw: ByteArray, bodyStart: Int): String {
            val crlf = byteArrayOf('\r'.code.toByte(), '\n'.code.toByte())
            val out = ByteArrayOutputStream()
            var idx = bodyStart
            while (idx < raw.size) {
                val lineEnd = indexOfBytes(raw, crlf, idx).takeIf { it >= 0 } ?: break
                val sizeHex = String(raw, idx, lineEnd - idx, StandardCharsets.US_ASCII)
                    .substringBefore(';')
                    .trim()
                val size = sizeHex.toIntOrNull(16) ?: break
                if (size == 0) break
                val start = lineEnd + 2
                val end = (start + size).coerceAtMost(raw.size)
                out.write(raw, start, end - start)
                idx = end + 2
            }
            return String(out.toByteArray(), StandardCharsets.UTF_8)
        }
    }
}
