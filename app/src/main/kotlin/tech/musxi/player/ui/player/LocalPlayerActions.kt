package tech.musxi.player.ui.player

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import java.util.Locale
import tech.musxi.core.localaudio.LocalAudioFormatInfo
import tech.musxi.core.localaudio.LocalAudioItem
import tech.musxi.core.localaudio.LocalMediaKind
import tech.musxi.player.ui.components.LocalCoverStyle

/**
 * What the player page offers for a local recording (speed, long-audio skip, bookmarks, format pill).
 *
 * Null leaves a control out. Platform songs pass null for the whole thing.
 */
class LocalPlayerActions(
    val onSkip: ((deltaMs: Long) -> Unit)? = null,
    /** Sets this recording's speed (one of [LocalSpeeds]); null leaves the speed slot empty. */
    val onSelectSpeed: ((Float) -> Unit)? = null,
    /** The speed the player reports now, shown on its pill ("1.25×"); not the saved value. */
    val speed: Float = 1f,
    /** Puts a bookmark at the current position. */
    val onAddBookmark: (() -> Unit)? = null,
    /** Opens this recording's bookmarks. */
    val onShowBookmarks: (() -> Unit)? = null,
    /** Bookmarks this recording has, for the badge on the button. */
    val bookmarkCount: Int = 0,
    /** Bookmark positions (ms) drawn as subtle tick dots along the seek track. */
    val bookmarkPositionsMs: List<Long> = emptyList(),
    /** Short format badge shown in the centered pill under the seek bar (e.g. "FLAC", "DSD64", "CUE · FLAC"). */
    val formatBadge: String? = null,
    /** Quiet format detail shown in the SpeedMenu header subtitle (e.g. "FLAC · 44.1 kHz · 16 bit · 立体声"). */
    val formatSubtitle: String? = null,
)

/** Back and forward steps of the skip buttons. Long recordings: a sentence back, a paragraph on. */
const val LocalSkipBackMs = 15_000L
const val LocalSkipForwardMs = 30_000L

/** Recordings at or above 10 minutes reveal symmetric -15s / +30s skip buttons in the transport row. */
const val LongAudioThresholdMs = 10L * 60_000L

fun isLongLocalAudio(local: Boolean, durationMs: Long): Boolean =
    local && durationMs >= LongAudioThresholdMs

/** The speeds the backend accepts, slowest first. Pitch stays put at every one of them. */
val LocalSpeeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

/** "1.25×"; whole speeds drop the decimals ("1×", "2×"). */
fun speedLabel(speed: Float): String {
    val rounded = Math.round(speed * 100) / 100f
    val text = if (rounded % 1f == 0f) rounded.toInt().toString() else rounded.toString().trimEnd('0')
    return "$text×"
}

/** Where a skip lands, kept inside the recording (and short of its very end, which would end it). */
fun skipTarget(positionMs: Long, deltaMs: Long, durationMs: Long): Long {
    val end = if (durationMs > 0) (durationMs - 1_000L).coerceAtLeast(0L) else Long.MAX_VALUE
    return (positionMs + deltaMs).coerceIn(0L, end)
}

/** Default name of the next bookmark: "书签 3" after two. */
fun nextBookmarkName(existing: Int): String = "书签 ${existing + 1}"

internal fun localCoverStyleOf(
    item: LocalAudioItem?,
    title: String,
    folderName: String?,
    trackNumber: Int?,
    trackTotal: Int?,
    formatBadge: String? = localFormatBadgeOf(item),
): LocalCoverStyle {
    val segment = item?.segment
    val group = folderName?.takeIf { it.isNotBlank() }
        ?: item?.metadata?.fileName?.takeIf { segment != null }
        ?: title
    return LocalCoverStyle(
        groupSeed = group,
        trackSeed = title,
        trackNumber = segment?.trackNumber ?: trackNumber,
        // A CUE slice knows its original track number. The queue size is a different count.
        trackTotal = trackTotal.takeIf { segment == null },
        formatBadge = formatBadge,
        video = item?.kind == LocalMediaKind.VIDEO,
    )
}

/**
 * Concise format badge for a local recording (e.g. `FLAC`, `CUE · FLAC`, `DSD64`, `WAV`, `M4A`).
 */
fun localFormatBadgeOf(item: LocalAudioItem?, header: LocalAudioFormatInfo? = null): String? {
    val base = when {
        header?.codec == "dsd" -> {
            val hz = header.sampleRateHz
            if (hz != null && hz >= 2_822_400 && hz % 44_100 == 0) {
                "DSD${hz / 44_100}"
            } else {
                "DSD"
            }
        }
        header?.codec != null -> localCodecName(header.codec)
        else -> inferFormatFromFileName(item?.metadata?.fileName, item?.kind)
    }
    return when {
        item?.segment != null && !base.isNullOrBlank() -> "CUE · $base"
        item?.segment != null -> "CUE"
        else -> base
    }
}

