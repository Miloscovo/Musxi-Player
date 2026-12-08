package tech.musxi.player.ui.me

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import tech.musxi.player.ui.account.AboutUpdateUi
import tech.musxi.player.ui.account.UpdateActions
import tech.musxi.player.ui.components.ReadableWidthBox
import tech.musxi.player.ui.components.ValueRow
import tech.musxi.player.ui.shell.MinScrollableRange
import tech.musxi.player.ui.shell.PageTopBar
import tech.musxi.player.ui.shell.hasScrollableRange
import tech.musxi.player.ui.shell.largeTitle
import tech.musxi.player.ui.shell.rememberTitleProbe
import tech.musxi.player.ui.theme.Space

/**
 * The "我的" root page: accounts at the top, concise categorized entry rows in the middle with live
 * value summaries, and the "关于" sub-page entry at the bottom. Detailed controls live in their
 * dedicated sub-pages ([MePlaybackLibraryPage], [MeLyricsSettingsPage], [MeAppearancePage],
 * [MeLocalStoragePage], [MeAboutPage]).
 */
@Suppress("UNUSED_PARAMETER")
@Composable
fun MeScreen(
    ui: MeUi,
    actions: MeActions,
    modifier: Modifier = Modifier,
    /** Room for the floating dock: the page scrolls underneath it. */
    bottomInset: Dp = 0.dp,
    /** Empty hides the 关于 entry. */
    appVersion: String = "",
    update: AboutUpdateUi = AboutUpdateUi(
        developmentBuild = false, checking = false, checkNote = null, release = null,
        autoCheck = null, badge = false,
    ),
    updateActions: UpdateActions = UpdateActions(),
    /** Hoisted so tapping the "我的" tab again can scroll back to the top. */
    scrollState: androidx.compose.foundation.ScrollState = rememberScrollState(),
) {
    val cs = MaterialTheme.colorScheme
    // Once the title has gone under the shell's top bar, the bar says "我的" (spec section 10).
    val titleProbe = rememberTitleProbe()
    val minCollapseRangePx = with(LocalDensity.current) { MinScrollableRange.toPx() }
    PageTopBar("我的", titleProbe, canCollapse = { scrollState.hasScrollableRange(minCollapseRangePx) })
    ReadableWidthBox(modifier) {
        Column(
            Modifier.fillMaxSize().verticalScroll(scrollState)
                .padding(horizontal = Space.page),
        ) {
            Spacer(Modifier.height(Space.section))
            Text(
                "我的",
                style = MaterialTheme.typography.headlineSmall,
                color = cs.onSurface,
                modifier = Modifier.largeTitle(titleProbe),
            )
            Spacer(Modifier.height(Space.section))

            MeAccountsGroup(ui.accounts, actions.onOpenAccount)
            Spacer(Modifier.height(10.dp))
            MeGroup(title = null) {
                MeValueRow(
                    title = "扫码登录电脑端",
                    value = "局域网同步",
                    onClick = actions.onOpenPcPairing,
                    chevron = true,
                )
            }
            Spacer(Modifier.height(Space.section))

            MeGroup(title = "设置") {
                MeValueRow(
                    title = "播放与曲库",
                    value = playbackLibrarySummary(ui),
                    onClick = actions.onOpenPlaybackLibrary,
                    chevron = true,
                )
                MeDivider()
                MeValueRow(
                    title = "歌词与锁屏",
                    value = lyricsSummary(ui.lyrics),
                    onClick = actions.onOpenLyricsSettings,
                    chevron = true,
                )
                MeDivider()
                MeValueRow(
                    title = "外观与壁纸",
                    value = appearanceSummary(ui.appearance),
                    onClick = actions.onOpenAppearance,
                    chevron = true,
                    leading = { AccentDot(ui.appearance.accent, 10.dp) },
                )
                MeDivider()
                MeValueRow(
                    title = "本地音频与存储",
                    value = localStorageSummary(ui.appearance, ui.storage),
                    onClick = actions.onOpenLocalStorage,
                    chevron = true,
                )
            }

            if (appVersion.isNotEmpty()) {
                Spacer(Modifier.height(Space.section))
                MeGroup(title = null) {
                    ValueRow(
                        title = "关于",
                        value = if (update.release != null) "有新版本" else appVersion,
                        onClick = actions.onOpenAbout,
                        chevron = true,
                        valueColor = if (update.release != null) cs.primary else cs.onSurfaceVariant,
                        leading = if (update.badge) {
                            { Box(Modifier.size(8.dp).clip(CircleShape).background(cs.error)) }
                        } else null,
                    )
                }
            }

            // Clears the floating dock, so the last group can scroll above it.
            Spacer(Modifier.height(Space.section + bottomInset))
        }
    }
}
