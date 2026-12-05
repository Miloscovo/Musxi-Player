package tech.musxi.player.lockscreen

import android.app.Activity
import android.app.Application
import android.content.ComponentName
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.view.ContextThemeWrapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric.buildActivity
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tech.musxi.player.ui.lockscreen.LockScreenLyricsActivity

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LockScreenLyricsHostActivityTest {
    @Test
    fun productionHostUsesATransparentWindowWithoutThemeAnimations() {
        val app = RuntimeEnvironment.getApplication()
        val info = app.packageManager.getActivityInfo(ComponentName(app, LockScreenLyricsActivity::class.java), 0)
        val theme = ContextThemeWrapper(app, info.themeResource).theme
        val attrs = theme.obtainStyledAttributes(intArrayOf(
            android.R.attr.windowIsTranslucent,
            android.R.attr.windowBackground,
            android.R.attr.windowAnimationStyle,
        ))
        try {
            assertFalse(info.exported)
            assertEquals(ActivityInfo.LAUNCH_SINGLE_TASK, info.launchMode)
            assertTrue(info.flags and ActivityInfo.FLAG_EXCLUDE_FROM_RECENTS != 0)
            assertEquals("${app.packageName}.lockscreen", info.taskAffinity)
            assertTrue(attrs.getBoolean(0, false))
            assertEquals(Color.TRANSPARENT, attrs.getColor(1, Color.WHITE))
            assertEquals(0, attrs.getResourceId(2, 0))
        } finally {
            attrs.recycle()
        }
    }

    @Test
    fun registersOnlyTheCloseOverrideBeforeTheHostCanGainFocus() {
        val activity = buildActivity(TestHost::class.java).create().get()
        val shadow = shadowOf(activity)

        assertTrue(shadow.showWhenLocked)
        assertFalse(activity.isFinishing)
        val close = shadow.getOverriddenActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE)
        assertEquals(0, close?.enterAnim)
        assertEquals(0, close?.exitAnim)
        assertNull(shadow.getOverriddenActivityTransition(Activity.OVERRIDE_TRANSITION_OPEN))

        activity.finishAndRemoveTask()
        assertTrue(activity.isFinishing)
        assertEquals(-1, shadow.pendingTransitionExitAnimationResourceId)
    }

    @Test
    @Config(sdk = [27])
    fun legacyFinishSuppressesBothAnimationsOnlyAfterClosing() {
        val activity = buildActivity(TestHost::class.java).create().get()

        assertLegacyClose(activity, activity::finish)
    }

    @Test
    @Config(sdk = [27])
    fun legacyTaskRemovalAlsoSuppressesBothAnimations() {
        val activity = buildActivity(TestHost::class.java).create().get()

        assertLegacyClose(activity, activity::finishAndRemoveTask)
    }

    private fun assertLegacyClose(activity: TestHost, close: () -> Unit) {
        val shadow = shadowOf(activity)
        assertFalse(activity.isFinishing)
        assertEquals(-1, shadow.pendingTransitionEnterAnimationResourceId)
        assertEquals(-1, shadow.pendingTransitionExitAnimationResourceId)

        close()

        assertTrue(activity.isFinishing)
        assertTrue(activity.legacyOverrideAfterFinish)
        assertEquals(0, shadow.pendingTransitionEnterAnimationResourceId)
        assertEquals(0, shadow.pendingTransitionExitAnimationResourceId)
    }

    class TestHost : LockScreenLyricsHostActivity() {
        var legacyOverrideAfterFinish = false
            private set

        @Deprecated("Observes the legacy platform call in tests")
        @Suppress("DEPRECATION")
        override fun overridePendingTransition(enterAnim: Int, exitAnim: Int) {
            legacyOverrideAfterFinish = isFinishing
            super.overridePendingTransition(enterAnim, exitAnim)
        }
    }
}
