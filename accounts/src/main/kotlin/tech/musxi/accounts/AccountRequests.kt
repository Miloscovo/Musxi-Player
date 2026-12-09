package tech.musxi.accounts

import tech.musxi.core.account.AccountPhase
import tech.musxi.core.account.AccountState
import tech.musxi.core.account.Platform
import tech.musxi.core.diagnostics.RequestLanes
import tech.musxi.core.diagnostics.RequestMetrics
import tech.musxi.core.diagnostics.RequestOperation
import tech.musxi.core.diagnostics.RequestOutcome
import tech.musxi.core.library.LibraryPageFailure
import java.io.IOException

internal class LibraryUnavailable : IOException()

internal fun AccountState.isConnectedAt(generation: Long): Boolean =
    phase == AccountPhase.CONNECTED && this.generation == generation

/** Owns network request dispatch, timing, and account checks through main-thread delivery. */
internal class AccountRequests(
    private val lanes: RequestLanes,
    private val metrics: RequestMetrics,
    private val state: (Platform) -> AccountState,
    private val session: (Platform, Long) -> Any,
    private val invalidateExpired: (Platform, Long, Throwable?) -> Long?,
    private val deliver: (() -> Unit) -> Unit,
) {
    fun timingSnapshot() = metrics.snapshot()
    fun clearTimings() = metrics.clear()

    inline fun <reified S : Any, T> execute(
        platform: Platform,
        operation: RequestOperation,
        playbackSearch: Boolean,
        noinline result: (Result<T>) -> Unit,
        crossinline work: (S) -> T,
    ) = execute(platform, operation, playbackSearch, { it as? S ?: throw LibraryUnavailable() }, result) {
        work(it)
    }

    fun <S : Any, T> execute(
        platform: Platform,
        operation: RequestOperation,
        playbackSearch: Boolean,
        sessionType: (Any) -> S,
        result: (Result<T>) -> Unit,
        work: (S) -> T,
    ) {
        val generation = state(platform).generation
        val timing = metrics.queued(platform, operation)
        lanes.execute(operation, playbackSearch) {
            metrics.started(timing)
            var entered = false
            val response = runCatching {
                if (!state(platform).isConnectedAt(generation)) throw LibraryUnavailable()
                val current = sessionType(session(platform, generation))
                entered = true
                val value = work(current)
                if (!state(platform).isConnectedAt(generation)) throw LibraryUnavailable()
                value
            }
            val failure = response.exceptionOrNull()
            metrics.finished(timing, when {
                !entered -> RequestOutcome.REJECTED
                failure is LibraryUnavailable -> RequestOutcome.STALE
                failure is LibraryPageFailure && (failure.category == "account_changed" || failure.category == "cancelled") ->
                    RequestOutcome.STALE
                response.isSuccess -> RequestOutcome.SUCCESS
                else -> RequestOutcome.FAILED
            })
            val expiredGeneration = invalidateExpired(platform, generation, failure)
            deliver {
                metrics.delivered(timing)
                val current = state(platform)
                val expiredHere = expiredGeneration != null && current.generation == expiredGeneration &&
                    current.phase == AccountPhase.REAUTH_REQUIRED
                result(if (expiredHere || current.isConnectedAt(generation)) response else Result.failure(LibraryUnavailable()))
            }
        }
    }
}
