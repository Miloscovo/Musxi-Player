package tech.musxi.player.ui.me

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import tech.musxi.core.playback.PreferredAudioQuality
import tech.musxi.core.settings.LyricsAlignment
import tech.musxi.core.settings.LyricsFontSize
import tech.musxi.core.settings.ThemeMode
import tech.musxi.player.ui.account.AboutSection
import tech.musxi.player.ui.account.AboutUpdateUi
import tech.musxi.player.ui.account.UpdateActions
import tech.musxi.player.ui.components.ReadableWidthBox
import tech.musxi.player.ui.library.LibraryLock
import tech.musxi.player.ui.theme.Accent
import tech.musxi.player.ui.theme.Space
import tech.musxi.player.ui.wallpaper.WallpaperKind
import tech.musxi.player.ui.wallpaper.WallpaperSettingRow
import tech.musxi.player.widget.WidgetAppearanceStore

/** Shared scaffold for every sub-page inside the "我的" tab: 56dp back bar + large title + scroll body. */
@Composable
internal fun MeSubPageScaffold(
    title: String,
    onBack: () -> Unit,
    bottomInset: Dp,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ReadableWidthBox(modifier) {
        Column(Modifier.fillMaxSize().padding(horizontal = Space.page)) {
            Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回",
                        tint = cs.onSurface,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                Text(title, style = MaterialTheme.typography.headlineSmall, color = cs.onSurface)
                Spacer(Modifier.height(Space.section))
                content()
                Spacer(Modifier.height(Space.section + bottomInset))
            }
        }
    }
}

/** Which picker menu is open inside a settings sub-page, one at a time. */
private class OpenPicker(val current: MePicker?, val open: (MePicker?) -> Unit) {
    fun expanded(picker: MePicker) = current == picker
    fun expand(picker: MePicker) = open(picker)
    fun dismiss() = open(null)
}

/** Sub-page behind "我的 → 播放与曲库". */
@Composable
fun MePlaybackLibraryPage(
    ui: MeUi,
    actions: MeActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp,
) {
    var openPicker by remember { mutableStateOf<MePicker?>(null) }
    val picker = OpenPicker(openPicker) { openPicker = it }
    MeSubPageScaffold(title = "播放与曲库", onBack = onBack, bottomInset = bottomInset, modifier = modifier) {
        MeGroup(title = "播放") {
            MeSwitchRow(
                "自动切换音源",
                ui.playback.autoSwitchSource,
                actions.onSetAutoSwitchSource,
                subtitle = "当前平台无法播放时，自动尝试其他平台",
            )
            MeDivider()
            MeSwitchRow(
                "放宽时长匹配",
                ui.playback.relaxDuration,
                actions.onSetRelaxDuration,
                subtitle = "换源时接受时长略有出入的版本",
            )
            MeDivider()
            MePickerRow(
                "默认音质",
                PreferredAudioQuality.entries,
                ui.playback.quality,
                ::qualityLabel,
                expanded = picker.expanded(MePicker.QUALITY),
                onExpand = { picker.expand(MePicker.QUALITY) },
                onDismiss = picker::dismiss,
                onSelect = actions.onSelectQuality,
            )
        }
        Spacer(Modifier.height(Space.section))
        MeGroup(
            title = "曲库首页",
            footer = "锁定后每次打开默认进入该平台，曲库页左右滑动将直接切换「搜索」与「我的」。",
        ) {
            MeSwitchRow(
                "每日推荐",
                ui.playback.recommendations,
                actions.onSetRecommendations,
                subtitle = "在曲库首页显示每日推荐和猜你喜欢",
            )
            MeDivider()
            MePickerRow(
                "锁定平台",
                LibraryLock.entries,
                ui.libraryLock,
                { it.label },
                expanded = picker.expanded(MePicker.LIBRARY_LOCK),
                onExpand = { picker.expand(MePicker.LIBRARY_LOCK) },
                onDismiss = picker::dismiss,
                onSelect = actions.onSelectLibraryLock,
            )
        }
    }
}

