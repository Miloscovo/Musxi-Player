package tech.musxi.player.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.musxi.core.lyrics.LyricLine

class Tier1MotionFixTest {
    @Test
    fun displayTimelineAddsLongIntroWithoutInventingSungLineGaps() {
        val introAndGap = timedLyricDisplayRows(
            listOf(
                LyricLine(9_000L, "第一句"),
                LyricLine(24_000L, "第二句"),
            ),
        )
        assertTrue(introAndGap.first().interlude)
        assertEquals(-1, introAndGap.first().originalIndex)
        assertEquals(9_000L, introAndGap.first().nextTimeMs)
        assertEquals(listOf(-1, 0, 1), introAndGap.map { it.originalIndex })
        assertFalse("A long pause between sung lines is not a blank lyric marker", introAndGap[1].interlude)

        val shortIntro = timedLyricDisplayRows(listOf(LyricLine(3_999L, "第一句")))
        assertEquals(1, shortIntro.size)
        assertEquals(0, shortIntro.single().originalIndex)
    }

    @Test
    fun explicitBlankIntervalKeepsOriginalRowIndexes() {
        val rows = timedLyricDisplayRows(
            listOf(
                LyricLine(1_000L, "第一句"),
                LyricLine(4_000L, " "),
                LyricLine(10_000L, "第二句"),
            ),
        )
        assertEquals(listOf(0, 1, 2), rows.map { it.originalIndex })
        assertFalse(rows[0].interlude)
        assertTrue(rows[1].interlude)
        assertFalse(rows[2].interlude)
    }

    @Test
    fun interludeClockUsesTheSameSubtractedOffsetAsLyricsBrowser() {
        val playhead = LyricsPlayhead(now = { 9_000L })
        playhead.update(positionMs = 8_000L, sampledAtMs = 8_000L, speed = 1f, canAdvance = true)
        assertEquals(13_500L, lyricClockPositionMs(playhead, offsetMs = -4_500L))
        assertEquals(-500L, lyricClockPositionMs(playhead = null, offsetMs = 500L))
    }

}
