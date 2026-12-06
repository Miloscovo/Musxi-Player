package tech.musxi.player.lockscreen

import android.app.Activity
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.ViewGroup
import java.lang.ref.WeakReference
import android.os.Looper
import android.os.PowerManager
import java.time.Duration
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric.buildActivity
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings
import org.robolectric.util.ReflectionHelpers
import tech.musxi.core.settings.LockScreenLyricsMode
import tech.musxi.playback.MusxiPlaybackService
import tech.musxi.playback.PlaybackState
import tech.musxi.player.MusxiApplication
import tech.musxi.player.ui.lockscreen.LockScreenLyricsActivity

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = LockScreenLyricsControllerTest.TestApplication::class)
class LockScreenLyricsControllerTest {
    private val app: MusxiApplication get() = RuntimeEnvironment.getApplication() as MusxiApplication
    private val controller get() = app.lockScreenLyrics
    private val main get() = shadowOf(Looper.getMainLooper())
    private val hosts = mutableListOf<ActivityController<TestHost>>()

    @Before
    fun prepareLockedPlayingEnvironment() {
        shadowOf(app.packageManager).addOrUpdateActivity(ActivityInfo().apply {
            name = TestHost::class.java.name
            packageName = app.packageName
            applicationInfo = app.applicationInfo
            enabled = true
            exported = false
        })
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(true)
        shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(true)
        ShadowSettings.setCanDrawOverlays(true)
        app.settingsRepository.setLockScreenLyricsMode(LockScreenLyricsMode.PAGE)
        // Drain connection retries before supplying the playback snapshot for this host test.
        main.idleFor(Duration.ofSeconds(35))
        ReflectionHelpers.getField<MutableStateFlow<PlaybackState>>(app.playback, "mutable").value =
            PlaybackState(connected = true, playing = true, mediaId = "local:track")
    }

    @After
    fun releaseHosts() {
        controller.close()
        hosts.forEach { it.stop().destroy() }
    }

    @Test
    fun productionHostKeepsItsRequestAcrossRecreation() {
        val request = requestHost()
        val requestId = controller.state.value.requestId
        val activity = buildActivity(LockScreenLyricsActivity::class.java, Intent(request).apply {
            setClass(app, LockScreenLyricsActivity::class.java)
        }).setup()
        try {
            val first = activity.get()
            first.onWindowFocusChanged(true)
            assertEquals(LockScreenLyricsPhase.SHOWN, controller.state.value.phase)
            assertProductionPage(first)

            activity.recreate()
            val replacement = activity.get()
            org.junit.Assert.assertNotSame(first, replacement)
            replacement.onWindowFocusChanged(true)
            assertFalse(replacement.isFinishing)
            assertProductionPage(replacement)
            assertEquals(requestId, controller.state.value.requestId)
            assertEquals(LockScreenLyricsPhase.SHOWN, controller.state.value.phase)
            org.junit.Assert.assertSame(replacement,
                ReflectionHelpers.getField<WeakReference<LockScreenLyricsHostActivity>>(controller, "host").get())
            replacement.dismissToSystemLockScreen()
            assertTrue(replacement.isFinishing)
        } finally {
            activity.pause().stop().destroy()
        }
    }

    private fun assertProductionPage(activity: LockScreenLyricsActivity) {
        assertEquals("Production window background", Color.TRANSPARENT,
            (activity.window.decorView.background as? ColorDrawable)?.color)
        assertTrue(activity.findViewById<ViewGroup>(android.R.id.content).childCount > 0)
    }

    @Test
    fun focusConfirmsDisplayAndCancelsTimeoutBeforeBackDismissesTheHost() {
        val intent = requestHost()
        val activity = startHost(intent)
        activity.onWindowFocusChanged(false)
        assertEquals(LockScreenLyricsPhase.REQUESTED, controller.state.value.phase)
        assertEquals(0L, controller.state.value.confirmedDisplays)

        activity.onWindowFocusChanged(true)
        main.idleFor(Duration.ofSeconds(3))
        assertEquals(LockScreenLyricsPhase.SHOWN, controller.state.value.phase)
        assertEquals(1L, controller.state.value.confirmedDisplays)
        assertFalse(activity.isFinishing)

        activity.onBackPressedDispatcher.onBackPressed()

        assertClosed(activity, LockScreenLyricsPhase.DISMISSED)
        assertTrue(app.getSystemService(KeyguardManager::class.java).isKeyguardLocked)
    }

    @Test
    fun hostWithoutFocusTimesOutAndLateFocusCannotConfirmDisplay() {
        val activity = startHost(requestHost())
        main.idleFor(Duration.ofMillis(2_999))
        assertFalse(activity.isFinishing)
        assertEquals(LockScreenLyricsPhase.REQUESTED, controller.state.value.phase)

        main.idleFor(Duration.ofMillis(1))
        assertClosed(activity, LockScreenLyricsPhase.UNCONFIRMED)
        activity.onWindowFocusChanged(true)
        assertEquals(0L, controller.state.value.confirmedDisplays)
        assertEquals(LockScreenLyricsPhase.UNCONFIRMED, controller.state.value.phase)

        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON))
        main.idleFor(Duration.ofMillis(300))
        assertEquals(1L, controller.state.value.launchAttempts)
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test
    fun replacingHostFinishesOnlyTheOldActivityAndSystemUnlockRemovesTheCurrentTask() {
        val intent = requestHost()
        val old = startHost(intent)
        val current = startHost(intent)
        assertEquals(1, old.finishes)
        assertEquals(0, old.taskRemovals)
        assertFalse(current.isFinishing)

        old.onWindowFocusChanged(true)
        assertEquals(LockScreenLyricsPhase.REQUESTED, controller.state.value.phase)
        current.onWindowFocusChanged(true)
        assertEquals(LockScreenLyricsPhase.SHOWN, controller.state.value.phase)

        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(false)
        app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        main.idle()

        assertClosed(current, LockScreenLyricsPhase.WAITING_FOR_LOCK)
    }

    private fun requestHost(): Intent {
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON))
        main.idleFor(Duration.ofMillis(300))
        assertEquals(LockScreenLyricsPhase.REQUESTED, controller.state.value.phase)
        return requireNotNull(shadowOf(app).nextStartedActivity)
    }

    private fun startHost(intent: Intent): TestHost =
        buildActivity(TestHost::class.java, Intent(intent)).create().start().also(hosts::add).get()

    private fun assertClosed(activity: TestHost, phase: LockScreenLyricsPhase) {
        assertEquals(phase, controller.state.value.phase)
        assertNull(controller.state.value.requestId)
        assertTrue(activity.isFinishing)
        assertEquals(1, activity.taskRemovals)
        val transition = shadowOf(activity).getOverriddenActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE)
        assertEquals(0, transition?.enterAnim)
        assertEquals(0, transition?.exitAnim)
    }

    class TestApplication : MusxiApplication() {
        override fun onCreate() {
            shadowOf(this).declareComponentUnbindable(ComponentName(this, MusxiPlaybackService::class.java))
            super.onCreate()
        }

        override fun lockScreenLyricsHostClass() = TestHost::class.java
    }

    class TestHost : LockScreenLyricsHostActivity() {
        var finishes = 0
            private set
        var taskRemovals = 0
            private set

        override fun finish() {
            finishes++
            super.finish()
        }

        override fun finishAndRemoveTask() {
            taskRemovals++
            super.finishAndRemoveTask()
        }
    }
}
