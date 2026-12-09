package tech.musxi.player.ui.pairing

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards against placing [PcPairingConfirmSheet] / [MusxiSheet] inside [PcPairingScannerPage]
 * (which lives inside `GlassHost` recorded content and would trigger a RenderNode backdrop cycle
 * on Android 13+ RenderThread) and ensures [PreviewView.ImplementationMode.COMPATIBLE] stays set.
 */
class PcPairingOverlayGuardTest {
    private fun uiRoot(): File {
        val relative = "src/main/kotlin/tech/musxi/player/ui"
        return listOf(File(relative), File("app/$relative"))
            .firstOrNull { it.isDirectory }
            ?: error("ui sources not found from ${File("").absolutePath}")
    }

    @Test
    fun `scanner page does not host glass sheet inside recorded content and uses compatible PreviewView`() {
        val root = uiRoot()
        val scanner = File(root, "pairing/PcPairingScannerPage.kt").readText()
        assertFalse(
            "PcPairingScannerPage must not host MusxiSheet inside GlassHost recorded content",
            scanner.contains("MusxiSheet"),
        )
        assertFalse(
            "PcPairingScannerPage must not host PcPairingConfirmSheet directly",
            scanner.contains("PcPairingConfirmSheet"),
        )
        assertTrue(
            "PcPairingScannerPage must configure PreviewView.ImplementationMode.COMPATIBLE",
            scanner.contains("PreviewView.ImplementationMode.COMPATIBLE"),
        )
        assertTrue(
            "PcPairingScannerPage must detach live preview during navigation exit",
            scanner.contains("LocalNavPageExit") && scanner.contains("hidePreview"),
        )

        val shell = File(root, "MainShell.kt").readText()
        assertTrue(
            "MainShell must host PcPairingConfirmSheet in the overlay layer",
            shell.contains("PcPairingConfirmSheet("),
        )
    }
}
