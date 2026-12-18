package tech.musxi.player.ui.player

import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import tech.musxi.player.ui.theme.ContinuousRoundedShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.flow.first
import tech.musxi.core.lyrics.LyricLine
import tech.musxi.core.lyrics.LyricWordPosition
import tech.musxi.core.lyrics.LyricsWordTimeline
import tech.musxi.core.settings.LyricsAlignment
import tech.musxi.core.settings.LyricsFontSize
import tech.musxi.player.ui.components.LocalLiveIndicators
import tech.musxi.player.ui.components.ShimmerBox
import tech.musxi.player.ui.theme.Haptic
import tech.musxi.player.ui.theme.Motion
import tech.musxi.player.ui.theme.nowPlayingAccent
import tech.musxi.player.ui.theme.rememberHaptics
import tech.musxi.player.ui.theme.rememberReducedMotion

/**
 * The lyrics block: the one thing on the player page that can replace the cover.
 *
 * It takes the cover's place *and the air above it*. That air existed only to stop the square from
 * touching the top bar; once the slot holds text instead of artwork, the space belongs to the text.
 * Translation and favourite actions are grouped beside the song information below, leaving the
 * reading area free of controls; playback states stay visible in the title block's third line.
 *
 * Alignment is centred and nothing sits on an edge. The cost of centring — the eye losing a fixed
 * line start — is paid for with the paragraph gap and the current line's weight.
 */
@Composable
fun LyricsBlock(
    ui: LyricsUi,
    modifier: Modifier = Modifier,
    /** Tint the current line with the cover's colour ("颜色跟随封面"), or leave it plainly brightest. */
    accentCurrent: Boolean = false,
    /** The "字号" setting of the 我的 page; it sizes the lyrics only. */
    fontSize: LyricsFontSize = LyricsFontSize.MEDIUM,
    /**
     * Where the song is between playback updates. Given, a line with word timing sweeps word by
     * word; null (design sheets, tests) leaves every line highlighted as a whole.
     */
    playhead: LyricsPlayhead? = null,
    onSeekLine: (Long) -> Unit = {},
    onRetry: () -> Unit = {},
    onRelogin: () -> Unit = {},
    /** The finger touched the lyrics: the page stops following until it is released for a while. */
    onUserScroll: () -> Unit = {},
    onReturnToCurrent: () -> Unit = {},
    onToggleTranslation: () -> Unit = {},
    onRefreshTranslation: () -> Unit = {},
    /**
     * Read-only (the lock-screen page): lines cannot be tapped to seek and the list does not scroll
     * by hand, so a phone in a pocket cannot be talked into anything. It still follows the song.
     */
    readOnly: Boolean = false,
    /** Scales every lyric size on top of [fontSize]; the lock screen reads from further away. */
    sizeScale: Float = 1f,
    alignment: LyricsAlignment = LyricsAlignment.CENTER,
    mainFontWeight: Int = 500,
    translationFontWeight: Int = 400,
    inactiveBlur: Boolean = false,
    anchorFraction: Float = 0.5f,
    horizontalPadding: Dp = 20.dp,
    /** Long-pressing a non-blank lyric line opens the lyric share card studio on that line. */
    onShareLyricLine: ((Int) -> Unit)? = null,
    /** Opens manual lyrics matching directly from empty/unavailable states. */
    onMatchLyrics: (() -> Unit)? = null,
    /** Kept for call-site compatibility; chrome dimming uses double-tap on unconsumed space in [FullPlayer]. */
    @Suppress("UNUSED_PARAMETER")
    onTapBlank: (() -> Unit)? = null,
) {
    val sizes = lyricsTextSizes(fontSize).scaledBy(sizeScale)
    val timedSizes = sizes.copy(
        line = sizes.line * 1.06f,
        lineHeight = sizes.lineHeight * 1.06f,
    )
    Box(modifier) {
        when (ui.phase) {
            LyricsPhase.LOADING -> Skeleton(Modifier.align(Alignment.Center), horizontalPadding = horizontalPadding)
            LyricsPhase.TIMED -> TimedLyrics(
                ui = ui,
                accentCurrent = accentCurrent,
                sizes = timedSizes,
                playhead = playhead,
                onSeekLine = onSeekLine,
                onUserScroll = onUserScroll,
                readOnly = readOnly,
                alignment = alignment,
                mainFontWeight = mainFontWeight,
                translationFontWeight = translationFontWeight,
                inactiveBlur = inactiveBlur,
                anchorFraction = anchorFraction,
                horizontalPadding = horizontalPadding,
                onShareLyricLine = onShareLyricLine,
            )
            LyricsPhase.PLAIN -> PlainLyrics(ui, sizes, alignment, horizontalPadding)
            LyricsPhase.EMPTY -> EmptyLyrics(
                onMatchLyrics = onMatchLyrics,
                modifier = Modifier.align(Alignment.Center).padding(horizontal = horizontalPadding),
            )
            LyricsPhase.ERROR -> FailedLyrics(
                ui.errorKind,
                onRetry,
                onRelogin,
                onMatchLyrics = onMatchLyrics,
                modifier = Modifier.align(Alignment.Center).padding(horizontal = horizontalPadding),
            )
        }

        // A way back without waiting out the timer. Auto-resume after three seconds exists so the
        // page never gets stuck, but someone rereading a verse should not have to race it.
        if (ui.phase == LyricsPhase.TIMED && ui.browsing && !readOnly) {
            ReturnToCurrent(
                onClick = onReturnToCurrent,
                modifier = Modifier.align(Alignment.BottomStart).padding(4.dp),
            )
        }
    }
}

/**
 * The way out of browsing.
 *
 * 48dp of touch target even though the pill is 32dp tall: the same mistake as the translation chip
 * — a control smaller than a fingertip is not a control. `minimumInteractiveComponentSize` keeps the
 * padding visual and the target honest.
 */
