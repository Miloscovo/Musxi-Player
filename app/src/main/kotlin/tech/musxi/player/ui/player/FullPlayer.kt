package tech.musxi.player.ui.player

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Forward30
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PersonSearch
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Lyrics
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.outlined.HighQuality
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.RepeatOne
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material.icons.outlined.Speaker
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.util.lerp
import kotlin.math.roundToInt
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import tech.musxi.player.ui.components.AnchoredMenu
import tech.musxi.player.ui.components.Cover
import tech.musxi.player.ui.components.MenuAlign
import tech.musxi.player.ui.components.MenuDivider
import tech.musxi.player.ui.components.MenuHeader
import tech.musxi.player.ui.components.MenuItem
import tech.musxi.player.ui.components.OpticallyCentredText
import tech.musxi.player.ui.components.ProgressArc
import tech.musxi.player.ui.components.TactileIconButton
import tech.musxi.player.ui.components.inertWhileHidden
import tech.musxi.player.ui.components.isLargeFont
import tech.musxi.player.ui.components.WideWidthBreakpoint
import tech.musxi.player.ui.components.readableWidth
import tech.musxi.player.ui.model.formatDuration
import tech.musxi.player.ui.theme.Haptic
import tech.musxi.player.ui.theme.Motion
import tech.musxi.player.ui.theme.displayName
import tech.musxi.player.ui.theme.rememberHaptics
import tech.musxi.player.ui.theme.rememberReducedMotion
import tech.musxi.player.ui.theme.tabular
import tech.musxi.playback.PlaybackRepeatMode
import tech.musxi.player.ui.theme.SystemBarIcons

private val PlayerContentInset = 24.dp

private data class FullPlayerMetrics(
    val outerSpacer: Dp,
    val topBarHeight: Dp,
    val progressHeight: Dp,
    val transportHeight: Dp,
    val playButtonSize: Dp,
    val playGlyphSize: Dp,
    val skipGlyphSize: Dp,
    val toolRowHeight: Dp,
    val minTitleHeight: Dp,
    val bottomGap: Dp,
    val lyricsBarMinHeight: Dp,
    val ultraCompact: Boolean,
)

private object FullPlayerSpec {
    val OuterSpacer = 12.dp
    val CompactOuterSpacer = 4.dp
    val UltraCompactOuterSpacer = 2.dp
    val CompactWindowHeightThreshold = 520.dp
    val UltraCompactWindowHeightThreshold = 380.dp
    val WideShortHeightThreshold = 420.dp

    val TopBarHeight = 56.dp
    val ProgressHeight = 56.dp
    val TransportHeight = 80.dp
    val ToolRowHeight = 48.dp

    val MinTitleHeight = 58.dp
    val MaxCoverSide = 368.dp
    val MaxWideCoverSide = 220.dp
    val MinLargeCoverSide = 88.dp
    val MinWideLargeCoverSide = 112.dp
    val CompactCoverSize = 56.dp
    val CompactCoverGap = 12.dp
    val CoverHorizontalMargin = 48.dp
    val CoverTopBreath = 8.dp

    val MinTitleGap = 12.dp
    val MaxTitleGap = 32.dp
    val TitleGapBaseHeight = 320.dp
    val TitleGapFraction = 0.1f

    val BottomGap = 0.dp
    val CompactBottomGap = 6.dp
    val LyricsProgressGap = 4.dp
    val MinLyricsBarUpperHeight = 104.dp
    val MinCoverUpperHeight = 48.dp

    fun metricsFor(windowHeight: Dp): FullPlayerMetrics = when {
        windowHeight < UltraCompactWindowHeightThreshold -> FullPlayerMetrics(
            outerSpacer = UltraCompactOuterSpacer,
            topBarHeight = 44.dp,
            progressHeight = 38.dp,
            transportHeight = 56.dp,
            playButtonSize = 48.dp,
            playGlyphSize = 24.dp,
            skipGlyphSize = 26.dp,
            toolRowHeight = 40.dp,
            minTitleHeight = 52.dp,
            bottomGap = 4.dp,
            lyricsBarMinHeight = 48.dp,
            ultraCompact = true,
        )
        windowHeight < CompactWindowHeightThreshold -> FullPlayerMetrics(
            outerSpacer = CompactOuterSpacer,
            topBarHeight = 48.dp,
            progressHeight = 54.dp,
            transportHeight = 68.dp,
            playButtonSize = 56.dp,
            playGlyphSize = 28.dp,
            skipGlyphSize = 28.dp,
            toolRowHeight = 44.dp,
            minTitleHeight = 56.dp,
            bottomGap = CompactBottomGap,
            lyricsBarMinHeight = 56.dp,
            ultraCompact = false,
        )
        else -> FullPlayerMetrics(
            outerSpacer = OuterSpacer,
            topBarHeight = TopBarHeight,
            progressHeight = ProgressHeight,
            transportHeight = TransportHeight,
            playButtonSize = 72.dp,
            playGlyphSize = 32.dp,
            skipGlyphSize = 32.dp,
            toolRowHeight = ToolRowHeight,
            minTitleHeight = MinTitleHeight,
            bottomGap = BottomGap,
            lyricsBarMinHeight = 64.dp,
            ultraCompact = false,
        )
    }
}

/** The filled part of the seek bar; tests read its width. */
internal const val PlayerProgressFillTag = "player-progress-fill"
internal const val PlayerTopBarTag = "player-top-bar"
internal const val PlayerCoverTag = "player-cover"
internal const val PlayerCompactCoverTag = "player-compact-cover"
internal const val PlayerTitleBlockTag = "player-title-block"
internal const val PlayerProgressBlockTag = "player-progress-block"
internal const val PlayerTransportRowTag = "player-transport-row"
internal const val PlayerToolRowTag = "player-tool-row"

/**
 * Full-screen player: the one place that takes its colour from the cover.
 *
 * Layout follows a fixed grid so the seven states never move anything: the state always lands in the
 * third line of the title block, and everything else keeps its height.
 */
