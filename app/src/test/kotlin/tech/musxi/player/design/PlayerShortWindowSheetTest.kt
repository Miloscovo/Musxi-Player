package tech.musxi.player.design

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.toArgb
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tech.musxi.player.ui.design.LyricsSheet
import tech.musxi.player.ui.design.PlayerSheet
import tech.musxi.player.ui.design.lyricsBilingual
import tech.musxi.player.ui.design.playerNormal
import tech.musxi.player.ui.player.playerPalette
import tech.musxi.player.ui.theme.Accent
import tech.musxi.player.ui.theme.ThemeMode
import java.io.File

/**
 * Short-window design sheets for [tech.musxi.player.ui.player.FullPlayer]:
 * split-screen portrait (360x480dp) and landscape phone (800x360dp) in light and dark modes.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h480dp-xhdpi", application = DesignTestApplication::class)
class PlayerShortWindowSheetTest {

    @Test
    fun splitScreenLight() = capture("player_split_screen_light", ThemeMode.LIGHT)

    @Test
    @Config(qualifiers = "w800dp-h360dp-land-xhdpi")
    fun landscapeLight() = capture("player_landscape_light", ThemeMode.LIGHT)

    @Test
    @Config(qualifiers = "w800dp-h360dp-land-xhdpi")
    fun landscapeDark() = capture("player_landscape_dark", ThemeMode.DARK)

    @Test
    @Config(qualifiers = "w800dp-h360dp-land-xhdpi")
    fun landscapeLyricsLight() = captureLyrics("player_landscape_lyrics_light", ThemeMode.LIGHT)

    @Test
    @Config(qualifiers = "w800dp-h360dp-land-xhdpi")
    fun landscapeLyricsDark() = captureLyrics("player_landscape_lyrics_dark", ThemeMode.DARK)

    private fun captureLyrics(name: String, mode: ThemeMode) {
        val ui = playerNormal()
        val out = File("build/design/$name.png")
        captureRoboImage(out.path) { LyricsSheet(Accent.MIST, mode, lyricsBilingual(), player = ui) }
        if (!out.exists()) return
        val bitmap = BitmapFactory.decodeFile(out.path)
        assertTrue("$name failed to decode", bitmap != null)
        val w = bitmap.width
        val h = bitmap.height
        val samples = IntArray(w * h)
        bitmap.getPixels(samples, 0, w, 0, 0, w, h)

        var distinct = 0
        var previous = samples[0]
        for (i in samples.indices) {
            if (samples[i] != previous) distinct++
            previous = samples[i]
        }
        assertTrue("$name looks blank ($distinct transitions)", distinct > w)

        val expectedAccent = playerPalette(ui.coverSeed, mode != ThemeMode.LIGHT).accent.toArgb()
        var accentPixels = 0
        for (y in (h * 0.50f).toInt() until h) {
            for (x in 0 until (w * 0.55f).toInt()) {
                if (samples[y * w + x] == expectedAccent) accentPixels++
            }
        }
        assertTrue("$name: no left-pane accent play button found ($accentPixels px)", accentPixels > 150)
    }

    private fun capture(name: String, mode: ThemeMode) {
        val ui = playerNormal()
        val out = File("build/design/$name.png")
        captureRoboImage(out.path) { PlayerSheet(Accent.MIST, mode, ui) }
        if (!out.exists()) return
        val bitmap = BitmapFactory.decodeFile(out.path)
        assertTrue("$name failed to decode", bitmap != null)
        val w = bitmap.width
        val h = bitmap.height
        val samples = IntArray(w * h)
        bitmap.getPixels(samples, 0, w, 0, 0, w, h)

        var distinct = 0
        var previous = samples[0]
        for (i in samples.indices) {
            if (samples[i] != previous) distinct++
            previous = samples[i]
        }
        assertTrue("$name looks blank ($distinct transitions)", distinct > w)

        val expectedAccent = playerPalette(ui.coverSeed, mode != ThemeMode.LIGHT).accent.toArgb()
        var accentPixels = 0
        for (y in (h * 0.55f).toInt() until h) {
            for (x in 0 until w) {
                if (samples[y * w + x] == expectedAccent) accentPixels++
            }
        }
        assertTrue("$name: no accent play button found ($accentPixels px)", accentPixels > 200)
    }
}
