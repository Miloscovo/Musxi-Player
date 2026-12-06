package tech.musxi.player.design

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tech.musxi.player.ui.player.AudioFormatRows
import tech.musxi.player.ui.player.SongInfoSheet
import tech.musxi.player.ui.theme.Accent
import tech.musxi.player.ui.theme.MusxiTheme
import tech.musxi.player.ui.theme.ThemeMode
import java.io.File

/**
 * The song / audio info sheet with its "音频格式" group (roadmap P2-1), for the owner to look at:
 * a platform song with source, decoder and app output, and a local DSD file whose header is all
 * the format there is. Light, dark and 200% font.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi", application = DesignTestApplication::class)
class SongInfoSheetTest {
    @get:Rule val compose = createComposeRule()

    private val songRows = listOf(
        "歌手" to "周杰伦", "专辑" to "叶惠美", "时长" to "4:29",
        "歌单平台" to "QQ音乐", "实际音源" to "QQ音乐", "音质" to "无损",
    )
    private val songFormat = AudioFormatRows(
        listOf(
            "来源格式" to "FLAC · 44.1 kHz · 16 bit · 立体声 · 912 kbps",
            "解码器" to "c2.android.flac.decoder",
            "应用输出" to "PCM · 48 kHz · 32 bit · 立体声",
        ),
    )
    private val localRows = listOf(
        "时长" to "6:12", "文件名" to "Track 03.dsf", "大小" to "212.4 MB",
        "保存方式" to "已复制到 Musxi", "文件夹" to "高解析",
    )
    private val localFormat = AudioFormatRows(listOf("来源格式" to "DSD · 2.8 MHz（DSD64） · 立体声"))

    @Test fun songLight() = capture("songinfo_format_light", ThemeMode.LIGHT, "晴天", "歌曲信息", songRows, songFormat)
    @Test fun songDark() = capture("songinfo_format_dark", ThemeMode.DARK, "晴天", "歌曲信息", songRows, songFormat)
    @Test fun songLargeFont() = capture(
        "songinfo_format_largefont_light", ThemeMode.LIGHT, "晴天", "歌曲信息", songRows, songFormat, fontScale = 2f,
    )
    @Test fun localDsd() = capture("songinfo_format_local_dsd_light", ThemeMode.LIGHT, "Track 03", "音频信息", localRows, localFormat)

    private fun capture(
        name: String,
        mode: ThemeMode,
        title: String,
        heading: String,
        rows: List<Pair<String, String>>,
        format: AudioFormatRows,
        fontScale: Float = 1f,
    ) {
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                MusxiTheme(accent = Accent.MIST, mode = mode) {
                    Surface(color = MaterialTheme.colorScheme.background) {
                        Box(Modifier.fillMaxSize()) {
                            SongInfoSheet(visible = true, title = title, rows = rows, onDismiss = {}, heading = heading, format = format)
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(File("build/design/$name.png").path)
    }
}
