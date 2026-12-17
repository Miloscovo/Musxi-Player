package tech.musxi.player.ui.player

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CornerBasedShape
import tech.musxi.player.ui.theme.ContinuousRoundedShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import tech.musxi.player.ui.components.AcrylicLargeCover
import tech.musxi.player.ui.components.AcrylicThumbCover
import tech.musxi.player.ui.components.Cover
import tech.musxi.player.ui.components.LocalCoverStyle
import tech.musxi.player.ui.components.localAcrylicHue
import tech.musxi.player.ui.theme.Gestures
import tech.musxi.player.ui.theme.Haptic
import tech.musxi.player.ui.theme.Motion
import tech.musxi.player.ui.theme.rememberReducedMotion
import kotlin.math.abs
import kotlin.math.roundToInt

/** What one cover needs to be drawn: the placeholder seed, optional artwork address, and local acrylic metadata. */
internal data class CoverRef(
    val seed: String,
    val url: String?,
    val localCover: LocalCoverStyle? = null,
)

/**
 * Horizontal cover swipe. Cover n sits at `(n - anchor) * slot + offset`. When the queue index moves
 * by one, `anchor` follows and `offset` takes up `slot`, so no cover changes place: the commit is
 * invisible and the settle animation simply runs `offset` back to zero.
 */
@Stable
internal class CoverSwipe(private val scope: CoroutineScope, start: Int) : AxisDragHandler {
    var offset by mutableFloatStateOf(0f)
        private set
    var miniOffset by mutableFloatStateOf(0f)
        private set
    var anchor by mutableIntStateOf(start)
        private set

    // From composition; read only when a gesture or an index change happens.
    var slot = 1f
    var coverWidth: () -> Float = { 1f }
    var miniWidth = 1f
    var density = 1f
    var reduced = false
    var hasPrevious = false
    var hasNext = false
    var previous: CoverRef? = null
    var next: CoverRef? = null
    var haptic: (Haptic) -> Unit = {}
    var onNext: () -> Unit = {}
    var onPrevious: () -> Unit = {}
    var interactive: () -> Boolean = { false }
    var miniInteractive: () -> Boolean = { false }
    var coverHit: (Offset) -> Boolean = { true }
    var currentSlot: () -> Any? = { anchor }
    var verticalDrag: AxisDragHandler? = null

    private var raw = 0f
    private var dragging = false
    private var miniMode = false
    private var downSlot: Any? = null
    private var hasDownSlot = false
    private var gestureSlot: Any? = null
    private var thresholdHapticPlayed = false
    // The queue moved under the finger: the offset is then measured from a new anchor, so this
    // release only lets the covers settle and never changes song.
    private var rebasedInDrag = false
    private var sliding = 0
    private var velocity = 0f
    private var job: Job? = null
    private var miniJob: Job? = null

    /**
     * A finger or a committed slide is moving the covers. Only then may the playing cover sit away
     * from the anchor; when the queue moves on its own (a song ended) it must appear in place at once.
     */
    fun following(): Boolean = dragging || sliding != 0

    /** The queue moved to [newIndex]: follow it without a visible jump. */
    fun indexChanged(newIndex: Int) {
        val d = newIndex - anchor
        if (d == 0) return
        if (abs(d) == 1 && (sliding == d || dragging)) {
            anchor = newIndex
            offset += d * slot
            raw += d * slot
            if (dragging) rebasedInDrag = true
            if (!dragging) {
                sliding = 0
                settle(velocity)
            }
        } else {
            job?.cancel()
            sliding = 0
            anchor = newIndex
            offset = 0f
            raw = 0f
        }
    }

    // Horizontal drags are ours; vertical ones belong to the player pull.
    override fun onDown() {
        downSlot = currentSlot()
        hasDownSlot = true
    }

    override fun allows(vertical: Boolean, down: Offset): Boolean =
        if (vertical) verticalDrag?.allows(true, down) == true else (miniInteractive() || interactive() && coverHit(down))

    override fun onLock(vertical: Boolean) {
        if (!vertical) gestureSlot = if (hasDownSlot) downSlot else currentSlot()
        hasDownSlot = false
        if (vertical) {
            verticalDrag?.onLock(true)
        } else if (!interactive() && miniInteractive()) {
            miniJob?.cancel()
            miniMode = true
            thresholdHapticPlayed = false
            raw = miniOffset
        } else {
            miniMode = false
            job?.cancel()
            sliding = 0
            dragging = true
            rebasedInDrag = false
            raw = offset
        }
    }

