package tech.musxi.playback

import org.junit.Assert.assertEquals
import org.junit.Test
import tech.musxi.core.account.Platform
import tech.musxi.core.library.MediaKey
import tech.musxi.core.library.SongSummary
import tech.musxi.core.localaudio.LocalAudioItem
import tech.musxi.core.localaudio.LocalAudioMetadata
import tech.musxi.core.localaudio.LocalAudioSegment
import tech.musxi.core.localaudio.LocalImportMode

class PlaybackDurationTest {
    @Test fun pausedCueUsesOnlyItsSliceUntilThePlayerKnowsTheDuration() {
        val file = LocalAudioItem(
            id = "00000000-0000-4000-8000-000000000001",
            metadata = LocalAudioMetadata("disc.flac", durationMs = 600_000),
            mode = LocalImportMode.COPY,
            addedAtMs = 0,
        )
        val cue = file.copy(segment = LocalAudioSegment(43_000_000, 214_000_000, 2))
        assertEquals(171_000L, playbackDurationMs(-1, cue, null, null))
        assertEquals(171_120L, playbackDurationMs(171_120, cue, null, null))
        assertEquals(600_000L, playbackDurationMs(0, file, null, null))
        val subMsCue = file.copy(segment = LocalAudioSegment(43_000_000, 43_000_500, 3))
        assertEquals(0L, playbackDurationMs(0, subMsCue, null, null))
        val nullDurationMetadata = file.copy(metadata = LocalAudioMetadata("disc.flac", durationMs = null))
        assertEquals(0L, playbackDurationMs(-1, nullDurationMetadata, null, null))
    }

    @Test fun restoredOnlineSongNeverSuppliesDurationForADifferentSource() {
        val song = SongSummary(MediaKey(Platform.KUGOU, "a"), "Song", emptyList(), "", 183_000)
        assertEquals(183_000L, playbackDurationMs(0, null, song, song.key))
        assertEquals(183_000L, playbackDurationMs(-1, null, song, null))
        assertEquals(0L, playbackDurationMs(0, null, song, MediaKey(Platform.KUGOU, "b")))
        assertEquals(0L, playbackDurationMs(0, null, song, MediaKey(Platform.QQ, "a")))
        assertEquals(0L, playbackDurationMs(-1, null, null, null))
    }
}