private fun inferFormatFromFileName(fileName: String?, kind: LocalMediaKind?): String? {
    val ext = fileName
        ?.substringAfterLast('.', missingDelimiterValue = "")
        ?.trim()
        ?.lowercase(Locale.ROOT)
        .orEmpty()
    if (ext.isEmpty()) return if (kind == LocalMediaKind.VIDEO) "视频" else null
    return when (ext) {
        "dsf", "dff" -> "DSD"
        "flac" -> "FLAC"
        "wav" -> "WAV"
        "mp3" -> "MP3"
        "m4a", "mp4", "aac" -> if (kind == LocalMediaKind.VIDEO) "视频" else ext.uppercase(Locale.ROOT)
        "m4b", "ogg", "opus", "alac", "aiff", "aif", "ape", "wv", "wma" -> ext.uppercase(Locale.ROOT)
        else -> if (kind == LocalMediaKind.VIDEO) "视频" else ext.uppercase(Locale.ROOT)
    }
}

/** Label for the centered micro-capsule under the local seek bar. */
fun localCapsuleLabel(formatBadge: String?, speed: Float): String {
    val badge = formatBadge?.takeIf { it.isNotBlank() }
    val rounded = Math.round(speed * 100) / 100f
    return if (rounded != 1f) {
        if (badge != null) "$badge · ${speedLabel(speed)}" else speedLabel(speed)
    } else {
        badge ?: speedLabel(speed)
    }
}

/**
 * 24×24 Material Outlined counter-clockwise 15s replay icon matching `Icons.Outlined.Forward30`
 * geometry and stroke weight so `↺15` and `30↻` read as an identical symmetric pair.
 */
internal val Replay15Icon: ImageVector by lazy {
    ImageVector.Builder(
        name = "Outlined.Replay15",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = SolidColor(Color.Black),
            fillAlpha = 1f,
            stroke = null,
            strokeAlpha = 1f,
            strokeLineWidth = 1f,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Miter,
            strokeLineMiter = 1f,
            pathFillType = PathFillType.NonZero,
        ) {
            moveTo(11.99f, 5f)
            verticalLineTo(1f)
            lineTo(7f, 6f)
            lineTo(11.99f, 11f)
            verticalLineTo(7f)
            curveTo(15.31f, 7f, 18f, 9.69f, 18f, 13f)
            curveTo(18f, 16.31f, 15.31f, 19f, 11.99f, 19f)
            curveTo(8.68f, 19f, 6f, 16.31f, 6f, 13f)
            horizontalLineTo(4f)
            curveTo(4f, 17.42f, 7.58f, 21f, 11.99f, 21f)
            curveTo(16.41f, 21f, 20f, 17.42f, 20f, 13f)
            curveTo(20f, 8.58f, 16.41f, 5f, 11.99f, 5f)
            close()
        }
        // Digit "1"
        path(
            fill = SolidColor(Color.Black),
            pathFillType = PathFillType.NonZero,
        ) {
            moveTo(10.6f, 16f)
            horizontalLineTo(9.5f)
            verticalLineTo(11.9f)
            lineTo(8.3f, 12.4f)
            verticalLineTo(11.45f)
            lineTo(10.4f, 10.6f)
            horizontalLineTo(10.6f)
            verticalLineTo(16f)
            close()
        }
        // Digit "5"
        path(
            fill = SolidColor(Color.Black),
            pathFillType = PathFillType.NonZero,
        ) {
            moveTo(11.9f, 13.55f)
            lineTo(12.2f, 10.6f)
            horizontalLineTo(15.4f)
            verticalLineTo(11.6f)
            horizontalLineTo(13.15f)
            lineTo(13.0f, 12.75f)
            curveTo(13.3f, 12.55f, 13.65f, 12.45f, 14.05f, 12.45f)
            curveTo(14.7f, 12.45f, 15.15f, 12.68f, 15.48f, 13.1f)
            curveTo(15.75f, 13.45f, 15.88f, 13.9f, 15.88f, 14.42f)
            curveTo(15.88f, 14.95f, 15.72f, 15.38f, 15.38f, 15.72f)
            curveTo(15.05f, 16.05f, 14.58f, 16.22f, 14.0f, 16.22f)
            curveTo(13.42f, 16.22f, 12.95f, 16.05f, 12.58f, 15.72f)
            curveTo(12.22f, 15.4f, 12.02f, 14.98f, 11.98f, 14.45f)
            horizontalLineTo(13.05f)
            curveTo(13.1f, 14.75f, 13.22f, 14.98f, 13.38f, 15.14f)
            curveTo(13.55f, 15.3f, 13.75f, 15.38f, 14.0f, 15.38f)
            curveTo(14.3f, 15.38f, 14.52f, 15.28f, 14.68f, 15.08f)
            curveTo(14.84f, 14.88f, 14.92f, 14.62f, 14.92f, 14.3f)
            curveTo(14.92f, 13.98f, 14.82f, 13.72f, 14.64f, 13.54f)
            curveTo(14.46f, 13.36f, 14.22f, 13.26f, 13.9f, 13.26f)
            curveTo(13.66f, 13.26f, 13.46f, 13.32f, 13.3f, 13.44f)
            curveTo(13.14f, 13.56f, 13.02f, 13.68f, 12.94f, 13.8f)
            lineTo(11.9f, 13.55f)
            close()
        }
    }.build()
}