    override fun onDelta(vertical: Boolean, delta: Float) {
        if (vertical) {
            verticalDrag?.onDelta(true, delta)
        } else if (miniMode) {
            raw += delta
            val maxDrag = minOf(miniWidth * 0.42f, 120f * density).coerceAtLeast(1f)
            val next = PlayerMotion.swipeOffset(raw, hasPrevious, hasNext, reduced).coerceIn(-maxDrag, maxDrag)
            miniOffset = next
            val commitDist = miniSwipeThresholdPx(miniWidth, density)
            val past = (next <= -commitDist && hasNext) || (next >= commitDist && hasPrevious)
            if (past && !thresholdHapticPlayed) {
                thresholdHapticPlayed = true
                haptic(Haptic.THRESHOLD)
            }
        } else {
            raw += delta
            offset = PlayerMotion.swipeOffset(raw, hasPrevious, hasNext, reduced)
        }
    }

    override fun onEnd(vertical: Boolean, velocity: Float) {
        if (vertical) {
            verticalDrag?.onEnd(true, velocity)
            return
        }
        if (gestureSlot == null || gestureSlot != currentSlot() || (if (miniMode) !miniInteractive() else !interactive())) {
            onCancel(false)
            return
        }
        if (miniMode) {
            miniMode = false
            val dir = miniSwipeDirection(miniOffset, velocity, miniWidth, density, hasPrevious, hasNext)
            if (dir != 0) {
                if (!thresholdHapticPlayed) {
                    thresholdHapticPlayed = true
                    haptic(Haptic.THRESHOLD)
                }
                if (dir > 0) onNext() else onPrevious()
            }
            settleMini(velocity)
            return
        }
        dragging = false
        if (rebasedInDrag) {
            rebasedInDrag = false
            settle(velocity)
            return
        }
        val dir = PlayerMotion.swipeDirection(
            offset, velocity, coverWidth(), Gestures.FlingDpPerSecond * density, hasPrevious, hasNext,
        )
        if (dir == 0) settle(velocity) else commit(dir, velocity)
    }

    override fun onCancel(vertical: Boolean) {
        if (vertical) {
            verticalDrag?.onCancel(true)
        } else if (miniMode) {
            miniMode = false
            settleMini(0f)
        } else {
            dragging = false
            rebasedInDrag = false
            settle(0f)
        }
    }

    private fun settleMini(velocity: Float) {
        miniJob?.cancel()
        if (reduced) {
            miniOffset = 0f
            return
        }
        miniJob = scope.launch {
            animate(miniOffset, 0f, velocity, Motion.release()) { value, _ -> miniOffset = value }
        }
    }

    private fun commit(dir: Int, velocity: Float) {
        haptic(Haptic.TICK)
        val known = (if (dir > 0) next else previous) != null
        if (dir > 0) onNext() else onPrevious()
        job?.cancel()
        if (!known || reduced) {
            // Nothing to slide to (shuffle, wrap-around): the cover returns and the new song replaces it.
            settle(velocity)
            return
        }
        sliding = dir
        job = scope.launch {
            animate(offset, -dir * slot, velocity, Motion.release()) { value, v -> offset = value; this@CoverSwipe.velocity = v }
            // The new song should be playing by now; if it never arrives the old cover comes back.
            delay(SlideTimeoutMillis)
            sliding = 0
            settle(0f)
        }
    }

    private fun settle(velocity: Float) {
        job?.cancel()
        job = scope.launch {
            animate(offset, 0f, velocity, Motion.release()) { value, v -> offset = value; this@CoverSwipe.velocity = v }
        }
    }

    private companion object {
        const val SlideTimeoutMillis = 2_500L
    }
}

internal fun miniSwipeThresholdPx(miniWidth: Float, density: Float): Float =
    minOf(miniWidth * Gestures.CoverSwipeFraction, Gestures.MiniSwipeMaxDistanceDp * density)

internal fun miniSwipeDirection(
    offset: Float,
    velocity: Float,
    miniWidth: Float,
    density: Float,
    hasPrevious: Boolean,
    hasNext: Boolean,
): Int {
    val flingPx = Gestures.MiniSwipeFlingDpPerSecond * density
    val threshold = miniSwipeThresholdPx(miniWidth, density)
    return when {
        velocity <= -flingPx && hasNext -> 1
        velocity >= flingPx && hasPrevious -> -1
        offset <= -threshold && hasNext -> 1
        offset >= threshold && hasPrevious -> -1
        else -> 0
    }
}

internal fun Shape.radiusPx(density: Density): Float =
    (this as? CornerBasedShape)?.topStart?.toPx(Size(1000f, 1000f), density) ?: 0f