private val ReturnToCurrentShape = ContinuousRoundedShape(14.dp)

@Composable
private fun ReturnToCurrent(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Text(
        "回到当前",
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(ReturnToCurrentShape)
            .background(cs.onSurface.copy(alpha = 0.08f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp),
        color = cs.onSurfaceVariant.copy(alpha = 0.85f),
    )
}

private data class ScrollLayoutConfig(
    val viewportSize: IntSize,
    val showsText: Boolean,
    val sizes: LyricsTextSizes,
    val densityScale: Float,
    val anchorFraction: Float,
    val alignment: LyricsAlignment,
)

private const val InterludeMinimumMs = 4_000L
private const val WordInterludeMinimumMs = 5_000L
private const val OpeningCreditGapMinimumMs = 6_000L

internal data class TimedLyricDisplayRow(
    val line: LyricLine,
    val originalIndex: Int,
    val nextTimeMs: Long?,
    val interlude: Boolean,
    val triggerAfterIndex: Int? = null,
)

private val OpeningCreditKeywords = listOf(
    ":", "：", " - ", "作词", "作曲", "编曲", "制作", "演唱", "词/", "曲/", "Lyric", "Composer", "Producer",
)

private fun isOpeningCreditLine(index: Int, line: LyricLine): Boolean {
    if (index > 6 || line.timeMs > 5_000L || line.text.isBlank()) return false
    val trimmed = line.text.trim()
    return OpeningCreditKeywords.any { trimmed.contains(it, ignoreCase = true) }
}

internal fun timedLyricDisplayRows(lines: List<LyricLine>): List<TimedLyricDisplayRow> {
    if (lines.isEmpty()) return emptyList()
    val rows = ArrayList<TimedLyricDisplayRow>(lines.size + 4)
    val first = lines.first()
    if (first.timeMs >= InterludeMinimumMs) {
        rows += TimedLyricDisplayRow(
            line = LyricLine(0L, ""),
            originalIndex = -1,
            nextTimeMs = first.timeMs,
            interlude = true,
        )
    }
    var stillInOpeningCredits = true
    lines.forEachIndexed { index, line ->
        val nextLine = lines.getOrNull(index + 1)
        val nextTimeMs = nextLine?.timeMs
        val isCredit = stillInOpeningCredits && isOpeningCreditLine(index, line)
        if (!isCredit) stillInOpeningCredits = false
        rows += TimedLyricDisplayRow(
            line = line,
            originalIndex = index,
            nextTimeMs = nextTimeMs,
            interlude = line.text.isBlank() &&
                nextTimeMs != null &&
                nextTimeMs - line.timeMs >= InterludeMinimumMs,
        )
        if (nextTimeMs != null && line.text.isNotBlank()) {
            var emittedSynthetic = false
            if (line.words.isNotEmpty()) {
                val vocalEndMs = line.words.maxOf { it.endTimeMs }
                if (vocalEndMs >= line.timeMs && nextTimeMs - vocalEndMs >= WordInterludeMinimumMs) {
                    rows += TimedLyricDisplayRow(
                        line = LyricLine(vocalEndMs, ""),
                        originalIndex = -1,
                        nextTimeMs = nextTimeMs,
                        interlude = true,
                        triggerAfterIndex = index,
                    )
                    emittedSynthetic = true
                }
            }
            if (!emittedSynthetic &&
                isCredit &&
                nextLine.text.isNotBlank() &&
                !isOpeningCreditLine(index + 1, nextLine) &&
                nextTimeMs - line.timeMs >= OpeningCreditGapMinimumMs
            ) {
                val startMs = (line.timeMs + 2_000L).coerceAtMost(nextTimeMs - InterludeMinimumMs)
                if (nextTimeMs - startMs >= InterludeMinimumMs) {
                    rows += TimedLyricDisplayRow(
                        line = LyricLine(startMs, ""),
                        originalIndex = -1,
                        nextTimeMs = nextTimeMs,
                        interlude = true,
                        triggerAfterIndex = index,
                    )
                }
            }
        }
    }
    return rows
}

private fun activeDisplayRow(
    rows: List<TimedLyricDisplayRow>,
    activeIndex: Int,
): Int = when {
    rows.isEmpty() -> -1
    activeIndex < 0 -> 0
    else -> rows.indexOfFirst { it.originalIndex == activeIndex }.takeIf { it >= 0 } ?: activeIndex.coerceIn(rows.indices)
}

internal fun lyricClockPositionMs(playhead: LyricsPlayhead?, offsetMs: Long): Long =
    (playhead?.positionNow() ?: 0L) - offsetMs

@Composable
private fun TimedLyrics(
    ui: LyricsUi,
    accentCurrent: Boolean,
    sizes: LyricsTextSizes,
    playhead: LyricsPlayhead?,
    onSeekLine: (Long) -> Unit,
    onUserScroll: () -> Unit,
    readOnly: Boolean = false,
    alignment: LyricsAlignment = LyricsAlignment.CENTER,
    mainFontWeight: Int = 500,
    translationFontWeight: Int = 400,
    inactiveBlur: Boolean = false,
    anchorFraction: Float = 0.5f,
    horizontalPadding: Dp = 20.dp,
    onShareLyricLine: ((Int) -> Unit)? = null,
) {
    Box(Modifier.fillMaxSize()) {
        val listState = rememberLazyListState()
        val displayRows = remember(ui.lines) { timedLyricDisplayRows(ui.lines) }
        val density = LocalDensity.current
        val reducedMotion = rememberReducedMotion()
        val latestUserScroll by rememberUpdatedState(onUserScroll)
        var viewportSize by remember { mutableStateOf(IntSize.Zero) }
        var lastScrolledDoc by remember { mutableStateOf<List<TimedLyricDisplayRow>?>(null) }
        var lastScrolledIndex by remember { mutableIntStateOf(-1) }
        var lastLayoutConfig by remember { mutableStateOf<ScrollLayoutConfig?>(null) }
        // A group can be one line, bilingual, or several wrapped lines. Follow its measured anchor,
        // not its top. No extra end padding: at either boundary the content itself stops the scroll.
        // Short documents do not scroll at all; Arrangement.Center balances the whole document.
        LaunchedEffect(
            ui.activeIndex, ui.isFollowing, displayRows, ui.translation.showsText,
            viewportSize, density, sizes, anchorFraction, alignment, reducedMotion,
        ) {
            // Before the first timestamp (including a new song), show the document's beginning.
            val index = activeDisplayRow(displayRows, ui.activeIndex)
            val viewportHeight = viewportSize.height
            if (!ui.isFollowing || index !in displayRows.indices || viewportHeight <= 0) return@LaunchedEffect
            // Wait for the actual list, including the first layout, rather than losing the initial
            // request when layoutInfo still reports a zero viewport.
            snapshotFlow { listState.layoutInfo }.first {
                it.viewportSize == viewportSize && it.totalItemsCount == displayRows.size
            }
            val clampedAnchor = anchorFraction.coerceIn(0.25f, 0.65f)
            val currentConfig = ScrollLayoutConfig(
                viewportSize = viewportSize,
                showsText = ui.translation.showsText,
                sizes = sizes,
                densityScale = density.density * density.fontScale,
                anchorFraction = clampedAnchor,
                alignment = alignment,
            )
            val sameDoc = lastScrolledDoc === displayRows
            val sameLayout = lastLayoutConfig == currentConfig
            val shouldAnimate = sameDoc && sameLayout &&
                lastScrolledIndex >= 0 && lastScrolledIndex != index && !reducedMotion

            // Realise an offscreen row before measuring it. scrollToItem remeasures synchronously,
            // so both placements complete together without exposing an intermediate frame.
            if (listState.layoutInfo.visibleItemsInfo.none { it.index == index }) {
                val initialOffset = -(viewportHeight * clampedAnchor).roundToInt()
                if (shouldAnimate) {
                    listState.animateScrollToItem(index, initialOffset)
                } else {
                    listState.scrollToItem(index, initialOffset)
                }
            }
            val row = snapshotFlow { listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index } }
                .first { it != null } ?: return@LaunchedEffect
            val targetOffset = ((row.size / 2f) - viewportHeight * clampedAnchor).roundToInt()
            lastScrolledDoc = displayRows
            lastScrolledIndex = index
            lastLayoutConfig = currentConfig
            if (shouldAnimate) {
                listState.animateScrollToItem(index, targetOffset)
            } else {
                listState.scrollToItem(index, targetOffset)
            }
        }
        LazyColumn(
            state = listState,
            userScrollEnabled = !readOnly,
            modifier = Modifier.fillMaxSize()
                .onSizeChanged { viewportSize = it }
                .testTag("lyrics-viewport")
                // A true transparency fade at both edges. The obvious version — drawing a gradient
                // of the backdrop colour over the list — cannot work here: the backdrop is itself a
                // gradient, so any single colour shows as a band. Offscreen + DstIn fades the
                // content's alpha instead of painting anything.
                .graphicsLayer {
                    compositingStrategy = CompositingStrategy.Offscreen
                    // Clip as well as fade: without it a line cut by the block's bottom edge left a
                    // row of stray glyph tops outside the fade, which read as dirt on the screen.
                    clip = true
                }
                .drawWithContent {
                    drawContent()
                    if (size.height <= 0f) return@drawWithContent
                    // A short document has no hidden context. Do not fade its first/last lines,
                    // or erase the boundary line after following reaches the beginning or end.
                    val topFadePx = minOf(40.dp.toPx(), size.height * 0.20f)
                    val bottomFadePx = minOf(56.dp.toPx(), size.height * 0.24f)
                    val topStop = (topFadePx / size.height).coerceIn(0.01f, 0.24f)
                    val bottomStop = (1f - bottomFadePx / size.height).coerceIn(0.76f, 0.99f)
                    val topAlpha = if (listState.canScrollBackward) 0f else 1f
                    val bottomAlpha = if (listState.canScrollForward) 0f else 1f
                    val topMidAlpha = if (topAlpha == 0f) 0.55f else 1f
                    val bottomMidAlpha = if (bottomAlpha == 0f) 0.55f else 1f
                    drawRect(
                        brush = Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = topAlpha),
                            (topStop * 0.45f) to Color.Black.copy(alpha = topMidAlpha),
                            topStop to Color.Black,
                            bottomStop to Color.Black,
                            (1f - (1f - bottomStop) * 0.45f) to Color.Black.copy(alpha = bottomMidAlpha),
                            1f to Color.Black.copy(alpha = bottomAlpha),
                        ),
                        blendMode = BlendMode.DstIn,
                    )
                }
                .pointerInput(Unit) {
                // Watch, do not consume: the list keeps its own scroll, and a finger on it is what
                // "the user has taken over" means. Pass.Initial sees the event before the list does.
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.any { it.pressed && it.positionChange() != Offset.Zero }) {
                            latestUserScroll()
                        }
                    }
                }
            },
            verticalArrangement = Arrangement.Center,
        ) {
            // No key: the default (the position) is the right identity here, since two lines may
            // share a time and a text. The content type lets a scrolled-in row reuse a row of its
            // own kind (audit M4): blank gaps and interludes are not laid out like text lines.
            itemsIndexed(
                displayRows,
                contentType = { _, row ->
                    when {
                        row.interlude -> "interlude"
                        row.line.text.isBlank() -> "gap"
                        else -> "line"
                    }
                },
            ) { index, row ->
                val line = row.line
                val active = when {
                    row.triggerAfterIndex != null -> ui.activeIndex == row.triggerAfterIndex
                    row.originalIndex < 0 -> ui.activeIndex < 0
                    else -> row.originalIndex == ui.activeIndex
                }
                LyricRow(
                    line = line,
                    translation = ui.translationOf(line),
                    nextTimeMs = row.nextTimeMs,
                    interlude = row.interlude,
                    active = active,
                    accentCurrent = accentCurrent,
                    browsing = ui.browsing,
                    sizes = sizes,
                    // Only the current line sweeps; the rest keep their whole-line colour.
                    playhead = if (active) playhead else null,
                    offsetMs = ui.offsetMs,
                    // Fading by distance from the current line rather than by a mask over the block:
                    // a mask has to be a colour, and the backdrop is a gradient, so any mask colour
                    // shows up as a rectangle of the wrong shade.
                    distance = when {
                        active -> 0
                        ui.activeIndex < 0 -> index + 1
                        else -> row.originalIndex - ui.activeIndex
                    },
                    alignment = alignment,
                    mainFontWeight = mainFontWeight,
                    translationFontWeight = translationFontWeight,
                    inactiveBlur = inactiveBlur,
                    horizontalPadding = horizontalPadding,
                    onSeek = if (readOnly) null else ({ onSeekLine(ui.playbackTimeOf(line.timeMs)) }),
                    onLongPressShare = if (
                        readOnly ||
                        onShareLyricLine == null ||
                        row.originalIndex < 0 ||
                        line.text.isBlank()
                    ) {
                        null
                    } else {
                        { onShareLyricLine(row.originalIndex) }
                    },
                )
            }
        }
    }
}

