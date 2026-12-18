package tech.musxi.accounts

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.Signature
import android.os.Handler
import android.os.Looper
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tech.musxi.core.update.UpdateCheckPhase
import tech.musxi.core.update.UpdateCheckResult
import tech.musxi.core.update.UpdateDownloadPhase
import tech.musxi.core.update.UpdateFailure
import tech.musxi.core.update.UpdateInstallOutcome

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class AppUpdateRepositoryTest {
    private val repositories = mutableListOf<AppUpdateRepository>()
    private lateinit var context: Context

    @Before
    fun setUp() {
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application.packageManager).installPackage(
            PackageInfo().apply {
                packageName = OFFICIAL_PACKAGE
                versionName = "0.1.0"
                versionCode = 1
                signatures = arrayOf(signature)
            },
        )
        context = object : ContextWrapper(application) {
            override fun getPackageName(): String = OFFICIAL_PACKAGE
            override fun getApplicationContext(): Context = this
        }
        context.getSharedPreferences("release-check-v1", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("update-install", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() {
        repositories.forEach { repository ->
            listOf("worker", "downloads").forEach { field ->
                val executor = AppUpdateRepository::class.java
                    .getDeclaredField(field)
                    .apply { isAccessible = true }
                    .get(repository) as java.util.concurrent.ExecutorService
                executor.shutdownNow()
            }
        }
        context.getSharedPreferences("release-check-v1", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `development start is offline and manual metadata remains unavailable for install`() {
        val check = FakeHttp(releaseJson, manifest)
        val download = FakeHttp("", manifest)
        val repository = repository(releaseBuild = false, check = check, download = download)

        repository.start()
        idleMainFor(6_000)
        assertEquals(0, check.calls.get())
        assertTrue(repository.state.value.developmentBuild)

        val result = AtomicReference<UpdateCheckResult>()
        repository.check { result.set(it) }
        awaitUntil { repository.state.value.check.phase == UpdateCheckPhase.SUCCEEDED && result.get() != null }

        assertSame(UpdateCheckResult.NoUpdate, result.get())
        assertNotNull(repository.state.value.latest)
        assertEquals("0.2.0", repository.state.value.latest!!.version)

        repository.startDownload(repository.state.value.latest!!.version)
        assertEquals(UpdateDownloadPhase.FAILED, repository.state.value.download.phase)
        assertEquals(UpdateFailure.DEVELOPMENT_BUILD, repository.state.value.download.reason)

        repository.install()
        assertEquals(UpdateFailure.DEVELOPMENT_BUILD, repository.state.value.download.reason)
        assertEquals(0, download.calls.get())
    }

    @Test
    fun `successful check persists time and 30 second cache does not reset it`() {
        var clock = 1_700_000_000_000L
        val check = FakeHttp(releaseJson, manifest)
        val repository = repository(releaseBuild = true, check = check, now = { clock })

        repository.check()
        awaitUntil { repository.state.value.check.phase == UpdateCheckPhase.SUCCEEDED }
        assertEquals(clock, repository.state.value.lastSuccessAt)
        assertEquals(clock, preferences().getLong("last-success", 0))
        assertEquals(2, check.calls.get())

        clock += 29_999L
        repository.check()
        idleMainFor(20)

        assertEquals(2, check.calls.get())
        assertEquals(clock - 29_999L, repository.state.value.lastSuccessAt)
        assertEquals(clock - 29_999L, preferences().getLong("last-success", 0))

        val recreated = repository(releaseBuild = true)
        assertEquals(clock - 29_999L, recreated.state.value.lastSuccessAt)
    }

    @Test fun `startup respects successful daily check and the persisted toggle`() {
        val clock = 1_700_000_000_000L
        preferences().edit().putLong("last-success", clock - 86_400_000L + 1).commit()
        val recent = FakeHttp(releaseJson, manifest)
        repository(true, check = recent, now = { clock }).start()
        idleMainFor(6_000)
        assertEquals(0, recent.calls.get())
        preferences().edit().remove("last-success").putBoolean("auto-check", false).commit()
        val disabled = FakeHttp(releaseJson, manifest)
        repository(true, check = disabled, now = { clock }).start()
        idleMainFor(6_000)
        assertEquals(0, disabled.calls.get())
    }

    @Test fun `upgraded version enables auto check and persists the notice until consumed`() {
        preferences().edit().putString("installed-version", "0.1.0").putLong("installed-code", 1)
            .putBoolean("auto-check", false).commit()
        shadowOf(context.packageManager).installPackage(PackageInfo().apply {
            packageName = OFFICIAL_PACKAGE; versionName = "0.2.0"; longVersionCode = 2
        })
        val upgraded = repository(true, currentVersion = "0.2.0")
        assertEquals("0.1.0", upgraded.state.value.justUpdatedFrom)
        assertTrue(upgraded.state.value.autoCheck)
        assertEquals("0.1.0", repository(true, currentVersion = "0.2.0").state.value.justUpdatedFrom)
        upgraded.consumeJustUpdated()
        assertEquals(null, repository(true, currentVersion = "0.2.0").state.value.justUpdatedFrom)
    }

    @Test
    fun `legacy check callback is delivered on the main looper`() {
        val callbackThread = AtomicReference<Thread>()
        val result = AtomicReference<UpdateCheckResult>()
        val repository = repository(releaseBuild = true)

        repository.check { value ->
            callbackThread.set(Thread.currentThread())
            result.set(value)
        }
        awaitUntil { result.get() != null }

        assertSame(Looper.getMainLooper().thread, callbackThread.get())
        assertFalse(repository.state.value.developmentBuild)
        assertTrue(result.get() is UpdateCheckResult.UpdateAvailable)
    }

    @Test fun `startup filters prereleases and channel changes reuse the cache and persist`() {
        val check = FakeHttp(mixedReleaseJson, manifest)
        val repository = repository(true, check = check)
        repository.start()
        idleMainFor(5_000)
        awaitUntil { repository.state.value.check.phase == UpdateCheckPhase.SUCCEEDED }
        assertFalse(repository.state.value.includePrerelease)
        assertEquals("0.2.0", repository.state.value.latest?.version)
        assertTrue(repository.state.value.latest?.newer == true)
        val requests = check.calls.get()

        repository.setIncludePrerelease(true)
        assertEquals("0.3.0-beta.1", repository.state.value.latest?.version)
        assertTrue(preferences().getBoolean("include-prerelease", false))
        val recreated = repository(true, check = FakeHttp(mixedReleaseJson, manifest))
        assertTrue(recreated.state.value.includePrerelease)
        recreated.check()
        awaitUntil { recreated.state.value.check.phase == UpdateCheckPhase.SUCCEEDED }
        assertEquals("0.3.0-beta.1", recreated.state.value.latest?.version)

        repository.setIncludePrerelease(false)
        assertEquals("0.2.0", repository.state.value.latest?.version)
        assertFalse(preferences().getBoolean("include-prerelease", true))
        assertEquals(requests, check.calls.get())
    }

    @Test fun `manual checks hide a prerelease-only list and legacy opt in affects only its callback`() {
        val repository = repository(true, check = FakeHttp("[$prereleaseRow]"))
        repository.check()
        awaitUntil { repository.state.value.check.phase == UpdateCheckPhase.SUCCEEDED }
        assertEquals(null, repository.state.value.latest)
        repository.check { assertSame(UpdateCheckResult.NoUpdate, it) }
        repository.check(includePrerelease = true) {
            assertEquals("0.3.0-beta.1", (it as UpdateCheckResult.UpdateAvailable).version)
        }
        assertFalse(repository.state.value.includePrerelease)
        assertEquals(null, repository.state.value.latest)
        repository.setIncludePrerelease(true)
        repository.check { assertEquals("0.3.0-beta.1", (it as UpdateCheckResult.UpdateAvailable).version) }
    }

    @Test fun `a check in flight uses the latest channel and each callback keeps its filter`() {
        val blocked = CountDownLatch(1)
        val entered = CountDownLatch(1)
        val check = object : UpdateHttpClient() {
            override fun read(url: String, maxBytes: Long, cancelled: AtomicBoolean): ByteArray {
                if (url != UpdateHttpClient.RELEASES_URL) return manifest
                entered.countDown()
                check(blocked.await(5, TimeUnit.SECONDS))
                return mixedReleaseJson.toByteArray()
            }
        }
        val repository = repository(true, check = check)
        val currentChannel = AtomicReference<UpdateCheckResult>()
        val legacy = AtomicReference<UpdateCheckResult>()
        repository.check { currentChannel.set(it) }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            repository.check(includePrerelease = false) { legacy.set(it) }
            repository.setIncludePrerelease(true)
        } finally {
            blocked.countDown()
        }
        awaitUntil { legacy.get() != null }
        assertEquals("0.3.0-beta.1", repository.state.value.latest?.version)
        assertEquals("0.3.0-beta.1", (currentChannel.get() as UpdateCheckResult.UpdateAvailable).version)
        assertEquals("0.2.0", (legacy.get() as UpdateCheckResult.UpdateAvailable).version)
    }

    @Test @Config(sdk = [27])
    fun `cancelled system install keeps the verified file for retry until explicitly discarded`() {
        val fixture = readyDownload()
        val first = beginInstall(fixture.repository)
        sendInstallCancellation(first)
        awaitUntil { fixture.repository.state.value.download.phase == UpdateDownloadPhase.READY }
        val state = fixture.repository.state.value
        assertEquals(UpdateInstallOutcome.CANCELLED, state.installOutcome)
        assertEquals(7L, state.download.receivedBytes)
        assertEquals(7L, state.download.totalBytes)
        assertEquals(null, state.download.reason)
        assertTrue(fixture.file.isFile)

        val second = beginInstall(fixture.repository)
        assertTrue(first != second)
        assertEquals(2, fixture.checkpoints.get())
        assertEquals(1, fixture.download.transfers.get())
        sendInstallCancellation(second)
        awaitUntil { fixture.repository.state.value.download.phase == UpdateDownloadPhase.READY }
        fixture.repository.cancelDownload()
        assertFalse(fixture.file.exists())
        assertEquals(UpdateFailure.CANCELLED, fixture.repository.state.value.download.reason)
        assertEquals(null, fixture.repository.state.value.installOutcome)
    }

    @Test @Config(sdk = [27])
    fun `repeated startDownload keeps a cancelled ready file and ignores a late old command`() {
        val fixture = readyDownload()
        val session = beginInstall(fixture.repository)
        sendInstallCancellation(session)
        awaitUntil { fixture.repository.state.value.installOutcome == UpdateInstallOutcome.CANCELLED }
        val before = fixture.repository.state.value.download

        fixture.repository.startDownload("0.2.0")
        fixture.repository.startDownload("0.1.5")

        assertEquals(before, fixture.repository.state.value.download)
        assertEquals(UpdateInstallOutcome.CANCELLED, fixture.repository.state.value.installOutcome)
        assertTrue(fixture.file.isFile)
        assertEquals(1, fixture.download.transfers.get())
        assertEquals(1, fixture.checkpoints.get())
    }

    @Test @Config(sdk = [27])
    fun `cancelled system install rejects a corrupted cache file of the same size`() {
        val fixture = readyDownload()
        val session = beginInstall(fixture.repository)
        fixture.file.writeText("badfile")
        sendInstallCancellation(session)
        awaitUntil { fixture.repository.state.value.download.phase == UpdateDownloadPhase.FAILED }
        assertEquals(UpdateFailure.CHECKSUM_MISMATCH, fixture.repository.state.value.download.reason)
        assertFalse(fixture.file.exists())
    }

    @Test @Config(sdk = [27])
    fun `discard while checking a cancelled installation keeps the cache empty`() {
        val fixture = readyDownload()
        val session = beginInstall(fixture.repository)
        sendInstallCancellation(session)
        fixture.repository.cancelDownload()

        assertEquals(UpdateFailure.CANCELLED, fixture.repository.state.value.download.reason)
        assertEquals(null, fixture.repository.state.value.installOutcome)
        startReadyDownload(fixture.repository)
        assertFalse(fixture.file.exists())
        assertEquals(null, fixture.repository.state.value.installOutcome)
    }

    @Test @Config(sdk = [27])
    fun `channel change detaches the old session and its result cannot interrupt a new attempt`() {
        val fixture = readyDownload()
        val session = beginInstall(fixture.repository)
        val oldResult = installCancellation(session)
        fixture.repository.setIncludePrerelease(true)
        assertEquals("0.3.0-beta.1", fixture.repository.state.value.latest?.version)
        assertEquals(UpdateFailure.RELEASE_CHANGED, fixture.repository.state.value.download.reason)
        assertFalse(fixture.file.exists())
        assertFalse(context.getSharedPreferences("update-install", Context.MODE_PRIVATE).contains("token"))
        awaitUntil { context.packageManager.packageInstaller.getSessionInfo(session) == null }

        fixture.repository.setIncludePrerelease(false)
        startReadyDownload(fixture.repository)
        val nextSession = beginInstall(fixture.repository)
        UpdateInstallReceiver().onReceive(context, oldResult)
        assertEquals(UpdateDownloadPhase.INSTALLING, fixture.repository.state.value.download.phase)
        assertEquals(null, fixture.repository.state.value.installOutcome)
        sendInstallCancellation(nextSession)
        awaitUntil { fixture.repository.state.value.download.phase == UpdateDownloadPhase.READY }
    }

    @Test fun `failed download deletes its private partial file and stale version never downloads`() {
        val download = FakeHttp("", manifest)
        val repository = repository(true, download = download)
        repository.check()
        awaitUntil { repository.state.value.check.phase == UpdateCheckPhase.SUCCEEDED }
        repository.startDownload("0.1.5")
        assertEquals(UpdateFailure.RELEASE_CHANGED, repository.state.value.download.reason)
        assertEquals(0, download.transfers.get())
        repository.startDownload("0.2.0")
        awaitUntil { repository.state.value.download.phase == UpdateDownloadPhase.FAILED }
        assertEquals(UpdateFailure.CHECKSUM_MISMATCH, repository.state.value.download.reason)
        assertEquals(1, download.transfers.get())
        assertTrue(java.io.File(context.cacheDir, "app-updates").listFiles().orEmpty().isEmpty())
    }

    @Test fun `cancel interrupts an active download and removes its partial file`() {
        val download = FakeHttp("", manifest, blockDownload = true)
        val repository = repository(true, download = download)
        repository.check()
        awaitUntil { repository.state.value.check.phase == UpdateCheckPhase.SUCCEEDED }
        repository.startDownload("0.2.0")
        awaitUntil { download.transfers.get() == 1 }
        repository.cancelDownload()
        awaitUntil { java.io.File(context.cacheDir, "app-updates").listFiles().orEmpty().isEmpty() }
        assertEquals(UpdateFailure.CANCELLED, repository.state.value.download.reason)
    }

    @Test fun `late old start command does not replace the current download state`() {
        val validManifest = manifest.toString(Charsets.UTF_8).replace("a".repeat(64), sha256("testapk".toByteArray()))
            .replace("b".repeat(64), sha256(signature.toByteArray())).toByteArray()
        val download = FakeHttp("", validManifest, blockDownload = true)
        val repository = repository(true, check = FakeHttp(releaseJson, validManifest), download = download)
        repository.check()
        awaitUntil { repository.state.value.check.phase == UpdateCheckPhase.SUCCEEDED }
        repository.startDownload("0.2.0")
        try {
            awaitUntil { download.transfers.get() == 1 }
            repository.startDownload("0.1.5")

            assertEquals(UpdateDownloadPhase.DOWNLOADING, repository.state.value.download.phase)
            assertEquals("0.2.0", repository.state.value.download.version)
            assertEquals(null, repository.state.value.download.reason)
        } finally {
            repository.cancelDownload()
        }
    }

    private fun repository(
        releaseBuild: Boolean,
        check: UpdateHttpClient = FakeHttp(releaseJson, manifest),
        download: UpdateHttpClient = FakeHttp("", manifest),
        now: () -> Long = System::currentTimeMillis,
        currentVersion: String = "0.1.0",
        beforeInstall: ((Result<Unit>) -> Unit) -> Unit = { it(Result.success(Unit)) },
    ): AppUpdateRepository = AppUpdateRepository(
        context = context,
        currentVersion = currentVersion,
        releaseBuild = releaseBuild,
        beforeInstall = beforeInstall,
        checkHttp = check,
        downloadHttp = download,
        now = now,
    ).also(repositories::add)

    private fun awaitUntil(condition: () -> Boolean) {
        val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5)
        while (!condition()) {
            if (System.nanoTime() >= deadline) throw AssertionError("Timed out waiting for update state")
            idleMainFor(10)
            Thread.sleep(1)
        }
    }

    private fun idleMainFor(milliseconds: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(milliseconds))
    }

    private fun preferences() =
        context.getSharedPreferences("release-check-v1", Context.MODE_PRIVATE)

    private data class ReadyDownload(val repository: AppUpdateRepository, val download: FakeHttp, val file: File,
        val checkpoints: AtomicInteger)

    private fun readyDownload(): ReadyDownload {
        val packageManager = shadowOf(context.packageManager)
        packageManager.setCanRequestPackageInstalls(true)
        val cache = File(context.cacheDir, "app-updates")
        val validManifest = manifest.toString(Charsets.UTF_8).replace("a".repeat(64), sha256("testapk".toByteArray()))
            .replace("b".repeat(64), sha256(signature.toByteArray())).toByteArray()
        val download = FakeHttp("", validManifest, onTransfer = {
            val part = cache.listFiles().orEmpty().single { it.extension == "part" }
            registerArchive(part)
        })
        val checkpoints = AtomicInteger()
        val repository = repository(true, check = FakeHttp(mixedReleaseJson, validManifest), download = download,
            beforeInstall = { callback -> checkpoints.incrementAndGet(); callback(Result.success(Unit)) })
        repository.check()
        awaitUntil { repository.state.value.check.phase == UpdateCheckPhase.SUCCEEDED }
        return ReadyDownload(repository, download, startReadyDownload(repository), checkpoints)
    }

    private fun startReadyDownload(repository: AppUpdateRepository): File {
        repository.startDownload("0.2.0")
        awaitUntil { repository.state.value.download.phase == UpdateDownloadPhase.READY ||
            repository.state.value.download.phase == UpdateDownloadPhase.FAILED }
        assertEquals(repository.state.value.download.reason?.name, UpdateDownloadPhase.READY, repository.state.value.download.phase)
        return File(context.cacheDir, "app-updates").listFiles().orEmpty().single { it.extension == "apk" }.also(::registerArchive)
    }

    private fun registerArchive(file: File) {
        shadowOf(context.packageManager).setPackageArchiveInfo(file.absolutePath, PackageInfo().apply {
            packageName = OFFICIAL_PACKAGE
            versionName = "0.2.0"
            versionCode = 2
            signatures = arrayOf(signature)
            applicationInfo = ApplicationInfo().apply { minSdkVersion = 26 }
        })
    }

    private fun beginInstall(repository: AppUpdateRepository): Int {
        val installer = context.packageManager.packageInstaller
        var committed: Int? = null
        val callback = object : PackageInstaller.SessionCallback() {
            override fun onCreated(sessionId: Int) = Unit
            override fun onBadgingChanged(sessionId: Int) = Unit
            override fun onActiveChanged(sessionId: Int, active: Boolean) = Unit
            override fun onProgressChanged(sessionId: Int, progress: Float) = Unit
            override fun onFinished(sessionId: Int, success: Boolean) { if (success) committed = sessionId }
        }
        // The shadow signals commit through SessionCallback; deliver the installer result separately.
        installer.registerSessionCallback(callback, Handler(Looper.getMainLooper()))
        try {
            repository.install()
            awaitUntil { committed != null || repository.state.value.download.phase == UpdateDownloadPhase.FAILED }
            assertEquals(repository.state.value.download.reason?.name, UpdateDownloadPhase.INSTALLING, repository.state.value.download.phase)
            val prefs = context.getSharedPreferences("update-install", Context.MODE_PRIVATE)
            return checkNotNull(committed).also { assertEquals(it, prefs.getInt("session", -1)) }
        } finally {
            installer.unregisterSessionCallback(callback)
        }
    }

    private fun sendInstallCancellation(session: Int) {
        UpdateInstallReceiver().onReceive(context, installCancellation(session))
    }

    private fun installCancellation(session: Int): Intent {
        val prefs = context.getSharedPreferences("update-install", Context.MODE_PRIVATE)
        return Intent("$OFFICIAL_PACKAGE.UPDATE_RESULT")
            .putExtra("token", prefs.getString("token", null))
            .putExtra(PackageInstaller.EXTRA_SESSION_ID, session)
            .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE_ABORTED)
    }

    private class FakeHttp(
        private val releases: String,
        private val manifest: ByteArray = ByteArray(0),
        private val blockDownload: Boolean = false,
        private val onTransfer: () -> Unit = {},
    ) : UpdateHttpClient() {
        val calls = AtomicInteger()
        val transfers = AtomicInteger()

        override fun transfer(url: String, limit: Long, expectedHash: String?, output: java.io.OutputStream,
            cancelled: AtomicBoolean, progress: (Long) -> Unit) {
            transfers.incrementAndGet()
            onTransfer()
            if (blockDownload) {
                while (!cancelled.get()) Thread.sleep(1)
            }
            copyUpdateBytes("testapk".byteInputStream(), output, limit, expectedHash, cancelled, progress)
        }

        override fun read(
            url: String,
            maxBytes: Long,
            cancelled: AtomicBoolean,
        ): ByteArray {
            calls.incrementAndGet()
            return if (url == UpdateHttpClient.RELEASES_URL) releases.toByteArray()
            else manifest
        }
    }

    private companion object {
        const val OFFICIAL_PACKAGE = "tech.musxi.player"
        val signature = Signature(byteArrayOf(1, 2, 3, 4))
        fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
            .digest(bytes).joinToString("") { "%02x".format(it) }
        const val releasePage =
            "https://github.com/qwt1011/Musxi-Player-Android/releases/tag/v0.2.0"
        const val manifestUrl =
            "https://github.com/qwt1011/Musxi-Player-Android/releases/download/v0.2.0/update-manifest.json"
        const val apkUrl =
            "https://github.com/qwt1011/Musxi-Player-Android/releases/download/v0.2.0/Musxi-Player-0.2.0.apk"

        val manifest =
            ("{\"schemaVersion\":1,\"packageName\":\"tech.musxi.player\"," +
                "\"versionName\":\"0.2.0\",\"versionCode\":2,\"minSdk\":26," +
                "\"assetName\":\"Musxi-Player-0.2.0.apk\",\"bytes\":7," +
                "\"sha256\":\"${"a".repeat(64)}\"," +
                "\"signerSha256\":\"${"b".repeat(64)}\"}")
                .toByteArray(Charsets.UTF_8)

        val releaseJson =
            """[
              {
                "id": 7,
                "tag_name": "v0.2.0",
                "html_url": "$releasePage",
                "body": "Release notes",
                "prerelease": false,
                "draft": false,
                "published_at": "2026-11-01T00:00:00Z",
                "assets": [
                  {
                    "id": 8,
                    "name": "update-manifest.json",
                    "size": ${manifest.size},
                    "browser_download_url": "$manifestUrl",
                    "state": "uploaded"
                  },
                  {
                    "id": 9,
                    "name": "Musxi-Player-0.2.0.apk",
                    "size": 7,
                    "browser_download_url": "$apkUrl",
                    "state": "uploaded"
                  }
                ]
              }
            ]""".trimIndent()
        val prereleaseRow = """{"id":10,"tag_name":"v0.3.0-beta.1",
            "html_url":"https://github.com/qwt1011/Musxi-Player-Android/releases/tag/v0.3.0-beta.1",
            "prerelease":true,"draft":false,"assets":[]}"""
        val mixedReleaseJson = releaseJson.dropLast(1) + ",$prereleaseRow]"
    }
}