/**
 * The cover, drawn once. Every cover is laid out at the page's cover size and moved with a graphics
 * layer: scale and translation come straight from the interpolated rectangle, so a finger can take
 * over at any moment and nothing is laid out again. The neighbours exist only for the swipe.
 */
@Composable
internal fun PlayerCoverStack(
    progress: PlayerProgress,
    swipe: CoverSwipe,
    frame: PlayerFrame,
    probe: PlayerProbe,
    index: Int,
    current: CoverRef,
    previous: CoverRef?,
    next: CoverRef?,
    /** Task 2: 0 on the cover page, 1 on the lyrics page, where the cover is the title bar's tile. */
    lyricsT: State<Float>,
    /** Gently breathes the resting full cover down when paused (0.94x). */
    playing: Boolean = true,
    dark: Boolean = false,
) {
    val fade = { lyricsT.value }
    val showNeighbours = progress.covering
    // Centred on the playing song, not on the anchor: the anchor trails the queue by one frame.
    for (i in index - 1..index + 1) {
        val ref = when (i) {
            index -> current
            index - 1 -> previous
            index + 1 -> next
            else -> null
        } ?: continue
        if (i != index && !showNeighbours) continue
        key(i) { CoverLayer(i, i == index, ref, progress, swipe, frame, probe, fade, playing, dark) }
    }
}

