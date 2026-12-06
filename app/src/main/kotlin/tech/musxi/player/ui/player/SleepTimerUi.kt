package tech.musxi.player.ui.player

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import tech.musxi.core.playback.SleepTimerMode
import tech.musxi.core.playback.SleepTimerPhase
import tech.musxi.core.playback.SleepTimerState
import tech.musxi.player.sleepStartedNotice
import tech.musxi.player.sleepStatusText

/**
 * UI state and wording adapter for the sleep-timer subpage in [MoreMenu].
 *
 * The running timer lives in the playback service; only the standing "到点后播完当前…" preference
 * and the menu-open countdown clock live here.
 */
@Stable
internal class SleepTimerUi(
    readFinishTrack: () -> Boolean,
    private val writeFinishTrack: (Boolean) -> Unit,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    var nowElapsedMs by mutableLongStateOf(clock())
        private set
    var finishTrack by mutableStateOf(readFinishTrack())
        private set

    fun refreshClock() {
        nowElapsedMs = clock()
    }

    fun updateFinishTrack(value: Boolean) {
        finishTrack = value
        writeFinishTrack(value)
    }

    fun trackNoun(localPlaying: Boolean): String = if (localPlaying) "音频" else "歌曲"

    fun statusText(timer: SleepTimerState, localPlaying: Boolean): String? =
        sleepStatusText(timer, nowElapsedMs, trackNoun(localPlaying))

    fun moreMenuUi(
        visible: Boolean,
        artist: String,
        album: String,
        timer: SleepTimerState,
        localPlaying: Boolean,
    ): MoreMenuUi? {
        if (!visible) return null
        val noun = trackNoun(localPlaying)
        return MoreMenuUi(
            artist = artist,
            album = album,
            sleepStatus = sleepStatusText(timer, nowElapsedMs, noun),
            sleepEndOfTrack = timer.mode == SleepTimerMode.END_OF_TRACK && timer.active,
            sleepFinishTrack = finishTrack,
            trackNoun = noun,
            local = localPlaying,
        )
    }

    fun startNotice(minutes: Int, finish: Boolean, localPlaying: Boolean, success: Boolean): String =
        if (success) sleepStartedNotice(minutes, finish, trackNoun(localPlaying)) else "定时停止设置失败，请重试"

    fun stopAfterCurrentNotice(localPlaying: Boolean, success: Boolean): String {
        val noun = trackNoun(localPlaying)
        return if (success) sleepStartedNotice(null, finishTrack = true, noun = noun)
        else "当前没有可以播完的$noun，请开始播放后再试"
    }

    fun cancelNotice(success: Boolean): String =
        if (success) "已关闭定时停止" else "关闭定时停止失败，请重试"
}

@Composable
internal fun rememberSleepTimerUi(context: Context): SleepTimerUi {
    val sleepPrefs = remember(context) {
        context.getSharedPreferences("sleep-timer-ui-v1", Context.MODE_PRIVATE)
    }
    return remember(sleepPrefs) {
        SleepTimerUi(
            readFinishTrack = { sleepPrefs.getBoolean("finish-track", false) },
            writeFinishTrack = { value -> sleepPrefs.edit().putBoolean("finish-track", value).apply() },
        )
    }
}

/** Updates the countdown clock once a second, and only while the overflow menu is open. */
@Composable
internal fun SleepTimerClockEffect(
    visible: Boolean,
    timer: SleepTimerState,
    ui: SleepTimerUi,
) {
    val deadline = timer.deadlineElapsedMs
    LaunchedEffect(visible, deadline, timer.phase) {
        while (visible && timer.phase == SleepTimerPhase.COUNTING) {
            ui.refreshClock()
            delay(1_000)
        }
    }
}
