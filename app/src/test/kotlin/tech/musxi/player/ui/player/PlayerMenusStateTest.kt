package tech.musxi.player.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.musxi.core.playback.QualityOption
import tech.musxi.core.playback.QualityOptions
import tech.musxi.playback.OutputDevice
import tech.musxi.playback.OutputType
import tech.musxi.playback.PlaybackOutputs

class PlayerMenusStateTest {

    @Test
    fun dismissTopSheetFollowsExactLayerPriority() {
        val state = PlayerMenusState(initialShowQueue = true, initialShowBookmarks = true)
        state.showSongInfo = true
        state.showLyricsMatch = true

        assertTrue(state.dismissTopSheet())
        assertFalse(state.showQueue)
        assertTrue(state.dismissTopSheet())
        assertFalse(state.showBookmarks)
        assertTrue(state.dismissTopSheet())
        assertFalse(state.showSongInfo)
        assertTrue(state.dismissTopSheet())
        assertFalse(state.showLyricsMatch)
        assertFalse(state.dismissTopSheet())
    }

    @Test
    fun collapseAllAndLocalPlaybackResetExpectedFlags() {
        val state = PlayerMenusState(initialShowQueue = true, initialShowBookmarks = true)
        state.showPlayMode = true
        state.showQuality = true
        state.showOutput = true
        state.showMore = true
        state.showSongInfo = true
        state.showLyricsMatch = true

        state.onLocalPlaybackStarted()
        assertFalse(state.showQuality)
        assertFalse(state.showLyricsMatch)
        assertTrue(state.showQueue)
        assertTrue(state.showOutput)

        state.collapseAll()
        assertFalse(state.showQueue)
        assertFalse(state.showBookmarks)
        assertFalse(state.showPlayMode)
        assertFalse(state.showOutput)
        assertFalse(state.showMore)
        assertFalse(state.showSongInfo)
    }

    @Test
    fun qualityAndOutputMenuUiCoverLoadingSuccessEmptyAndFailureStates() {
        val state = PlayerMenusState()
        assertNull(state.qualityMenuUi(localPlaying = false))
        assertNull(state.outputMenuUi(PlaybackOutputs()))

        state.showQuality = true
        assertNull(state.qualityMenuUi(localPlaying = true))

        state.beginQualityLoad()
        val loading = state.qualityMenuUi(localPlaying = false)
        assertNotNull(loading)
        assertTrue(loading!!.loading)
        assertEquals("正在获取可用音质…", loading.message)

        state.completeQualityLoad(
            Result.success(
                QualityOptions(
                    current = "lossless",
                    options = listOf(
                        QualityOption("standard", "标准"),
                        QualityOption("lossless", "无损"),
                    ),
                ),
            ),
        )
        val ready = state.qualityMenuUi(localPlaying = false)!!
        assertFalse(ready.loading)
        assertNull(ready.message)
        assertEquals(2, ready.choices.size)
        assertTrue(ready.choices[1].selected)

        state.completeQualityLoad(Result.failure(IllegalStateException("fail")))
        assertEquals("获取音质失败，请稍后重试", state.qualityMenuUi(localPlaying = false)?.message)

        state.showOutput = true
        assertEquals("暂无可确认的输出设备", state.outputMenuUi(PlaybackOutputs())?.message)
        val withSpeaker = state.outputMenuUi(
            PlaybackOutputs(listOf(OutputDevice("spk", OutputType.SPEAKER, null, selected = true))),
        )!!
        assertNull(withSpeaker.message)
        assertEquals("手机扬声器", withSpeaker.choices.single().label)
    }
}
