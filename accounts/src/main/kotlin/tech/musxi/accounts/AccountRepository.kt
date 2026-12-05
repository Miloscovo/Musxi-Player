package tech.musxi.accounts

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import tech.musxi.core.account.*
import tech.musxi.core.library.*
import tech.musxi.core.lyrics.*
import tech.musxi.core.diagnostics.*
import tech.musxi.neteaseloginpoc.NeteaseApi
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ExecutorService
import java.util.concurrent.ConcurrentHashMap

/** Process-owned login execution. Activities receive state, never platform credentials. */
class AccountRepository internal constructor(
    context: Context,
    private val driverOverrides: Map<Platform, PlatformDriver>?,
    private val queue: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor(),
    private val accountQueues: Map<Platform, ScheduledExecutorService> = Platform.entries.associateWith {
        Executors.newSingleThreadScheduledExecutor()
    },
    private val membershipQueues: Map<Platform, ExecutorService> = Platform.entries.associateWith {
        Executors.newSingleThreadExecutor()
    },
    elapsedNow: () -> Long = SystemClock::elapsedRealtime,
    epochNow: () -> Long = System::currentTimeMillis,
    private val observeNetwork: Boolean = true,
    private val browserLogout: ((Boolean) -> Unit) -> Unit = { done ->
        tech.musxi.neteaseloginpoc.WebLoginSession.clear(context.applicationContext) { done(it) }
    },
    private val officialLoginCompleted: (Platform, Long) -> Unit = { _, _ -> },
    private val officialLoginLaunching: (Platform, Long) -> Unit = { _, _ -> },
    private val officialLoginDiagnostic: (String) -> Unit = {},
) {
    constructor(context: Context, officialLoginCompleted: (Platform, Long) -> Unit = { _, _ -> },
        officialLoginLaunching: (Platform, Long) -> Unit = { _, _ -> },
        officialLoginDiagnostic: (String) -> Unit = {}) :
        this(context, null, officialLoginCompleted = officialLoginCompleted, officialLoginLaunching = officialLoginLaunching,
            officialLoginDiagnostic = officialLoginDiagnostic)
    private val app = context.applicationContext
    val settingsRepository = AppSettingsRepository(app,
        onRecommendationsEnabledChanged = { recommendationsBrowser.setEnabled(it) })
    private val playbackPreferences = app.getSharedPreferences("playback-preferences-v1", Context.MODE_PRIVATE)
    private val coordinator = AccountCoordinator()
    val states: StateFlow<Map<Platform, AccountState>> = coordinator.states
    private val gate = Any()
    private val platformGates = Platform.entries.associateWith { Any() }
    private val recoveryGate = AccountRecoveryGate(elapsedNow)
    private val verificationHistory = AccountVerificationHistory(epochNow)
    val verification: StateFlow<Map<Platform, AccountVerification>> = verificationHistory.states
    private val recoveryTasks = mutableMapOf<Platform, Pair<Long, Runnable>>() // holds gate
    @Volatile private var networkValidated: Boolean? = null
    private val membershipRequests = mutableMapOf<Platform, Long>() // every access holds gate
    private val membershipRefreshGate = MembershipRefreshGate(SystemClock::elapsedRealtime)
    private val playbackSearch = Executors.newFixedThreadPool(2)
    private val requests = RequestLanes(queue, Executors.newSingleThreadExecutor(), playbackSearch)
    private val main = Handler(Looper.getMainLooper())
    private val requestMetrics = RequestMetrics(SystemClock::elapsedRealtime)

    /** Bounded in-memory aggregates, with fixed platform/operation labels only. */
    fun requestTimingSnapshot(): List<RequestMetricSummary> = requestMetrics.snapshot()
    fun clearRequestTimings() = requestMetrics.clear()

    enum class DefaultAudioQuality { STANDARD, HIGH, LOSSLESS, BEST }
    fun defaultAudioQuality(): DefaultAudioQuality = DefaultAudioQuality.valueOf(settingsRepository.settings.value.defaultQuality.name)

    /** Applies to subsequent resolutions; a saved explicit platform choice has priority. */
    fun setDefaultAudioQuality(value: DefaultAudioQuality) {
        settingsRepository.setDefaultQuality(tech.musxi.core.playback.PreferredAudioQuality.valueOf(value.name))
    }

    fun clearPreferredQuality(platform: Platform) {
        playbackPreferences.edit().remove(qualityPreferenceKey(platform)).apply()
    }

    fun preferredQuality(platform: Platform): String {
        val prefix = platform.name.lowercase()
        return playbackPreferences.getString(qualityPreferenceKey(platform), null)
            ?.takeIf { tech.musxi.core.playback.PlaybackQualities.name(it) != null && it.startsWith("$prefix:") }
            ?: "$prefix:" + when (defaultAudioQuality()) {
                DefaultAudioQuality.BEST -> "best"
                DefaultAudioQuality.STANDARD -> if (platform == Platform.KUGOU) "128" else "standard"
                DefaultAudioQuality.HIGH -> when (platform) { Platform.KUGOU -> "320"; Platform.NETEASE -> "exhigh"; else -> "high" }
                DefaultAudioQuality.LOSSLESS -> if (platform == Platform.KUGOU) "flac" else "lossless"
            }
    }

    fun rememberPreferredQuality(platform: Platform, qualityId: String) {
        require(qualityId.startsWith("${platform.name.lowercase()}:") && qualityId.length <= 64 && qualityId.none(Char::isISOControl))
        playbackPreferences.edit().putString(qualityPreferenceKey(platform), qualityId).apply()
    }

    private fun qualityPreferenceKey(platform: Platform) = "quality.${platform.name.lowercase()}"
    private val contentMetadataCache = ContentMetadataCache(app.noBackupFilesDir)
    private val libraryCaches: Map<Platform, LibraryPageStore> = contentMetadataCache.libraryPages
    private val cacheQueue = Executors.newSingleThreadExecutor()
    private val lyricsCacheStore = contentMetadataCache.lyrics
    private val lyricsBindings = Platform.entries.associateWith {
        FileLyricsBindingStore(java.io.File(app.noBackupFilesDir, "lyrics-bindings-${it.name.lowercase()}-v1"))
    }
    private val playbackJournals = Platform.entries.associateWith { platform ->
        tech.musxi.core.playback.FilePlaybackJournalStore(java.io.File(app.noBackupFilesDir,
            "playback-journal-${platform.name.lowercase()}-v1"), platform)
    }
    // User arrangement preferences survive metadata-cache clearing and account logout.
    private val playlistOrders = Platform.entries.associateWith { platform ->
        FilePlaylistOrderStore(java.io.File(app.filesDir, "playlist-order-${platform.name.lowercase()}-v1"), platform)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val temporaryImage = TemporaryLoginImage(app)
    private val drivers by lazy {
        driverOverrides ?: mapOf(Platform.KUGOU to KugouDriver(app), Platform.QQ to QqDriver(app),
            Platform.NETEASE to NeteaseDriver(app))
    }
    private val sessions = mutableMapOf<Platform, Any>() // every access holds gate
    private class Pending(val token: Long, val request: LoginRequest, val deadline: Long) {
        @Volatile var launched = false
    }
    // Different keys have different workers; all operations on a key stay on its account worker.
    private val pending = ConcurrentHashMap<Platform, Pending>()
    private val pollTasks = ConcurrentHashMap<Platform, Pair<Long, java.util.concurrent.ScheduledFuture<*>>>()
    private val deadlines = mutableMapOf<Platform, Pair<Long, Runnable>>() // holds gate
    private class ProfileRefresh(val generation: Long, val callbacks: MutableList<(Result<Unit>) -> Unit>) {
        @Volatile var completed = false
        var finished = false // holds gate; timed out I/O may still own the worker
        lateinit var timeout: Runnable
    }
    private val profileRefreshes = mutableMapOf<Platform, ProfileRefresh>() // holds gate
    private val pollChecks = mutableSetOf<Platform>() // holds gate
    private val disconnecting = mutableSetOf<Platform>() // holds gate
    @Volatile private var foreground = false
    // Process-owned even when the UI facade has never been opened. HTTP runs only on workers.
    private val recommendationsBrowser = buildRecommendationsBrowser()

    init {
        if (observeNetwork) observeNetworkRecovery()
        val tokens = Platform.entries.associateWith { coordinator.restore(it, null) }
        tokens.forEach { (platform, token) ->
            armDeadline(platform, token)
            accountQueues.getValue(platform).execute {
                if (platform == Platform.NETEASE) runCatching { temporaryImage.clear() }
                loadRestore(platform, token)?.invoke()
            }
        }
    }

    fun restore(platform: Platform) {
        restore(platform, expectedRecovery = null)
    }

    private fun restore(platform: Platform, expectedRecovery: AccountState?) {
        val initial = accountTransition(platform) {
            val current = states.value.getValue(platform)
            if (platform in disconnecting) return@accountTransition null
            if (current.phase in activePhases) return@accountTransition null
            if (profileRefreshes[platform]?.let { it.generation == current.generation && !it.finished } == true)
                return@accountTransition null
            if (expectedRecovery != null) {
                if (!foreground || !recoveryNetworkAvailable() || current.generation != expectedRecovery.generation ||
                    !recoveryGate.accept(current)) return@accountTransition null
            } else recoveryGate.recordAttempt(platform)
            cancelRecovery(platform)
            coordinator.restore(platform, current.profile)
        } ?: return
        armDeadline(platform, initial)
        accountQueues.getValue(platform).execute {
            loadRestore(platform, initial, allowRecovery = expectedRecovery == null)?.invoke()
        }
    }

    private fun loadRestore(platform: Platform, initial: Long, allowRecovery: Boolean = true): (() -> Unit)? {
        var token = initial
        return try {
            val driver = drivers.getValue(platform)
            val saved = driver.load()
            if (!coordinator.isCurrent(platform, token)) return null
            if (saved == null) clearLibraryCache(platform)
            accountTransition(platform) {
                if (!coordinator.isCurrent(platform, token)) return@accountTransition
                if (saved == null) {
                    sessions.remove(platform); coordinator.disconnect(platform)
                    verificationHistory.clear(platform); cancelDeadline(platform); return@accountTransition
                }
                sessions[platform] = saved
                recoveryGate.recordAttempt(platform)
                token = coordinator.restore(platform, profile(platform, driver.identity(saved)))
            }
            if (saved == null || !coordinator.isCurrent(platform, token)) return null
            armDeadline(platform, token)
            val existing = requireNotNull(saved)
            val verify: () -> Unit = verify@{
                if (!coordinator.isCurrent(platform, token)) return@verify
                if (!allowRecovery && (!foreground || !recoveryNetworkAvailable())) {
                    fail(platform, token, AccountError.NETWORK)
                    return@verify
                }
                try {
                    val verified = driver.verify(existing)
                    if (!coordinator.isCurrent(platform, token)) return@verify
                    if (driver.identity(existing).id != driver.identity(verified).id)
                        clearLibraryCache(platform)
                    synchronized(platformGates.getValue(platform)) {
                        if (!coordinator.isCurrent(platform, token)) return@verify
                        driver.save(verified)
                        synchronized(gate) {
                            sessions[platform] = verified
                            coordinator.connected(platform, token, profile(platform, driver.identity(verified)))
                            verificationHistory.succeeded(platform)
                            cancelDeadline(platform)
                        }
                    }
                    refreshMembership(platform)
                } catch (failure: Exception) {
                    fail(platform, token, failure)
                    if (allowRecovery) requestNetworkRecovery()
                }
            }
            verify
        } catch (failure: Exception) { fail(platform, token, failure); null }
    }

    /**
     * Returns whether the request was accepted for asynchronous launch.
     * Launch callback must be invoked by the currently visible Activity; URI stays out of state.
     */
    fun connectOfficial(platform: Platform, launch: (Intent) -> Unit): Boolean {
        return connectOfficial(platform, reauthenticate = false, launch)
    }

    fun reauthenticateOfficial(platform: Platform, launch: (Intent) -> Unit): Boolean {
        return connectOfficial(platform, reauthenticate = true, launch)
    }

    private fun connectOfficial(platform: Platform, reauthenticate: Boolean, launch: (Intent) -> Unit): Boolean {
        require(platform != Platform.NETEASE)
        val token = begin(platform, reauthenticate) ?: return false
        accountQueues.getValue(platform).execute {
            try {
                if (!coordinator.isCurrent(platform, token)) return@execute
                val request = drivers.getValue(platform).create()
                accountTransition(platform) {
                    if (!coordinator.isCurrent(platform, token)) return@accountTransition
                    pending[platform] = Pending(token, request, SystemClock.elapsedRealtime() + ATTEMPT_MS)
                    coordinator.awaiting(platform, token)
                }
                main.post {
                    if (!coordinator.isCurrent(platform, token)) return@post
                    if (!foreground) { cancel(platform); return@post }
                    try {
                        officialLoginLaunching(platform, token)
                        launch(requireNotNull(request.launch))
                        pending[platform]?.takeIf { it.token == token }?.launched = true
                    }
                    catch (_: Exception) { fail(platform, token, AccountError.OPEN_FAILED) }
                }
                schedulePoll(platform, token)
            } catch (failure: Exception) { fail(platform, token, failure) }
        }
        return true
    }

    /** One browser attempt at a time. Cookie data is forwarded directly into the platform module. */
    internal fun beginWebLogin(reauthenticate: Boolean = false): Long? = begin(Platform.NETEASE, reauthenticate)?.also {
        val token = it
        accountQueues.getValue(Platform.NETEASE).execute {
            if (coordinator.isCurrent(Platform.NETEASE, token)) runCatching { temporaryImage.clear() }
        }
        coordinator.awaiting(Platform.NETEASE, it)
    }

    fun connectNeteaseScanner(launch: (Intent) -> Unit) {
        connectNeteaseScanner(reauthenticate = false, launch)
    }

    fun reauthenticateNeteaseScanner(launch: (Intent) -> Unit) {
        connectNeteaseScanner(reauthenticate = true, launch)
    }

    private fun connectNeteaseScanner(reauthenticate: Boolean, launch: (Intent) -> Unit) {
        val platform = Platform.NETEASE
        val token = begin(platform, reauthenticate) ?: return
        accountQueues.getValue(platform).execute {
            try {
                val request = drivers.getValue(platform).create()
                if (!coordinator.isCurrent(platform, token)) return@execute
                temporaryImage.save((request.opaque as NeteaseApi.Attempt).authorizationUrl, token)
                synchronized(platformGates.getValue(platform)) {
                    if (!coordinator.isCurrent(platform, token)) { temporaryImage.clear(token); return@execute }
                    synchronized(gate) {
                        pending[platform] = Pending(token, request, SystemClock.elapsedRealtime() + ATTEMPT_MS)
                        coordinator.awaiting(platform, token)
                    }
                }
                main.post {
                    if (!coordinator.isCurrent(platform, token)) return@post
                    if (!foreground) { cancel(platform); return@post }
                    try { launch(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("orpheus://nm/base/scan"))
                        .setPackage("com.netease.cloudmusic")) }
                    catch (_: Exception) { fail(platform, token, AccountError.OPEN_FAILED) }
                }
                schedulePoll(platform, token)
            } catch (failure: Exception) { fail(platform, token, failure) }
        }
    }

    internal fun completeWebLogin(token: Long, header: String) {
        if (!coordinator.verifying(Platform.NETEASE, token)) return
        accountQueues.getValue(Platform.NETEASE).execute {
            try {
                val session = drivers.getValue(Platform.NETEASE).importBrowserSession(header)
                finish(Platform.NETEASE, token, session, null)
            } catch (failure: Exception) { fail(Platform.NETEASE, token, failure) }
        }
    }

    internal fun isWebLoginCurrent(token: Long) = coordinator.isCurrent(Platform.NETEASE, token)

    internal fun cancelWebLogin(token: Long) {
        accountTransition(Platform.NETEASE) {
            if (coordinator.isCurrent(Platform.NETEASE, token)) cancel(Platform.NETEASE)
        }
    }

    fun cancel(platform: Platform) {
        val cancelled = accountTransition(platform) {
            if (platform in disconnecting) return@accountTransition null
            val old = states.value.getValue(platform).generation
            coordinator.cancel(platform)
            cancelDeadline(platform)
            retireProfileRefresh(platform)
            old
        } ?: return
        accountQueues.getValue(platform).execute {
            if (pending[platform]?.token == cancelled) pending.remove(platform)
            if (pollTasks[platform]?.first == cancelled) pollTasks.remove(platform)?.second?.cancel(false)
            if (platform == Platform.NETEASE) runCatching { temporaryImage.clear(cancelled) }
        }
    }

    /** Report disconnected only once private storage cleanup has succeeded. */
    fun disconnect(platform: Platform) {
        val token = accountTransition(platform) {
            cancelDeadline(platform)
            cancelRecovery(platform)
            retireProfileRefresh(platform)
            disconnecting += platform
            coordinator.cancel(platform); coordinator.begin(platform)
        }
        accountQueues.getValue(platform).execute {
            try {
                if (!coordinator.isCurrent(platform, token)) return@execute
                clearLibraryCache(platform)
                synchronized(platformGates.getValue(platform)) {
                    if (!coordinator.isCurrent(platform, token)) return@execute
                    if (platform == Platform.NETEASE) tech.musxi.neteaseloginpoc.WebLoginSession.markForClear(app)
                    drivers.getValue(platform).clear()
                    if (platform == Platform.NETEASE) temporaryImage.clear()
                    pending.remove(platform)
                    synchronized(gate) {
                        sessions.remove(platform)
                        if (platform != Platform.NETEASE) completeDisconnect(platform)
                    }
                }
                if (platform == Platform.NETEASE) browserLogout { cleared ->
                    accountTransition(platform) {
                        if (coordinator.isCurrent(platform, token)) {
                            if (cleared) completeDisconnect(platform)
                            else {
                                disconnecting.remove(platform)
                                coordinator.fail(platform, token, AccountError.STORAGE)
                                verificationHistory.failed(platform, AccountError.STORAGE)
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                synchronized(gate) {
                    if (coordinator.isCurrent(platform, token)) disconnecting.remove(platform)
                }
                fail(platform, token, AccountError.STORAGE)
            }
        }
    }

    private fun completeDisconnect(platform: Platform) {
        disconnecting.remove(platform)
        coordinator.disconnect(platform)
        verificationHistory.clear(platform)
        cancelRecovery(platform)
    }

    fun setForeground(visible: Boolean) {
        val returning = visible && !foreground
        foreground = visible
        if (returning) Platform.entries.forEach { refreshMembership(it, force = false) }
        if (returning) requestNetworkRecovery()
        if (!visible) synchronized(gate) { Platform.entries.forEach(::cancelRecovery) }
        if (visible) Platform.entries.forEach(::checkNow)
    }

    fun checkNow(platform: Platform) {
        synchronized(gate) { if (!pollChecks.add(platform)) return }
        accountQueues.getValue(platform).execute {
            try { pending[platform]?.let { poll(platform, it.token) } }
            finally { synchronized(gate) { pollChecks.remove(platform) } }
        }
    }

    /** One attempt per foreground/network event, with a per-platform cooldown. No retry loop. */
    private fun requestNetworkRecovery() = synchronized(gate) {
        if (!foreground || !recoveryNetworkAvailable()) return@synchronized
        Platform.entries.forEach { platform ->
            val state = states.value.getValue(platform)
            val delay = recoveryGate.delayUntilAllowed(state) ?: return@forEach
            if (recoveryTasks[platform]?.first == state.generation) return@forEach
            cancelRecovery(platform)
            val task = Runnable {
                synchronized(gate) {
                    if (recoveryTasks[platform]?.first != state.generation) return@Runnable
                    recoveryTasks.remove(platform)
                }
                restore(platform, state)
            }
            recoveryTasks[platform] = state.generation to task
            main.postDelayed(task, delay)
        }
    }

    private fun cancelRecovery(platform: Platform) {
        recoveryTasks.remove(platform)?.second?.let(main::removeCallbacks)
    }

    /** Read the current default network, including when an older callback is still queued. */
    private fun recoveryNetworkAvailable(): Boolean {
        if (!observeNetwork) return true
        return runCatching {
            val manager = app.getSystemService(ConnectivityManager::class.java) ?: return@runCatching false
            manager.getNetworkCapabilities(manager.activeNetwork)
                ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        }.getOrDefault(false)
    }

    private fun observeNetworkRecovery() {
        val manager = app.getSystemService(ConnectivityManager::class.java) ?: return
        fun changed() { main.post {
            val validated = recoveryNetworkAvailable()
            val recovered = validated && networkValidated != true
            networkValidated = validated
            if (recovered) requestNetworkRecovery()
        } }
        runCatching {
            manager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = changed()
                override fun onLost(network: Network) = changed()
            })
            changed()
        }
    }

    /** Optional, read-only entitlement metadata must never invalidate a verified login. */
    fun refreshMembership(platform: Platform, force: Boolean = true) {
        val generation = synchronized(gate) {
            val state = states.value.getValue(platform)
            if (state.phase != AccountPhase.CONNECTED || membershipRequests[platform] == state.generation) return
            if (!membershipRefreshGate.accept(platform, state.generation, force)) return
            state.generation.also { membershipRequests[platform] = it }
        }
        membershipQueues.getValue(platform).execute {
            val value = runCatching {
                drivers.getValue(platform).membership(sessionSnapshot(platform, generation))
            }.getOrDefault(Membership())
            main.post {
                synchronized(gate) {
                    if (membershipRequests[platform] == generation) {
                        membershipRequests.remove(platform)
                        coordinator.membership(platform, generation, value)
                    }
                }
            }
        }
    }

    private fun begin(platform: Platform, reauthenticate: Boolean = false): Long? = accountTransition(platform) {
        val state = states.value.getValue(platform)
        if (reauthenticate) {
            val token = coordinator.reauthenticate(platform) ?: return@accountTransition null
            retireProfileRefresh(platform)
            cancelRecovery(platform)
            armDeadline(platform, token, ATTEMPT_MS)
            return@accountTransition token
        }
        if (state.phase in activePhases || state.phase == AccountPhase.CONNECTED || state.profile != null)
            return@accountTransition null
        coordinator.begin(platform).also { armDeadline(platform, it, ATTEMPT_MS) }
    }

    private fun schedulePoll(platform: Platform, token: Long) {
        if (!coordinator.isCurrent(platform, token)) return
        pollTasks.remove(platform)?.second?.cancel(false)
        pollTasks[platform] = token to accountQueues.getValue(platform).schedule({ poll(platform, token) }, 2500, TimeUnit.MILLISECONDS)
    }

    private fun poll(platform: Platform, token: Long) {
        if (!coordinator.isCurrent(platform, token)) return
        if (pollTasks[platform]?.first == token) pollTasks.remove(platform)?.second?.cancel(false)
        val attempt = pending[platform]?.takeIf { it.token == token } ?: return
        if (SystemClock.elapsedRealtime() >= attempt.deadline) {
            pending.remove(platform)
            fail(platform, token, AccountError.TIMEOUT)
            return
        }
        // Kugou has no callback. Only this user-launched, deadline-bound attempt keeps polling.
        if (!foreground && !(platform == Platform.KUGOU && attempt.launched)) return
        try {
            if (platform == Platform.KUGOU) officialLoginDiagnostic("POLL")
            val result = drivers.getValue(platform).poll(attempt.request)
            if (platform == Platform.KUGOU) officialLoginDiagnostic(when (result) {
                is PollResult.Complete -> "AUTHORIZED"
                PollResult.Waiting -> "WAITING"
                PollResult.Expired -> "EXPIRED"
                PollResult.Refused -> "REFUSED"
            })
            when (result) {
                is PollResult.Complete -> {
                    if (coordinator.verifying(platform, token)) finish(platform, token, result.session, attempt.deadline)
                    if (pending.remove(platform, attempt) && platform == Platform.KUGOU && attempt.launched) {
                        main.post {
                            val state = states.value.getValue(platform)
                            if (state.generation == token && state.phase == AccountPhase.CONNECTED)
                                runCatching { officialLoginCompleted(platform, token) }
                        }
                    }
                }
                PollResult.Waiting -> schedulePoll(platform, token)
                PollResult.Expired -> { pending.remove(platform); fail(platform, token, AccountError.TIMEOUT) }
                PollResult.Refused -> { pending.remove(platform); fail(platform, token, AccountError.REJECTED) }
            }
        } catch (failure: Exception) {
            // No indefinite automatic retries on security/protocol failures.
            pending.remove(platform)
            fail(platform, token, failure)
        }
    }

    private fun finish(platform: Platform, token: Long, session: Any, deadline: Long?) {
        if (!coordinator.isCurrent(platform, token)) return
        val driver = drivers.getValue(platform)
        val verified = driver.verify(session)
        val candidateId = driver.identity(session).id
        check(candidateId.isBlank() || candidateId == driver.identity(verified).id) { "Verified account mismatch" }
        synchronized(platformGates.getValue(platform)) {
            if (!coordinator.isCurrent(platform, token)) return
            if (deadline != null && SystemClock.elapsedRealtime() >= deadline) {
                fail(platform, token, AccountError.TIMEOUT); return
            }
            driver.save(verified)
            synchronized(gate) {
                sessions[platform] = verified
                coordinator.connected(platform, token, profile(platform, driver.identity(verified)))
                verificationHistory.succeeded(platform)
                cancelDeadline(platform)
            }
            if (platform == Platform.NETEASE) runCatching { temporaryImage.clear(token) }
        }
        // Cache readers/writers bind to the committed owner and generation. Never erase rollback data for a candidate.
        refreshMembership(platform)
    }

    /** Audio and bounded playback searches bypass bulk reads; session and delivery fences retain account ownership. */
    internal fun <T> withNeteaseSession(work: (NeteaseApi, NeteaseApi.Session) -> T, result: (Result<T>) -> Unit,
        operation: RequestOperation = RequestOperation.OTHER, playbackSearch: Boolean = false) {
        val expected = states.value.getValue(Platform.NETEASE)
        val timing = requestMetrics.queued(Platform.NETEASE, operation)
        requests.execute(operation, playbackSearch) {
            requestMetrics.started(timing)
            var entered = false
            val response = runCatching {
                val state = states.value.getValue(Platform.NETEASE)
                if (state.phase != AccountPhase.CONNECTED || state.generation != expected.generation) throw LibraryUnavailable()
                val session = sessionSnapshot(Platform.NETEASE, expected.generation) as? NeteaseApi.Session ?: throw LibraryUnavailable()
                entered = true
                val value = work((drivers.getValue(Platform.NETEASE) as NeteaseDriver).api, session)
                val latest = states.value.getValue(Platform.NETEASE)
                if (latest.generation != expected.generation || latest.phase != AccountPhase.CONNECTED) throw LibraryUnavailable()
                value
            }
            requestMetrics.finished(timing, when {
                !entered -> RequestOutcome.REJECTED
                response.exceptionOrNull() is LibraryUnavailable -> RequestOutcome.STALE
                (response.exceptionOrNull() as? LibraryPageFailure)?.category in setOf("account_changed", "cancelled") -> RequestOutcome.STALE
                response.isSuccess -> RequestOutcome.SUCCESS
                else -> RequestOutcome.FAILED
            })
            val failure = response.exceptionOrNull()
            val expirationGeneration = invalidateExpired(Platform.NETEASE, expected.generation, failure)
            main.post {
                requestMetrics.delivered(timing)
                val latest = states.value.getValue(Platform.NETEASE)
                if (expirationGeneration != null && latest.generation == expirationGeneration
                    && latest.phase == AccountPhase.REAUTH_REQUIRED) result(response)
                else if (latest.generation != expected.generation || latest.phase != AccountPhase.CONNECTED)
                    result(Result.failure(LibraryUnavailable()))
                else result(response)
            }
        }
    }

    internal fun isNeteaseGenerationConnected(generation: Long): Boolean {
        val state = states.value.getValue(Platform.NETEASE)
        return state.phase == AccountPhase.CONNECTED && state.generation == generation
    }

    internal fun <T> withQqSession(work: (tech.musxi.qqloginpoc.QqMusicApi, tech.musxi.qqloginpoc.QqMusicApi.Session) -> T,
        result: (Result<T>) -> Unit, operation: RequestOperation = RequestOperation.OTHER,
        playbackSearch: Boolean = false) {
        val expected = states.value.getValue(Platform.QQ)
        val timing = requestMetrics.queued(Platform.QQ, operation)
        requests.execute(operation, playbackSearch) {
            requestMetrics.started(timing)
            var entered = false
            val response = runCatching {
                val state = states.value.getValue(Platform.QQ)
                if (state.phase != AccountPhase.CONNECTED || state.generation != expected.generation) throw LibraryUnavailable()
                val session = sessionSnapshot(Platform.QQ, expected.generation) as? tech.musxi.qqloginpoc.QqMusicApi.Session ?: throw LibraryUnavailable()
                entered = true
                val value = work((drivers.getValue(Platform.QQ) as QqDriver).api, session)
                val latest = states.value.getValue(Platform.QQ)
                if (latest.generation != expected.generation || latest.phase != AccountPhase.CONNECTED) throw LibraryUnavailable()
                value
            }
            requestMetrics.finished(timing, when {
                !entered -> RequestOutcome.REJECTED
                response.exceptionOrNull() is LibraryUnavailable -> RequestOutcome.STALE
                (response.exceptionOrNull() as? LibraryPageFailure)?.category in setOf("account_changed", "cancelled") -> RequestOutcome.STALE
                response.isSuccess -> RequestOutcome.SUCCESS
                else -> RequestOutcome.FAILED
            })
            val failure = response.exceptionOrNull()
            val expirationGeneration = invalidateExpired(Platform.QQ, expected.generation, failure)
            main.post {
                requestMetrics.delivered(timing)
                val latest = states.value.getValue(Platform.QQ)
                if (expirationGeneration != null && latest.generation == expirationGeneration
                    && latest.phase == AccountPhase.REAUTH_REQUIRED) result(response)
                else if (latest.generation != expected.generation || latest.phase != AccountPhase.CONNECTED)
                    result(Result.failure(LibraryUnavailable()))
                else result(response)
            }
        }
    }

    internal fun isQqGenerationConnected(generation: Long): Boolean {
        val state = states.value.getValue(Platform.QQ)
        return state.phase == AccountPhase.CONNECTED && state.generation == generation
    }

    internal fun <T> withKugouSession(work: (tech.musxi.loginpoc.KugouApi, tech.musxi.loginpoc.KugouApi.Session) -> T,
        result: (Result<T>) -> Unit, operation: RequestOperation = RequestOperation.OTHER,
        playbackSearch: Boolean = false) {
        val expected = states.value.getValue(Platform.KUGOU).generation
        val timing = requestMetrics.queued(Platform.KUGOU, operation)
        requests.execute(operation, playbackSearch) {
            requestMetrics.started(timing)
            var entered = false
            val response = runCatching {
                if (!isKugouGenerationConnected(expected)) throw LibraryUnavailable()
                val session = sessionSnapshot(Platform.KUGOU, expected) as? tech.musxi.loginpoc.KugouApi.Session ?: throw LibraryUnavailable()
                entered = true
                val value = work((drivers.getValue(Platform.KUGOU) as KugouDriver).api, session)
                if (!isKugouGenerationConnected(expected)) throw LibraryUnavailable()
                value
            }
            requestMetrics.finished(timing, when {
                !entered -> RequestOutcome.REJECTED
                response.exceptionOrNull() is LibraryUnavailable -> RequestOutcome.STALE
                (response.exceptionOrNull() as? LibraryPageFailure)?.category in setOf("account_changed", "cancelled") -> RequestOutcome.STALE
                response.isSuccess -> RequestOutcome.SUCCESS
                else -> RequestOutcome.FAILED
            })
            val expirationGeneration = invalidateExpired(Platform.KUGOU, expected, response.exceptionOrNull())
            main.post {
                requestMetrics.delivered(timing)
                val latest = states.value.getValue(Platform.KUGOU)
                if (expirationGeneration != null && latest.generation == expirationGeneration &&
                    latest.phase == AccountPhase.REAUTH_REQUIRED) result(response)
                else if (!isKugouGenerationConnected(expected)) result(Result.failure(LibraryUnavailable()))
                else result(response)
            }
        }
    }

    /** Only an explicit authentication rejection retires a business session, never a song error. */
    private fun invalidateExpired(platform: Platform, expected: Long, failure: Throwable?): Long? = accountTransition(platform) {
        if (failure !is Exception || safeErrorCode(failure) != "expired") return@accountTransition null
        if (!coordinator.invalidate(platform, expected)) return@accountTransition null
        verificationHistory.failed(platform, AccountError.EXPIRED)
        cancelRecovery(platform)
        states.value.getValue(platform).generation
    }

    // Do not retain gate during HTTP. Logout/re-auth can invalidate an in-flight snapshot immediately.
    private fun sessionSnapshot(platform: Platform, generation: Long): Any = synchronized(gate) {
        val state = states.value.getValue(platform)
        if (state.phase != AccountPhase.CONNECTED || state.generation != generation) throw LibraryUnavailable()
        sessions[platform] ?: throw LibraryUnavailable()
    }
    internal fun isKugouGenerationConnected(generation: Long): Boolean {
        val state = states.value.getValue(Platform.KUGOU)
        return state.phase == AccountPhase.CONNECTED && state.generation == generation
    }

    fun createSearchBrowser(fetch: SearchPageFetch): SearchBrowser {
        val browser = SearchBrowser({ states.value.getValue(it) }, fetch)
        scope.launch { states.collect { browser.accountChanged() } }
        return browser
    }

    /** Independent disk executor permits cached display while restore is waiting on the network. */
    fun createLibraryBrowser(fetch: LibraryPageFetch, platform: Platform = Platform.NETEASE): LibraryBrowser {
        val store = libraryCaches.getValue(platform)
        val pages = LibraryPageRequestGate(fetch, platform,
            { delay, task -> main.postDelayed({ task() }, delay) }, SystemClock::elapsedRealtime)
        val browser = LibraryBrowser({ libraryCacheIdentity(platform) }, { expected, action ->
            // All disk work and erasure share cacheQueue. Never hold the account/UI lock here.
            if (!expected.sameAttempt(libraryCacheIdentity(platform))) throw LibraryPageFailure("account_changed")
            action(store)
            if (!expected.sameAttempt(libraryCacheIdentity(platform))) throw LibraryPageFailure("account_changed")
        }, pages, { task -> cacheQueue.execute(task) }, { task -> main.post(task) }, platform = platform)
        scope.launch {
            states.map { it.getValue(platform) }.distinctUntilChanged().collect { browser.accountChanged() }
        }
        return browser
    }

    fun createPlaylistCatalog(fetch: LibraryPageFetch, platform: Platform): PlaylistCatalog {
        val browser = createLibraryBrowser(fetch, platform)
        val catalog = PlaylistCatalog(platform, browser, { playbackIdentity(platform) },
            PlaylistOrderAccess { expected, change, result -> playlistOrder(platform, expected, change, result) },
            continuationStride = if (platform == Platform.KUGOU) 30 else null)
        scope.launch { browser.state.collect { catalog.accept(it) } }
        scope.launch {
            states.map { it.getValue(platform) }.distinctUntilChanged().collect { catalog.accountChanged() }
        }
        return catalog
    }

    private fun playlistOrder(platform: Platform, expected: LibraryCacheIdentity,
        change: ((List<MediaKey>) -> List<MediaKey>)?, result: (Result<List<MediaKey>>) -> Unit) {
        cacheQueue.execute {
            val response = runCatching {
                if (expected != playbackIdentity(platform)) throw LibraryPageFailure("account_changed")
                val store = playlistOrders.getValue(platform)
                val saved = store.read(expected.owner)
                val next = change?.invoke(saved)?.toList() ?: saved
                if (expected != playbackIdentity(platform)) throw LibraryPageFailure("account_changed")
                if (change != null) store.write(expected.owner, next)
                next
            }.recoverCatching { throw LibraryPageFailure((it as? LibraryPageFailure)?.category ?: "storage") }
            main.post {
                result(if (expected == playbackIdentity(platform)) response
                    else Result.failure(LibraryPageFailure("account_changed")))
            }
        }
    }

    /** Independent disk work and account fences mirror the library browser's ownership rules. */
    fun createRecommendationsBrowser(): tech.musxi.core.recommendation.RecommendationsBrowser = recommendationsBrowser

    private fun buildRecommendationsBrowser(): tech.musxi.core.recommendation.RecommendationsBrowser {
        val browser = tech.musxi.core.recommendation.RecommendationsBrowser(::libraryCacheIdentity,
            { platform, expected, action ->
                if (expected != libraryCacheIdentity(platform)) throw LibraryPageFailure("account_changed")
                action(contentMetadataCache.recommendations.getValue(platform))
                if (expected != libraryCacheIdentity(platform)) throw LibraryPageFailure("account_changed")
            }, RecommendationRepository(this), { task -> cacheQueue.execute(task) },
            { task -> main.post(task) }, elapsed = SystemClock::elapsedRealtime,
            isEnabled = { settingsRepository.settings.value.recommendationsEnabled },
            clearCache = {
                // Try every platform even if one directory is damaged. Shared artwork and
                // library/lyrics caches are deliberately outside this operation.
                var failed = false
                contentMetadataCache.recommendations.values.forEach { store ->
                    try { store.clear() } catch (_: Exception) { failed = true }
                }
                check(!failed) { "Recommendation cache unavailable" }
            })
        scope.launch { states.collect { browser.accountChanged() } }
        return browser
    }

    /** Only the account worker waits; cacheQueue never waits for the account worker or UI. */
    private fun clearLibraryCache(platform: Platform) {
        val store = libraryCaches[platform] ?: return
        cacheQueue.submit {
            store.clear()
            contentMetadataCache.recommendations.getValue(platform).clear()
            playbackJournals.getValue(platform).clear()
            lyricsCacheStore.clearPlatform(platform)
            lyricsBindings.values.forEach { it.removePlatform(platform) }
        }.get()
    }

    /** Explicit lyrics-cache erasure preserves the user's manually saved bindings. */
    fun clearLyricsCache(result: (Result<Unit>) -> Unit = {}) {
        cacheQueue.execute {
            val response = runCatching { lyricsCacheStore.clear() }
            main.post { result(response) }
        }
    }

    /** Settings-page maintenance; deliberately separate from disconnect's destructive cleanup. */
    fun cachedContentBytes(kind: tech.musxi.core.cache.CacheKind, result: (Result<Long>) -> Unit) {
        cacheQueue.execute {
            val response = runCatching { contentMetadataCache.sizeBytes(kind) }
            main.post { result(response) }
        }
    }

    /** Clears only the selected metadata cache; does not touch accounts, bindings or journals. */
    fun clearCachedContent(kind: tech.musxi.core.cache.CacheKind, result: (Result<Unit>) -> Unit) {
        cacheQueue.execute {
            val response = runCatching { contentMetadataCache.clear(kind) }
            main.post { result(response) }
        }
    }

    fun lyricsCache(key: MediaKey, expected: LibraryCacheIdentity,
        write: ParsedLyrics? = null, result: (Result<LyricsCacheHit?>) -> Unit) {
        cacheQueue.execute {
            val response = runCatching {
                if (expected != playbackIdentity(key.platform) || (write != null && !expected.verified))
                    throw LibraryPageFailure("account_changed")
                val store = lyricsCacheStore
                if (write != null) store.write(expected.owner, key, write)
                store.read(expected.owner, key)
            }
            main.post {
                result(if (expected == playbackIdentity(key.platform)) response
                    else Result.failure(LibraryPageFailure("account_changed")))
            }
        }
    }

    fun lyricsBinding(key: MediaKey, expected: LibraryCacheIdentity,
        change: ((LyricsBinding?) -> LyricsBinding?)? = null,
        result: (Result<LyricsBinding?>) -> Unit) {
        cacheQueue.execute {
            val response = runCatching {
                if (expected != playbackIdentity(key.platform) || (change != null && !expected.verified))
                    throw LibraryPageFailure("account_changed")
                val store = lyricsBindings.getValue(key.platform)
                val next = change?.invoke(store.read(expected.owner, key)) ?: if (change == null)
                    store.read(expected.owner, key) else null
                if (next != null) {
                    val candidate = playbackIdentity(next.candidateKey.platform)
                    if (next.originalKey != key || candidate == null || candidate.owner != next.candidateOwner ||
                        (change != null && !candidate.verified) ||
                        (change != null && candidate.generation != next.candidateGeneration))
                        throw LibraryPageFailure("account_changed")
                }
                if (expected != playbackIdentity(key.platform)) throw LibraryPageFailure("account_changed")
                if (change != null) {
                    if (next == null) store.remove(expected.owner, key) else store.write(expected.owner, next)
                }
                next
            }
            main.post {
                result(if (expected == playbackIdentity(key.platform)) response
                    else Result.failure(LibraryPageFailure("account_changed")))
            }
        }
    }

    /** Opaque account ownership for public playback metadata; never exposes session material. */
    fun playbackIdentity(platform: Platform): LibraryCacheIdentity? = libraryCacheIdentity(platform)

    /** Search every retained metadata page, including pages after an eviction gap. No network request. */
    fun searchCachedPlaylist(playlist: MediaKey, query: String,
        result: (Result<CachedPlaylistSearchResult>) -> Unit) {
        if (query.length > 256 || query.any(Char::isISOControl)) {
            result(Result.failure(LibraryPageFailure("request"))); return
        }
        val expected = libraryCacheIdentity(playlist.platform)
            ?: return result(Result.failure(LibraryPageFailure("account_unavailable")))
        cacheQueue.execute {
            val response = runCatching {
                if (expected != libraryCacheIdentity(playlist.platform)) throw LibraryPageFailure("account_changed")
                CachedPlaylistSearch.search(libraryCaches.getValue(playlist.platform).readTrackPages(expected.owner, playlist), query)
            }.recoverCatching { throw LibraryPageFailure((it as? LibraryPageFailure)?.category ?: "storage") }
            main.post {
                result(if (expected == libraryCacheIdentity(playlist.platform)) response
                    else Result.failure(LibraryPageFailure("account_changed")))
            }
        }
    }

    /** Same disk queue as disconnect/identity cleanup: stale writes cannot resurrect erased data. */
    fun playbackJournal(platform: Platform, expected: LibraryCacheIdentity,
        change: ((tech.musxi.core.playback.PlaybackJournal) -> tech.musxi.core.playback.PlaybackJournal)? = null,
        result: (Result<tech.musxi.core.playback.PlaybackJournal>) -> Unit) {
        cacheQueue.execute {
            val response = runCatching {
                if (expected != playbackIdentity(platform)) throw LibraryPageFailure("account_changed")
                val store = playbackJournals.getValue(platform)
                val previous = store.read(expected.owner)
                val next = change?.invoke(previous) ?: previous
                if (expected != playbackIdentity(platform)) throw LibraryPageFailure("account_changed")
                if (change != null) store.write(expected.owner, next)
                next
            }.recoverCatching { error ->
                throw LibraryPageFailure(if (error is LibraryPageFailure) error.category else "storage")
            }
            main.post {
                result(if (expected == playbackIdentity(platform)) response
                    else Result.failure(LibraryPageFailure("account_changed")))
            }
        }
    }

    private fun libraryCacheIdentity(platform: Platform): LibraryCacheIdentity? {
        val state = states.value.getValue(platform)
        val profile = state.profile ?: return null
        if (state.phase !in setOf(AccountPhase.CONNECTED, AccountPhase.REVALIDATING,
                AccountPhase.RETRYABLE_ERROR, AccountPhase.REAUTH_REQUIRED)) return null
        val bytes = java.security.MessageDigest.getInstance("SHA-256")
            .digest((platform.name + "\u0000" + profile.id).toByteArray(Charsets.UTF_8))
        val owner = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }
        return LibraryCacheIdentity(owner, state.generation, state.phase == AccountPhase.CONNECTED)
    }

    /** Refresh display metadata without a login transition or a new account generation. */
    fun refreshProfile(platform: Platform, result: (Result<Unit>) -> Unit = {}) {
        val request = synchronized(gate) {
            val current = states.value.getValue(platform)
            if (current.phase != AccountPhase.CONNECTED) {
                main.post { result(Result.failure(LibraryUnavailable())) }; return
            }
            profileRefreshes[platform]?.takeIf { it.generation == current.generation && !it.finished }?.let {
                if (!it.completed && it.callbacks.size < MAX_PROFILE_WAITERS) it.callbacks += result
                else main.post { result(Result.failure(LibraryUnavailable())) }
                return
            }
            ProfileRefresh(current.generation, mutableListOf(result)).also {
                profileRefreshes[platform] = it
                it.timeout = Runnable {
                    synchronized(platformGates.getValue(platform)) {
                        val failure = java.net.SocketTimeoutException("Account verification timed out")
                        synchronized(gate) {
                            val latest = states.value.getValue(platform)
                            if (!it.completed && latest.generation == it.generation && latest.phase == AccountPhase.CONNECTED)
                                verificationHistory.failed(platform, AccountError.NETWORK)
                        }
                        completeProfileRefresh(platform, it, Result.failure(failure), finished = false)
                    }
                }
                main.postDelayed(it.timeout, VERIFY_WAIT_MS)
            }
        }
        accountQueues.getValue(platform).execute {
            val response = runCatching {
                synchronized(gate) { if (request.completed) throw LibraryUnavailable() }
                val driver = drivers.getValue(platform)
                val verified = driver.verify(sessionSnapshot(platform, request.generation))
                val updated = profile(platform, driver.identity(verified))
                synchronized(platformGates.getValue(platform)) {
                    val current = states.value.getValue(platform)
                    if (request.completed || current.phase != AccountPhase.CONNECTED || current.generation != request.generation ||
                        updated.id != current.profile?.id) throw LibraryUnavailable()
                    driver.save(verified)
                    synchronized(gate) {
                        sessions[platform] = verified
                        check(coordinator.refreshProfile(platform, request.generation, updated))
                        verificationHistory.succeeded(platform)
                    }
                    completeProfileRefresh(platform, request, Result.success(Unit))
                }
            }
            val failure = response.exceptionOrNull()
            synchronized(platformGates.getValue(platform)) {
                val expirationGeneration = if (request.completed) null
                    else invalidateExpired(platform, request.generation, failure)
                if (failure is Exception && failure !is LibraryUnavailable && expirationGeneration == null) {
                    synchronized(gate) {
                        val current = states.value.getValue(platform)
                        if (!request.completed && current.phase == AccountPhase.CONNECTED && current.generation == request.generation)
                            verificationHistory.failed(platform, accountError(failure))
                    }
                }
                completeProfileRefresh(platform, request, response, expirationGeneration)
            }
        }
    }

    private fun completeProfileRefresh(platform: Platform, request: ProfileRefresh, response: Result<Unit>,
        expirationGeneration: Long? = null, finished: Boolean = true) {
        val callbacks = synchronized(gate) {
            if (finished) {
                request.finished = true
                if (profileRefreshes[platform] === request) profileRefreshes.remove(platform)
            }
            if (request.completed) return
            request.completed = true
            main.removeCallbacks(request.timeout)
            request.callbacks.toList().also { request.callbacks.clear() }
        }
        callbacks.forEach { callback ->
            main.post {
                val current = states.value.getValue(platform)
                if ((current.generation == request.generation && current.phase == AccountPhase.CONNECTED) ||
                    (expirationGeneration != null && current.generation == expirationGeneration &&
                        current.phase == AccountPhase.REAUTH_REQUIRED)) callback(response)
                else callback(Result.failure(LibraryUnavailable()))
            }
        }
    }

    private fun retireProfileRefresh(platform: Platform) {
        profileRefreshes[platform]?.let {
            completeProfileRefresh(platform, it, Result.failure(LibraryUnavailable()), finished = false)
        }
    }

    private class LibraryUnavailable : java.io.IOException()
    private fun profile(platform: Platform, identity: Identity) = AccountProfile(platform, identity.id,
        identity.name.filterNot { it.isISOControl() }.take(80), AvatarPolicy.sanitize(platform, identity.avatarUrl))

    private fun fail(platform: Platform, token: Long, error: AccountError) {
        accountTransition(platform) {
            if (coordinator.fail(platform, token, error)) {
                verificationHistory.failed(platform, error)
                cancelDeadline(platform)
            }
        }
        accountQueues.getValue(platform).execute {
            if (pending[platform]?.token == token) pending.remove(platform)
            if (pollTasks[platform]?.first == token) pollTasks.remove(platform)?.second?.cancel(false)
            if (platform == Platform.NETEASE) runCatching { temporaryImage.clear(token) }
        }
    }
    private fun fail(platform: Platform, token: Long, error: Exception) = fail(platform, token, accountError(error))

    private fun accountError(error: Exception): AccountError = when (safeErrorCode(error)) {
        "network", "http", "timeout" -> AccountError.NETWORK
        "expired", "credentials" -> AccountError.EXPIRED
        "storage" -> AccountError.STORAGE
        else -> AccountError.PLATFORM
    }

    /** Platform storage commits and transitions share this lock; other platforms never wait for disk. */
    private fun <T> accountTransition(platform: Platform, work: () -> T): T =
        synchronized(platformGates.getValue(platform)) { synchronized(gate) { work() } }

    private fun armDeadline(platform: Platform, token: Long, delayMs: Long = VERIFY_WAIT_MS) = synchronized(gate) {
        if (!coordinator.isCurrent(platform, token)) return@synchronized
        cancelDeadline(platform)
        val timeout = Runnable {
            fail(platform, token, if (delayMs == ATTEMPT_MS) AccountError.TIMEOUT else AccountError.NETWORK)
        }
        deadlines[platform] = token to timeout
        main.postDelayed(timeout, delayMs)
    }

    private fun cancelDeadline(platform: Platform) {
        deadlines.remove(platform)?.second?.let(main::removeCallbacks)
    }

    private companion object {
        const val ATTEMPT_MS = 180_000L
        const val VERIFY_WAIT_MS = 45_000L
        const val MAX_PROFILE_WAITERS = 64
        val activePhases = setOf(AccountPhase.PREPARING, AccountPhase.WAITING_CONFIRMATION,
            AccountPhase.VERIFYING, AccountPhase.REVALIDATING)
    }
}
