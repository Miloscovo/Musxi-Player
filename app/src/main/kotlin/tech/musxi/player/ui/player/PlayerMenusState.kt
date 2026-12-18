package tech.musxi.player.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import tech.musxi.core.playback.QualityOptions
import tech.musxi.playback.PlaybackOutputs
import tech.musxi.playback.displayName

/**
 * Visibility and ephemeral loading state for sheets and anchored menus hosted over the player.
 *
 * [showQueue] and [showBookmarks] survive configuration changes through [rememberPlayerMenusState];
 * transient anchored menus and quality fetches reset when recreated.
 */
@Stable
internal class PlayerMenusState(
    initialShowQueue: Boolean = false,
    initialShowBookmarks: Boolean = false,
) {
    var showQueue by mutableStateOf(initialShowQueue)
    var showBookmarks by mutableStateOf(initialShowBookmarks)
    var showPlayMode by mutableStateOf(false)
    var showQuality by mutableStateOf(false)
    var showOutput by mutableStateOf(false)
    var showMore by mutableStateOf(false)
    var showSongInfo by mutableStateOf(false)
    var showLyricsMatch by mutableStateOf(false)
    var showLyricsShare by mutableStateOf(false)
    var shareInitialLineIndex by mutableStateOf<Int?>(null)
    var lyricsShareInput by mutableStateOf<LyricsShareSheetInput?>(null)
        private set

    fun openLyricsShare(initialLineIndex: Int? = null) {
        shareInitialLineIndex = initialLineIndex
        showLyricsShare = true
    }

    fun openLyricsShare(input: LyricsShareSheetInput) {
        lyricsShareInput = input
        openLyricsShare(input.initialSelectedIndex)
    }

    fun dismissLyricsShare() {
        showLyricsShare = false
        lyricsShareInput = null
        shareInitialLineIndex = null
    }

    var qualityLoading by mutableStateOf(false)
    var qualityOptions by mutableStateOf<QualityOptions?>(null)
    var qualityError by mutableStateOf(false)

    fun collapseAll() {
        showQueue = false
        showBookmarks = false
        showSongInfo = false
        showLyricsMatch = false
        dismissLyricsShare()
        showPlayMode = false
        showQuality = false
        showOutput = false
        showMore = false
    }

    fun onLocalPlaybackStarted() {
        showQuality = false
        showLyricsMatch = false
        dismissLyricsShare()
    }

    fun beginQualityLoad() {
        qualityLoading = true
        qualityError = false
        qualityOptions = null
    }

    fun completeQualityLoad(result: Result<QualityOptions>) {
        qualityLoading = false
        qualityOptions = result.getOrNull()
        qualityError = result.isFailure
    }

    fun qualityMenuUi(localPlaying: Boolean, subtitle: String? = null): QualityMenuUi? {
        if (!showQuality || localPlaying) return null
        val options = qualityOptions
        return QualityMenuUi(
            choices = options?.options.orEmpty().map {
                MenuChoice(it.id, it.name, it.id == options?.current)
            },
            message = when {
                qualityLoading -> "正在获取可用音质…"
                qualityError -> "获取音质失败，请稍后重试"
                options?.options.isNullOrEmpty() -> "暂无可确认的可用音质"
                else -> null
            },
            loading = qualityLoading,
            subtitle = subtitle,
        )
    }

    fun outputMenuUi(outputs: PlaybackOutputs): OutputMenuUi? {
        if (!showOutput) return null
        return OutputMenuUi(
            choices = outputs.devices.map {
                MenuChoice(it.id, it.displayName(), it.selected, it.type.menuIcon())
            },
            message = if (outputs.devices.isEmpty()) "暂无可确认的输出设备" else null,
        )
    }

    /** Dismisses the outermost open sheet over the player; returns false if none is open. */
    fun dismissTopSheet(): Boolean = when {
        showQueue -> {
            showQueue = false
            true
        }
        showBookmarks -> {
            showBookmarks = false
            true
        }
        showSongInfo -> {
            showSongInfo = false
            true
        }
        showLyricsShare -> {
            dismissLyricsShare()
            true
        }
        showLyricsMatch -> {
            showLyricsMatch = false
            true
        }
        else -> false
    }

    companion object {
        val Saver = listSaver<PlayerMenusState, Boolean>(
            save = { listOf(it.showQueue, it.showBookmarks) },
            restore = { PlayerMenusState(initialShowQueue = it[0], initialShowBookmarks = it[1]) },
        )
    }
}

@Composable
internal fun rememberPlayerMenusState(): PlayerMenusState =
    rememberSaveable(saver = PlayerMenusState.Saver) { PlayerMenusState() }