/** Sub-page behind "我的 → 歌词与锁屏", featuring a live preview card above the layout controls. */
@Composable
fun MeLyricsSettingsPage(
    lyrics: MeLyricsUi,
    actions: MeActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp,
) {
    var openPicker by remember { mutableStateOf<MePicker?>(null) }
    val picker = OpenPicker(openPicker) { openPicker = it }
    MeSubPageScaffold(title = "歌词与锁屏", onBack = onBack, bottomInset = bottomInset, modifier = modifier) {
        LyricsLivePreviewCard(lyrics = lyrics)
        Spacer(Modifier.height(Space.section))
        MeGroup(title = "显示与排版") {
            MeSwitchRow("颜色跟随封面", lyrics.followCover, actions.onSetFollowCover)
            MeDivider()
            MeSwitchRow(
                title = "显示翻译",
                checked = lyrics.showTranslation,
                onCheckedChange = actions.onSetShowTranslation,
                subtitle = "仅调整应用内的译文显示，不改变状态栏推送内容",
            )
            MeDivider()
            MePickerRow(
                "字号",
                LyricsFontSize.entries,
                lyrics.fontSize,
                ::fontSizeLabel,
                expanded = picker.expanded(MePicker.FONT_SIZE),
                onExpand = { picker.expand(MePicker.FONT_SIZE) },
                onDismiss = picker::dismiss,
                onSelect = actions.onSelectFontSize,
                choiceSample = { size -> LyricsSizeSample(size) },
            )
            MeDivider()
            MePickerRow(
                "歌词对齐",
                LyricsAlignment.entries,
                lyrics.alignment,
                ::lyricsAlignmentLabel,
                expanded = picker.expanded(MePicker.LYRICS_ALIGNMENT),
                onExpand = { picker.expand(MePicker.LYRICS_ALIGNMENT) },
                onDismiss = picker::dismiss,
                onSelect = actions.onSelectLyricsAlignment,
            )
            MeDivider()
            MeWeightSliderRow(
                title = "主文字重",
                weight = lyrics.mainFontWeight,
                sampleText = "歌词",
                onCommit = actions.onSetLyricsMainFontWeight,
                testTagPrefix = "me-lyrics-main-weight",
            )
            MeDivider()
            MeWeightSliderRow(
                title = "译文字重",
                weight = lyrics.translationFontWeight,
                sampleText = "翻译示例",
                onCommit = actions.onSetLyricsTranslationFontWeight,
                testTagPrefix = "me-lyrics-translation-weight",
            )
            MeDivider()
            MeSwitchRow(
                title = "非当前行轻度模糊",
                checked = lyrics.inactiveBlur,
                onCheckedChange = actions.onSetLyricsInactiveBlur,
                subtitle = "聚焦当前歌词，浏览歌词时自动恢复清晰",
            )
        }
        Spacer(Modifier.height(Space.section))
        MeGroup(
            title = "锁屏与状态栏",
            footer = "锁屏歌词与状态栏歌词相互独立，可按需分别开关。状态栏外发依赖系统侧 Lyricon 接收端，未连接时不影响正常播放。",
        ) {
            MeValueRow(
                title = "锁屏歌词",
                value = lockScreenLyricsModeLabel(lyrics.lockScreenLyricsMode),
                onClick = actions.onOpenLockScreenLyrics,
            )
            MeDivider()
            MeSwitchRow(
                title = "状态栏 / 灵动岛歌词",
                checked = lyrics.statusBarLyricsEnabled,
                onCheckedChange = actions.onSetStatusBarLyricsEnabled,
                subtitle = statusBarLyricsSubtitle(lyrics.statusBarLyricsEnabled, lyrics.statusBarLyricsStatus),
            )
        }
    }
}

