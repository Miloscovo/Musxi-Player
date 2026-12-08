package tech.musxi.accounts

import org.json.JSONArray
import org.json.JSONObject
import tech.musxi.core.account.Platform
import tech.musxi.core.pairing.PcPairingMode
import tech.musxi.core.pairing.PcPairingOutcome
import tech.musxi.core.pairing.PcPairingRequest
import tech.musxi.loginpoc.KugouApi
import tech.musxi.neteaseloginpoc.NeteaseApi
import tech.musxi.qqloginpoc.QqMusicApi
import java.io.IOException
import java.util.concurrent.Executor

/** Encodes and sends the attempts selected by the user. Account ownership stays in the repository. */
internal class PcPairingSender(
    private val client: PcPairingClient,
    private val executor: Executor,
    private val deliver: (() -> Unit) -> Unit,
    private val snapshot: (List<Platform>) -> List<Snapshot>,
    private val verify: (List<Snapshot>) -> Unit,
) {
    class Snapshot(val platform: Platform, val session: Any, val generation: Long)

    fun submit(request: PcPairingRequest, selectedPlatforms: Set<Platform>, allowLoopback: Boolean,
        onResult: (Result<PcPairingOutcome>) -> Unit) {
        val ordered = request.platforms.filter { it in selectedPlatforms }
        if (ordered.isEmpty() || ordered.size != selectedPlatforms.size) {
            deliver { onResult(Result.failure(IOException("请选择有效的同步平台"))) }
            return
        }
        if (request.mode == PcPairingMode.SINGLE && ordered.size != 1) {
            deliver { onResult(Result.failure(IOException("单平台配对只能选择一个平台"))) }
            return
        }
        val captured = runCatching { snapshot(ordered) }.getOrElse { error ->
            deliver { onResult(Result.failure(error)) }
            return
        }
        executor.execute {
            val outcome = runCatching {
                verify(captured)
                val accountsJson = JSONArray()
                for (snapshot in captured) {
                    val entry = when (snapshot.platform) {
                        Platform.NETEASE -> {
                            val session = snapshot.session as NeteaseApi.Session
                            JSONObject()
                                .put("platform", "netease")
                                .put("cookies", session.toJson().getJSONObject("cookies"))
                        }
                        Platform.KUGOU -> {
                            val session = snapshot.session as KugouApi.Session
                            JSONObject()
                                .put("platform", "kugou")
                                .put("token", session.token)
                                .put("userId", session.userId)
                        }
                        Platform.QQ -> {
                            val session = snapshot.session as QqMusicApi.Session
                            JSONObject()
                                .put("platform", "qq")
                                .put("credential", session.toJson().getJSONObject("credential"))
                        }
                    }
                    accountsJson.put(entry)
                }
                val payload = PcPairingCrypto.buildPayloadJson(
                    sessionId = request.sessionId,
                    code = request.code,
                    sentAtMs = System.currentTimeMillis(),
                    accounts = accountsJson,
                )
                val envelope = PcPairingCrypto.seal(
                    payloadJson = payload,
                    sessionId = request.sessionId,
                    code = request.code,
                    pcPubB64Url = request.pcPubKeyB64Url,
                )
                client.submit(request, envelope, allowLoopback = allowLoopback, beforeSend = { verify(captured) })
            }.recoverCatching { err ->
                val msg = (err as? IOException)?.message?.takeIf { it.isNotBlank() }
                    ?: "连接电脑端配对失败，请重试"
                throw IOException(msg)
            }
            deliver { onResult(outcome) }
        }
    }
}
