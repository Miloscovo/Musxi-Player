package tech.musxi.accounts

import org.junit.Assert.*
import org.junit.Test
import tech.musxi.core.account.AccountPhase
import tech.musxi.core.account.AccountState
import tech.musxi.core.account.Platform
import tech.musxi.core.diagnostics.RequestLanes
import tech.musxi.core.diagnostics.RequestMetrics
import tech.musxi.core.diagnostics.RequestOperation
import java.io.IOException

class AccountRequestsTest {
    private class Harness(val platform: Platform) {
        var state = AccountState(platform, AccountPhase.CONNECTED, generation = 1)
        val pendingWork = ArrayDeque<Runnable>()
        val pendingDelivery = ArrayDeque<() -> Unit>()
        val expired = IOException("expired")
        val requests = AccountRequests(RequestLanes(pendingWork::addLast, pendingWork::addLast), RequestMetrics { 0L },
            { state }, { _, _ -> "session" }, { _, generation, failure ->
                if (failure === expired && state.isConnectedAt(generation)) {
                    state = state.copy(phase = AccountPhase.REAUTH_REQUIRED, generation = generation + 1)
                    state.generation
                } else null
            }, pendingDelivery::addLast)
    }

    @Test fun changedGenerationRejectsQueuedRequestsBeforeWorkAcrossPlatforms() {
        for (platform in Platform.entries) {
            val harness = Harness(platform)
            val results = mutableListOf<Result<Unit>>()
            harness.requests.execute<String, Unit>(platform, RequestOperation.OTHER, false, { results += it }) {
                error("Request entered after the account changed")
            }
            harness.state = harness.state.copy(generation = 2)
            harness.pendingWork.removeFirst().run()
            assertTrue(results.isEmpty())
            harness.pendingDelivery.removeFirst()()
            assertTrue(results.single().exceptionOrNull() is LibraryUnavailable)
        }
    }

    @Test fun deliveryPreservesOnlyTheExpirationFromTheCurrentAttempt() {
        val harness = Harness(Platform.QQ)
        val results = mutableListOf<Result<String>>()
        fun submit() {
            harness.requests.execute<String, String>(Platform.QQ, RequestOperation.OTHER, false,
                { results += it }) { throw harness.expired }
            harness.pendingWork.removeFirst().run()
        }
        submit()
        harness.pendingDelivery.removeFirst()()
        assertSame(harness.expired, results.single().exceptionOrNull())
        harness.state = harness.state.copy(phase = AccountPhase.CONNECTED, generation = 3)
        submit()
        harness.state = harness.state.copy(phase = AccountPhase.CONNECTED, generation = 5)
        harness.pendingDelivery.removeFirst()()
        assertTrue(results.last().exceptionOrNull() is LibraryUnavailable)
    }
}
