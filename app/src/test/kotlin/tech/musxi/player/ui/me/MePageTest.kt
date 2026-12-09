package tech.musxi.player.ui.me

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tech.musxi.core.settings.ThemeMode
import tech.musxi.player.design.DesignTestApplication
import tech.musxi.player.ui.components.RowSpec
import tech.musxi.player.ui.design.meMixedAccountStates
import tech.musxi.player.ui.design.meSampleUi
import tech.musxi.player.ui.theme.MusxiTheme

/**
 * Behavioral coverage for the streamlined "我的" root page and its category sub-pages:
 * root navigation & summary rows keep no internal copy of any setting, sub-page switches and
 * menus report requested changes cleanly, and rows grow at 200% font scale.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h1500dp-xhdpi", application = DesignTestApplication::class)
class MePageTest {
    @get:Rule val compose = createComposeRule()

    /** Sample page: auto-switch on, relaxed duration off, translation off, 128 MB of cache. */
    private var ui by mutableStateOf(meSampleUi())
    private var fontScale by mutableStateOf(1f)

    private fun setRootPage(actions: MeActions = MeActions(), appVersion: String = "") {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                MusxiTheme { MeScreen(ui = ui, actions = actions, appVersion = appVersion) }
            }
        }
    }

    private fun setPlaybackLibraryPage(actions: MeActions = MeActions()) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                MusxiTheme { MePlaybackLibraryPage(ui = ui, actions = actions, onBack = {}) }
            }
        }
    }

    private fun setLyricsPage(actions: MeActions = MeActions()) {
        compose.setContent {
            MusxiTheme { MeLyricsSettingsPage(lyrics = ui.lyrics, actions = actions, onBack = {}) }
        }
    }

    private fun setAppearancePage(actions: MeActions = MeActions()) {
        compose.setContent {
            MusxiTheme { MeAppearancePage(appearance = ui.appearance, actions = actions, onBack = {}) }
        }
    }

    private fun setLocalStoragePage(actions: MeActions = MeActions()) {
        compose.setContent {
            MusxiTheme { MeLocalStoragePage(appearance = ui.appearance, storage = ui.storage, actions = actions, onBack = {}) }
        }
    }

    private fun hasState(text: String) =
        SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text)

    // --- root category navigation & accounts ---------------------------------------------------

    @Test fun rootEntryRowsReportNavigationAndShowLiveSummaries() {
        val opened = mutableListOf<String>()
        setRootPage(
            MeActions(
                onOpenPlaybackLibrary = { opened += "playback" },
                onOpenLyricsSettings = { opened += "lyrics" },
                onOpenAppearance = { opened += "appearance" },
                onOpenLocalStorage = { opened += "storage" },
                onOpenAbout = { opened += "about" },
            ),
            appVersion = "0.2.0-alpha01",
        )
        compose.onNodeWithText("标准").assertExists()
        compose.onNodeWithText("字号中 · 居中").assertExists()
        compose.onNodeWithText("跟随系统 · 雾蓝").assertExists()
        compose.onNodeWithText("128 MB").assertExists()
        compose.onNodeWithText("0.2.0-alpha01").assertExists()

        for (title in listOf("播放与曲库", "歌词与锁屏", "外观与壁纸", "本地音频与存储", "关于")) {
            compose.onNodeWithText(title).performClick()
        }
        assertEquals(listOf("playback", "lyrics", "appearance", "storage", "about"), opened)
    }

    @Test fun accountRowsReportTheirPlatform() {
        val opened = mutableListOf<String>()
        setRootPage(MeActions(onOpenAccount = { opened += it.name }))
        for (title in listOf("云村用户 8842", "酷狗")) {
            compose.onNodeWithText(title).performClick()
        }
        assertEquals(listOf("NETEASE", "KUGOU"), opened)
    }

    @Test fun onlyRowsThatNeedTheUserSpeakAtTheRightEdge() {
        setRootPage()
        compose.onNodeWithText("连接").assertExists()
        compose.onNodeWithText("需要重新登录").assertDoesNotExist()
        compose.onNodeWithText("网易云 · 会员").assertExists()
        compose.runOnIdle { ui = ui.copy(accounts = meMixedAccountStates().map(::meAccountRowOf)) }
        compose.onNodeWithText("需要重新登录").assertExists()
        compose.onNodeWithText("登录已过期").assertExists()
        compose.onNodeWithText("网络异常").assertExists()
        compose.onNodeWithText("连接").assertDoesNotExist()
    }

    @Test fun anAccountRowStillSaysEverythingAtDoubleFontSize() {
        setRootPage()
        val row = compose.onNodeWithText("云村用户 8842")
        val normal = row.fetchSemanticsNode().size.height
        compose.runOnIdle { ui = ui.copy(accounts = meMixedAccountStates().map(::meAccountRowOf)) }
        compose.runOnIdle { fontScale = 2f }
        compose.waitForIdle()
        compose.onNodeWithText("需要重新登录").assertExists()
        compose.onNodeWithText("云村用户 8842").assertExists()
        val large = compose.onNodeWithText("云村用户 8842").fetchSemanticsNode().size.height
        assertTrue("account row stayed ${normal}px at font scale 2.0 (now ${large}px)", large > normal)
    }

    @Test fun aboutEntryNeedsAVersion() {
        setRootPage(appVersion = "")
        compose.onNodeWithText("关于").assertDoesNotExist()
    }

    @Test fun aboutEntryShowsTheVersionItIsGiven() {
        setRootPage(appVersion = "0.2.0-alpha01")
        compose.onNodeWithText("关于").assertExists()
        compose.onNodeWithText("0.2.0-alpha01").assertExists()
    }

    // --- sub-page switches & rows ---------------------------------------------------------------

    @Test fun anOnSwitchReportsOffAndTheRowKeepsTheCallersValue() {
        val seen = mutableListOf<Boolean>()
        setPlaybackLibraryPage(MeActions(onSetAutoSwitchSource = { seen += it }))
        val row = compose.onNodeWithText("自动切换音源")
        row.assert(hasState("已开启")).performClick()
        assertEquals(listOf(false), seen)
        row.assert(hasState("已开启"))
    }

    @Test fun anOffSwitchReportsOn() {
        val seen = mutableListOf<Boolean>()
        setLyricsPage(MeActions(onSetShowTranslation = { seen += it }))
        compose.onNodeWithText("显示翻译").assert(hasState("已关闭")).performClick()
        assertEquals(listOf(true), seen)
    }

    @Test fun lockScreenLyricsRowShowsCurrentModeAndOpensSubpage() {
        var opened = 0
        setLyricsPage(MeActions(onOpenLockScreenLyrics = { opened++ }))
        compose.onNodeWithText("锁屏歌词").performScrollTo().performClick()
        assertEquals(1, opened)
        ui = ui.copy(
            lyrics = ui.lyrics.copy(
                lockScreenLyricsMode = tech.musxi.core.settings.LockScreenLyricsMode.PAGE,
            ),
        )
        compose.waitForIdle()
        compose.onNodeWithText("锁屏歌词页").assertExists()
    }

    @Test fun theSwitchFollowsTheCallersNewValue() {
        setPlaybackLibraryPage(MeActions(onSetRelaxDuration = { on ->
            ui = ui.copy(playback = ui.playback.copy(relaxDuration = on))
        }))
        val row = compose.onNodeWithText("放宽时长匹配")
        row.assert(hasState("已关闭")).performClick()
        row.assert(hasState("已开启"))
    }

    @Test fun everySwitchRowHasSwitchRoleInItsSubpage() {
        setPlaybackLibraryPage()
        for (title in listOf("自动切换音源", "放宽时长匹配")) {
            compose.onNodeWithText(title)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
        }
    }

    @Test fun pickerRowsOpenAMenuInsteadOfReportingAnything() {
        val seen = mutableListOf<Any>()
        setAppearancePage(
            MeActions(
                onSelectThemeMode = { seen += it },
                onSelectAccent = { seen += it },
            ),
        )
        for (title in listOf("深色模式", "主题色")) {
            compose.onNodeWithText(title).performClick()
            compose.waitForIdle()
            compose.onAllNodes(isPopup()).assertCountEquals(1)
        }
        assertTrue("opening a menu is not a choice: $seen", seen.isEmpty())
    }

    @Test fun pickerRowsShowTheCurrentValueAndAreButtons() {
        setAppearancePage()
        for (value in listOf("跟随系统", "雾蓝")) compose.onNodeWithText(value).assertExists()
        for (title in listOf("深色模式", "主题色")) {
            compose.onNodeWithText(title).assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        }
    }

    @Test fun theCacheRowClearsOnlyWhenThereIsSomethingToClear() {
        var cleared = 0
        setLocalStoragePage(MeActions(onClearCache = { cleared++ }))
        compose.onNodeWithText("缓存").performScrollTo().performClick()
        assertEquals(1, cleared)

        compose.runOnIdle { ui = ui.copy(storage = MeStorageUi("0 KB", clearable = false)) }
        compose.onNodeWithText("缓存").performScrollTo().assertHasNoClickAction().performClick()
        assertEquals("an empty cache must not start a clear", 1, cleared)
    }

    // --- layout --------------------------------------------------------------------------------

    @Test fun aRowIsNeverShorterThanTheSharedRowMinimum() {
        setRootPage(appVersion = "0.2.0-alpha01")
        for (title in listOf("播放与曲库", "歌词与锁屏", "外观与壁纸", "本地音频与存储", "关于", "云村用户 8842", "酷狗")) {
            compose.onNodeWithText(title).assertHeightIsAtLeast(RowSpec.minHeight)
        }
    }

    @Test fun rowsGrowWithTheFontScaleInsteadOfClipping() {
        setPlaybackLibraryPage()
        val row = compose.onNodeWithText("自动切换音源")
        val normal = row.fetchSemanticsNode().size.height
        compose.runOnIdle { fontScale = 2f }
        compose.waitForIdle()
        val large = row.fetchSemanticsNode().size.height
        assertTrue("row stayed ${normal}px at font scale 2.0 (now ${large}px)", large > normal)
    }

    // --- dark mode menu ------------------------------------------------------------------------

    @Test fun darkModeMenuReportsOnlyARealChange() {
        val picked = mutableListOf<ThemeMode>()
        setAppearancePage(MeActions(onSelectThemeMode = { picked += it }))
        fun choice(label: String) = compose.onNode(hasText(label) and hasAnyAncestor(isPopup()))
        fun open() {
            compose.onNodeWithText("深色模式").performClick()
            compose.waitForIdle()
        }

        open()
        choice("跟随系统").assertIsSelected().performClick()
        compose.waitForIdle()
        open()
        choice("深色").assertIsNotSelected().performClick()
        compose.waitForIdle()
        open()
        choice("浅色").performClick()
        compose.waitForIdle()
        compose.onAllNodes(isPopup()).assertCountEquals(0)
        assertEquals(listOf(ThemeMode.DARK, ThemeMode.LIGHT), picked)
    }

    @Test fun appearancePageExposesWidgetStudioRow() {
        var openedStudio = false
        setAppearancePage(MeActions(onOpenWidgetStudio = { openedStudio = true }))
        compose.onNodeWithText("桌面微件").performScrollTo().performClick()
        compose.waitForIdle()
        assertTrue(openedStudio)
    }

    @Test fun widgetStudioSwitchesSizesAndStyles() {
        compose.setContent {
            MusxiTheme {
                WidgetStudioPage(dark = false, onBack = {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("添加「4×2 氛围歌词」到桌面").performScrollTo()
        compose.onNodeWithText("2×2 唱片封面").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("添加「2×2 唱片封面」到桌面").performScrollTo()
        compose.onNodeWithText("通透玻璃").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("晴天").performScrollTo()
    }

    @Test fun widgetStudioShowsManualGuideDialogWhenPinUnsupported() {
        compose.setContent {
            MusxiTheme {
                WidgetStudioPage(dark = false, onBack = {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("添加「4×2 氛围歌词」到桌面").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("尚未添加到桌面").assertIsDisplayed()
        compose.onNodeWithText("打开应用信息").assertIsDisplayed()
    }
}
