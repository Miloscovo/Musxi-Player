package tech.musxi.player.ui.player

import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.musxi.player.ui.theme.Haptic

class MiniTrackSwipeTest {
    @Test fun miniSwipeDirectionCommitsPastDistanceOrFlingSpeed() {
        val width = 320f
        val density = 1f
        // Distance threshold = min(320 * 0.3, 88 * 1) = 88px
        assertEquals(0, miniSwipeDirection(-87f, 0f, width, density, hasPrevious = true, hasNext = true))
        assertEquals(1, miniSwipeDirection(-89f, 0f, width, density, hasPrevious = true, hasNext = true))
        assertEquals(-1, miniSwipeDirection(89f, 0f, width, density, hasPrevious = true, hasNext = true))

        // Fast fling >= 500 dp/s commits even with short drag distance
        assertEquals(1, miniSwipeDirection(-20f, -520f, width, density, hasPrevious = true, hasNext = true))
        assertEquals(-1, miniSwipeDirection(20f, 520f, width, density, hasPrevious = true, hasNext = true))

        // Boundary blocks commit when no next/previous track exists
        assertEquals(0, miniSwipeDirection(-120f, -700f, width, density, hasPrevious = true, hasNext = false))
        assertEquals(0, miniSwipeDirection(120f, 700f, width, density, hasPrevious = false, hasNext = true))
    }

    @Test fun miniSwipePlaysThresholdHapticOnceAndCallsNextOnCommit() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val haptics = mutableListOf<Haptic>()
            var nextCalls = 0
            var prevCalls = 0
            val swipe = CoverSwipe(scope, start = 2).apply {
                miniWidth = 320f
                density = 1f
                hasPrevious = true
                hasNext = true
                interactive = { false }
                miniInteractive = { true }
                haptic = { haptics += it }
                onNext = { nextCalls++ }
                onPrevious = { prevCalls++ }
            }

            assertTrue(swipe.allows(vertical = false, down = Offset.Zero))
            swipe.onLock(vertical = false)
            swipe.onDelta(vertical = false, delta = -50f)
            assertTrue("Expected no threshold haptic before 88dp", haptics.isEmpty())
            swipe.onDelta(vertical = false, delta = -50f)
            assertEquals(listOf(Haptic.THRESHOLD), haptics)
            // Crossing back and forth in the same gesture must not buzz a second time.
            swipe.onDelta(vertical = false, delta = 30f)
            swipe.onDelta(vertical = false, delta = -40f)
            assertEquals(listOf(Haptic.THRESHOLD), haptics)

            swipe.onEnd(vertical = false, velocity = -600f)
            assertEquals(1, nextCalls)
            assertEquals(0, prevCalls)
            assertEquals(listOf(Haptic.THRESHOLD), haptics)
        } finally {
            scope.cancel()
        }
    }

    @Test fun miniSwipeRespectsReducedMotionWhenBlocked() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var nextCalls = 0
            val swipe = CoverSwipe(scope, start = 0).apply {
                miniWidth = 320f
                density = 1f
                hasPrevious = false
                hasNext = false
                reduced = true
                interactive = { false }
                miniInteractive = { true }
                onNext = { nextCalls++ }
            }
            assertFalse(swipe.allows(vertical = true, down = Offset.Zero))
            swipe.onLock(vertical = false)
            swipe.onDelta(vertical = false, delta = -60f)
            assertEquals(0f, swipe.miniOffset, 0.01f)
            swipe.onEnd(vertical = false, velocity = -800f)
            assertEquals(0, nextCalls)
            assertEquals(0f, swipe.miniOffset, 0.01f)
        } finally {
            scope.cancel()
        }
    }

    @Test fun miniSwipeDoesNotCommitAfterCancellationOrSlotReplacement() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var slot = "first"
            var nextCalls = 0
            val swipe = CoverSwipe(scope, start = 0).apply {
                miniWidth = 320f
                reduced = true
                hasNext = true
                miniInteractive = { true }
                currentSlot = { slot }
                onNext = { nextCalls++ }
            }
            swipe.onDown()
            slot = "replacement at the same index"
            swipe.onLock(false)
            swipe.onDelta(false, -100f)
            swipe.onEnd(false, -800f)
            assertEquals(0f, swipe.miniOffset, 0.01f)
            swipe.onDown()
            swipe.onLock(false)
            swipe.onDelta(false, -100f)
            swipe.onCancel(false)
            assertEquals(0f, swipe.miniOffset, 0.01f)
            assertEquals(0, nextCalls)
        } finally {
            scope.cancel()
        }
    }
}
