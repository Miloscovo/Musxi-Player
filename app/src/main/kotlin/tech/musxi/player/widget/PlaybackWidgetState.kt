package tech.musxi.player.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.ui.graphics.toArgb
import tech.musxi.core.account.Platform
import tech.musxi.core.localaudio.LocalAudioItem
import tech.musxi.core.localaudio.LocalAudioLibraryState
import tech.musxi.core.localaudio.SavedLocalAudioQueue
import tech.musxi.core.lyrics.LyricLine
import tech.musxi.core.lyrics.LyricsState
import tech.musxi.core.lyrics.LyricsStatus
import tech.musxi.core.lyrics.MediaCardLyricsTimeline
import tech.musxi.core.playback.PlaybackJournalState
import tech.musxi.playback.PlaybackState
import tech.musxi.player.ui.components.coverColors

sealed interface WidgetResumeSource {
    data class Online(val platform: Platform) : WidgetResumeSource
    data object Local : WidgetResumeSource
}

data class WidgetResumeCandidate(
    val title: String,
    val artist: String,
    val coverUrl: String?,
    val coverSeed: String,
    val positionMs: Long,
    val savedAtEpochMs: Long,
    val source: WidgetResumeSource,
)

/** Immutable, equality-friendly snapshot driving Musxi's home-screen widget. */
data class PlaybackWidgetSnapshot(
    val title: String,
    val subtitle: String,
    val lyricLine: String?,
    val coverUrl: String?,
    val coverSeed: String,
    val playing: Boolean,
    val active: Boolean,
    val playWhenReady: Boolean = playing,
    val hasPrevious: Boolean = false,
    val hasNext: Boolean = false,
    val mediaId: String? = null,
    val resumeSource: WidgetResumeSource? = null,
    val resumeHint: String? = null,
)

/** Height threshold (dp) at which the widget switches from compact 4x1 to expanded 4x2 with lyrics. */
internal const val ExpandedWidgetMinHeightDp = 138

internal fun isExpandedWidgetHeight(minHeightDp: Int): Boolean = minHeightDp >= ExpandedWidgetMinHeightDp

/** Finds the active non-blank lyric line text for [positionMs], using the shared offset contract. */
internal fun activeWidgetLyricText(
    lines: List<LyricLine>,
    positionMs: Long,
    offsetMs: Long = 0L,
): String? = MediaCardLyricsTimeline.sample(lines, positionMs, offsetMs).text?.take(512)

internal fun formatWidgetPosition(positionMs: Long): String {
    val totalSec = positionMs.coerceAtLeast(0L) / 1000L
    val hours = totalSec / 3600L
    val minutes = (totalSec % 3600L) / 60L
    val seconds = totalSec % 60L
    return if (hours > 0L) "%d:%02d:%02d".format(hours, minutes, seconds) else "%02d:%02d".format(minutes, seconds)
}

internal fun localWidgetResumeOf(
    saved: SavedLocalAudioQueue?,
    library: LocalAudioLibraryState,
    artworkPathOf: (LocalAudioItem) -> String?,
): WidgetResumeCandidate? {
    val queue = saved ?: return null
    val entry = queue.entries.getOrNull(queue.index) ?: return null
    val item = library.items.firstOrNull { it.id == entry.audioId } ?: return null
    val title = item.displayName?.takeIf { it.isNotBlank() }
        ?: item.metadata.title?.takeIf { it.isNotBlank() }
        ?: item.metadata.fileName.substringBeforeLast('.').ifBlank { item.metadata.fileName }
    val artist = item.metadata.creator?.takeIf { it.isNotBlank() } ?: "本地音频"
    val checkpoint = if (queue.useStoredProgress) library.progress.firstOrNull { it.audioId == entry.audioId } else null
    return WidgetResumeCandidate(
        title = title,
        artist = artist,
        coverUrl = artworkPathOf(item),
        coverSeed = title,
        positionMs = checkpoint?.let { if (it.completed) 0L else it.positionMs } ?: queue.positionMs,
        savedAtEpochMs = maxOf(queue.savedAtEpochMs, checkpoint?.updatedAtMs ?: 0L),
        source = WidgetResumeSource.Local,
    )
}

