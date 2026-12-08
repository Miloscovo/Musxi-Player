package tech.musxi.player.ui.me

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tech.musxi.core.cache.CacheMaintenanceState
import tech.musxi.core.settings.AppSettings
import tech.musxi.core.settings.LockScreenLyricsLayout
import tech.musxi.core.settings.LockScreenLyricsMode
import tech.musxi.core.settings.LyricsAlignment
import tech.musxi.playback.StatusBarLyricsConnection
import tech.musxi.playback.StatusBarLyricsStatus
import tech.musxi.player.design.DesignTestApplication
import tech.musxi.player.lockscreen.LockScreenLyricsEnvironment
import tech.musxi.player.lockscreen.LockScreenLyricsPhase
import tech.musxi.player.lockscreen.LockScreenLyricsState
import tech.musxi.player.ui.account.AboutUpdateUi
import tech.musxi.player.ui.account.AccountPageActions
import tech.musxi.player.ui.account.UpdateActions
import tech.musxi.player.ui.account.toRowUi
import tech.musxi.player.ui.design.meCommonAccountStates
import tech.musxi.player.ui.design.meSampleUi
import tech.musxi.player.ui.nav.rememberNavStackState
import tech.musxi.player.ui.shell.MeTab
import tech.musxi.player.ui.shell.MeTabActions
import tech.musxi.player.ui.theme.Accent
import tech.musxi.player.ui.theme.MusxiTheme

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h1500dp-xhdpi", application = DesignTestApplication::class)
class LyricsSettingsUiTest {
    @get:Rule val compose = createComposeRule()

