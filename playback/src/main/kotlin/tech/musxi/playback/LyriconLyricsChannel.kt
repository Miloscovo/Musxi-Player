package tech.musxi.playback

import android.content.Context
import android.media.session.PlaybackState
import io.github.proify.lyricon.lyric.model.LyricWord as BridgeWord
import io.github.proify.lyricon.lyric.model.RichLyricLine
import io.github.proify.lyricon.lyric.model.Song
import io.github.proify.lyricon.provider.ConnectionListener
import io.github.proify.lyricon.provider.ConnectionStatus
import io.github.proify.lyricon.provider.LyriconFactory
import io.github.proify.lyricon.provider.LyriconProvider
import java.util.concurrent.atomic.AtomicLong
import tech.musxi.core.lyrics.LyricsWordTimeline
import tech.musxi.core.lyrics.MediaCardLyricsTimeline

/** The provider sends only the current line and clock, never the track title, artist or source keys. */
internal class LyriconLyricsChannel(context: Context, wake: () -> Unit) : StatusBarLyricsChannel {
    private val generation = AtomicLong()
    override val connectionGeneration: Long get() = generation.get()

    private val listener = object : ConnectionListener {
        override fun onConnected(provider: LyriconProvider) { generation.incrementAndGet(); wake() }
        override fun onReconnected(provider: LyriconProvider) { generation.incrementAndGet(); wake() }
        override fun onDisconnected(provider: LyriconProvider) = wake()
        override fun onConnectTimeout(provider: LyriconProvider) = wake()
    }
    private val provider = LyriconFactory.createProvider(context).also {
        try {
            // Reconnect must use the service's latest validated frame, not the SDK's old cache.
            it.autoSync = false
            it.service.addConnectionListener(listener)
            check(it.register())
        } catch (error: Exception) {
            runCatching { it.destroy() }
            throw error
        }
    }

    override val connection: StatusBarLyricsConnection
        get() = when (provider.service.connectionStatus) {
            ConnectionStatus.CONNECTING -> StatusBarLyricsConnection.CONNECTING
            ConnectionStatus.CONNECTED -> if (provider.player.isActive) StatusBarLyricsConnection.CONNECTED
                else StatusBarLyricsConnection.NOT_CONNECTED
            else -> StatusBarLyricsConnection.NOT_CONNECTED
        }

    override fun send(frame: StatusBarLyricFrame): Boolean {
        val player = provider.player
        val song = frame.toLyriconSong()
        return player.setDisplayTranslation(song.lyrics?.singleOrNull()?.translation != null) &&
            player.setSong(song) && player.setPlaybackState(PlaybackState.Builder()
            .setState(PlaybackState.STATE_PLAYING, frame.positionMs, frame.speed, frame.elapsedRealtimeMs).build())
    }

    override fun clear() {
        val player = provider.player
        try { player.setSong(null) } finally { player.setPlaybackState(false) }
    }

    override fun close() {
        try { provider.service.removeConnectionListener(listener) } finally { provider.destroy() }
    }
}

internal fun StatusBarLyricFrame.toLyriconSong(): Song {
    val original = line.text
    val display = MediaCardLyricsTimeline.displayText(original)
    val start = (line.timeMs + offsetMs).coerceAtLeast(0)
    val words = line.words.takeIf {
        original == display && it.isNotEmpty() && it.size <= 512 && LyricsWordTimeline.valid(original, it)
    }?.mapNotNull { word ->
        val end = word.endTimeMs + offsetMs
        if (end <= start) null else BridgeWord(
            begin = (word.startTimeMs + offsetMs).coerceAtLeast(start),
            end = end,
            text = original.substring(word.textStart, word.textEnd),
        )
    }?.takeIf { it.isNotEmpty() }
    val end = maxOf(start + 1, nextTimeMs?.plus(offsetMs) ?: (start + 5_000), words?.maxOf { it.end } ?: 0)
    return Song(id = slot.toString(), duration = end, lyrics = listOf(RichLyricLine(
        begin = start,
        end = end,
        text = display,
        words = words,
        translation = line.translation?.let(MediaCardLyricsTimeline::displayText)?.takeIf(String::isNotEmpty),
    )))
}
