package tech.musxi.player.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tech.musxi.player.design.DesignTestApplication
import tech.musxi.player.ui.theme.MusxiTheme

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-xhdpi", application = DesignTestApplication::class)
class ShimmerHostTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun shimmerPhaseSweepsFor800MsThenRestsFor250Ms() {
        assertEquals(0f, shimmerFractionForElapsed(0L), 0.0001f)
        assertEquals(0.5f, shimmerFractionForElapsed(400L), 0.0001f)
        assertTrue(shimmerFractionForElapsed(799L) in 0.99f..1f)
        // Rest pause: 800..1049ms yields -1f so no highlight draws.
        assertEquals(-1f, shimmerFractionForElapsed(800L), 0.0001f)
        assertEquals(-1f, shimmerFractionForElapsed(1_049L), 0.0001f)
        // Next cycle wraps cleanly back to 0.
        assertEquals(0f, shimmerFractionForElapsed(ShimmerCycleMillis), 0.0001f)
        assertEquals(0f, shimmerFractionForElapsed(-50L), 0.0001f)
    }

    @Test
    fun shimmerHostTracksMountedAnimatedPlaceholdersAndStaysIdleInTests() {
        var showAnimated by mutableStateOf(true)
        var showSecond by mutableStateOf(false)
        var clockRef: ShimmerClock? = null

        compose.setContent {
            MusxiTheme {
                CompositionLocalProvider(LocalLiveIndicators provides false) {
                    ShimmerHost {
                        clockRef = LocalShimmerClock.current
                        Column {
                            if (showAnimated) {
                                ShimmerBox(Modifier.size(48.dp), baseColor = Color.Gray)
                            }
                            if (showSecond) {
                                ShimmerBox(Modifier.size(48.dp), baseColor = Color.Gray)
                            }
                            // Quiet static placeholder must not increment the active shimmer counter.
                            ShimmerBox(Modifier.size(48.dp), baseColor = Color.Gray, animated = false)
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        assertEquals(1, clockRef!!.activeCount)
        assertEquals(-1f, clockRef!!.phase.floatValue, 0.0001f)

        compose.runOnIdle { showSecond = true }
        compose.waitForIdle()
        assertEquals(2, clockRef!!.activeCount)

        compose.runOnIdle {
            showAnimated = false
            showSecond = false
        }
        compose.waitForIdle()
        assertEquals(0, clockRef!!.activeCount)
        assertEquals(-1f, clockRef!!.phase.floatValue, 0.0001f)
    }

    @Test
    fun coveringThePagePausesOnlyItsPlaceholdersAndTheyResumeWhenUncovered() {
        var covered by mutableStateOf(false)
        lateinit var clock: ShimmerClock
        compose.setContent {
            ShimmerHost {
                clock = requireNotNull(LocalShimmerClock.current)
                Column {
                    CompositionLocalProvider(LocalShimmerPaused provides covered) {
                        ShimmerBox(Modifier.size(48.dp), baseColor = Color.Gray)
                    }
                    ShimmerBox(Modifier.size(48.dp), baseColor = Color.Gray)
                }
            }
        }

        compose.runOnIdle {
            assertEquals(2, clock.activeCount)
            covered = true
        }
        compose.runOnIdle {
            assertEquals(1, clock.activeCount)
            covered = false
        }
        compose.runOnIdle { assertEquals(2, clock.activeCount) }
    }
}
