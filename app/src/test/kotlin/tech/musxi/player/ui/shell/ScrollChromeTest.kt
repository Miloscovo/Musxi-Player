package tech.musxi.player.ui.shell

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrollChromeTest {
    @Test fun programmaticScrollWithoutUserInputDoesNotCollapseDock() {
        val chrome = ScrollChrome().apply { density = 1f }
        chrome.connection.onPostScroll(
            consumed = Offset(0f, -120f),
            available = Offset.Zero,
            source = NestedScrollSource.SideEffect,
        )
        assertFalse(chrome.collapsed)
    }

    @Test fun scrollAfterCancelledGestureDoesNotInheritUserInput() = runBlocking {
        val chrome = ScrollChrome().apply { density = 1f }
        chrome.bars.add(TopBarEntry())
        chrome.connection.onPreScroll(Offset(0f, -20f), NestedScrollSource.UserInput)
        chrome.connection.onPostScroll(Offset(0f, -20f), Offset.Zero, NestedScrollSource.UserInput)
        assertFalse(chrome.collapsed)

        // A cancelled gesture may never deliver onPostFling before a programmatic scroll.
        chrome.connection.onPostScroll(Offset(0f, -40f), Offset.Zero, NestedScrollSource.SideEffect)
        assertFalse(chrome.collapsed)
        chrome.connection.onPostScroll(Offset(0f, -40f), Offset.Zero, NestedScrollSource.UserInput)
        assertTrue(chrome.collapsed)

        chrome.connection.onPostFling(Velocity.Zero, Velocity.Zero)
        chrome.expand()
        assertFalse(chrome.collapsed)

        // Subsequent programmatic scroll (e.g., animateScrollToItem) must be ignored again.
        chrome.connection.onPostScroll(Offset(0f, -150f), Offset.Zero, NestedScrollSource.SideEffect)
        assertFalse(chrome.collapsed)
    }

    @Test fun bidirectionalJitterCancelsOutBeforeCollapsing() {
        val chrome = ScrollChrome().apply { density = 1f }
        chrome.connection.onPreScroll(Offset(0f, -30f), NestedScrollSource.UserInput)
        chrome.connection.onPostScroll(Offset(0f, -30f), Offset.Zero, NestedScrollSource.UserInput)
        // Reverse jitter cancels accumulated downward travel.
        chrome.connection.onPostScroll(Offset(0f, 20f), Offset.Zero, NestedScrollSource.UserInput)
        // Downward movement now starts from net 10px, so +30px = 40px < 48dp threshold.
        chrome.connection.onPostScroll(Offset(0f, -30f), Offset.Zero, NestedScrollSource.UserInput)
        assertFalse(chrome.collapsed)
    }

    @Test fun smallUpwardScrollExpandsCollapsedDock() {
        val chrome = ScrollChrome().apply { density = 1f }
        chrome.bars.add(TopBarEntry())
        chrome.connection.onPreScroll(Offset(0f, -60f), NestedScrollSource.UserInput)
        chrome.connection.onPostScroll(Offset(0f, -60f), Offset.Zero, NestedScrollSource.UserInput)
        assertTrue(chrome.collapsed)

        chrome.connection.onPostScroll(Offset(0f, 9f), Offset.Zero, NestedScrollSource.UserInput)
        assertFalse(chrome.collapsed)
    }

    @Test fun shortTravelDoesNotCollapseWhenTheLayoutCannotShowAMinimumRange() {
        val chrome = ScrollChrome().apply {
            density = 1f
            bars.add(TopBarEntry().apply { canCollapse = { false } })
        }
        chrome.connection.onPostScroll(Offset(0f, -95f), Offset.Zero, NestedScrollSource.UserInput)
        assertFalse(chrome.collapsed)
    }

    @Test fun aRealFlingCanFinishFoldingTheDock() = runBlocking {
        val chrome = ScrollChrome().apply {
            density = 1f
            bars.add(TopBarEntry().apply { canCollapse = { false } })
        }
        chrome.connection.onPostScroll(Offset(0f, -40f), Offset.Zero, NestedScrollSource.UserInput)
        assertFalse(chrome.collapsed)
        chrome.connection.onPreFling(Velocity(0f, -500f))
        chrome.connection.onPostScroll(Offset(0f, -57f), Offset.Zero, NestedScrollSource.SideEffect)
        chrome.connection.onPostFling(Velocity(0f, -500f), Velocity.Zero)
        assertTrue(chrome.collapsed)
    }
}
