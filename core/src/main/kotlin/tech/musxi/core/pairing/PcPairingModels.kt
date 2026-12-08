package tech.musxi.core.pairing

import tech.musxi.core.account.Platform
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

enum class PcPairingMode { SINGLE, MULTI }

/**
 * Validated pairing request decoded from the PC's QR code. Contains only LAN endpoint,
 * ephemeral session metadata, and the PC's ephemeral public key — never any user credentials.
 */
data class PcPairingRequest(
    val hosts: List<String>,
    val port: Int,
    val sessionId: String,
    val pcPubKeyB64Url: String,
    val code: String,
    val computerName: String,
    val mode: PcPairingMode,
    val platforms: List<Platform>,
)

data class PcPairingPlatformResult(
    val platform: Platform,
    val ok: Boolean,
    val user: String = "",
    val error: String = "",
)

data class PcPairingOutcome(
    val ok: Boolean,
    val results: List<PcPairingPlatformResult>,
    val error: String = "",
)

class PcPairingParseException(message: String) : IllegalArgumentException(message)

object PcPairingUriParser {
    private const val MAX_URI_LENGTH = 1024
    private const val MAX_HOSTS = 4
    private val SESSION_ID_REGEX = Regex("^[0-9a-f]{32}$")
    private val CODE_REGEX = Regex("^[0-9]{4}$")
    private val B64URL_32_REGEX = Regex("^[A-Za-z0-9_-]{43}$")
    private val IPV4_PART_REGEX = Regex("^(?:0|[1-9][0-9]{0,2})$")

    fun isPrivateLanIpv4(ip: String): Boolean {
        val parts = ip.split('.')
        if (parts.size != 4) return false
        val nums = IntArray(4)
        for (i in 0..3) {
            val part = parts[i]
            if (!IPV4_PART_REGEX.matches(part)) return false
            val n = part.toIntOrNull() ?: return false
            if (n !in 0..255) return false
            nums[i] = n
        }
        val a = nums[0]
        val b = nums[1]
        return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168)
    }

    fun parse(raw: String, allowLoopback: Boolean = false): PcPairingRequest {
        if (raw.isEmpty() || raw.length > MAX_URI_LENGTH) {
            throw PcPairingParseException("二维码内容无效")
        }
        if (!raw.startsWith("musxi://pair/v1?")) {
            throw PcPairingParseException("这不是 Musxi 电脑端登录二维码")
        }
        val query = raw.substringAfter("musxi://pair/v1?")
        if (query.isEmpty() || '#' in query) {
            throw PcPairingParseException("二维码参数格式无效")
        }
        val params = LinkedHashMap<String, String>()
        for (pair in query.split('&')) {
            val eq = pair.indexOf('=')
            if (eq <= 0) throw PcPairingParseException("二维码参数格式无效")
            val key = decodeUtf8(pair.substring(0, eq))
            val value = decodeUtf8(pair.substring(eq + 1))
            if (params.containsKey(key)) throw PcPairingParseException("二维码存在重复参数")
            params[key] = value
        }

        val hosts = (params["h"] ?: "").split(',').filter { it.isNotEmpty() }
        if (hosts.isEmpty() || hosts.size > MAX_HOSTS) {
            throw PcPairingParseException("二维码缺少局域网地址")
        }
        for (host in hosts) {
            val valid = isPrivateLanIpv4(host) || (allowLoopback && host == "127.0.0.1")
            if (!valid) throw PcPairingParseException("仅支持同一局域网设备配对")
        }

        val port = params["p"]?.toIntOrNull() ?: throw PcPairingParseException("二维码端口无效")
        if (port !in 1024..65535) throw PcPairingParseException("二维码端口不在允许范围")

        val sessionId = params["s"] ?: ""
        if (!SESSION_ID_REGEX.matches(sessionId)) throw PcPairingParseException("二维码会话标识无效")

        val pcPubKey = params["k"] ?: ""
        if (!B64URL_32_REGEX.matches(pcPubKey)) throw PcPairingParseException("二维码公钥无效")

        val code = params["c"] ?: ""
        if (!CODE_REGEX.matches(code)) throw PcPairingParseException("二维码核对码无效")

        val mode = when (params["m"]) {
            "single" -> PcPairingMode.SINGLE
            "multi" -> PcPairingMode.MULTI
            else -> throw PcPairingParseException("二维码配对模式无效")
        }

        val platformsRaw = (params["pl"] ?: "").split(',').filter { it.isNotEmpty() }
        if (platformsRaw.isEmpty()) throw PcPairingParseException("二维码未指定可配对平台")
        val platforms = ArrayList<Platform>(3)
        for (token in platformsRaw) {
            val p = when (token) {
                "netease" -> Platform.NETEASE
                "kugou" -> Platform.KUGOU
                "qq" -> Platform.QQ
                else -> throw PcPairingParseException("二维码包含暂不支持的平台")
            }
            if (p !in platforms) platforms += p
        }
        if (mode == PcPairingMode.SINGLE && platforms.size != 1) {
            throw PcPairingParseException("单平台二维码只能包含一个平台")
        }

        val computerName = sanitizeName(params["n"])
        return PcPairingRequest(
            hosts = hosts,
            port = port,
            sessionId = sessionId,
            pcPubKeyB64Url = pcPubKey,
            code = code,
            computerName = computerName,
            mode = mode,
            platforms = platforms,
        )
    }

    private fun sanitizeName(raw: String?): String {
        val clean = (raw ?: "").filterNot { Character.isISOControl(it) }.trim()
        return clean.ifEmpty { "Musxi PC" }.take(48)
    }

    private fun decodeUtf8(raw: String): String = try {
        URLDecoder.decode(raw, StandardCharsets.UTF_8.name())
    } catch (_: IllegalArgumentException) {
        throw PcPairingParseException("二维码文本编码无效")
    }
}
