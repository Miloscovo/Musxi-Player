package tech.musxi.playback

import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.PlaybackParameters
import java.lang.reflect.Proxy
import java.time.Duration
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tech.musxi.core.lyrics.LyricLine
import tech.musxi.core.lyrics.LyricWord

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@OptIn(ExperimentalCoroutinesApi::class)
class StatusBarLyricsPublisherTest {
    private class Sink : StatusBarLyricsChannel {
        val events = mutableListOf<String>()
        override var connection = StatusBarLyricsConnection.CONNECTED
        override var connectionGeneration = 0L
        var fail = false
        override fun send(frame: StatusBarLyricFrame): Boolean {
            events += frame.line.text
            if (fail) throw SecurityException("Receiver blocked")
            return true
        }
        override fun clear() { events += "clear" }
        override fun close() { events += "close" }
    }

    @Test fun serviceClockUsesSpeedAndClearsOnPauseSourceChangeAndDestruction() = runTest {
        var playing = true
        var source = "source-a"
        var ticket = "ticket-a"
        var position = 0L
        var titleWrites = 0
        val item = MediaItem.Builder().setMediaId("queue-a").build()
        val player = Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, method, _ ->
            when (method.name) {
                "addListener", "removeListener" -> null
                "isPlaying" -> playing
                "getPlayerError" -> null
                "getCurrentMediaItem" -> item
                "getCurrentPosition" -> position
                "getPlaybackParameters" -> PlaybackParameters(2f)
                else -> { titleWrites++; error("Unexpected player call: ${method.name}") }
            }
        } as Player
        val main = Handler(Looper.getMainLooper())
        val sink = Sink()
        val delivery = StatusBarLyricsDelivery(true, { sink }, {}, backgroundScope)
        val publisher = StatusBarLyricsPublisher(player, main, { source }, { ticket }, delivery)
        val document = MediaCardLyricsState(true, "queue-a", "source-a", listOf(
            LyricLine(0, "one"), LyricLine(1000, "two"),
        ))
        publisher.update(StatusBarLyricsInput(document))
        runCurrent()
        assertEquals(listOf("one"), sink.events)
        position = 1000L
        shadowOf(main.looper).idleFor(Duration.ofMillis(499))
        runCurrent()
        assertEquals(listOf("one"), sink.events)
        shadowOf(main.looper).idleFor(Duration.ofMillis(1))
        runCurrent()
        assertEquals(listOf("one", "two"), sink.events)

        playing = false
        publisher.refresh()
        runCurrent()
        assertEquals("clear", sink.events.last())
        playing = true
        publisher.refresh()
        runCurrent()
        assertEquals("two", sink.events.last())

        source = "source-b"
        ticket = "ticket-b"
        publisher.refresh()
        runCurrent()
        assertEquals("clear", sink.events.last())
        publisher.update(StatusBarLyricsInput(document.copy(sourceId = source)))
        runCurrent()
        assertEquals("two", sink.events.last())
        publisher.close()
        runCurrent()
        assertEquals(listOf("clear", "close"), sink.events.takeLast(2))
        assertEquals(0, titleWrites)
    }

    @Test fun noReceiverAndFailedDeliveryAreSilentAndDoNotQueueStaleFrames() = runTest {
        val sink = Sink().apply { connection = StatusBarLyricsConnection.CONNECTING }
        val states = mutableListOf<StatusBarLyricsConnection>()
        lateinit var wake: () -> Unit
        val delivery = StatusBarLyricsDelivery(true, { wake = it; sink }, { states += it }, backgroundScope)
        val frame = StatusBarLyricFrame(1, LyricLine(0, "old"), null, 0, 0, 0, 1f)
        delivery.update(true, frame)
        runCurrent()
        assertEquals(StatusBarLyricsConnection.CONNECTING, states.last())
        assertTrue(sink.events.isEmpty())

        sink.connection = StatusBarLyricsConnection.CONNECTED
        wake()
        val current = frame.copy(slot = 2, line = LyricLine(0, "current"))
        delivery.update(true, current)
        runCurrent()
        assertEquals(listOf("current"), sink.events)
        sink.connectionGeneration++
        wake()
        runCurrent()
        assertEquals(listOf("current", "current"), sink.events)

        sink.fail = true
        delivery.update(true, frame.copy(slot = 2))
        runCurrent()
        assertEquals(StatusBarLyricsConnection.UNAVAILABLE, states.last())
        assertEquals(listOf("old", "clear", "close"), sink.events.takeLast(3))
        delivery.update(false, null)
        runCurrent()
        assertEquals(StatusBarLyricsConnection.IDLE, states.last())
        delivery.close()
    }

    @Test fun lyriConPayloadContainsBoundedCurrentLineAndAbsoluteWordTimes() {
        val line = LyricLine(100, "你好", "Hello", listOf(LyricWord(0, 1, 100, 200), LyricWord(1, 2, 200, 310)))
        val song = StatusBarLyricFrame(12, line, 500, 50, 190, 0, 2f).toLyriconSong()
        assertNull(song.name)
        assertNull(song.artist)
        val row = song.lyrics!!.single()
        assertEquals(150L, row.begin)
        assertEquals(550L, row.end)
        assertEquals("Hello", row.translation)
        assertEquals(listOf(150L, 250L), row.words!!.map { it.begin })
    }
}