    private fun hasState(text: String) =
        SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text)

    private fun fontWeightOfTag(tag: String): FontWeight? {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        return results.first().layoutInput.style.fontWeight
    }

    private fun textAlignOfTag(tag: String): TextAlign {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        return results.first().layoutInput.style.textAlign
    }

    // --- pure mapping and labels ----------------------------------------------------------------

    @Test fun labelsCoverAllLyricsAlignmentAndLockScreenLayoutValues() {
        assertEquals(listOf("居中", "左对齐"), LyricsAlignment.entries.map(::lyricsAlignmentLabel))
        assertEquals(
            listOf("精致多行沉浸式", "信息上收 · 大歌词舞台"),
            LockScreenLyricsLayout.entries.map(::lockScreenLyricsLayoutLabel),
        )
    }

    @Test fun meUiOfMapsAllFiveP36LyricsFields() {
        val defaults = meUiOf(emptyList(), AppSettings(), Accent.MIST, CacheMaintenanceState())
        assertEquals(LyricsAlignment.CENTER, defaults.lyrics.alignment)
        assertEquals(500, defaults.lyrics.mainFontWeight)
        assertEquals(400, defaults.lyrics.translationFontWeight)
        assertFalse(defaults.lyrics.inactiveBlur)
        assertEquals(LockScreenLyricsLayout.IMMERSIVE_MULTILINE, defaults.lyrics.lockScreenLyricsLayout)

        val custom = meUiOf(
            accounts = emptyList(),
            settings = AppSettings(
                lyricsAlignment = LyricsAlignment.START,
                lyricsMainFontWeight = 700,
                lyricsTranslationFontWeight = 300,
                lyricsInactiveBlur = true,
                lockScreenLyricsLayout = LockScreenLyricsLayout.TOP_HEADER_STAGE,
            ),
            accent = Accent.MIST,
            cache = CacheMaintenanceState(),
        )
        assertEquals(LyricsAlignment.START, custom.lyrics.alignment)
        assertEquals(700, custom.lyrics.mainFontWeight)
        assertEquals(300, custom.lyrics.translationFontWeight)
        assertTrue(custom.lyrics.inactiveBlur)
        assertEquals(LockScreenLyricsLayout.TOP_HEADER_STAGE, custom.lyrics.lockScreenLyricsLayout)
    }

    @Test fun statusBarLyricsMappingAndSubtitlesCoverEveryConnectionState() {
        val disabled = statusBarLyricsSubtitle(false, StatusBarLyricsStatus(connection = StatusBarLyricsConnection.CONNECTED))
        assertTrue(disabled.contains("Lyricon"))

        val byState = StatusBarLyricsConnection.entries.associateWith { conn ->
            statusBarLyricsSubtitle(true, StatusBarLyricsStatus(connection = conn))
        }
        assertTrue(byState[StatusBarLyricsConnection.UNSUPPORTED]!!.contains("Android 9"))
        assertTrue(byState[StatusBarLyricsConnection.CONNECTING]!!.contains("正在连接"))
        assertTrue(byState[StatusBarLyricsConnection.CONNECTED]!!.contains("握手"))
        assertTrue(byState[StatusBarLyricsConnection.NOT_CONNECTED]!!.contains("不影响正常播放"))
        assertTrue(byState[StatusBarLyricsConnection.UNAVAILABLE]!!.contains("暂不可用"))
        assertTrue(byState[StatusBarLyricsConnection.IDLE]!!.contains("连接 Lyricon 后"))

        val mapped = meUiOf(
            accounts = emptyList(),
            settings = AppSettings(statusBarLyricsEnabled = true),
            accent = Accent.MIST,
            cache = CacheMaintenanceState(),
            statusBarLyricsStatus = StatusBarLyricsStatus(connection = StatusBarLyricsConnection.CONNECTED),
        )
        assertTrue(mapped.lyrics.statusBarLyricsEnabled)
        assertEquals(StatusBarLyricsConnection.CONNECTED, mapped.lyrics.statusBarLyricsStatus.connection)
    }

    // --- MeWeightSliderRow ----------------------------------------------------------------------

    @Test fun weightSliderRowSnapsToStep100UpdatesSampleFontWeightAndCommitsOnChange() {
        var weight by mutableIntStateOf(500)
        val committed = mutableListOf<Int>()
        compose.setContent {
            MusxiTheme {
                MeWeightSliderRow(
                    title = "主文字重",
                    weight = weight,
                    sampleText = "歌词",
                    onCommit = {
                        committed += it
                        weight = it
                    },
                    testTagPrefix = "weight-test",
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithTag("weight-test-value").assert(SemanticsMatcher.expectValue(SemanticsProperties.Text, listOf(androidx.compose.ui.text.AnnotatedString("500"))))
        assertEquals(FontWeight(500), fontWeightOfTag("weight-test-sample"))
        compose.onNodeWithTag("weight-test-slider").assert(hasState("主文字重 500"))

        // Value 520 snaps back to 500, matching current weight -> should not invoke onCommit.
        compose.onNodeWithTag("weight-test-slider")
            .performSemanticsAction(SemanticsActions.SetProgress) { it(520f) }
        compose.waitForIdle()
        assertTrue("snapping to same weight should not commit: $committed", committed.isEmpty())

        // Value 680 snaps to 700, updates sample FontWeight(700), and commits 700.
        compose.onNodeWithTag("weight-test-slider")
            .performSemanticsAction(SemanticsActions.SetProgress) { it(680f) }
        compose.waitForIdle()
        assertEquals(listOf(700), committed)
        assertEquals(FontWeight(700), fontWeightOfTag("weight-test-sample"))
        compose.onNodeWithTag("weight-test-slider").assert(hasState("主文字重 700"))
        compose.onNodeWithText("700").assertExists()

        // Out-of-range values clamp to 100..900.
        compose.onNodeWithTag("weight-test-slider")
            .performSemanticsAction(SemanticsActions.SetProgress) { it(20f) }
        compose.waitForIdle()
        assertEquals(listOf(700, 100), committed)
        assertEquals(FontWeight(100), fontWeightOfTag("weight-test-sample"))

        compose.onNodeWithTag("weight-test-slider")
            .performSemanticsAction(SemanticsActions.SetProgress) { it(980f) }
        compose.waitForIdle()
        assertEquals(listOf(700, 100, 900), committed)
        assertEquals(FontWeight(900), fontWeightOfTag("weight-test-sample"))
    }

    // --- MeLyricsSettingsPage integration + live preview ----------------------------------------

    @Test fun meLyricsSettingsPagePreviewAndControlsWorkTogether() {
        var ui by mutableStateOf(meSampleUi())
        val alignments = mutableListOf<LyricsAlignment>()
        val mainWeights = mutableListOf<Int>()
        val translationWeights = mutableListOf<Int>()
        val blurs = mutableListOf<Boolean>()

        compose.setContent {
            MusxiTheme {
                MeLyricsSettingsPage(
                    lyrics = ui.lyrics,
                    actions = MeActions(
                        onSetShowTranslation = {
                            ui = ui.copy(lyrics = ui.lyrics.copy(showTranslation = it))
                        },
                        onSelectLyricsAlignment = {
                            alignments += it
                            ui = ui.copy(lyrics = ui.lyrics.copy(alignment = it))
                        },
                        onSetLyricsMainFontWeight = {
                            mainWeights += it
                            ui = ui.copy(lyrics = ui.lyrics.copy(mainFontWeight = it))
                        },
                        onSetLyricsTranslationFontWeight = {
                            translationWeights += it
                            ui = ui.copy(lyrics = ui.lyrics.copy(translationFontWeight = it))
                        },
                        onSetLyricsInactiveBlur = {
                            blurs += it
                            ui = ui.copy(lyrics = ui.lyrics.copy(inactiveBlur = it))
                        },
                    ),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()

        // Preview reflects initial state (translation hidden in meSampleUi, centered, 500 -> active 600).
        compose.onNodeWithTag(MeLyricsPreviewTag).assertExists()
        compose.onNodeWithTag(MeLyricsPreviewActiveTag).assertExists()
        compose.onNodeWithTag(MeLyricsPreviewTranslationTag).assertDoesNotExist()
        assertEquals(FontWeight(600), fontWeightOfTag(MeLyricsPreviewActiveTag))

        // Toggling showTranslation reveals translation line in the live preview card.
        compose.onNodeWithText("显示翻译").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(MeLyricsPreviewTranslationTag).assertExists()
        assertEquals(FontWeight(400), fontWeightOfTag(MeLyricsPreviewTranslationTag))

        // Alignment picker row
        compose.onNodeWithText("歌词对齐").assertExists()
        compose.onNodeWithText("居中").assertExists()
        compose.onNodeWithText("歌词对齐").performClick()
        compose.waitForIdle()
        compose.onAllNodes(isPopup()).assertCountEquals(1)
        compose.onNode(hasText("居中") and hasAnyAncestor(isPopup())).assertIsSelected()
        compose.onNode(hasText("左对齐") and hasAnyAncestor(isPopup())).assertIsNotSelected().performClick()
        compose.waitForIdle()
        compose.onAllNodes(isPopup()).assertCountEquals(0)
        assertEquals(listOf(LyricsAlignment.START), alignments)
        compose.onNodeWithText("左对齐").assertExists()
        assertEquals(TextAlign.Start, textAlignOfTag(MeLyricsPreviewActiveTag))

        // Weight sliders update both callbacks and live preview card typography.
        compose.onNodeWithText("主文字重").assertExists()
        compose.onNodeWithText("译文字重").assertExists()
        compose.onNodeWithText("翻译示例").assertExists()
        compose.onNodeWithTag("me-lyrics-main-weight-slider")
            .performSemanticsAction(SemanticsActions.SetProgress) { it(800f) }
        compose.onNodeWithTag("me-lyrics-translation-weight-slider")
            .performSemanticsAction(SemanticsActions.SetProgress) { it(300f) }
        compose.waitForIdle()
        assertEquals(listOf(800), mainWeights)
        assertEquals(listOf(300), translationWeights)
        assertEquals(FontWeight(900), fontWeightOfTag(MeLyricsPreviewActiveTag))
        assertEquals(FontWeight(300), fontWeightOfTag(MeLyricsPreviewTranslationTag))

        // Inactive blur switch
        val blurRow = compose.onNodeWithText("非当前行轻度模糊")
        blurRow.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
        blurRow.assert(hasState("已关闭"))
        compose.onNodeWithText("聚焦当前歌词，浏览歌词时自动恢复清晰").assertExists()
        blurRow.performClick()
        compose.waitForIdle()
        assertEquals(listOf(true), blurs)
        blurRow.assert(hasState("已开启"))
    }

    // --- LockScreenLyricsSettingsPage -----------------------------------------------------------

    @Test fun lockScreenSettingsPageShowsLayoutGroupOnlyInPageModeAndReportsSelection() {
        var ui by mutableStateOf(
            lockScreenLyricsSettingsUiOf(
                mode = LockScreenLyricsMode.OFF,
                state = LockScreenLyricsState(
                    phase = LockScreenLyricsPhase.DISABLED,
                    environment = LockScreenLyricsEnvironment(enabled = false, hostAvailable = true, overlayGranted = false),
                ),
            ),
        )
        val layouts = mutableListOf<LockScreenLyricsLayout>()
        compose.setContent {
            MusxiTheme {
                LockScreenLyricsSettingsPage(
                    ui = ui,
                    actions = LockScreenLyricsSettingsActions(
                        onSelectLayout = {
                            layouts += it
                            ui = ui.copy(layout = it)
                        },
                    ),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("页面风格").assertDoesNotExist()
        compose.onNodeWithText("精致多行沉浸式").assertDoesNotExist()

        ui = ui.copy(mode = LockScreenLyricsMode.CARD)
        compose.waitForIdle()
        compose.onNodeWithText("页面风格").assertDoesNotExist()

        ui = lockScreenLyricsSettingsUiOf(
            mode = LockScreenLyricsMode.PAGE,
            state = LockScreenLyricsState(
                phase = LockScreenLyricsPhase.SHOWN,
                environment = LockScreenLyricsEnvironment(enabled = true, hostAvailable = true, overlayGranted = true),
            ),
            layout = LockScreenLyricsLayout.IMMERSIVE_MULTILINE,
        )
        compose.waitForIdle()

        compose.onNodeWithText("页面风格").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("精致多行沉浸式").performScrollTo().assertIsSelected()
        compose.onNodeWithText("信息上收 · 大歌词舞台").performScrollTo().assertIsNotSelected().performClick()
        compose.waitForIdle()

        assertEquals(listOf(LockScreenLyricsLayout.TOP_HEADER_STAGE), layouts)
        compose.onNodeWithText("信息上收 · 大歌词舞台").assertIsSelected()
        compose.onNodeWithText("精致多行沉浸式").assertIsNotSelected()
    }

    // --- MeTab wiring ---------------------------------------------------------------------------

    @Test fun meTabWiresNewLyricsAndLockScreenLayoutCallbacks() {
        var ui by mutableStateOf(meSampleUi())
        val alignments = mutableListOf<LyricsAlignment>()
        val mainWeights = mutableListOf<Int>()
        val translationWeights = mutableListOf<Int>()
        val blurs = mutableListOf<Boolean>()
        val layouts = mutableListOf<LockScreenLyricsLayout>()
        val statusBarToggles = mutableListOf<Boolean>()

        compose.setContent {
            val nav = rememberNavStackState("me", maxDepth = 4)
            MusxiTheme {
                MeTab(
                    nav = nav,
                    ui = ui,
                    accountRows = meCommonAccountStates().map { it.toRowUi() },
                    dark = false,
                    actions = MeTabActions(
                        onSelectLyricsAlignment = { alignments += it },
                        onSetLyricsMainFontWeight = { mainWeights += it },
                        onSetLyricsTranslationFontWeight = { translationWeights += it },
                        onSetLyricsInactiveBlur = { blurs += it },
                        onSelectLockScreenLyricsLayout = { layouts += it },
                        onSetStatusBarLyricsEnabled = { statusBarToggles += it },
                    ),
                    accountActions = AccountPageActions(),
                    appVersion = "0.2.0-alpha01",
                    update = AboutUpdateUi(
                        developmentBuild = false, checking = false, checkNote = null, release = null,
                        autoCheck = null, badge = false,
                    ),
                    updateActions = UpdateActions(),
                    bottomInset = 0.dp,
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("歌词与锁屏").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("歌词对齐").performClick()
        compose.waitForIdle()
        compose.onNode(hasText("左对齐") and hasAnyAncestor(isPopup())).performClick()
        compose.onNodeWithTag("me-lyrics-main-weight-slider")
            .performSemanticsAction(SemanticsActions.SetProgress) { it(600f) }
        compose.onNodeWithTag("me-lyrics-translation-weight-slider")
            .performSemanticsAction(SemanticsActions.SetProgress) { it(200f) }
        compose.onNodeWithText("非当前行轻度模糊").performClick()
        compose.onNodeWithText("状态栏 / 灵动岛歌词").performScrollTo().performClick()
        compose.waitForIdle()

        assertEquals(listOf(LyricsAlignment.START), alignments)
        assertEquals(listOf(600), mainWeights)
        assertEquals(listOf(200), translationWeights)
        assertEquals(listOf(true), blurs)
        assertEquals(listOf(true), statusBarToggles)

        ui = ui.copy(
            lyrics = ui.lyrics.copy(
                lockScreenLyricsMode = LockScreenLyricsMode.PAGE,
                lockScreenLyricsLayout = LockScreenLyricsLayout.IMMERSIVE_MULTILINE,
            ),
        )
        compose.waitForIdle()
        compose.onNodeWithText("锁屏歌词").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("信息上收 · 大歌词舞台").performScrollTo().performClick()
        compose.waitForIdle()

        assertEquals(listOf(LockScreenLyricsLayout.TOP_HEADER_STAGE), layouts)
    }
}
