package tech.musxi.player.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.musxi.core.playback.SleepTimerMode
import tech.musxi.core.playback.SleepTimerPhase
import tech.musxi.core.playback.SleepTimerState

class SleepTimerUiTest {

    @Test
    fun buildsMoreMenuWithCorrectNounAndPersistsFinishTrackChoice() {
        var now = 10_000L
        var stored = false
        val ui = SleepTimerUi(
            readFinishTrack = { stored },
            writeFinishTrack = { stored = it },
            clock = { now },
        )

        assertNull(ui.moreMenuUi(visible = false, artist = "周杰伦", album = "叶惠美", timer = SleepTimerState(), localPlaying = false))

        ui.updateFinishTrack(true)
        assertTrue(stored)
        assertTrue(ui.finishTrack)

        val counting = SleepTimerState(
            phase = SleepTimerPhase.COUNTING,
            mode = SleepTimerMode.AFTER_DURATION_FINISH_TRACK,
            deadlineElapsedMs = 70_000L,
        )
        val menu = ui.moreMenuUi(visible = true, artist = "周杰伦", album = "叶惠美", timer = counting, localPlaying = false)
        assertNotNull(menu)
        assertEquals("歌曲", menu!!.trackNoun)
        assertEquals("剩余 01:00，到点后播完歌曲", menu.sleepStatus)
        assertTrue(menu.sleepFinishTrack)
        assertFalse(menu.sleepEndOfTrack)

        now = 25_000L
        ui.refreshClock()
        val localEndMenu = ui.moreMenuUi(
            visible = true,
            artist = "声优",
            album = "",
            timer = SleepTimerState(
                phase = SleepTimerPhase.WAITING_FOR_TRACK_END,
                mode = SleepTimerMode.END_OF_TRACK,
            ),
            localPlaying = true,
        )!!
        assertEquals("音频", localEndMenu.trackNoun)
        assertEquals("播完当前音频后停止", localEndMenu.sleepStatus)
        assertTrue(localEndMenu.sleepEndOfTrack)
        assertTrue(localEndMenu.local)
    }

    @Test
    fun noticesUseTrackNounForOnlineAndLocalPlayback() {
        val ui = SleepTimerUi(readFinishTrack = { false }, writeFinishTrack = {}, clock = { 0L })

        assertEquals("将在 15 分钟后停止播放", ui.startNotice(15, finish = false, localPlaying = false, success = true))
        assertEquals("30 分钟后，播完当前音频再停止", ui.startNotice(30, finish = true, localPlaying = true, success = true))
        assertEquals("定时停止设置失败，请重试", ui.startNotice(15, finish = false, localPlaying = false, success = false))

        assertEquals("将在当前歌曲播完后停止", ui.stopAfterCurrentNotice(localPlaying = false, success = true))
        assertEquals("当前没有可以播完的音频，请开始播放后再试", ui.stopAfterCurrentNotice(localPlaying = true, success = false))

        assertEquals("已关闭定时停止", ui.cancelNotice(success = true))
        assertEquals("关闭定时停止失败，请重试", ui.cancelNotice(success = false))
    }
}
