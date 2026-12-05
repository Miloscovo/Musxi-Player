package tech.musxi.player.design

import android.graphics.BitmapFactory
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tech.musxi.core.lyrics.LyricLine
import tech.musxi.core.lyrics.LyricWord
import tech.musxi.player.ui.player.LyricsBlock
import tech.musxi.player.ui.player.LyricsPhase
import tech.musxi.player.ui.player.LyricsPlayhead
import tech.musxi.player.ui.player.LyricsUi
import tech.musxi.player.ui.theme.Accent
import tech.musxi.player.ui.theme.MusxiTheme
import tech.musxi.player.ui.theme.ThemeMode
import java.io.File

/**
 * The word sweep, frozen at a known position: a long current line that wraps onto a second row,
 * with the sweep inside a word on that second row. The sheet pins how the sung, the feathered and
 * the waiting parts look on both rows, so a change to the sweep's arithmetic (audit M4: row widths
 * are measured once per layout now, not on every frame) shows up as a different picture.
 *
 * The playhead is paused, so the picture is the same on every run.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi", application = DesignTestApplication::class)
class LyricsSweepSheetTest {

    /** Invented text, as in the other lyrics sheets; long enough to wrap at 296dp. */
    private val text = "而风把窗帘吹起来的时候 我知道今晚又要很晚才能睡着"

    /** One word per two characters, 400ms each, from the line's start at 10s. */
    private fun words(): List<LyricWord> = (0 until text.length step 2).mapIndexed { i, start ->
        LyricWord(start, minOf(start + 2, text.length), 10_000L + i * 400L, 10_000L + (i + 1) * 400L)
    }

    private fun ui(): LyricsUi = LyricsUi(
        phase = LyricsPhase.TIMED,
        lines = listOf(
            LyricLine(6_000, "把窗推开一点 风就进来了"),
            LyricLine(10_000, text, words = words()),
            LyricLine(20_000, "把窗关了吧 风有点凉"),
        ),
        activeIndex = 1,
    )

    @Test fun sweepOnTheSecondRow() = capture("lyrics_sweep_second_row_mist_light", atMs = 10_000L + 9 * 400L + 200L)

    @Test fun sweepOnTheFirstRow() = capture("lyrics_sweep_first_row_mist_light", atMs = 10_000L + 2 * 400L + 200L)

    private fun capture(name: String, atMs: Long) {
        val playhead = LyricsPlayhead(now = { 0L }).apply { update(atMs, 1L, 1f, canAdvance = false) }
        val out = File("build/design/$name.png")
        captureRoboImage(out.path) {
            MusxiTheme(accent = Accent.MIST, mode = ThemeMode.LIGHT) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 120.dp)) {
                        LyricsBlock(ui = ui(), modifier = Modifier.fillMaxSize(), accentCurrent = true, playhead = playhead)
                    }
                }
            }
        }
        if (!out.exists()) return
        val bitmap = BitmapFactory.decodeFile(out.path)
        assertTrue("$name failed to decode", bitmap != null)
    }
}
