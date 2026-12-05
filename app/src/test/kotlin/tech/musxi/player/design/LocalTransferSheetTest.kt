package tech.musxi.player.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tech.musxi.core.localaudio.LocalAudioRestorePreview
import tech.musxi.player.ui.localaudio.LocalAudioHome
import tech.musxi.player.ui.localaudio.LocalFolderUi
import tech.musxi.player.ui.localaudio.LocalHomeUi
import tech.musxi.player.ui.localaudio.RestorePreviewDialog
import tech.musxi.player.ui.localaudio.localId
import tech.musxi.player.ui.theme.Accent
import tech.musxi.player.ui.theme.MusxiTheme
import tech.musxi.player.ui.theme.ThemeMode
import java.io.File

/**
 * Design sheets for local audio organization restore preview dialog (P2-5) in light and dark mode.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi", application = DesignTestApplication::class)
class LocalTransferSheetTest {
    @get:Rule val compose = createComposeRule()

    private val home = LocalHomeUi(
        folders = listOf(
            LocalFolderUi("a", "睡前音声", 12, "上次：第 3 条 · 23:18 · 共 12 条", continuePlayback = true, linkedDirectories = 1, unavailable = 0),
            LocalFolderUi("b", "三体 有声书", 48, "上次：第 17 条 · 41:05 · 共 48 条", continuePlayback = true, linkedDirectories = 0, unavailable = 0),
        ),
        unfiled = 3,
    )

    private val preview = LocalAudioRestorePreview(
        backupId = localId(400),
        expectedRevision = 7L,
        matchedItems = 18,
        unmatchedItems = 4,
        folders = 3,
        bookmarks = 7,
    )

    @Test fun restorePreviewLight() = captureRestorePreview("local_restore_preview_light", ThemeMode.LIGHT)

    @Test fun restorePreviewDark() = captureRestorePreview("local_restore_preview_dark", ThemeMode.DARK)

    private fun captureRestorePreview(name: String, mode: ThemeMode) {
        compose.setContent {
            MusxiTheme(accent = Accent.MIST, mode = mode) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    LocalAudioHome(
                        ui = home,
                        onOpenFolder = {},
                        onOpenUnfiled = {},
                        onNewFolder = {},
                        onResume = {},
                        onCancelImport = {},
                    )
                    RestorePreviewDialog(
                        preview = preview,
                        saving = false,
                        onDismiss = {},
                        onConfirm = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("恢复整理记录？").assertExists()
        compose.onRoot().captureRoboImage(File("build/design/$name.png").path)
    }
}
