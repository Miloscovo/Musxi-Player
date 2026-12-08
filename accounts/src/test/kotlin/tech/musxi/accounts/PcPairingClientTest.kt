package tech.musxi.accounts

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tech.musxi.core.account.Platform
import tech.musxi.core.pairing.PcPairingMode
import tech.musxi.core.pairing.PcPairingRequest
import java.io.IOException
import java.nio.charset.StandardCharsets

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class PcPairingClientTest {
    private val baseRequest = PcPairingRequest(
        hosts = listOf("192.168.1.50", "10.0.0.8"),
        port = 51234,
        sessionId = "0123456789abcdef0123456789abcdef",
        pcPubKeyB64Url = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
        code = "4829",
        computerName = "TestPC",
        mode = PcPairingMode.MULTI,
        platforms = listOf(Platform.NETEASE, Platform.KUGOU),
    )

    @Test
    fun `falls back across candidate LAN hosts and parses partial results`() {
        val tried = mutableListOf<String>()
        val client = PcPairingClient { host, port, path, _ ->
            tried += "$host:$port$path"
            if (host == "192.168.1.50") throw PcPairingClient.ConnectFailure(IOException("连接超时"))
            PcPairingClient.HttpResponse(
                200,
                """{"ok":true,"results":[{"platform":"netease","ok":true,"user":"音乐人"},{"platform":"kugou","ok":false,"error":"验证失败"}]}""",
            )
        }

        val outcome = client.submit(baseRequest, JSONObject().put("v", 1))
        assertEquals(listOf("192.168.1.50:51234/v1/pair", "10.0.0.8:51234/v1/pair"), tried)
        assertTrue(outcome.ok)
        assertEquals(2, outcome.results.size)
        assertTrue(outcome.results[0].ok)
        assertEquals("音乐人", outcome.results[0].user)
        assertFalse(outcome.results[1].ok)
    }

    @Test
    fun `read timeout after sending never tries another LAN address`() {
        val tried = mutableListOf<String>()
        val client = PcPairingClient { host, _, _, _ ->
            tried += host
            throw java.net.SocketTimeoutException("read timed out")
        }
        val error = assertThrows(IOException::class.java) { client.submit(baseRequest, JSONObject()) }
        assertTrue(error.message.orEmpty().contains("请求可能已送达"))
        assertEquals(listOf("192.168.1.50"), tried)
    }

    @Test
    fun `rejects expired QR 410 and non-lan target host`() {
        val expiredClient = PcPairingClient { _, _, _, _ ->
            PcPairingClient.HttpResponse(410, """{"ok":false,"error":"配对请求已过期或已被使用"}""")
        }
        assertThrows(IOException::class.java) {
            expiredClient.submit(baseRequest, JSONObject().put("v", 1))
        }

        val badHostReq = baseRequest.copy(hosts = listOf("8.8.8.8"))
        val unusedClient = PcPairingClient { _, _, _, _ -> error("should not connect") }
        assertThrows(IOException::class.java) {
            unusedClient.submit(badHostReq, JSONObject().put("v", 1))
        }
    }

    @Test
    fun `parses chunked HTTP1 response cleanly`() {
        val payload = "{\"ok\":true,\"results\":[]}\n"
        val sizeHex = Integer.toHexString(payload.toByteArray(StandardCharsets.UTF_8).size)
        val raw = ("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n" +
            "$sizeHex\r\n$payload\r\n0\r\n\r\n").toByteArray(StandardCharsets.UTF_8)
        val parsed = PcPairingClient.SocketTransport.parseHttp1Response(raw)
        assertEquals(200, parsed.statusCode)
        assertEquals(payload, parsed.body)
    }
}