@Composable
private fun CoverLayer(
    i: Int,
    isCurrent: Boolean,
    ref: CoverRef,
    progress: PlayerProgress,
    swipe: CoverSwipe,
    frame: PlayerFrame,
    probe: PlayerProbe,
    lyricsT: () -> Float,
    playing: Boolean,
    dark: Boolean,
) {
    val density = LocalDensity.current
    val miniRadius = MaterialTheme.shapes.medium.radiusPx(density)
    val fullRadius = MaterialTheme.shapes.extraLarge.radiusPx(density)
    val reduced = rememberReducedMotion()
    val pauseScale by animateFloatAsState(
        targetValue = if (!isCurrent || playing || reduced) 1f else Motion.Scale.PausedCover,
        animationSpec = Motion.standard(),
        label = "coverPauseScale",
    )
    val coverHue = ref.localCover?.let(::localAcrylicHue)
        ?: ((ref.seed.hashCode() and 0x7fffffff) % 360).toFloat()
    val diffusedShadowColor = if (dark) {
        Color.Black.copy(alpha = 0.52f)
    } else {
        Color.hsl(coverHue, 0.52f, 0.50f).copy(alpha = 0.28f)
    }
    val ambientShadow = if (dark) {
        Color.Black.copy(alpha = 0.34f)
    } else {
        Color.hsl(coverHue, 0.45f, 0.55f).copy(alpha = 0.16f)
    }

    fun currentRadiusPx(): Float {
        val big = probe.coverOr(frame)
        val pp = progress.p.value.coerceIn(0f, 1f)
        val square = Rect(big.left, big.top, big.left + big.width, big.top + big.width)
        val t = if (probe.coverStaysFull) 0f else lyricsT().coerceIn(0f, 1f)
        val tilePx = with(density) { LyricsTransition.TileSize.toPx() }
        val tile = probe.tile ?: LyricsTransition.fallbackTile(square, tilePx)
        val target = if (t > 0f) PlayerMotion.lerpRect(square, tile, t) else square
        val rect = PlayerMotion.lerpRect(frame.miniCover, target, pp)
        val restWeight = ((pp - 0.85f) / 0.15f).coerceIn(0f, 1f) * (1f - t)
        val effectivePause = lerp(1f, pauseScale, restWeight)
        val scale = (rect.width / big.width) * effectivePause
        val restRadius = lerp(fullRadius, miniRadius, t)
        return lerp(miniRadius, restRadius, pp) / scale.coerceAtLeast(0.01f)
    }

    Box(
        Modifier
            .layout { measurable, _ ->
                val side = probe.coverOr(frame).width.roundToInt().coerceAtLeast(1)
                val placeable = measurable.measure(Constraints.fixed(side, side))
                layout(side, side) { placeable.place(0, 0) }
            }
            .graphicsLayer {
                val big = probe.coverOr(frame)
                val pp = progress.p.value.coerceIn(0f, 1f)
                val square = Rect(big.left, big.top, big.left + big.width, big.top + big.width)
                // On narrow lyrics pages the cover flies into the title bar tile; wide two-pane keeps it anchored.
                val t = if (probe.coverStaysFull) 0f else lyricsT().coerceIn(0f, 1f)
                val tile = probe.tile ?: LyricsTransition.fallbackTile(square, LyricsTransition.TileSize.toPx())
                val target = if (t > 0f) PlayerMotion.lerpRect(square, tile, t) else square
                val rect = PlayerMotion.lerpRect(frame.miniCover, target, pp)
                val restWeight = ((pp - 0.85f) / 0.15f).coerceIn(0f, 1f) * (1f - t)
                val effectivePause = lerp(1f, pauseScale, restWeight)
                val baseScale = rect.width / big.width
                val scale = baseScale * effectivePause
                val centerInset = (1f - effectivePause) * rect.width * 0.5f
                transformOrigin = TransformOrigin(0f, 0f)
                scaleX = scale
                scaleY = scale
                val rel = if (isCurrent && !swipe.following()) 0 else i - swipe.anchor
                val miniShift = if (isCurrent && pp < 0.05f) swipe.miniOffset else 0f
                translationX = rect.left + centerInset + (rel * frame.slot + swipe.offset) * baseScale + miniShift
                translationY = rect.top + centerInset
                // Neighbours only show once the big cover is at rest size, and never beside the tile.
                val visibleAlpha = if (isCurrent) 1f
                else ((pp - 0.9f) / 0.1f).coerceIn(0f, 1f) * LyricsTransition.neighbourAlpha(t)
                alpha = visibleAlpha * if (probe.hideCover) 1f - PlayerMotion.fullAlpha(pp) else 1f
                val restRadius = lerp(fullRadius, miniRadius, t)
                val cornerPx = lerp(miniRadius, restRadius, pp) / scale.coerceAtLeast(0.01f)
                shape = ContinuousRoundedShape(cornerPx)
                clip = true
                val shadowWeight = ((pp - 0.35f) / 0.65f).coerceIn(0f, 1f) * (1f - t)
                shadowElevation = shadowWeight * (if (dark) 22.dp.toPx() else 18.dp.toPx()) / scale.coerceAtLeast(0.01f)
                ambientShadowColor = ambientShadow
                spotShadowColor = diffusedShadowColor
            },
    ) {
        val localStyle = ref.localCover
        if (localStyle != null) {
            // Draw thumb & large acrylic sleeves inside the shared live G2 boundary (no RectangleShape mismatch).
            Box(Modifier.fillMaxSize()) {
                AcrylicThumbCover(
                    style = localStyle,
                    dark = dark,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val pp = progress.p.value.coerceIn(0f, 1f)
                            val t = if (probe.coverStaysFull) 0f else lyricsT().coerceIn(0f, 1f)
                            val miniAlpha = 1f - ((pp - 0.10f) / 0.25f).coerceIn(0f, 1f)
                            val tileAlpha = ((t - 0.60f) / 0.35f).coerceIn(0f, 1f)
                            alpha = maxOf(miniAlpha, tileAlpha)
                        },
                    shape = RectangleShape,
                    cornerRadiusPx = ::currentRadiusPx,
                )
                AcrylicLargeCover(
                    style = localStyle,
                    dark = dark,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val pp = progress.p.value.coerceIn(0f, 1f)
                            val t = if (probe.coverStaysFull) 0f else lyricsT().coerceIn(0f, 1f)
                            val openAlpha = ((pp - 0.15f) / 0.25f).coerceIn(0f, 1f)
                            val lyricsFade = 1f - ((t - 0.55f) / 0.35f).coerceIn(0f, 1f)
                            alpha = openAlpha * lyricsFade
                        },
                    shape = RectangleShape,
                    cornerRadiusPx = ::currentRadiusPx,
                )
                val coverAddress = ref.url?.takeIf { it.isNotBlank() }
                if (coverAddress != null) {
                    val platformContext = LocalPlatformContext.current
                    val request = androidx.compose.runtime.remember(platformContext, coverAddress) {
                        ImageRequest.Builder(platformContext).data(coverAddress).build()
                    }
                    AsyncImage(
                        model = request,
                        contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        } else {
            Cover(seed = ref.seed, modifier = Modifier.fillMaxSize(), shape = RectangleShape, url = ref.url)
            // The large rendition fades in over the small one, like the page used to; only on the open page.
            val sharpUrl = hdCoverUrl(ref.url)
            if (progress.covering && !sharpUrl.isNullOrBlank() && sharpUrl != ref.url) {
                key(sharpUrl) { SharpCover(url = sharpUrl, modifier = Modifier.fillMaxSize(), shape = RectangleShape) }
            }
        }
    }
}