/**
 * One lyric group: the original line and, when it exists and is switched on, its translation.
 *
 * Tapping a line seeks straight to it — one step, like the PC build. The two-step version (pick a
 * line, then press its play mark) protected against mis-taps but cost every deliberate jump an
 * extra press, and the row is already a large target that the scroll gesture protects.
 *
 * A blank line is not a spacer: it marks an instrumental stretch, so it shows ♪ and can be tapped
 * like any other line. An empty band gave no clue whether the song was still going.
 *
 * The current line is enlarged with `graphicsLayer` scale, **not** by changing its font size: a
 * bigger font re-measures the line, changes its box, and pushes every line below it.
 */
@Composable
private fun LyricRow(
    line: LyricLine,
    translation: String?,
    nextTimeMs: Long?,
    interlude: Boolean,
    active: Boolean,
    accentCurrent: Boolean,
    browsing: Boolean,
    sizes: LyricsTextSizes,
    playhead: LyricsPlayhead?,
    offsetMs: Long,
    distance: Int,
    alignment: LyricsAlignment,
    mainFontWeight: Int,
    translationFontWeight: Int,
    inactiveBlur: Boolean,
    horizontalPadding: Dp,
    /** Null on a read-only block: the row is then not a button at all. */
    onSeek: (() -> Unit)?,
    onLongPressShare: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val blank = line.text.isBlank()
    if (blank && !interlude) {
        Spacer(Modifier.height(12.dp))
        return
    }
    val currentColor = if (accentCurrent) nowPlayingAccent() else cs.onSurface
    val textColor = if (active) currentColor else cs.onSurfaceVariant.copy(alpha = fadeOf(distance))
    // The translation floor is higher than the lyric's: it starts quieter, so fading it by the same
    // curve would make it disappear two lines away from the current one.
    // The current line's translation is part of "now singing", not part of the context: at 0.7 it sat
    // at the same weight as the next line's original and the eye filed it away with the background.
    val translationColor = if (active) {
        cs.onSurfaceVariant.copy(alpha = 0.80f)
    } else {
        cs.onSurfaceVariant.copy(alpha = maxOf(0.28f, fadeOf(distance) * 0.82f))
    }
    val scale by animateFloatAsState(
        targetValue = if (active) 1f else Motion.Scale.InactiveLyric,
        animationSpec = Motion.enter(),
        label = "lyric-scale",
    )
    val columnAlignment = when (alignment) {
        LyricsAlignment.CENTER -> Alignment.CenterHorizontally
        LyricsAlignment.START -> Alignment.Start
    }
    val textAlign = when (alignment) {
        LyricsAlignment.CENTER -> TextAlign.Center
        LyricsAlignment.START -> TextAlign.Start
    }
    val scaleOrigin = when (alignment) {
        LyricsAlignment.CENTER -> TransformOrigin.Center
        LyricsAlignment.START -> TransformOrigin(0f, 0.5f)
    }
    val blurRadius = if (inactiveBlur && !active && !browsing && Build.VERSION.SDK_INT >= 31) {
        when (kotlin.math.abs(distance)) {
            0 -> 0.dp
            1 -> 0.8.dp
            2 -> 1.6.dp
            else -> 2.4.dp
        }
    } else {
        0.dp
    }
    val scaleModifier = Modifier.graphicsLayer {
        scaleX = scale
        scaleY = scale
        transformOrigin = scaleOrigin
    }
    val haptic = rememberHaptics()
    val endPadding = if (alignment == LyricsAlignment.START) horizontalPadding + 12.dp else horizontalPadding
    val rowVerticalPadding = if (interlude) 5.dp else 10.dp
    val clickModifier = when {
        onSeek != null && onLongPressShare != null -> Modifier.combinedClickable(
            hapticFeedbackEnabled = false,
            onClickLabel = "跳到这一句",
            onClick = onSeek,
            onLongClickLabel = "生成歌词分享卡片",
            onLongClick = {
                haptic(Haptic.LONG_PRESS)
                onLongPressShare()
            },
        )
        onSeek != null -> Modifier.clickable(onClickLabel = "跳到这一句", onClick = onSeek)
        else -> Modifier
    }
    Box(
        Modifier.fillMaxWidth()
            .then(clickModifier)
            // The marker's ink is only 10dp tall against a text line's ~12dp, so a full text row's
            // padding would leave it floating in its own band. Five dp instead of ten keeps the
            // gap above and below it within a couple of dp of a normal line.
            .padding(
                start = horizontalPadding,
                end = endPadding,
                top = rowVerticalPadding,
                bottom = rowVerticalPadding,
            ),
    ) {
        // fillMaxWidth + horizontalAlignment is what actually aligns the line: a Text without a
        // full width is only as wide as its glyphs, so `textAlign = Center` had nothing to centre
        // it in and every non-active line hugged the left edge.
        Column(
            Modifier.fillMaxWidth()
                .then(if (blurRadius > 0.dp) Modifier.blur(blurRadius, BlurredEdgeTreatment.Unbounded) else Modifier),
            horizontalAlignment = columnAlignment,
        ) {
            if (interlude) {
                // Three dots rather than a "♪" glyph: the character's ink is a fraction of its em
                // box (measured 5x8.5dp at 16sp) and read as a smudge. The dots are drawn at a
                // fixed size so they cannot shrink with the font.
                InstrumentalDots(
                    active = active,
                    startMs = line.timeMs,
                    endMs = nextTimeMs,
                    playhead = playhead,
                    offsetMs = offsetMs,
                )
            } else {
                // Emphasis belongs to the active row, regardless of script, translation data or
                // whether translations are visible.
                val style = if (active) {
                    lyricStyle(sizes, mainFontWeight).copy(
                        fontWeight = FontWeight((mainFontWeight + 100).coerceIn(100, 900)),
                    )
                } else {
                    lyricStyle(sizes, mainFontWeight)
                }
                if (active && playhead != null && line.words.isNotEmpty()) {
                    SweptLine(
                        line = line,
                        style = style,
                        sungColor = currentColor,
                        // The part still to come is the line's own colour, dimmed: the line stays
                        // the brightest on the page while the sweep shows how far the voice is.
                        waitingColor = currentColor.copy(alpha = currentColor.alpha * 0.42f),
                        playhead = playhead,
                        offsetMs = offsetMs,
                        textAlign = textAlign,
                        modifier = scaleModifier,
                    )
                } else {
                    Text(
                        line.text,
                        modifier = scaleModifier,
                        style = style,
                        color = textColor,
                        textAlign = textAlign,
                    )
                }
            }
            if (translation != null) {
                Text(
                    translation,
                    modifier = Modifier.padding(top = 4.dp),
                    style = translationStyle(sizes, translationFontWeight),
                    color = translationColor,
                    textAlign = textAlign,
                )
            }
        }
    }
}