@Composable
fun FullPlayer(
    ui: PlayerUi,
    dark: Boolean,
    onCollapse: () -> Unit = {},
    onPlayPause: () -> Unit = {},
    onPrevious: () -> Unit = {},
    onNext: () -> Unit = {},
    onSeek: (Float) -> Unit = {},
    /** Opens the play-order chooser; the shell owns the sheet so back can close it. */
    onShowPlayMode: () -> Unit = {},
    /** Opens the current source's available qualities. */
    onShowQuality: () -> Unit = {},
    onShowQueue: () -> Unit = {},
    onShowLyrics: () -> Unit = {},
    onShowOutput: () -> Unit = {},
    /** Non-null replaces the cover with lyrics and groups translation beside the song information. */
    lyrics: LyricsUi? = null,
    /** "颜色跟随封面": tint the current line with the cover's colour; off leaves it plainly brightest. */
    lyricsAccentCurrent: Boolean = false,
    /** "字号" of the 我的 page; sizes the lyrics only. */
    lyricsFontSize: tech.musxi.core.settings.LyricsFontSize = tech.musxi.core.settings.LyricsFontSize.MEDIUM,
    /** Where the song is between playback updates; lets a line with word timing sweep. */
    lyricsPlayhead: LyricsPlayhead? = null,
    lyricsOffsetDeltaMs: Long = 0L,
    onAdjustLyricsOffset: ((Long) -> Unit)? = null,
    onResetLyricsOffset: (() -> Unit)? = null,
    onSeekLine: (Long) -> Unit = {},
    onRetryLyrics: () -> Unit = {},
    onReloginLyrics: () -> Unit = {},
    onUserScrollLyrics: () -> Unit = {},
    onToggleTranslation: () -> Unit = {},
    onRefreshTranslation: () -> Unit = {},
    onReturnToCurrent: () -> Unit = {},
    /** Null hides the heart entirely (nothing is playing, or the queue has no song). */
    favorite: FavoriteUi? = null,
    onToggleFavorite: () -> Unit = {},
    /** Long press on the heart: "收藏到" (我喜欢, a playlist, or a new one). Null: no long press. */
    onCollectTo: (() -> Unit)? = null,
    /** The play-order menu, anchored to the transport row's left button. */
    playModeMenuOpen: Boolean = false,
    onDismissPlayMode: () -> Unit = {},
    onSelectPlayMode: (PlayMode) -> Unit = {},
    /** Non-null opens the quality menu on the transport row's right button; null keeps it closed. */
    qualityMenu: QualityMenuUi? = null,
    onDismissQuality: () -> Unit = {},
    onSelectQuality: (String) -> Unit = {},
    /** Non-null opens the output menu on the tool row's speaker; null keeps it closed. */
    outputMenu: OutputMenuUi? = null,
    onDismissOutput: () -> Unit = {},
    onSelectOutput: (String) -> Unit = {},
    onOpenSystemOutput: () -> Unit = {},
    /** Non-null opens the overflow menu under the top bar's "更多"; null keeps it closed. */
    moreMenu: MoreMenuUi? = null,
    onShowMore: () -> Unit = {},
    onDismissMore: () -> Unit = {},
    onMoreAction: (MoreAction) -> Unit = {},
    /** Opens the shell's playlist sheet for the current song; null hides "加入歌单". */
    onManagePlaylists: (() -> Unit)? = null,
    /** Opens the manual lyrics match sheet; null hides "匹配歌词". */
    onMatchLyrics: (() -> Unit)? = null,
    /** Opens the lyric share card studio from "更多 → 分享歌词"; null hides the menu item. */
    onShareLyrics: (() -> Unit)? = null,
    /** Long-pressing a lyric line opens the share card studio pre-selecting that line. */
    onShareLyricLine: ((Int) -> Unit)? = null,
    /** Tapping the third-line quality/platform label opens SongInfoSheet (audio signal path). */
    onOpenSongInfo: (() -> Unit)? = null,
    /** Manual search of the other platforms: "更多" item, and a button beside a failure. Null hides both. */
    onFindSources: (() -> Unit)? = null,
    /** A sleep timer is running: marks "更多" with a dot even while its menu is closed. */
    sleepTimerActive: Boolean = false,
    /** Flips "到点后播完当前…" on the timer page; null hides that row. */
    onSleepFinishTrackChange: ((Boolean) -> Unit)? = null,
    /**
     * Set when the continuous player (PlayerSurface) draws around this page: it then owns the
     * backdrop, the system-bar icons and the cover, and this page only reports where its cover slot
     * and progress bar are. Null keeps the page self-contained, as the design sheets use it.
     */
    surface: PlayerSurfaceLink? = null,
    /**
     * The live position, read only by the seek bar and its times so a playback tick recomposes that
     * row alone (spec section 12). Null uses [PlayerUi.positionMs], as the design sheets do.
     */
    liveProgress: (() -> PlaybackProgress)? = null,
    /** The controls that stand in for heart, quality and lyrics while a local recording plays. */
    localActions: LocalPlayerActions? = null,
    lyricsAlignment: tech.musxi.core.settings.LyricsAlignment = tech.musxi.core.settings.LyricsAlignment.CENTER,
    lyricsMainFontWeight: Int = 500,
    lyricsTranslationFontWeight: Int = 400,
    lyricsInactiveBlur: Boolean = false,
    seekSlot: Any? = ui.queueIndex,
    currentSeekSlot: () -> Any? = { seekSlot },
) {
    // The page's colour comes from the cover, not from the theme: on this one screen the accent is
    // borrowed from the artwork so that other screens can stay neutral without feeling empty.
    //
    // The seed colour stands in until the cover's own colour is known; the palette then eases to it,
    // and eases again on every track change, so the room's light changes instead of cutting.
    val palette = surface?.palette
        ?: animatedPalette(playerPaletteFor(ui, dark, rememberCoverColor(ui.coverUrl)))
    // The room's colour is under the status bar here, not the shell's.
    if (surface == null) SystemBarIcons(palette.backdropTop)
    val cs = MaterialTheme.colorScheme
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .clipToBounds()
            .then(
                if (surface == null) {
                    Modifier.background(Brush.verticalGradient(listOf(palette.backdropTop, palette.backdropBottom)))
                } else {
                    Modifier
                },
            ),
    ) {
        val windowHeight = maxHeight
        val metrics = FullPlayerSpec.metricsFor(windowHeight)
        val compactLargeText = isLargeFont() && windowHeight < FullPlayerSpec.CompactWindowHeightThreshold
        val outerSpacer = metrics.outerSpacer
        val isWide = maxWidth >= WideWidthBreakpoint
        val isWideTwoPane = isWide && lyrics != null
        DisposableEffect(surface) {
            onDispose {
                surface?.probe?.coverStaysFull = false
                surface?.probe?.hideCover = false
            }
        }
        SideEffect {
            surface?.probe?.let { probe ->
                probe.coverStaysFull = isWideTwoPane
                if (isWideTwoPane) probe.hideCover = false
            }
        }
        var morePage by remember { mutableStateOf(MorePage.MAIN) }
        var moreFromTimer by remember { mutableStateOf(false) }
        val moreActionsMenu: @Composable (MoreMenuUi?) -> Unit = { menu ->
            MoreMenu(
                menu = menu,
                page = morePage,
                onPage = { morePage = it },
                onDismiss = onDismissMore,
                onAction = onMoreAction,
                onManagePlaylists = onManagePlaylists,
                onMatchLyrics = onMatchLyrics,
                onShareLyrics = onShareLyrics,
                onFindSources = onFindSources,
                onSleepFinishTrackChange = onSleepFinishTrackChange,
                lyricsOffsetDeltaMs = lyricsOffsetDeltaMs,
                onAdjustLyricsOffset = onAdjustLyricsOffset,
                onResetLyricsOffset = onResetLyricsOffset,
            )
        }
        val openTitleMenu = {
            moreFromTimer = false
            morePage = MorePage.MAIN
            onShowMore()
        }
        var chromeDimmed by remember { mutableStateOf(false) }
        val anyMenuOpen = playModeMenuOpen || qualityMenu != null || outputMenu != null || moreMenu != null
        LaunchedEffect(ui.playing, ui.title, ui.artist, anyMenuOpen) {
            if (!ui.playing || anyMenuOpen) chromeDimmed = false
        }
        val controlsDimAlpha by animateFloatAsState(
            targetValue = if (ui.playing && chromeDimmed) 0.16f else 1f,
            animationSpec = Motion.enter(),
            label = "playerDimControls",
        )
        // The gradient bleeds behind system bars, content stays clear of status/caption/nav/cutout.
        Column(
            Modifier.fillMaxSize()
                .windowInsetsPadding(
                    WindowInsets.statusBars
                        .union(WindowInsets.captionBar)
                        .union(WindowInsets.navigationBars)
                        .union(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
                )
                .onUnconsumedDoubleTap(enabled = ui.playing) {
                    chromeDimmed = !chromeDimmed
                },
        ) {
            if (surface == null) {
                Spacer(Modifier.height(outerSpacer))
            } else {
                // Grab handle: the whole page pulls down to close, the handle only says so.
                Box(Modifier.fillMaxWidth().height(outerSpacer), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier.size(width = 36.dp, height = if (outerSpacer < 5.dp) 3.dp else 5.dp)
                            .clip(CircleShape)
                            .background(cs.onSurface.copy(alpha = 0.18f)),
                    )
                }
            }
            PlayerTopBar(
                ui = ui,
                onCollapse = onCollapse,
                sleepTimerActive = sleepTimerActive,
                onOpenSleepTimer = {
                    moreFromTimer = true
                    morePage = MorePage.SLEEP
                    onShowMore()
                },
                timerMenu = { moreActionsMenu(moreMenu.takeIf { moreFromTimer }) },
                modifier = Modifier.graphicsLayer { alpha = controlsDimAlpha },
                height = metrics.topBarHeight,
            )
            val heart = favorite
            if (isWideTwoPane) {
                val twoPaneLyrics = requireNotNull(lyrics)
                Row(
                    Modifier.fillMaxWidth()
                        .weight(1f)
                        .padding(start = 24.dp, end = 24.dp, bottom = outerSpacer),
                ) {
                    BoxWithConstraints(Modifier.weight(0.44f).fillMaxHeight()) {
                        val paneH = maxHeight
                        val paneW = maxWidth
                        val controlsTotalH = metrics.progressHeight + metrics.transportHeight + metrics.toolRowHeight + 12.dp
                        val titleGap = FullPlayerSpec.MinTitleGap
                        val availableForCover = (paneH - controlsTotalH - metrics.minTitleHeight - titleGap - 8.dp).coerceAtLeast(0.dp)
                        val wideCoverSide = minOf(
                            (paneW - 24.dp).coerceIn(0.dp, FullPlayerSpec.MaxWideCoverSide),
                            availableForCover,
                        )
                        val showLargeWideCover = !compactLargeText && wideCoverSide >= FullPlayerSpec.MinWideLargeCoverSide
                        Column(
                            Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.SpaceBetween,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                Modifier.fillMaxWidth().weight(1f),
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(Modifier.fillMaxWidth().then(if (compactLargeText) Modifier.verticalScroll(rememberScrollState()) else Modifier)) {
                                    if (showLargeWideCover) {
                                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                            Box(Modifier.size(wideCoverSide).testTag(PlayerCoverTag)) {
                                                PlayerCoverSlot(ui = ui, surface = surface, shape = MaterialTheme.shapes.extraLarge, dark = dark)
                                            }
                                        }
                                        Spacer(Modifier.height(titleGap))
                                    }
                                    Row(
                                        Modifier.fillMaxWidth().heightIn(min = metrics.minTitleHeight),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        if (!showLargeWideCover) {
                                            Box(
                                                Modifier.size(FullPlayerSpec.CompactCoverSize).testTag(PlayerCompactCoverTag),
                                            ) {
                                                PlayerCoverSlot(ui = ui, surface = surface, shape = MaterialTheme.shapes.medium, dark = dark, largeAcrylic = false)
                                            }
                                            Spacer(Modifier.width(FullPlayerSpec.CompactCoverGap))
                                        }
                                        Box(Modifier.weight(1f)) {
                                            TitleBlock(
                                                ui = ui,
                                                onFindSources = onFindSources,
                                                onOpenSongInfo = onOpenSongInfo,
                                                onMoreAction = onMoreAction,
                                                startPadding = 0.dp,
                                                endPadding = 0.dp,
                                                compact = metrics.ultraCompact,
                                            )
                                        }
                                        if (heart != null) {
                                            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                                FavoriteButton(favorite = heart, onClick = onToggleFavorite, onLongPress = onCollectTo)
                                            }
                                        }
                                        TitleMoreButton(
                                            sleepTimerActive = sleepTimerActive,
                                            onClick = openTitleMenu,
                                        ) { moreActionsMenu(moreMenu.takeUnless { moreFromTimer }) }
                                    }
                                }
                            }
                            Column(Modifier.fillMaxWidth()) {
                                ProgressBlock(
                                    ui, palette, onSeek, dark, liveProgress,
                                    modifier = (if (surface == null) {
                                        Modifier
                                    } else {
                                        Modifier.onGloballyPositioned { coords ->
                                            val r = coords.unclippedBoundsInRoot()
                                            if (surface.probe.scrub != r) surface.probe.scrub = r
                                        }
                                    }).graphicsLayer { alpha = controlsDimAlpha },
                                    height = metrics.progressHeight,
                                    horizontalPadding = 0.dp,
                                    seekSlot = seekSlot,
                                    currentSlot = currentSeekSlot,
                                    qualityMenu = qualityMenu,
                                    onShowQuality = onShowQuality,
                                    onDismissQuality = onDismissQuality,
                                    onSelectQuality = onSelectQuality,
                                    localActions = localActions,
                                )
                                TransportRow(
                                    ui, palette, onPlayPause, onPrevious, onNext,
                                    localActions = localActions,
                                    modifier = Modifier.graphicsLayer { alpha = controlsDimAlpha },
                                    height = metrics.transportHeight,
                                    playButtonSize = metrics.playButtonSize,
                                    playGlyphSize = metrics.playGlyphSize,
                                    skipGlyphSize = metrics.skipGlyphSize,
                                    horizontalPadding = 0.dp,
                                )
                                ToolRow(
                                    onShowOutput, onShowLyrics, onShowQueue, lyricsActive = true,
                                    bookmarks = if (ui.local) localActions else null,
                                    showLyrics = !ui.local,
                                    outputMenu = outputMenu, onDismissOutput = onDismissOutput,
                                    onSelectOutput = onSelectOutput, onOpenSystemOutput = onOpenSystemOutput,
                                    playMode = playModeOf(ui.shuffle, ui.repeat),
                                    playModeMenuOpen = playModeMenuOpen,
                                    onShowPlayMode = onShowPlayMode,
                                    onDismissPlayMode = onDismissPlayMode,
                                    onSelectPlayMode = onSelectPlayMode,
                                    modifier = Modifier.graphicsLayer { alpha = controlsDimAlpha },
                                    height = metrics.toolRowHeight,
                                    horizontalPadding = 0.dp,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(24.dp))
                    Box(
                        Modifier.weight(0.56f)
                            .fillMaxHeight()
                            .clipToBounds()
                            .then(if (surface != null) Modifier.nestedScroll(surface.pull) else Modifier),
                    ) {
                        LyricsBlock(
                            ui = twoPaneLyrics,
                            modifier = Modifier.fillMaxSize().padding(top = 4.dp, bottom = 8.dp),
                            accentCurrent = lyricsAccentCurrent,
                            fontSize = lyricsFontSize,
                            playhead = lyricsPlayhead,
                            onSeekLine = onSeekLine,
                            onRetry = onRetryLyrics,
                            onRelogin = onReloginLyrics,
                            onUserScroll = onUserScrollLyrics,
                            onReturnToCurrent = onReturnToCurrent,
                            onToggleTranslation = onToggleTranslation,
                            onRefreshTranslation = onRefreshTranslation,
                            alignment = lyricsAlignment,
                            mainFontWeight = lyricsMainFontWeight,
                            translationFontWeight = lyricsTranslationFontWeight,
                            inactiveBlur = lyricsInactiveBlur,
                            anchorFraction = 0.42f,
                            horizontalPadding = 16.dp,
                            onShareLyricLine = onShareLyricLine,
                            onMatchLyrics = onMatchLyrics,
                        )
                        if (lyricsOffsetDeltaMs != 0L && onAdjustLyricsOffset != null && twoPaneLyrics.phase == LyricsPhase.TIMED) {
                            LyricsOffsetPill(
                                offsetDeltaMs = lyricsOffsetDeltaMs,
                                accentColor = palette.accent,
                                onAdjust = onAdjustLyricsOffset,
                                onReset = onResetLyricsOffset ?: {},
                                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp),
                            )
                        }
                        Box(
                            Modifier.align(Alignment.BottomEnd).padding(4.dp).size(48.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            TranslationChipButton(
                                twoPaneLyrics.translation,
                                onToggle = onToggleTranslation,
                                onRefresh = onRefreshTranslation,
                                activeColor = palette.accent,
                                onActiveColor = palette.onAccent,
                            )
                        }
                    }
                }
            } else {
                val ownLyricsT = rememberLyricsFraction(lyrics != null)
                val lyricsT = surface?.lyricsT ?: ownLyricsT
                // The lyrics stay on screen while they leave: the caller already passes null by then.
                val shownLyrics = tech.musxi.player.ui.components.rememberLastNonNull(lyrics)
                val lyricsComposed by remember(lyricsT) { derivedStateOf { lyricsT.value > 0f } }
                val coverRowComposed by remember(lyricsT) { derivedStateOf { lyricsT.value < 1f } }
                BoxWithConstraints(
                    Modifier.fillMaxWidth().weight(1f),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    val widthModifier = if (isWide) Modifier.readableWidth().fillMaxHeight() else Modifier.fillMaxSize()
                    BoxWithConstraints(widthModifier) {
                        val titleGap = ((maxHeight - FullPlayerSpec.TitleGapBaseHeight) * FullPlayerSpec.TitleGapFraction)
                            .coerceIn(FullPlayerSpec.MinTitleGap, FullPlayerSpec.MaxTitleGap)
                        val bottomGap = metrics.bottomGap
                        val maxCoverByWidth = (maxWidth - FullPlayerSpec.CoverHorizontalMargin)
                            .coerceIn(0.dp, FullPlayerSpec.MaxCoverSide)
                        val availableForCover = (
                            maxHeight -
                                metrics.progressHeight -
                                metrics.transportHeight -
                                metrics.minTitleHeight -
                                titleGap -
                                bottomGap -
                                FullPlayerSpec.CoverTopBreath
                            ).coerceAtLeast(0.dp)
                        val coverSide = minOf(maxCoverByWidth, availableForCover)
                        val allowLargeCover = !(isWide && windowHeight < FullPlayerSpec.WideShortHeightThreshold)
                        val showLargeCover = !compactLargeText && allowLargeCover && coverSide >= FullPlayerSpec.MinLargeCoverSide
                        val singleUpperHeight = (maxHeight - metrics.progressHeight - metrics.transportHeight - FullPlayerSpec.LyricsProgressGap)
                            .coerceAtLeast(0.dp)
                        val showLyricsTitleBar = singleUpperHeight >= FullPlayerSpec.MinLyricsBarUpperHeight
                        val showCoverSlot = singleUpperHeight >= FullPlayerSpec.MinCoverUpperHeight
                        SideEffect {
                            surface?.probe?.let { probe ->
                                if (!isWideTwoPane) {
                                    probe.hideCover = if (lyricsComposed) !showLyricsTitleBar else !showCoverSlot
                                }
                            }
                        }

                        Layout(
                            modifier = Modifier.fillMaxSize(),
                            content = {
                                // 0: the cover page's group. Clipped to the upper region so split resize never overlaps controls.
                                Column(Modifier.fillMaxWidth().clipToBounds()
                                    .then(if (compactLargeText) Modifier.verticalScroll(rememberScrollState()) else Modifier)) {
                                    if (showLargeCover) {
                                        Box(
                                            Modifier.fillMaxWidth()
                                                .graphicsLayer { if (surface == null) alpha = 1f - lyricsT.value },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Box(Modifier.size(coverSide).testTag(PlayerCoverTag)) {
                                                PlayerCoverSlot(ui = ui, surface = surface, shape = MaterialTheme.shapes.extraLarge, dark = dark)
                                            }
                                        }
                                        Spacer(Modifier.height(titleGap))
                                    }
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .heightIn(min = metrics.minTitleHeight)
                                            .padding(
                                                start = if (showLargeCover) 0.dp else PlayerContentInset,
                                                end = PlayerContentInset,
                                            )
                                            .graphicsLayer { alpha = LyricsTransition.titleAlpha(lyricsT.value) }
                                            // On the lyrics page the bar says all this; the row is only a shape.
                                            .then(if (coverRowComposed) Modifier else Modifier.clearAndSetSemantics { }),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        if (!showLargeCover) {
                                            Box(
                                                Modifier.size(FullPlayerSpec.CompactCoverSize)
                                                    .testTag(PlayerCompactCoverTag),
                                            ) {
                                                PlayerCoverSlot(ui = ui, surface = surface, shape = MaterialTheme.shapes.medium, dark = dark, largeAcrylic = false)
                                            }
                                            Spacer(Modifier.width(FullPlayerSpec.CompactCoverGap))
                                        }
                                        // Nothing in this row may take a tap once it has faded behind the lyrics.
                                        Box(Modifier.weight(1f)) {
                                            TitleBlock(
                                                ui = ui,
                                                onFindSources = onFindSources?.takeIf { coverRowComposed },
                                                onOpenSongInfo = onOpenSongInfo?.takeIf { coverRowComposed },
                                                onMoreAction = onMoreAction.takeIf { coverRowComposed },
                                                startPadding = if (showLargeCover) PlayerContentInset else 0.dp,
                                                endPadding = 0.dp,
                                                compact = metrics.ultraCompact,
                                            )
                                        }
                                        if (heart != null) {
                                            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                                if (coverRowComposed) {
                                                    FavoriteButton(favorite = heart, onClick = onToggleFavorite, onLongPress = onCollectTo)
                                                }
                                            }
                                        }
                                        if (coverRowComposed) {
                                            TitleMoreButton(
                                                sleepTimerActive = sleepTimerActive,
                                                onClick = openTitleMenu,
                                            ) { moreActionsMenu(moreMenu.takeUnless { moreFromTimer }) }
                                        }
                                    }
                                    Spacer(Modifier.height(bottomGap))
                                }
                                // 1: the lyrics page's group: the bar with the cover tile (when height permits), then lines.
                                Box(Modifier.fillMaxSize().clipToBounds()
                                    .then(if (lyricsComposed) Modifier.inertWhileHidden(lyrics != null) else Modifier)) {
                                    val showing = shownLyrics
                                    if (lyricsComposed && showing != null) {
                                        Column(Modifier.fillMaxSize()) {
                                            if (showLyricsTitleBar) {
                                                LyricsTitleBar(
                                                    ui, showing, lyricsT, surface, palette, heart,
                                                    onToggleFavorite, onCollectTo, onToggleTranslation, onRefreshTranslation,
                                                    onBackToCover = onShowLyrics,
                                                    minHeight = metrics.lyricsBarMinHeight,
                                                )
                                            }
                                            Box(
                                                Modifier.fillMaxWidth().weight(1f)
                                                    .graphicsLayer {
                                                        val t = lyricsT.value
                                                        translationY = (1f - t) * LyricsTransition.Rise.toPx()
                                                        alpha = LyricsTransition.lyricsAlpha(t)
                                                    }
                                                    // Pulling down on a list already at its top hands the drag to the player.
                                                    .then(if (surface != null) Modifier.nestedScroll(surface.pull) else Modifier),
                                            ) {
                                                LyricsBlock(
                                                    ui = showing,
                                                    modifier = Modifier.fillMaxSize().padding(
                                                        top = if (showLyricsTitleBar) 12.dp else 4.dp,
                                                        bottom = 10.dp,
                                                    ),
                                                    accentCurrent = lyricsAccentCurrent,
                                                    fontSize = lyricsFontSize,
                                                    playhead = lyricsPlayhead,
                                                    onSeekLine = onSeekLine,
                                                    onRetry = onRetryLyrics,
                                                    onRelogin = onReloginLyrics,
                                                    onUserScroll = onUserScrollLyrics,
                                                    onReturnToCurrent = onReturnToCurrent,
                                                    onToggleTranslation = onToggleTranslation,
                                                    onRefreshTranslation = onRefreshTranslation,
                                                    alignment = lyricsAlignment,
                                                    mainFontWeight = lyricsMainFontWeight,
                                                    translationFontWeight = lyricsTranslationFontWeight,
                                                    inactiveBlur = lyricsInactiveBlur,
                                                    anchorFraction = 0.38f,
                                                    horizontalPadding = 24.dp,
                                                    onShareLyricLine = onShareLyricLine,
                                                    onMatchLyrics = onMatchLyrics,
                                                )
                                                if (lyricsOffsetDeltaMs != 0L && onAdjustLyricsOffset != null && showing.phase == LyricsPhase.TIMED) {
                                                    LyricsOffsetPill(
                                                        offsetDeltaMs = lyricsOffsetDeltaMs,
                                                        accentColor = palette.accent,
                                                        onAdjust = onAdjustLyricsOffset,
                                                        onReset = onResetLyricsOffset ?: {},
                                                        modifier = Modifier.align(Alignment.BottomCenter)
                                                            .padding(bottom = 4.dp)
                                                            .graphicsLayer { alpha = LyricsTransition.lyricsAlpha(lyricsT.value) },
                                                    )
                                                }
                                                if (!showLyricsTitleBar) {
                                                    Box(
                                                        Modifier.align(Alignment.BottomEnd).padding(4.dp).size(48.dp)
                                                            .graphicsLayer { alpha = LyricsTransition.lyricsAlpha(lyricsT.value) },
                                                        contentAlignment = Alignment.Center,
                                                    ) {
                                                        TranslationChipButton(
                                                            showing.translation,
                                                            onToggle = onToggleTranslation,
                                                            onRefresh = onRefreshTranslation,
                                                            activeColor = palette.accent,
                                                            onActiveColor = palette.onAccent,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                // 2
                                ProgressBlock(
                                    ui, palette, onSeek, dark, liveProgress,
                                    // A drag that starts on the bar scrubs; the surface must not take it as a collapse.
                                    modifier = (if (surface == null) {
                                        Modifier
                                    } else {
                                        Modifier.onGloballyPositioned { coords ->
                                            val r = coords.unclippedBoundsInRoot()
                                            if (surface.probe.scrub != r) surface.probe.scrub = r
                                        }
                                    }).graphicsLayer { alpha = controlsDimAlpha },
                                    height = metrics.progressHeight,
                                    seekSlot = seekSlot,
                                    currentSlot = currentSeekSlot,
                                    qualityMenu = qualityMenu,
                                    onShowQuality = onShowQuality,
                                    onDismissQuality = onDismissQuality,
                                    onSelectQuality = onSelectQuality,
                                    localActions = localActions,
                                )
                                // 3
                                TransportRow(
                                    ui, palette, onPlayPause, onPrevious, onNext,
                                    localActions = localActions,
                                    modifier = Modifier.graphicsLayer { alpha = controlsDimAlpha },
                                    height = metrics.transportHeight,
                                    playButtonSize = metrics.playButtonSize,
                                    playGlyphSize = metrics.playGlyphSize,
                                    skipGlyphSize = metrics.skipGlyphSize,
                                )
                            },
                        ) { measurables, constraints ->
                            val w = constraints.maxWidth
                            val h = constraints.maxHeight
                            val row = Constraints(minWidth = w, maxWidth = w)
                            val progress = measurables[2].measure(row)
                            val transport = measurables[3].measure(row)
                            val token = FullPlayerSpec.LyricsProgressGap.roundToPx()
                            val upperMaxH = (h - progress.height - transport.height - token).coerceAtLeast(0)
                            val cover = measurables[0].measure(Constraints(minWidth = w, maxWidth = w, maxHeight = upperMaxH))
                            val lyricsPage = measurables[1].measure(Constraints.fixed(w, upperMaxH))
                            val leftover = (h - cover.height - progress.height - transport.height).coerceAtLeast(0)
                            val topBreathAtRest = leftover * 0.24f
                            val progressTransportGapAtRest = leftover * 0.38f
                            val bottomBreathAtRest = leftover * 0.32f
                            val titleProgressGapAtRest = minOf(leftover * 0.06f, 6.dp.toPx())
                            layout(w, h) {
                                // Read here, in placement only: the motion moves rows, it does not recompose them.
                                val t = lyricsT.value.coerceIn(0f, 1f)
                                val gap = lerp(progressTransportGapAtRest, token.toFloat(), t).roundToInt()
                                val bottomBreath = lerp(bottomBreathAtRest, 0f, t).roundToInt()
                                val titleProgressGap = lerp(titleProgressGapAtRest, 0f, t).roundToInt()
                                val transportY = (h - transport.height - bottomBreath).coerceAtLeast(0)
                                val progressY = (transportY - gap - progress.height).coerceAtLeast(0)
                                val restProgressY = (h - transport.height - bottomBreathAtRest - progressTransportGapAtRest - progress.height)
                                val maxCoverY = (upperMaxH - cover.height).coerceAtLeast(0)
                                val coverY = (restProgressY - titleProgressGap - cover.height)
                                    .roundToInt()
                                    .coerceIn(0, maxCoverY)
                                    .coerceAtLeast(lerp(topBreathAtRest, 0f, t).roundToInt().coerceAtMost(maxCoverY))
                                cover.place(0, coverY)
                                lyricsPage.place(0, 0)
                                progress.place(0, progressY)
                                transport.place(0, transportY)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(outerSpacer))
                Box(Modifier.fillMaxWidth().graphicsLayer { alpha = controlsDimAlpha }, contentAlignment = Alignment.Center) {
                    ToolRow(
                        onShowOutput, onShowLyrics, onShowQueue, lyricsActive = lyrics != null,
                        bookmarks = if (ui.local) localActions else null,
                        // A local recording has no lyrics source; an entry would only open a skeleton.
                        showLyrics = !ui.local,
                        outputMenu = outputMenu, onDismissOutput = onDismissOutput,
                        onSelectOutput = onSelectOutput, onOpenSystemOutput = onOpenSystemOutput,
                        playMode = playModeOf(ui.shuffle, ui.repeat),
                        playModeMenuOpen = playModeMenuOpen,
                        onShowPlayMode = onShowPlayMode,
                        onDismissPlayMode = onDismissPlayMode,
                        onSelectPlayMode = onSelectPlayMode,
                        modifier = if (isWide) Modifier.readableWidth() else Modifier,
                        height = metrics.toolRowHeight,
                    )
                }
                Spacer(Modifier.height(outerSpacer))
            }
        }
    }
}

@Composable
private fun PlayerCoverSlot(
    ui: PlayerUi,
    surface: PlayerSurfaceLink?,
    shape: Shape,
    dark: Boolean = false,
    largeAcrylic: Boolean = true,
) {
    if (surface != null) {
        // The continuous player draws the cover (one image for the mini row,
        // this page and the lyrics tile); the slot only says where it goes.
        Spacer(
            Modifier.fillMaxSize().onGloballyPositioned { coords ->
                val r = coords.unclippedBoundsInRoot()
                if (surface.probe.cover != r) surface.probe.cover = r
            },
        )
    } else {
        val reduced = rememberReducedMotion()
        val pauseScale by animateFloatAsState(
            targetValue = if (ui.playing || reduced) 1f else Motion.Scale.PausedCover,
            animationSpec = Motion.standard(),
            label = "standaloneCoverPauseScale",
        )
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = pauseScale
                    scaleY = pauseScale
                },
        ) {
            Cover(
                seed = ui.coverSeed,
                modifier = Modifier.fillMaxSize(),
                shape = shape,
                url = ui.coverUrl,
                localCover = ui.localCover,
                largeAcrylic = largeAcrylic,
                dark = dark,
            )
            // The small image above is the one the lists already cached, so it shows at
            // once. The large rendition fades in over it when it arrives; if it never
            // does, nothing changes. Keyed by address so a new song starts hidden.
            val sharpUrl = hdCoverUrl(ui.coverUrl)
            if (!sharpUrl.isNullOrBlank() && sharpUrl != ui.coverUrl) {
                key(sharpUrl) {
                    SharpCover(
                        url = sharpUrl,
                        modifier = Modifier.fillMaxSize(),
                        shape = shape,
                    )
                }
            }
        }
    }
}

/**
 * Unified symmetric 56dp top bar: collapse on the left, queue position centered, and an optional
 * sleep-timer badge on the right.
 */
@Composable
private fun PlayerTopBar(
    ui: PlayerUi,
    onCollapse: () -> Unit,
    sleepTimerActive: Boolean,
    onOpenSleepTimer: () -> Unit,
    timerMenu: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = FullPlayerSpec.TopBarHeight,
) {
    val cs = MaterialTheme.colorScheme
    Box(modifier.fillMaxWidth().height(height).testTag(PlayerTopBarTag)) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onCollapse) {
                Icon(Icons.Filled.KeyboardArrowDown, "收起", tint = cs.onSurfaceVariant, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.weight(1f))
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                if (sleepTimerActive) {
                    IconButton(onClick = onOpenSleepTimer) {
                        Icon(
                            Icons.Outlined.Timer,
                            "定时停止已开启",
                            tint = cs.primary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                timerMenu()
            }
        }
        OpticallyCentredText(
            when {
                // "正在播放 12 / 12" contradicts "队列已播完" two lines below it.
                ui.status == PlayerStatus.ENDED ->
                    if (ui.queueSize > 0) "队列 · ${ui.queueIndex + 1} / ${ui.queueSize}" else "队列"
                ui.queueSize > 0 -> "正在播放 · ${ui.queueIndex + 1} / ${ui.queueSize}"
                else -> "正在播放"
            },
            MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier.align(Alignment.Center),
        )
    }
}

@Composable
private fun TitleMoreButton(
    sleepTimerActive: Boolean,
    onClick: () -> Unit,
    menu: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Box {
        TactileIconButton(
            onClick = onClick,
            contentDescription = if (sleepTimerActive) "更多，定时停止已开启" else "更多",
            modifier = Modifier.size(48.dp),
        ) {
            Icon(
                Icons.Outlined.MoreHoriz,
                null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
        }
        if (sleepTimerActive) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 10.dp)
                    .size(6.dp).clip(CircleShape).background(cs.primary),
            )
        }
        menu()
    }
}

/**
 * Clean 2-line title block (with marquee on overflow) for both online and local playback; swapped
 * sources and problems dynamically reveal the third status/source line so the layout stays crisp and quiet.
 */
@Composable
private fun TitleBlock(
    ui: PlayerUi,
    onFindSources: (() -> Unit)? = null,
    onOpenSongInfo: (() -> Unit)? = null,
    onMoreAction: ((MoreAction) -> Unit)? = null,
    startPadding: Dp = PlayerContentInset,
    endPadding: Dp = PlayerContentInset,
    compact: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val haptic = rememberHaptics()
    var titleNavOpen by remember { mutableStateOf(false) }
    val showDynamicThirdLine = ui.actualSourceLine != null || ui.status != PlayerStatus.NORMAL
    val interactiveOnlineTitle = !ui.local && (onMoreAction != null || onOpenSongInfo != null)
    val interactiveLocalTitle = ui.local && (onOpenSongInfo != null || onMoreAction != null)
    val interactiveTitle = interactiveOnlineTitle || interactiveLocalTitle
    val titleInteraction = remember { MutableInteractionSource() }
    val titlePressed by titleInteraction.collectIsPressedAsState()
    val titleScale by animateFloatAsState(
        targetValue = if (interactiveTitle && titlePressed) 0.985f else 1f,
        animationSpec = Motion.Heart.press(),
        label = "titlePressScale",
    )
    val titleAlpha by animateFloatAsState(
        targetValue = if (interactiveTitle && titlePressed) 0.62f else 1f,
        animationSpec = Motion.Heart.press(),
        label = "titlePressAlpha",
    )
    val subtitleLine = if (ui.local) {
        listOfNotNull(
            ui.artist.takeIf { it.isNotBlank() },
            ui.localSourceLine?.takeIf { it.isNotBlank() },
            "视频 · 仅播放声音".takeIf { ui.localVideo },
        ).joinToString(" · ")
    } else {
        listOf(ui.artist, ui.album).filter { it.isNotBlank() }.joinToString(" · ")
    }
    Box(
        Modifier.fillMaxWidth()
            .heightIn(min = if (compact) 48.dp else FullPlayerSpec.MinTitleHeight)
            .padding(start = startPadding, end = endPadding)
            .testTag(PlayerTitleBlockTag),
    ) {
        Column(
            Modifier.fillMaxWidth()
                .then(
                    if (interactiveTitle) {
                        Modifier
                            .graphicsLayer {
                                scaleX = titleScale
                                scaleY = titleScale
                                transformOrigin = TransformOrigin(0f, 0.5f)
                                alpha = titleAlpha
                            }
                            .combinedClickable(
                                interactionSource = titleInteraction,
                                indication = null,
                                role = Role.Button,
                                onClickLabel = if (ui.local) "查看音频信息" else "歌曲导航",
                                onLongClickLabel = if (ui.local) "复制名称" else "复制歌名与歌手",
                                hapticFeedbackEnabled = false,
                                onClick = {
                                    if (ui.local) {
                                        onOpenSongInfo?.invoke()
                                    } else {
                                        titleNavOpen = true
                                    }
                                },
                                onLongClick = {
                                    haptic(Haptic.LONG_PRESS)
                                    onMoreAction?.invoke(MoreAction.COPY)
                                },
                            )
                    } else {
                        Modifier
                    },
                ),
        ) {
            Text(
                ui.title,
                style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineSmall,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 1500, velocity = 36.dp),
            )
            Text(
                subtitleLine,
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // After a source swap the title and artist above stay the queue's song; this says which
            // recording is really playing.
            ui.actualSourceLine?.let { line ->
                Text(
                    line, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (showDynamicThirdLine) {
                Spacer(Modifier.height(2.dp))
                val problem = isProblemLine(ui)
                val canSwitch = onFindSources != null &&
                    ui.status == tech.musxi.player.ui.player.PlayerStatus.FAILED && !ui.swapSearching
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val thirdLine = thirdLineOf(ui)
                    val canOpenInfo = !problem && onOpenSongInfo != null && thirdLine.isNotBlank()
                    val infoInteraction = remember { MutableInteractionSource() }
                    val infoPressed by infoInteraction.collectIsPressedAsState()
                    Box(
                        Modifier
                            .weight(1f, fill = false)
                            .then(
                                if (canOpenInfo) {
                                    Modifier
                                        .graphicsLayer { alpha = if (infoPressed) 0.55f else 1f }
                                        .clickable(
                                            interactionSource = infoInteraction,
                                            indication = null,
                                            role = Role.Button,
                                            onClickLabel = "查看歌曲与音频链路信息",
                                            onClick = onOpenSongInfo,
                                        )
                                } else {
                                    Modifier
                                },
                            ),
                    ) {
                        OpticallyCentredText(
                            thirdLine,
                            MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (problem) FontWeight.Medium else FontWeight.Normal,
                            ),
                            color = if (problem) cs.error else cs.onSurfaceVariant,
                        )
                    }
                    if (canSwitch) {
                        androidx.compose.material3.TextButton(
                            onClick = { onFindSources() },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.heightIn(min = 32.dp),
                        ) {
                            Text("切换音源", style = MaterialTheme.typography.labelMedium, color = cs.primary)
                        }
                    }
                }
            }
        }
        if (interactiveOnlineTitle) {
            AnchoredMenu(
                expanded = titleNavOpen,
                onDismiss = { titleNavOpen = false },
                align = MenuAlign.START,
                preferAbove = true,
            ) {
                MenuHeader("歌曲导航")
                if (ui.artist.isNotBlank() && onMoreAction != null) {
                    MenuItem(
                        label = "搜索歌手 · ${ui.artist}",
                        icon = Icons.Outlined.PersonSearch,
                        onClick = {
                            titleNavOpen = false
                            onMoreAction(MoreAction.SEARCH_ARTIST)
                        },
                    )
                }
                if (ui.album.isNotBlank() && onMoreAction != null) {
                    MenuItem(
                        label = "搜索专辑 · ${ui.album}",
                        icon = Icons.Outlined.Album,
                        onClick = {
                            titleNavOpen = false
                            onMoreAction(MoreAction.SEARCH_ALBUM)
                        },
                    )
                }
                if (onOpenSongInfo != null) {
                    MenuItem(
                        label = "歌曲与音频链路",
                        icon = Icons.Outlined.Info,
                        onClick = {
                            titleNavOpen = false
                            onOpenSongInfo()
                        },
                    )
                }
                if (onMoreAction != null) {
                    MenuDivider()
                    MenuItem(
                        label = "复制歌名与歌手",
                        icon = Icons.Outlined.ContentCopy,
                        onClick = {
                            titleNavOpen = false
                            onMoreAction(MoreAction.COPY)
                        },
                    )
                }
            }
        }
    }
}

/**
 * Dotless elastic capsule seekbar + centered clickable quality/format-speed pill.
 * Local recordings also plot subtle bookmark tick dots along the seek track.
 */
@Composable
private fun ProgressBlock(
    ui: PlayerUi,
    palette: PlayerPalette,
    onSeek: (Float) -> Unit,
    dark: Boolean,
    liveProgress: (() -> PlaybackProgress)?,
    modifier: Modifier = Modifier,
    height: Dp = FullPlayerSpec.ProgressHeight,
    horizontalPadding: Dp = PlayerContentInset,
    seekSlot: Any?,
    currentSlot: () -> Any?,
    qualityMenu: QualityMenuUi? = null,
    onShowQuality: () -> Unit = {},
    onDismissQuality: () -> Unit = {},
    onSelectQuality: (String) -> Unit = {},
    localActions: LocalPlayerActions? = null,
) {
    val cs = MaterialTheme.colorScheme
    val drag = remember(seekSlot, ui.durationMs) { mutableStateOf<Float?>(null) }
    var dragFraction by drag
    val dragging by remember(drag) { androidx.compose.runtime.derivedStateOf { drag.value != null } }
    val trackHeight by animateDpAsState(
        targetValue = if (dragging) 9.dp else 5.dp,
        animationSpec = Motion.menu(),
        label = "seekTrackHeight",
    )
    val liveUi = androidx.compose.runtime.rememberUpdatedState(ui)
    val shownFraction: () -> Float = remember(liveProgress, drag) {
        { drag.value ?: liveProgress?.invoke()?.fraction ?: liveUi.value.progress }
    }
    val shownPositionMs: () -> Long = remember(liveProgress) {
        { liveProgress?.invoke()?.positionMs ?: liveUi.value.positionMs }
    }
    val latestSeek = androidx.compose.runtime.rememberUpdatedState(onSeek)
    val latestSlot = androidx.compose.runtime.rememberUpdatedState(currentSlot)
    fun seekIfCurrent(fraction: Float): Boolean {
        if (seekSlot == null || seekSlot != latestSlot.value() || liveUi.value.durationMs <= 0L) return false
        latestSeek.value(fraction.coerceIn(0f, 1f))
        return true
    }
    Column(
        modifier.fillMaxWidth()
            .heightIn(min = height)
            .padding(horizontal = horizontalPadding)
            .testTag(PlayerProgressBlockTag),
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.fillMaxWidth().height(36.dp)
                .semantics {
                    contentDescription = "播放进度"
                    progressBarRangeInfo = androidx.compose.ui.semantics.ProgressBarRangeInfo(shownFraction(), 0f..1f, steps = 0)
                    stateDescription = "${formatDuration(shownPositionMs())} / ${formatDuration(liveUi.value.durationMs)}"
                    setProgress(label = "调整播放进度") { target ->
                        seekIfCurrent(target)
                    }
                }
                .pointerInput(seekSlot, ui.durationMs) {
                    detectTapGestures { offset ->
                        if (size.width > 0) {
                            seekIfCurrent(offset.x / size.width)
                        }
                    }
                }
                .pointerInput(seekSlot, ui.durationMs) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            if (size.width > 0) {
                                dragFraction = (offset.x / size.width).coerceIn(0f, 1f)
                            }
                        },
                        onHorizontalDrag = { change, _ ->
                            if (size.width > 0) {
                                change.consume()
                                dragFraction = (change.position.x / size.width).coerceIn(0f, 1f)
                            }
                        },
                        onDragEnd = {
                            dragFraction?.let { seekIfCurrent(it) }
                            dragFraction = null
                        },
                        onDragCancel = { dragFraction = null },
                    )
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                Modifier.fillMaxWidth().height(trackHeight).clip(CircleShape)
                    .background(palette.accent.copy(alpha = if (dark) 0.30f else 0.22f)),
            )
            Box(
                Modifier.fractionWide(shownFraction).height(trackHeight).clip(CircleShape)
                    .background(palette.accent).testTag(PlayerProgressFillTag),
            )
            val bookmarks = localActions?.bookmarkPositionsMs.orEmpty()
            if (ui.local && ui.durationMs > 0L && bookmarks.isNotEmpty()) {
                val durationMs = ui.durationMs.toFloat()
                val filledTick = palette.onAccent.copy(alpha = 0.78f)
                val unfilledTick = cs.onSurface.copy(alpha = if (dark) 0.56f else 0.42f)
                Canvas(Modifier.fillMaxWidth().height(trackHeight)) {
                    val r = if (dragging) 2.dp.toPx() else 1.5.dp.toPx()
                    val cy = size.height * 0.5f
                    val activeFraction = shownFraction().coerceIn(0f, 1f)
                    bookmarks.forEach { posMs ->
                        val f = (posMs / durationMs).coerceIn(0f, 1f)
                        val cx = (size.width * f).coerceIn(r, (size.width - r).coerceAtLeast(r))
                        drawCircle(
                            color = if (f <= activeFraction) filledTick else unfilledTick,
                            radius = r,
                            center = Offset(cx, cy),
                        )
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.widthIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                ElapsedText(shownPositionMs, color = cs.onSurfaceVariant)
            }
            Spacer(Modifier.weight(1f))
            if (!ui.local) {
                val qualityText = ui.qualityName?.takeIf { it.isNotBlank() } ?: "音质"
                Box {
                    Row(
                        Modifier
                            .clip(CircleShape)
                            .background(cs.onSurface.copy(alpha = if (dark) 0.10f else 0.06f))
                            .border(1.dp, cs.onSurface.copy(alpha = if (dark) 0.16f else 0.10f), CircleShape)
                            .clickable(role = Role.Button, onClickLabel = "音质选择", onClick = onShowQuality)
                            .padding(horizontal = 10.dp, vertical = 3.dp)
                            .semantics { contentDescription = "音质选择：$qualityText" },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            qualityText,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = cs.onSurface,
                        )
                        Icon(
                            Icons.Filled.KeyboardArrowDown,
                            contentDescription = null,
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    QualityMenu(
                        menu = qualityMenu,
                        onDismiss = onDismissQuality,
                        onSelect = onSelectQuality,
                    )
                }
            } else if (localActions?.onSelectSpeed != null) {
                var speedMenu by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
                val label = localCapsuleLabel(localActions.formatBadge, localActions.speed)
                val speedActive = Math.round(localActions.speed * 100) / 100f != 1f
                Box {
                    Row(
                        Modifier
                            .clip(CircleShape)
                            .background(
                                if (speedActive) palette.accent.copy(alpha = if (dark) 0.18f else 0.12f)
                                else cs.onSurface.copy(alpha = if (dark) 0.10f else 0.06f),
                            )
                            .border(
                                1.dp,
                                if (speedActive) palette.accent.copy(alpha = 0.42f)
                                else cs.onSurface.copy(alpha = if (dark) 0.16f else 0.10f),
                                CircleShape,
                            )
                            .clickable(role = Role.Button, onClickLabel = "格式与播放速度", onClick = { speedMenu = true })
                            .padding(horizontal = 10.dp, vertical = 3.dp)
                            .semantics { contentDescription = "格式与播放速度：$label" },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            label,
                            style = MaterialTheme.typography.labelSmall.tabular.copy(fontWeight = FontWeight.Medium),
                            color = if (speedActive) palette.accent else cs.onSurface,
                        )
                        Icon(
                            Icons.Filled.KeyboardArrowDown,
                            contentDescription = null,
                            tint = if (speedActive) palette.accent else cs.onSurfaceVariant,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    SpeedMenu(
                        expanded = speedMenu,
                        current = localActions.speed,
                        onDismiss = { speedMenu = false },
                        onSelect = { value ->
                            speedMenu = false
                            if (value != localActions.speed) localActions.onSelectSpeed.invoke(value)
                        },
                        subtitle = localActions.formatSubtitle,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Text(
                formatDuration(ui.durationMs),
                style = MaterialTheme.typography.labelSmall.tabular,
                color = cs.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.widthIn(min = 48.dp),
            )
        }
    }
}

/**
 * As wide as [fraction] of the space offered, read while measuring: a new fraction re-measures
 * this one box and recomposes nothing. Same size as `fillMaxWidth(fraction)`, which read the value
 * during composition.
 */
private fun Modifier.fractionWide(fraction: () -> Float): Modifier = layout { measurable, constraints ->
    val width = if (constraints.hasBoundedWidth) {
        (constraints.maxWidth * fraction().coerceIn(0f, 1f)).roundToInt().coerceIn(constraints.minWidth, constraints.maxWidth)
    } else constraints.minWidth
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

/** The elapsed time, in its own scope: a tick redraws this one text and nothing around it. */
@Composable
private fun ElapsedText(positionMs: () -> Long, color: androidx.compose.ui.graphics.Color) {
    Text(formatDuration(positionMs()), style = MaterialTheme.typography.labelSmall.tabular, color = color)
}

/**
 * 80dp transport row. Centered 3-button layout for online songs and short local music (< 10 min),
 * expanding seamlessly into a symmetric frameless 5-slot layout (`↺15 · ⏮ · ▶ · ⏭ · 30↻`) for
 * long local audio (>= 10 min).
 */
@Composable
private fun TransportRow(
    ui: PlayerUi,
    palette: PlayerPalette,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    localActions: LocalPlayerActions? = null,
    modifier: Modifier = Modifier,
    height: Dp = FullPlayerSpec.TransportHeight,
    playButtonSize: Dp = 72.dp,
    playGlyphSize: Dp = 32.dp,
    skipGlyphSize: Dp = 32.dp,
    horizontalPadding: Dp = 16.dp,
) {
    val cs = MaterialTheme.colorScheme
    val reduced = rememberReducedMotion()
    val onSkip = localActions?.onSkip
    val longLocal = isLongLocalAudio(ui.local, ui.durationMs) && onSkip != null
    Row(
        modifier.fillMaxWidth()
            .height(height)
            .padding(horizontal = horizontalPadding)
            .testTag(PlayerTransportRowTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (longLocal) {
            Arrangement.SpaceEvenly
        } else {
            Arrangement.spacedBy(32.dp, Alignment.CenterHorizontally)
        },
    ) {
        if (longLocal) {
            TactileIconButton(
                onClick = { onSkip(-LocalSkipBackMs) },
                contentDescription = "后退 15 秒",
                modifier = Modifier.size(48.dp),
            ) {
                Icon(Replay15Icon, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(26.dp))
            }
        }
        TactileIconButton(
            onClick = onPrevious,
            contentDescription = "上一首",
            enabled = ui.hasPrevious,
            modifier = Modifier.size(48.dp),
        ) {
            Icon(
                Icons.Outlined.SkipPrevious, null,
                tint = if (ui.hasPrevious) cs.onSurfaceVariant else cs.onSurfaceVariant.copy(alpha = 0.38f),
                modifier = Modifier.size(skipGlyphSize),
            )
        }
        val playInteraction = remember { MutableInteractionSource() }
        val playPressed by playInteraction.collectIsPressedAsState()
        val playScale by animateFloatAsState(
            targetValue = if (playPressed && !reduced) Motion.Scale.PrimaryButtonPress else 1f,
            animationSpec = Motion.Heart.press(),
            label = "transportPlayScale",
        )
        Box(
            Modifier.size(playButtonSize)
                .graphicsLayer { scaleX = playScale; scaleY = playScale }
                .clip(CircleShape)
                .background(palette.accent)
                .clickable(
                    interactionSource = playInteraction,
                    indication = null,
                    role = Role.Button,
                    onClick = onPlayPause,
                )
                .semantics {
                    contentDescription = if (ui.playing) "暂停" else "播放"
                },
            contentAlignment = Alignment.Center,
        ) {
            if (ui.buffering || ui.swapSearching) {
                ProgressArc(
                    modifier = Modifier.size((playGlyphSize.value * 0.875f).dp),
                    color = palette.onAccent,
                    strokeWidth = 2.5.dp,
                )
            } else {
                Icon(
                    if (ui.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    null,
                    tint = palette.onAccent,
                    modifier = Modifier.size(playGlyphSize),
                )
            }
        }
        TactileIconButton(
            onClick = onNext,
            contentDescription = "下一首",
            enabled = ui.hasNext,
            modifier = Modifier.size(48.dp),
        ) {
            Icon(
                Icons.Outlined.SkipNext, null,
                tint = if (ui.hasNext) cs.onSurfaceVariant else cs.onSurfaceVariant.copy(alpha = 0.38f),
                modifier = Modifier.size(skipGlyphSize),
            )
        }
        if (longLocal) {
            TactileIconButton(
                onClick = { onSkip(LocalSkipForwardMs) },
                contentDescription = "前进 30 秒",
                modifier = Modifier.size(48.dp),
            ) {
                Icon(Icons.Outlined.Forward30, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(26.dp))
            }
        }
    }
}

/** Glyph for each play order; the button and the chooser rows share it. */
internal fun PlayMode.icon(): androidx.compose.ui.graphics.vector.ImageVector = when (this) {
    PlayMode.SEQUENTIAL -> Icons.Outlined.Repeat
    PlayMode.SHUFFLE -> Icons.Outlined.Shuffle
    PlayMode.REPEAT_ONE -> Icons.Outlined.RepeatOne
}

/**
 * Task 2: the lyrics page's title bar. The cover lands in the tile on its left (the continuous
 * player draws it there; the tile only reports where it is), and a tap on the tile goes back to the
 * cover. Title, state line, translation and heart arrive once the tile is nearly in place.
 */
@Composable
private fun LyricsTitleBar(
    ui: PlayerUi,
    lyrics: LyricsUi,
    lyricsT: State<Float>,
    surface: PlayerSurfaceLink?,
    palette: PlayerPalette,
    heart: FavoriteUi?,
    onToggleFavorite: () -> Unit,
    onCollectTo: (() -> Unit)?,
    onToggleTranslation: () -> Unit,
    onRefreshTranslation: () -> Unit,
    onBackToCover: () -> Unit,
    minHeight: Dp = 64.dp,
) {
    val cs = MaterialTheme.colorScheme
    val tileShape = MaterialTheme.shapes.medium
    Row(
        Modifier.fillMaxWidth().heightIn(min = minHeight).padding(start = 24.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(LyricsTransition.TileSize)
                .onGloballyPositioned { coords ->
                    if (surface != null) {
                        val r = coords.unclippedBoundsInRoot()
                        if (surface.probe.tile != r) surface.probe.tile = r
                    }
                }
                .clip(tileShape)
                .clickable(onClickLabel = "回到封面", role = Role.Button, onClick = onBackToCover)
                .semantics { contentDescription = "封面" },
        ) {
            if (surface == null) {
                Cover(
                    seed = ui.coverSeed,
                    modifier = Modifier.fillMaxSize().graphicsLayer { alpha = lyricsT.value },
                    shape = tileShape,
                    url = ui.coverUrl,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).graphicsLayer { alpha = LyricsTransition.barAlpha(lyricsT.value) }) {
            Text(
                ui.title, style = MaterialTheme.typography.titleMedium, color = cs.onSurface,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOf(ui.artist, ui.album).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                thirdLineOf(ui), style = MaterialTheme.typography.labelSmall,
                color = if (isProblemLine(ui)) cs.error else cs.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Row(
            Modifier.graphicsLayer { alpha = LyricsTransition.barAlpha(lyricsT.value) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                TranslationChipButton(
                    lyrics.translation,
                    onToggle = onToggleTranslation,
                    onRefresh = onRefreshTranslation,
                    activeColor = palette.accent,
                    onActiveColor = palette.onAccent,
                )
            }
            if (heart != null) {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    FavoriteButton(favorite = heart, onClick = onToggleFavorite, onLongPress = onCollectTo)
                }
            }
        }
    }
}

/** Bottom utility row: mirrored 4 icons online (PlayMode, Output, Lyrics, Queue) and local (PlayMode, Output, Bookmarks, Queue). */
@Composable
private fun ToolRow(
    onShowOutput: () -> Unit,
    onShowLyrics: () -> Unit,
    onShowQueue: () -> Unit,
    lyricsActive: Boolean,
    showLyrics: Boolean = true,
    /** Local recordings: the lyrics slot holds bookmarks. Tap opens list, long press quick-adds current position. */
    bookmarks: LocalPlayerActions? = null,
    outputMenu: OutputMenuUi?,
    onDismissOutput: () -> Unit,
    onSelectOutput: (String) -> Unit,
    onOpenSystemOutput: () -> Unit,
    playMode: PlayMode = PlayMode.SEQUENTIAL,
    playModeMenuOpen: Boolean = false,
    onShowPlayMode: () -> Unit = {},
    onDismissPlayMode: () -> Unit = {},
    onSelectPlayMode: (PlayMode) -> Unit = {},
    modifier: Modifier = Modifier,
    height: Dp = FullPlayerSpec.ToolRowHeight,
    horizontalPadding: Dp = 24.dp,
) {
    Row(
        modifier.fillMaxWidth()
            .height(height)
            .padding(horizontal = horizontalPadding)
            .testTag(PlayerToolRowTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        Box {
            ToolIcon(playMode.icon(), "播放顺序：${playMode.label}", onShowPlayMode)
            PlayModeMenu(
                expanded = playModeMenuOpen,
                current = playMode,
                onDismiss = onDismissPlayMode,
                onSelect = onSelectPlayMode,
            )
        }
        Box {
            ToolIcon(Icons.Outlined.Speaker, "输出设备", onShowOutput)
            OutputMenu(
                menu = outputMenu,
                onDismiss = onDismissOutput,
                onSelect = onSelectOutput,
                onOpenSystemOutput = onOpenSystemOutput,
            )
        }
        // The mode has to be visible on the control that opened it: without it the page gives no
        // hint of how to get back to the artwork.
        // The slot stays when the entry is hidden, so output and queue keep their places.
        val add = bookmarks?.onAddBookmark
        val showBookmarks = bookmarks?.onShowBookmarks
        when {
            showLyrics -> ToolIcon(Icons.Outlined.Lyrics, "歌词", onShowLyrics, active = lyricsActive)
            add != null || showBookmarks != null -> BookmarkTool(
                count = bookmarks.bookmarkCount,
                onList = showBookmarks,
                onAdd = add,
            )
            else -> Spacer(Modifier.size(48.dp))
        }
        ToolIcon(Icons.AutoMirrored.Outlined.QueueMusic, "播放队列", onShowQueue)
    }
}

@Composable
private fun LyricsOffsetPill(
    offsetDeltaMs: Long,
    accentColor: Color,
    onAdjust: (Long) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val secs = offsetDeltaMs / 1000.0
    val label = if (offsetDeltaMs == 0L) "0.0s" else String.format(java.util.Locale.US, "%+.1fs", secs)
    val minusSource = remember { MutableInteractionSource() }
    val minusPressed by minusSource.collectIsPressedAsState()
    val resetSource = remember { MutableInteractionSource() }
    val resetPressed by resetSource.collectIsPressedAsState()
    val plusSource = remember { MutableInteractionSource() }
    val plusPressed by plusSource.collectIsPressedAsState()
    Row(
        modifier
            .clip(CircleShape)
            .background(cs.surface.copy(alpha = 0.55f))
            .border(1.dp, cs.onSurface.copy(alpha = 0.14f), CircleShape)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box(
            Modifier.widthIn(min = 48.dp).heightIn(min = 48.dp).clip(CircleShape)
                .graphicsLayer { alpha = if (minusPressed) 0.5f else 1f }
                .clickable(
                    interactionSource = minusSource,
                    indication = null,
                    role = Role.Button,
                    onClickLabel = "歌词提前 0.5 秒",
                ) { onAdjust(-500L) }
                .padding(horizontal = 8.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("-0.5s", style = MaterialTheme.typography.labelSmall.tabular, color = cs.onSurfaceVariant)
        }
        Box(
            Modifier.widthIn(min = 48.dp).heightIn(min = 48.dp).clip(CircleShape)
                .graphicsLayer { alpha = if (resetPressed && offsetDeltaMs != 0L) 0.5f else 1f }
                .clickable(
                    interactionSource = resetSource,
                    indication = null,
                    enabled = offsetDeltaMs != 0L,
                    role = Role.Button,
                    onClickLabel = "重置歌词偏移",
                ) { onReset() }
                .padding(horizontal = 4.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall.tabular.copy(fontWeight = FontWeight.Medium),
                color = if (offsetDeltaMs == 0L) cs.onSurfaceVariant else accentColor,
            )
        }
        Box(
            Modifier.widthIn(min = 48.dp).heightIn(min = 48.dp).clip(CircleShape)
                .graphicsLayer { alpha = if (plusPressed) 0.5f else 1f }
                .clickable(
                    interactionSource = plusSource,
                    indication = null,
                    role = Role.Button,
                    onClickLabel = "歌词延后 0.5 秒",
                ) { onAdjust(500L) }
                .padding(horizontal = 8.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("+0.5s", style = MaterialTheme.typography.labelSmall.tabular, color = cs.onSurfaceVariant)
        }
    }
}

@Composable
private fun Modifier.onUnconsumedDoubleTap(
    enabled: Boolean,
    onDoubleTap: () -> Unit,
): Modifier {
    if (!enabled) return this
    val latestOnDoubleTap = androidx.compose.runtime.rememberUpdatedState(onDoubleTap)
    return pointerInput(Unit) {
        val maxDistancePx = 100.dp.toPx()
        var lastTapUpPos: Offset? = null
        var lastTapUpTimeMs = 0L
        awaitPointerEventScope {
            while (true) {
                val downEvent = awaitPointerEvent(PointerEventPass.Final)
                val downs = downEvent.changes
                if (downs.size != 1) continue
                val down = downs[0]
                if (!down.pressed || down.previousPressed || down.isConsumed) continue

                val firstDownTimeMs = down.uptimeMillis
                val startPos = down.position
                var upPos: Offset? = null
                var upTimeMs = 0L
                var valid = true
                while (valid) {
                    val event = awaitPointerEvent(PointerEventPass.Final)
                    if (event.changes.size != 1) {
                        valid = false
                        break
                    }
                    val c = event.changes[0]
                    if (c.isConsumed || (c.position - startPos).getDistance() > viewConfiguration.touchSlop) {
                        valid = false
                        break
                    }
                    if (!c.pressed) {
                        upPos = c.position
                        upTimeMs = c.uptimeMillis
                        break
                    }
                }
                if (!valid || upPos == null || upTimeMs - firstDownTimeMs > viewConfiguration.longPressTimeoutMillis) {
                    lastTapUpPos = null
                    continue
                }
                val prevPos = lastTapUpPos
                if (prevPos != null &&
                    upTimeMs - lastTapUpTimeMs <= viewConfiguration.doubleTapTimeoutMillis &&
                    (upPos - prevPos).getDistance() <= maxDistancePx
                ) {
                    lastTapUpPos = null
                    lastTapUpTimeMs = 0L
                    latestOnDoubleTap.value()
                } else {
                    lastTapUpPos = upPos
                    lastTapUpTimeMs = upTimeMs
                }
            }
        }
    }
}

@Composable
private fun ToolIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    active: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    // Task 2: the three tools move alike — the glyph sinks while held (the heart's press spring)
    // and an active tool's colour eases in rather than switching.
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) Motion.Scale.IconPress else 1f, Motion.Heart.press(), label = "toolPress")
    val tint by animateColorAsState(if (active) cs.onSurface else cs.onSurfaceVariant, Motion.enter(), label = "toolTint")
    // Own press scale replaces overlay/ripple feedback so tapping a tool never plays two indications.
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon, null,
            tint = tint,
            modifier = Modifier.size(24.dp).graphicsLayer { scaleX = scale; scaleY = scale },
        )
    }
}

/**
 * The bookmark button of a local recording: a tap opens the bookmark sheet; a long press
 * quickly records the current playback position.
 */
@Composable
private fun BookmarkTool(count: Int, onList: (() -> Unit)?, onAdd: (() -> Unit)?) {
    val cs = MaterialTheme.colorScheme
    val haptic = rememberHaptics()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) Motion.Scale.IconPress else 1f, Motion.Heart.press(), label = "bookmarkPress")
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .combinedClickable(
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onClickLabel = if (onList != null) "查看书签" else "在当前位置加书签",
                onLongClickLabel = if (onAdd != null) "在当前位置加书签" else null,
                onClick = { (onList ?: onAdd)?.invoke() },
                // One vocabulary (spec section 5): the long press plays Haptic.LONG_PRESS.
                hapticFeedbackEnabled = false,
                onLongClick = onAdd?.let { quickAdd -> { haptic(Haptic.LONG_PRESS); quickAdd() } },
            )
            .semantics { contentDescription = if (count > 0) "书签，已有 $count 个" else "书签" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (count > 0) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder,
            null,
            tint = cs.onSurfaceVariant,
            modifier = Modifier.size(24.dp).graphicsLayer { scaleX = scale; scaleY = scale },
        )
        if (count > 0) {
            Text(
                "$count",
                style = MaterialTheme.typography.labelSmall.tabular,
                color = cs.onSurfaceVariant,
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 4.dp),
            )
        }
    }
}

/** Kept so a caller can dim the page behind a bottom sheet without recomputing the gradient. */
@Composable
fun PlayerScrim(visible: Boolean) {
    if (!visible) return
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f)))
}

/** Exposed for the sheet: the platform caption without the status override. */
fun playerPlatformCaption(ui: PlayerUi): String = ui.queuePlatform?.displayName.orEmpty()

/**
 * The large rendition of the cover, drawn over the small one. It is invisible until it has loaded,
 * then fades in; a failed load leaves it invisible and the small image stays.
 */
@Composable
internal fun SharpCover(url: String, modifier: Modifier, shape: Shape) {
    var loaded by remember { mutableStateOf(false) }
    val platformContext = LocalPlatformContext.current
    val request = remember(platformContext, url) {
        ImageRequest.Builder(platformContext).data(url).build()
    }
    val shown by animateFloatAsState(
        targetValue = if (loaded) 1f else 0f,
        animationSpec = Motion.enter(),
        label = "sharpCover",
    )
    AsyncImage(
        model = request,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        onSuccess = { loaded = true },
        modifier = modifier.clip(shape).graphicsLayer { alpha = shown },
    )
}

/** Eases each colour of [target] on its own, so a new song's light arrives instead of cutting in. */
@Composable
internal fun animatedPalette(target: PlayerPalette): PlayerPalette {
    val top by animateColorAsState(target.backdropTop, Motion.enter(), label = "roomTop")
    val bottom by animateColorAsState(target.backdropBottom, Motion.enter(), label = "roomBottom")
    val accent by animateColorAsState(target.accent, Motion.enter(), label = "roomAccent")
    val onAccent by animateColorAsState(target.onAccent, Motion.enter(), label = "roomOnAccent")
    return PlayerPalette(top, bottom, accent, onAccent)
}
