package tech.musxi.accounts

import android.content.Intent
import android.os.Looper
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import tech.musxi.core.account.Membership
import tech.musxi.core.account.Platform
import tech.musxi.core.pairing.PcPairingMode
import tech.musxi.core.pairing.PcPairingOutcome
import tech.musxi.core.pairing.PcPairingRequest
import tech.musxi.loginpoc.KugouApi
import tech.musxi.neteaseloginpoc.NeteaseApi
import tech.musxi.qqloginpoc.QqMusicApi
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
class AccountRepositoryPcPairingTest {
    private lateinit var library: ScheduledExecutorService
    private lateinit var lanes: Map<Platform, ScheduledExecutorService>
    private lateinit var memberships: Map<Platform, ExecutorService>
    private lateinit var repository: AccountRepository
    private var capturedEnvelope: JSONObject? = null
    private lateinit var pcKeyPair: PcPairingCrypto.KeyPairRaw
    private var onSend: () -> Unit = {}
    private val sendCount = java.util.concurrent.atomic.AtomicInteger()

    private class FakeDriver(private val session: Any?, private val id: String) : PlatformDriver {
        override fun load(): Any? = session
        override fun verify(session: Any): Any = session
        override fun save(session: Any) = Unit
        override fun clear() = Unit
        override fun identity(session: Any) = Identity(id, "User-$id")
        override fun membership(session: Any) = Membership()
        override fun create() = LoginRequest(Any(), Intent(Intent.ACTION_VIEW))
        override fun poll(request: LoginRequest) = PollResult.Waiting
    }

    @Before
    fun setUp() {
        pcKeyPair = PcPairingCrypto.generateKeyPair()
        library = Executors.newSingleThreadScheduledExecutor()
        lanes = Platform.entries.associateWith { Executors.newSingleThreadScheduledExecutor() }
        memberships = Platform.entries.associateWith { Executors.newSingleThreadExecutor() }

        val neteaseSession = NeteaseApi.Session.fromJson(
            JSONObject()
                .put("userId", "1001")
                .put("nickname", "NeteaseName")
                .put("cookies", JSONObject().put("MUSIC_U", "netease_secret_u").put("__csrf", "csrf_1"))
        )
        val kugouSession = KugouApi.Session("kugou_secret_tok", "7654321", "KugouName")
        val qqSession = QqMusicApi.Session.fromJson(
            JSONObject()
                .put("nickname", "QQUser")
                .put(
                    "credential",
                    JSONObject()
                        .put("musicid", 10086)
                        .put("musickey", "W_X_qq_secret")
                        .put("encryptUin", "enc_10086")
                )
        )

        val drivers = mapOf(
            Platform.NETEASE to FakeDriver(neteaseSession, "1001"),
            Platform.KUGOU to FakeDriver(kugouSession, "7654321"),
            Platform.QQ to FakeDriver(qqSession, "10086"),
        )
        val client = PcPairingClient { _, _, _, body ->
            sendCount.incrementAndGet()
            onSend()
            capturedEnvelope = JSONObject(body)
            PcPairingClient.HttpResponse(
                200,
                """{"ok":true,"results":[{"platform":"netease","ok":true,"user":"User-1001"},{"platform":"kugou","ok":true,"user":"User-7654321"}]}""",
            )
        }

        repository = AccountRepository(
            context = RuntimeEnvironment.getApplication(),
            driverOverrides = drivers,
            queue = library,
            accountQueues = lanes,
            membershipQueues = memberships,
            observeNetwork = false,
            browserLogout = { it(true) },
            pcPairingClient = client,
        )
        repeat(3) {
            lanes.values.forEach { it.submit {}.get(3, TimeUnit.SECONDS) }
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    @After
    fun tearDown() {
        (lanes.values + memberships.values + library).forEach {
            it.shutdownNow()
            it.awaitTermination(3, TimeUnit.SECONDS)
        }
    }

    @Test
    fun `submitPcPairing encrypts selected connected sessions and decrypts identically`() {
        val request = pairingRequest()
        val sent = CountDownLatch(1)
        onSend = { sent.countDown() }
        var outcome: Result<PcPairingOutcome>? = null

        repository.submitPcPairing(request, setOf(Platform.NETEASE, Platform.KUGOU)) { outcome = it }
        assertTrue(sent.await(3, TimeUnit.SECONDS))
        drainUntil { outcome != null }
        assertTrue(outcome!!.isSuccess)
        assertEquals(2, outcome!!.getOrThrow().results.size)

        val opened = PcPairingCrypto.openForVerification(
            envelope = capturedEnvelope!!,
            sessionId = request.sessionId,
            code = request.code,
            pcPublicRaw = pcKeyPair.publicRaw,
            pcPrivateRaw = pcKeyPair.privateRaw,
        )
        val accounts = opened.getJSONArray("accounts")
        assertEquals(2, accounts.length())
        assertEquals("netease", accounts.getJSONObject(0).getString("platform"))
        assertEquals("netease_secret_u", accounts.getJSONObject(0).getJSONObject("cookies").getString("MUSIC_U"))
        assertEquals("kugou", accounts.getJSONObject(1).getString("platform"))
        assertEquals("kugou_secret_tok", accounts.getJSONObject(1).getString("token"))
        assertEquals("7654321", accounts.getJSONObject(1).getString("userId"))
    }

    @Test
    fun `queued request is discarded when one selected account disconnects before sending`() {
        val sending = CountDownLatch(1)
        val release = CountDownLatch(1)
        onSend = { sending.countDown(); check(release.await(5, TimeUnit.SECONDS)) }
        var second: Result<PcPairingOutcome>? = null
        try {
            repository.submitPcPairing(pairingRequest(), setOf(Platform.KUGOU)) {}
            assertTrue(sending.await(3, TimeUnit.SECONDS))
            repository.submitPcPairing(pairingRequest(), setOf(Platform.NETEASE, Platform.KUGOU)) { second = it }
            repository.disconnect(Platform.NETEASE)
        } finally { release.countDown() }
        drainUntil { second != null }
        assertTrue(second!!.exceptionOrNull()?.message.orEmpty().contains("登录状态已变化"))
        assertEquals(1, sendCount.get())
    }

    private fun drainUntil(done: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (!done() && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        assertTrue(done())
    }

    private fun pairingRequest() = PcPairingRequest(
            hosts = listOf("192.168.1.88"),
            port = 55000,
            sessionId = "0123456789abcdef0123456789abcdef",
            pcPubKeyB64Url = pcKeyPair.publicB64Url,
            code = "6142",
            computerName = "MyPC",
            mode = PcPairingMode.MULTI,
            platforms = listOf(Platform.NETEASE, Platform.KUGOU, Platform.QQ),
        )
}