/**
 * The current line with a soft sweep: what has been sung in the line's full colour, what is still to
 * come dimmed, and a short feathered edge between them that moves with the voice.
 *
 * The text is laid out once, the same way as an ordinary line, and the colours are only painted
 * over it, so the sweep never moves a glyph or changes the line's height. The edge follows each
 * word's own box, so a word broken onto a second row fills that row in turn, and a centred line
 * with different row widths still fills from the first glyph of each row.
 *
 * Only this row reads the playhead, inside the draw phase, so the frames redraw one line without
 * recomposing the list.
 */
@Composable
private fun SweptLine(
    line: LyricLine,
    style: TextStyle,
    sungColor: Color,
    waitingColor: Color,
    playhead: LyricsPlayhead,
    offsetMs: Long,
    textAlign: TextAlign,
    modifier: Modifier = Modifier,
) {
    var layout by remember(line) { mutableStateOf<TextLayoutResult?>(null) }
    // Each word's width on each row, measured once per layout instead of on every frame of the
    // sweep (audit M4): the draw block used to build a list of row widths for every frame.
    val wordRows = remember(layout, line) { layout?.let { wordRowWidths(it, line) } }
    // The position the sweep draws. Advanced every frame only while the song plays; a paused or
    // seeked song gets one update per playback report, so a still page does not redraw.
    var shownMs by remember { mutableLongStateOf(playhead.positionNow()) }
    LaunchedEffect(playhead.playing, playhead.revision) {
        shownMs = playhead.positionNow()
        while (playhead.playing) withFrameMillis { shownMs = playhead.positionNow() }
    }
    val density = LocalDensity.current
    val minFeatherPx = with(density) { 10.dp.toPx() }
    val maxFeatherPx = with(density) { 22.dp.toPx() }
    val defaultFeatherPx = with(density) { 14.dp.toPx() }
    val maxLiftPx = with(density) { 1.5.dp.toPx() }
    val topHeadroom = 2.dp
    val headroomPx = with(density) { topHeadroom.toPx() }
    val clipPath = remember { Path() }
    val activeSegments = remember { mutableListOf<Rect>() }
    val activeSegmentRows = remember { mutableListOf<Int>() }
    Text(
        line.text,
        modifier = modifier
            // The glyphs are drawn once in white and then coloured in place (SrcIn), which needs a
            // layer of their own so the colour does not reach the page behind.
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                val result = layout
                val widths = wordRows
                if (result == null || widths == null) {
                    drawContent()
                    return@drawWithContent
                }
                val position = LyricsWordTimeline.sample(line.words, shownMs - offsetMs)
                val bell = if (position.index in line.words.indices) {
                    sin(PI * position.progress.coerceIn(0f, 1f)).toFloat()
                } else {
                    0f
                }
                val liftPx = maxLiftPx * bell
                activeSegments.clear()
                activeSegmentRows.clear()
                if (liftPx > 0.1f && position.index in line.words.indices) {
                    val word = line.words[position.index]
                    val rows = widths.getOrNull(position.index)?.takeIf { it.lastRow >= it.firstRow }
                    if (rows != null) {
                        for (row in rows.firstRow..rows.lastRow) {
                            if (row !in 0 until result.lineCount) continue
                            val rowStartOffset = maxOf(word.textStart, result.getLineStart(row))
                            val rowEndOffset = minOf(word.textEnd, result.getLineEnd(row, visibleEnd = true))
                            if (rowEndOffset <= rowStartOffset) continue
                            val segFrom = result.getBoundingBox(rowStartOffset).left
                            val segTo = result.getBoundingBox(rowEndOffset - 1).right
                            if (segTo > segFrom) {
                                activeSegments += Rect(
                                    left = segFrom,
                                    top = result.getLineTop(row) + headroomPx,
                                    right = segTo,
                                    bottom = result.getLineBottom(row) + headroomPx,
                                )
                                activeSegmentRows += row
                            }
                        }
                    }
                }
                if (activeSegments.isNotEmpty()) {
                    clipPath.reset()
                    for (i in activeSegments.indices) clipPath.addRect(activeSegments[i])
                    clipPath(clipPath, ClipOp.Difference) {
                        this@drawWithContent.drawContent()
                    }
                    for (i in activeSegments.indices) {
                        val seg = activeSegments[i]
                        clipRect(
                            left = seg.left,
                            top = (seg.top - liftPx).coerceAtLeast(0f),
                            right = seg.right,
                            bottom = seg.bottom,
                        ) {
                            translate(top = -liftPx) {
                                this@drawWithContent.drawContent()
                            }
                        }
                    }
                } else {
                    drawContent()
                }

                val activeWordWidth = widths.getOrNull(position.index)
                    ?.takeIf { it.lastRow >= it.firstRow }
                    ?.total
                val adaptiveFeather = if (activeWordWidth != null) {
                    (activeWordWidth * 0.45f).coerceIn(minFeatherPx, maxFeatherPx)
                } else {
                    defaultFeatherPx
                }

                for (row in 0 until result.lineCount) {
                    val left = result.getLineLeft(row)
                    val right = result.getLineRight(row)
                    val width = (right - left).coerceAtLeast(1f)
                    val edge = (sweepEdgeOnRow(result, line, position, row, left, right, widths) - left) / width
                    val half = adaptiveFeather / 2f / width
                    // The first and last rows reach the layer's edges, so no glyph is left uncoloured.
                    val top = if (row == 0) 0f else result.getLineTop(row) + headroomPx
                    val bottom = if (row == result.lineCount - 1) size.height else result.getLineBottom(row) + headroomPx
                    val rowBrush = Brush.horizontalGradient(
                        0f to sungColor,
                        (edge - half).coerceIn(0f, 1f) to sungColor,
                        (edge + half).coerceIn(0f, 1f) to waitingColor,
                        1f to waitingColor,
                        startX = left,
                        endX = right,
                    )
                    drawRect(
                        brush = rowBrush,
                        topLeft = Offset(0f, top),
                        size = Size(size.width, (bottom - top).coerceAtLeast(1f)),
                        blendMode = BlendMode.SrcIn,
                    )
                    if (row > 0 && liftPx > 0.1f) {
                        for (i in activeSegmentRows.indices) {
                            if (activeSegmentRows[i] == row) {
                                val seg = activeSegments[i]
                                val liftedTop = (seg.top - liftPx).coerceAtLeast(0f)
                                val liftedBand = (seg.top - liftedTop).coerceAtLeast(0f)
                                if (liftedBand > 0f) {
                                    drawRect(
                                        brush = rowBrush,
                                        topLeft = Offset(seg.left, liftedTop),
                                        size = Size((seg.right - seg.left).coerceAtLeast(1f), liftedBand),
                                        blendMode = BlendMode.SrcIn,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            .padding(top = topHeadroom),
        style = style,
        color = Color.White,
        textAlign = textAlign,
        onTextLayout = { layout = it },
    )
}

/**
 * Where the sung part of [row] ends, in pixels. A row before the current word's row is full, a row
 * after it is empty; on its own row the edge stands inside the current word at its progress.
 */
private fun sweepEdgeOnRow(
    layout: TextLayoutResult,
    line: LyricLine,
    position: LyricWordPosition,
    row: Int,
    rowLeft: Float,
    rowRight: Float,
    widths: List<WordRows>,
): Float {
    if (position.index < 0) return rowLeft
    val word = line.words[position.index]
    val rows = widths.getOrNull(position.index) ?: return rowLeft
    return when {
        row < rows.firstRow -> rowRight
        row > rows.lastRow -> rowLeft
        else -> {
            // The part of the word on this row: from its first glyph here to its last glyph here.
            val rowStartOffset = maxOf(word.textStart, layout.getLineStart(row))
            val rowEndOffset = minOf(word.textEnd, layout.getLineEnd(row, visibleEnd = true))
            if (rowEndOffset <= rowStartOffset) return if (row < rows.lastRow) rowRight else rowLeft
            val from = layout.getBoundingBox(rowStartOffset).left
            val to = layout.getBoundingBox(rowEndOffset - 1).right
            // Split the word's progress across its rows by width, so a broken word fills evenly.
            val filled = (position.progress * rows.total - rows.before(row)).coerceIn(0f, to - from)
            from + filled
        }
    }
}

/**
 * One word's rows in a laid-out line: the first and last row it touches and the width it has on
 * each, so the sweep can split the word's progress across a line break without measuring again.
 */
internal class WordRows(val firstRow: Int, val lastRow: Int, private val widths: FloatArray) {
    val total: Float = widths.sum().coerceAtLeast(1f)

    /** Width of this word on the rows before [row]. */
    fun before(row: Int): Float {
        var sum = 0f
        for (i in 0 until (row - firstRow).coerceIn(0, widths.size)) sum += widths[i]
        return sum
    }
}

private fun wordRowWidths(layout: TextLayoutResult, line: LyricLine): List<WordRows> = line.words.map { word ->
    val textLength = line.text.length
    if (word.textStart !in 0 until textLength || word.textEnd <= word.textStart) {
        return@map WordRows(0, -1, FloatArray(0))
    }
    val end = word.textEnd.coerceAtMost(textLength)
    val first = layout.getLineForOffset(word.textStart)
    val last = layout.getLineForOffset((end - 1).coerceAtLeast(word.textStart))
    WordRows(first, last, FloatArray(last - first + 1) { i ->
        val r = first + i
        val s = maxOf(word.textStart, layout.getLineStart(r))
        val e = minOf(end, layout.getLineEnd(r, visibleEnd = true))
        if (e <= s) 0f else layout.getBoundingBox(e - 1).right - layout.getBoundingBox(s).left
    })
}

/**
 * The instrumental marker: three dots, 8dp, 6dp apart.
 *
 * The row box is exactly one text row tall (24dp line box + the same 8dp padding), so the rhythm of
 * the list does not change when a stretch has no words. An earlier version used a taller box with
 * smaller dots, which made the gap above and below the marker visibly different from every other
 * line.
 *
 * Static on purpose: the direction asked for a 1.2s breathing loop, but an infinite animation never
 * lets the screenshot tests idle — this project has already had a sheet hang because of one.
 */
/**
 * Computes one interlude dot's opacity across an instrumental gap: dots 0, 1, 2 progressively
 * brighten across the first, middle, and final thirds of the interlude with a gentle breathing
 * wave so the listener feels the vocal entry approaching.
 */
internal fun interludeDotAlpha(dotIndex: Int, progress: Float, pulseRad: Float): Float {
    val p = progress.coerceIn(0f, 1f)
    val start = dotIndex / 3f
    val fill = ((p - start) * 3f).coerceIn(0f, 1f)
    val wave = 0.5f + 0.5f * sin(pulseRad - dotIndex * 0.9f)
    val base = 0.24f + fill * 0.44f
    return (base + wave * (0.04f + fill * 0.08f)).coerceIn(0.20f, 0.82f)
}

/**
 * The instrumental marker: three dots, 7dp, 5dp apart.
 *
 * The row box is exactly one text row tall (24dp line box + 5dp padding), so the rhythm of the
 * list does not change when a stretch has no words.
 *
 * When actively playing live ([LocalLiveIndicators] true, reduced motion off, non-null [playhead]),
 * the three dots progressively illuminate and gently breathe in draw phase only. In screenshot
 * tests or reduced motion they stay completely static so Compose idles cleanly.
 */
@Composable
private fun InstrumentalDots(
    active: Boolean,
    startMs: Long = 0L,
    endMs: Long? = null,
    playhead: LyricsPlayhead? = null,
    offsetMs: Long = 0L,
) {
    val cs = MaterialTheme.colorScheme
    val live = LocalLiveIndicators.current && !rememberReducedMotion()
    val animate = active && live && playhead != null && endMs != null && endMs > startMs
    val playing = animate && playhead.playing
    var progress by remember(active, startMs, endMs) { mutableFloatStateOf(0f) }
    var inInterlude by remember(active, startMs, endMs) { mutableStateOf(true) }
    var pulseRad by remember(active, startMs, endMs) { mutableFloatStateOf(0f) }
    var pulseOriginMs by remember(active, startMs, endMs) { mutableLongStateOf(-1L) }

    // A playback sample may arrive twice a second while the breathing loop runs every frame.
    // Keep sampling outside that loop so neither a revision nor a pause changes the phase origin.
    LaunchedEffect(animate, playhead, playhead?.revision, startMs, endMs, offsetMs) {
        if (!animate) return@LaunchedEffect
        val span = (endMs - startMs).coerceAtLeast(1L).toFloat()
        val pos = lyricClockPositionMs(playhead, offsetMs)
        inInterlude = pos >= startMs
        progress = ((pos - startMs) / span).coerceIn(0f, 1f)
    }
    LaunchedEffect(animate, playing, playhead, startMs, endMs, offsetMs) {
        if (!animate) return@LaunchedEffect
        val span = (endMs - startMs).coerceAtLeast(1L).toFloat()
        if (!playing) return@LaunchedEffect
        while (true) {
            withFrameMillis { now ->
                if (pulseOriginMs < 0L) pulseOriginMs = now
                val pos = lyricClockPositionMs(playhead, offsetMs)
                inInterlude = pos >= startMs
                progress = ((pos - startMs) / span).coerceIn(0f, 1f)
                // Gentle ~2.4s breathing cycle.
                pulseRad = (((now - pulseOriginMs) % 2400L) / 2400f) * (2f * PI.toFloat())
            }
        }
    }

    val staticAlpha = if (active) 0.55f else 0.28f
    Row(
        Modifier.height(24.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(3) { index ->
            Box(
                Modifier
                    .size(7.dp)
                    .graphicsLayer {
                        if (animate && inInterlude) {
                            alpha = interludeDotAlpha(index, progress, pulseRad)
                            translationY = sin(pulseRad - index * 0.9f) * 1.2.dp.toPx()
                        } else if (animate) {
                            alpha = 0.22f
                            translationY = 0f
                        } else {
                            alpha = staticAlpha
                            translationY = 0f
                        }
                    }
                    .clip(CircleShape)
                    .background(cs.onSurface),
            )
        }
    }
}

/**
 * One type scale for every line; the enlargement is painted, not laid out.
 *
 * 16sp on a 24sp line: about sixteen Chinese characters across the block, which is the size that
 * lets a normal lyric line stay on one row. The current line is scaled to ~18sp, so the hierarchy
 * is kept without spending width on every line. Translation uses 13sp/20sp for readable CJK text.
 */
@Composable
private fun lyricStyle(sizes: LyricsTextSizes, mainFontWeight: Int): TextStyle =
    MaterialTheme.typography.bodyLarge.copy(
        fontSize = sizes.line,
        lineHeight = sizes.lineHeight,
        fontWeight = FontWeight(mainFontWeight.coerceIn(100, 900)),
        // Balanced breaking: with centred text a single orphan word on the second row reads as a
        // stray island ("rain", "bead", "now" all did).
        lineBreak = LineBreak.Heading,
        textMotion = TextMotion.Animated,
    )

@Composable
private fun translationStyle(sizes: LyricsTextSizes, translationFontWeight: Int): TextStyle =
    MaterialTheme.typography.bodyMedium.copy(
        fontSize = sizes.translation,
        lineHeight = sizes.translationLineHeight,
        fontWeight = FontWeight(translationFontWeight.coerceIn(100, 900)),
        textMotion = TextMotion.Animated,
    )

/** Text with no timeline: readable, scrollable, no highlight, and one line saying why. */
@Composable
private fun PlainLyrics(
    ui: LyricsUi,
    sizes: LyricsTextSizes,
    alignment: LyricsAlignment,
    horizontalPadding: Dp,
) {
    val cs = MaterialTheme.colorScheme
    val columnAlignment = when (alignment) {
        LyricsAlignment.CENTER -> Alignment.CenterHorizontally
        LyricsAlignment.START -> Alignment.Start
    }
    val textAlign = when (alignment) {
        LyricsAlignment.CENTER -> TextAlign.Center
        LyricsAlignment.START -> TextAlign.Start
    }
    val endPadding = if (alignment == LyricsAlignment.START) horizontalPadding + 12.dp else horizontalPadding
    Column(
        Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = horizontalPadding, end = endPadding),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = columnAlignment,
    ) {
        Text(
            "这首歌没有时间轴，不能跟着滚动",
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            textAlign = textAlign,
            modifier = Modifier.padding(bottom = 12.dp),
        )
        Text(
            ui.plainText,
            // A little more air than timed lines: plain text is read as a page, not followed.
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = sizes.line, lineHeight = sizes.lineHeight * (26f / 24f)),
            color = cs.onSurfaceVariant,
            textAlign = textAlign,
        )
    }
}

@Composable
private fun EmptyLyrics(
    onMatchLyrics: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            "这首歌没有歌词",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (onMatchLyrics != null) {
            Spacer(Modifier.height(12.dp))
            Button(onClick = onMatchLyrics) {
                Text("手动匹配歌词", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/**
 * The reasons a read failed, each with its own next step.
 *
 * [LyricsErrorKind.FORMAT] exists because the alternative was worse: protocol errors and over-limit
 * documents used to reach the user as "this platform does not provide lyrics", which blames the
 * platform for our failure and offers no way out.
 */
@Composable
private fun FailedLyrics(
    kind: LyricsErrorKind,
    onRetry: () -> Unit,
    onRelogin: () -> Unit,
    onMatchLyrics: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            when (kind) {
                LyricsErrorKind.NETWORK -> "网络异常，未能加载歌词"
                LyricsErrorKind.ACCOUNT -> "登录已过期"
                LyricsErrorKind.RATE -> "请求过于频繁"
                LyricsErrorKind.FORMAT -> "无法解析当前歌词"
                LyricsErrorKind.UNAVAILABLE -> "当前平台暂未提供歌词"
            },
            style = MaterialTheme.typography.titleSmall,
            color = cs.onSurface,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            when (kind) {
                LyricsErrorKind.NETWORK -> "请检查网络连接后重试"
                LyricsErrorKind.ACCOUNT -> "重新登录后歌词会恢复"
                LyricsErrorKind.RATE -> "请求过于频繁，请稍后重试"
                // Neutral: it says what happened, not who is to blame, because we do not know.
                LyricsErrorKind.FORMAT -> "歌词格式异常，请稍后重试"
                LyricsErrorKind.UNAVAILABLE -> "当前平台暂无歌词，可尝试切换音源或手动匹配"
            },
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        when (kind) {
            LyricsErrorKind.NETWORK, LyricsErrorKind.RATE, LyricsErrorKind.FORMAT -> {
                Spacer(Modifier.height(12.dp))
                // Not the accent: on this page the accent marks the playing line and the main
                // button, and a retry is neither.
                TextButton(onClick = onRetry) {
                    Text("重试", style = MaterialTheme.typography.labelLarge, color = cs.onSurface)
                }
            }
            LyricsErrorKind.ACCOUNT -> {
                Spacer(Modifier.height(12.dp))
                Button(onClick = onRelogin) {
                    Text("重新登录", style = MaterialTheme.typography.labelLarge)
                }
            }
            LyricsErrorKind.UNAVAILABLE -> if (onMatchLyrics != null) {
                Spacer(Modifier.height(12.dp))
                Button(onClick = onMatchLyrics) {
                    Text("手动匹配歌词", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

/**
 * Loading is three quiet bars, not a spinner: an indeterminate indicator never idles, which hangs
 * the screenshot tests and tells the user nothing they did not already know.
 */
@Composable
private fun Skeleton(modifier: Modifier = Modifier, horizontalPadding: Dp = 20.dp) {
    val cs = MaterialTheme.colorScheme
    val barColor = cs.onSurfaceVariant.copy(alpha = 0.12f)
    Column(
        modifier.fillMaxWidth().padding(horizontal = horizontalPadding),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        listOf(214.dp, 268.dp, 176.dp).forEach { barWidth ->
            ShimmerBox(
                modifier = Modifier.width(barWidth).height(12.dp),
                baseColor = barColor,
                shape = CircleShape,
            )
        }
    }
}

/** The soft falloff the two fading edges were for, without painting anything over the page. */
private fun fadeOf(distance: Int): Float = when {
    distance == 0 -> 1f
    distance == 1 -> 0.62f
    distance == -1 -> 0.54f
    kotlin.math.abs(distance) == 2 -> 0.42f
    kotlin.math.abs(distance) == 3 -> 0.30f
    else -> 0.22f
}