internal fun pickLatestWidgetResume(
    onlineJournals: Map<Platform, PlaybackJournalState>,
    localResume: WidgetResumeCandidate?,
): WidgetResumeCandidate? {
    val candidates = buildList {
        onlineJournals.forEach { (platform, journal) ->
            val saved = journal.queue ?: return@forEach
            if (!journal.accountVerified) return@forEach
            val song = saved.songs.getOrNull(saved.index) ?: return@forEach
            val title = song.title.ifBlank { "未知歌曲" }
            val artist = song.artists.joinToString(" / ").ifBlank { "Musxi" }
            add(
                WidgetResumeCandidate(
                    title = title,
                    artist = artist,
                    coverUrl = song.coverUrl?.takeIf { it.isNotBlank() },
                    coverSeed = song.key.stableId.ifBlank { title },
                    positionMs = saved.positionMs.coerceAtLeast(0L),
                    savedAtEpochMs = saved.savedAtEpochMs,
                    source = WidgetResumeSource.Online(platform),
                )
            )
        }
        if (localResume != null) add(localResume)
    }
    return candidates.maxByOrNull { it.savedAtEpochMs }
}

/** Pure projection from [PlaybackState] + [LyricsState] + optional persisted resume state. */
fun widgetSnapshotOf(
    playback: PlaybackState,
    lyrics: LyricsState,
    localArtworkPath: String? = null,
    sourceWaiting: Boolean = false,
    resume: WidgetResumeCandidate? = null,
): PlaybackWidgetSnapshot {
    val active = playback.title.isNotBlank() || playback.mediaId != null || playback.localAudio != null
    if (!active) {
        if (resume != null) {
            val hint = "上次听到 ${formatWidgetPosition(resume.positionMs)}"
            return PlaybackWidgetSnapshot(
                title = resume.title.take(256),
                subtitle = resume.artist.ifBlank { "Musxi" }.take(256),
                lyricLine = hint,
                coverUrl = resume.coverUrl,
                coverSeed = resume.coverSeed,
                playing = false,
                active = true,
                playWhenReady = false,
                hasPrevious = false,
                hasNext = false,
                mediaId = null,
                resumeSource = resume.source,
                resumeHint = hint,
            )
        }
        return PlaybackWidgetSnapshot(
            title = "Musxi",
            subtitle = "点按打开播放器",
            lyricLine = null,
            coverUrl = null,
            coverSeed = "Musxi",
            playing = false,
            active = false,
        )
    }
    val local = playback.localAudio != null
    val title = playback.original?.title?.takeIf { it.isNotBlank() } ?: playback.title.ifBlank { "未知歌曲" }
    val subtitle = playback.original?.artists?.joinToString(" / ")?.takeIf { it.isNotBlank() }
        ?: playback.artist.takeIf { it.isNotBlank() }
        ?: if (local) "本地音频" else "Musxi"
    val lyricMatchesPlayback =
        playback.mediaId != null &&
            playback.sourceKey != null &&
            lyrics.queueKey?.stableId == playback.mediaId &&
            lyrics.sourceKey == playback.sourceKey
    val lyric = if (!local && !sourceWaiting && lyricMatchesPlayback && lyrics.status == LyricsStatus.TIMED) {
        activeWidgetLyricText(
            lines = lyrics.lines,
            positionMs = playback.positionMs,
            offsetMs = lyrics.offsetMs,
        )
    } else null
    return PlaybackWidgetSnapshot(
        title = title.take(256),
        subtitle = subtitle.take(256),
        lyricLine = lyric,
        coverUrl = if (local) localArtworkPath else playback.coverUrl?.takeIf { it.isNotBlank() },
        coverSeed = title,
        playing = playback.playing && !playback.buffering,
        active = true,
        playWhenReady = playback.playWhenReady && !playback.ended,
        hasPrevious = playback.hasPrevious,
        hasNext = playback.hasNext,
        mediaId = playback.mediaId,
    )
}

/**
 * Renders a rounded-corner cover thumbnail for RemoteViews so the widget keeps Musxi's soft
 * rounded aesthetic uniformly from Android 8 through Android 16.
 */
internal fun renderWidgetCoverBitmap(
    source: Bitmap?,
    seed: String,
    sizePx: Int = 160,
    cornerRadiusPx: Float = 28f,
): Bitmap {
    val side = sizePx.coerceIn(64, 256)
    val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val bounds = RectF(0f, 0f, side.toFloat(), side.toFloat())
    val path = Path().apply { addRoundRect(bounds, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW) }
    canvas.save()
    canvas.clipPath(path)
    if (source != null && !source.isRecycled && source.width > 0 && source.height > 0) {
        val minEdge = minOf(source.width, source.height)
        val left = (source.width - minEdge) / 2
        val top = (source.height - minEdge) / 2
        canvas.drawBitmap(
            source,
            Rect(left, top, left + minEdge, top + minEdge),
            bounds,
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
        )
    } else {
        val (start, end) = coverColors(seed.ifBlank { "Musxi" })
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, side.toFloat(), side.toFloat(),
                start.toArgb(), end.toArgb(),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(bounds, paint)
    }
    canvas.restore()
    return bitmap
}