/** Sub-page behind "我的 → 外观与壁纸". */
@Composable
fun MeAppearancePage(
    appearance: MeAppearanceUi,
    actions: MeActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp,
) {
    var openPicker by remember { mutableStateOf<MePicker?>(null) }
    val picker = OpenPicker(openPicker) { openPicker = it }
    MeSubPageScaffold(title = "外观与壁纸", onBack = onBack, bottomInset = bottomInset, modifier = modifier) {
        MeGroup(title = "视觉外观") {
            MePickerRow(
                "深色模式",
                ThemeMode.entries,
                appearance.themeMode,
                ::themeModeLabel,
                expanded = picker.expanded(MePicker.THEME_MODE),
                onExpand = { picker.expand(MePicker.THEME_MODE) },
                onDismiss = picker::dismiss,
                onSelect = actions.onSelectThemeMode,
            )
            MeDivider()
            MeSwitchRow("透明效果", appearance.transparency, actions.onSetTransparency)
            MeDivider()
            MePickerRow(
                "主题色",
                Accent.entries,
                appearance.accent,
                { it.label },
                expanded = picker.expanded(MePicker.ACCENT),
                onExpand = { picker.expand(MePicker.ACCENT) },
                onDismiss = picker::dismiss,
                onSelect = actions.onSelectAccent,
                rowLeading = { AccentDot(appearance.accent, 10.dp) },
                choiceLeading = { accent -> AccentDot(accent, 12.dp) },
            )
        }
        Spacer(Modifier.height(Space.section))
        MeGroup(title = "个性化壁纸") {
            WallpaperSettingRow(WallpaperKind.INTERFACE)
            MeDivider()
            WallpaperSettingRow(WallpaperKind.PLAYER)
        }
        Spacer(Modifier.height(Space.section))
        val widgetConfig by WidgetAppearanceStore.flow(LocalContext.current).collectAsState()
        MeGroup(
            title = "桌面",
            footer = "选择 4×1、4×2 或 2×2 样式与质感，并可直接添加到桌面。",
        ) {
            MeValueRow(
                "桌面微件",
                "${widgetConfig.style.label} · ${widgetConfig.transparency.label}",
                onClick = actions.onOpenWidgetStudio,
            )
        }
    }
}

/** Sub-page behind "我的 → 本地音频与存储". */
@Composable
fun MeLocalStoragePage(
    appearance: MeAppearanceUi,
    storage: MeStorageUi,
    actions: MeActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp,
) {
    MeSubPageScaffold(title = "本地音频与存储", onBack = onBack, bottomInset = bottomInset, modifier = modifier) {
        MeGroup(title = "本地音频") {
            MeSwitchRow(
                "读取本地封面",
                appearance.localArtwork,
                actions.onSetLocalArtwork,
                subtitle = if (appearance.localArtwork) "优先读取文件内嵌封面，视频取首帧画面" else "仅显示手动设置的封面",
            )
            val fill = actions.onFillLocalArtwork
            if (appearance.localArtwork && fill != null) {
                MeDivider()
                MeValueRow(
                    "为已导入音频补取封面",
                    appearance.localArtworkFill ?: "",
                    onClick = if (appearance.localArtworkFill == null) fill else null,
                    chevron = false,
                )
            }
        }
        Spacer(Modifier.height(Space.section))
        MeGroup(
            title = "存储",
            footer = "点按清除封面、歌词和曲库缓存。\n账号与设置不受影响。",
        ) {
            MeValueRow(
                "缓存",
                storage.cacheText,
                onClick = if (storage.clearable) actions.onClearCache else null,
                chevron = false,
            )
        }
    }
}

/** Sub-page behind "我的 → 关于", grouping version/updates and the open-source notices entry. */
@Composable
fun MeAboutPage(
    appVersion: String,
    update: AboutUpdateUi,
    updateActions: UpdateActions,
    onOpenOpenSource: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp,
) {
    val cs = MaterialTheme.colorScheme
    MeSubPageScaffold(title = "关于", onBack = onBack, bottomInset = bottomInset, modifier = modifier) {
        Text("Musxi", style = MaterialTheme.typography.titleMedium, color = cs.onSurface)
        Spacer(Modifier.height(2.dp))
        Text("多平台本地与在线音乐播放器", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        Spacer(Modifier.height(Space.section))

        if (appVersion.isNotEmpty()) {
            MeGroup(title = "应用与更新") {
                Column(Modifier.padding(vertical = 4.dp)) {
                    AboutSection(version = appVersion, ui = update, actions = updateActions, showHeading = false)
                }
            }
            Spacer(Modifier.height(Space.section))
        }

        MeGroup(
            title = "开放源代码",
            footer = "Musxi Android 基于 GNU GPL v3.0 或更高版本开源。",
        ) {
            MeValueRow(
                title = "开源致谢",
                value = "第三方许可",
                onClick = onOpenOpenSource,
                chevron = true,
            )
        }
    }
}
