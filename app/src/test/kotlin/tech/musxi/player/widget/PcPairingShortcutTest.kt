package tech.musxi.player.widget

import android.content.pm.ShortcutManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PcPairingShortcutTest {
    @Test
    fun `ShellLaunchAction round-trips SCAN_PC_LOGIN and publishes four shortcuts`() {
        val context = RuntimeEnvironment.getApplication()
        assertEquals(ShellLaunchAction.SCAN_PC_LOGIN, ShellLaunchAction.fromId("scan_pc_login"))

        val intent = createShellLaunchIntent(context, ShellLaunchAction.SCAN_PC_LOGIN)
        assertEquals(ShellLaunchAction.SCAN_PC_LOGIN, parseShellLaunchAction(intent))

        MusxiShortcuts.publish(context)
        val manager = context.getSystemService(ShortcutManager::class.java)
        val published = manager.dynamicShortcuts
        assertEquals(4, published.size)
        assertTrue(published.any { it.id == "musxi_shortcut_scan_pc" && it.rank == 3 })
    }
}
