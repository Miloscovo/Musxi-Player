package tech.musxi.player.design

import androidx.compose.foundation.background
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
import tech.musxi.core.localaudio.LocalAudioFolder
import tech.musxi.core.localaudio.LocalAudioProgressFilter
import tech.musxi.player.ui.localaudio.FolderMenu
import tech.musxi.player.ui.localaudio.ListenState
import tech.musxi.player.ui.localaudio.LocalAudioRowUi
import tech.musxi.player.ui.localaudio.LocalFolderPage
import tech.musxi.player.ui.localaudio.LocalFolderPageUi
import tech.musxi.player.ui.localaudio.LocalFolderSearchUi
import tech.musxi.player.ui.localaudio.LocalFolderUi
import tech.musxi.player.ui.localaudio.LocalSearchFilter
import tech.musxi.player.ui.localaudio.MenuPage
import tech.musxi.player.ui.localaudio.localId
import tech.musxi.player.ui.theme.Accent
import tech.musxi.player.ui.theme.MusxiTheme
import tech.musxi.player.ui.theme.ThemeMode
import java.io.File

/**
 * Design sheets for local audio folder search, filters, and the folder rule-sort submenu (P2-3).
 * Light, dark, 200% font, and empty search results at 360dp width.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi", application = DesignTestApplication::class)
class LocalSearchSortSheetTest {
    @get:Rule val compose = createComposeRule()

    private val folderUi = LocalFolderUi(
        id = localId(100),
        name = "睡前音声",
        count = 12,
        subtitle = "上次：第 3 条 · 23:18 · 共 12 条",
        continuePlayback = true,
        linkedDirectories = 1,
        unavailable = 0,
    )

    private val resultRows = listOf(
        LocalAudioRowUi(
            id = localId(1),
            title = "第三夜 · 雨声与低语",
            subtitle = "某某社团 · 听到 23:18 / 1:02:40",
            listen = ListenState.InProgress(1_398_000, 3_760_000),
            unavailable = false,
            durationMs = 3_760_000,
            bookmarks = 2,
            canRelink = false,
        ),
        LocalAudioRowUi(
            id = localId(2),
            title = "第五夜 · 窗外细雨（DSD64）",
            subtitle = "某某社团 · 18:45",
            listen = ListenState.InProgress(420_000, 1_125_000),
            unavailable = false,
            durationMs = 1_125_000,
            bookmarks = 1,
            canRelink = true,
        ),
    )

    private val pageUi = LocalFolderPageUi(
        folder = folderUi,
        rows = resultRows,
        resumeLine = "第 3 条 · 23:18",
        playingId = localId(1),
    )

    private val resultsSearch = LocalFolderSearchUi(
        open = true,
        filter = LocalSearchFilter(
            query = "雨",
            progress = LocalAudioProgressFilter.IN_PROGRESS,
            bookmarkedOnly = true,
        ),
        rows = resultRows,
        total = 2,
        answered = true,
    )

    private val emptySearch = LocalFolderSearchUi(
        open = true,
        filter = LocalSearchFilter(query = "海浪"),
        rows = emptyList(),
        total = 0,
        answered = true,
    )

    @Test fun searchResultsLight() = capturePage("local_search_results_light", ThemeMode.LIGHT, resultsSearch)
    @Test fun searchResultsDark() = capturePage("local_search_results_dark", ThemeMode.DARK, resultsSearch)
    @Test fun searchResultsLargeFont() = capturePage("local_search_results_largefont_light", ThemeMode.LIGHT, resultsSearch, fontScale = 2f)
    @Test fun searchEmptyLight() = capturePage("local_search_empty_light", ThemeMode.LIGHT, emptySearch)
    @Test fun sortMenuLight() = captureSortMenu("local_sort_menu_light", ThemeMode.LIGHT)
    @Test fun sortMenuDark() = captureSortMenu("local_sort_menu_dark", ThemeMode.DARK)

    private fun capturePage(name: String, mode: ThemeMode, search: LocalFolderSearchUi, fontScale: Float = 1f) {
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                MusxiTheme(accent = Accent.MIST, mode = mode) {
                    Surface(color = MaterialTheme.colorScheme.background) {
                        Box(Modifier.fillMaxSize()) {
                            LocalFolderPage(
                                ui = pageUi,
                                onBack = {},
                                onContinue = {},
                                onFromStart = {},
                                onAdd = {},
                                onPlay = {},
                                onMore = {},
                                onToggleSelect = {},
                                onStartSelect = {},
                                onEndSelect = {},
                                onSelectAll = {},
                                onOpenSearch = {},
                                search = search,
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(File("build/design/$name.png").path)
    }

    private fun captureSortMenu(name: String, mode: ThemeMode) {
        val folder = LocalAudioFolder(localId(100), "睡前音声")
        compose.setContent {
            MusxiTheme(accent = Accent.MIST, mode = mode) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    LocalFolderPage(
                        ui = pageUi,
                        onBack = {},
                        onContinue = {},
                        onFromStart = {},
                        onAdd = {},
                        onPlay = {},
                        onMore = {},
                        onToggleSelect = {},
                        onStartSelect = {},
                        onEndSelect = {},
                        onSelectAll = {},
                        onFolderMore = {},
                        folderMenu = {
                            FolderMenu(
                                expanded = true,
                                folder = folder,
                                links = emptyList(),
                                page = MenuPage.Sort,
                                busy = false,
                                onPage = {},
                                onDismiss = {},
                                onRename = {},
                                onToggleFromStart = {},
                                onRefresh = {},
                                onReauthorize = {},
                                onUnlink = {},
                                onDelete = {},
                            )
                        },
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(File("build/design/$name.png").path)
    }
}
