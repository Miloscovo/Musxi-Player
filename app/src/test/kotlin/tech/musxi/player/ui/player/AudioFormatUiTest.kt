package tech.musxi.player.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.musxi.core.localaudio.LocalAudioFormatInfo
import tech.musxi.playback.AudioFormatFacts
import tech.musxi.playback.AudioOutputMode
import tech.musxi.playback.AudioTrackFacts
import tech.musxi.playback.PlaybackAudioInfo

/** The "音频格式" rows follow the contract in docs/backend-audio-format-info-20261114.md. */
class AudioFormatUiTest {
    private val observed = PlaybackAudioInfo(
        mediaId = "qq:1",
        source = AudioFormatFacts(codec = "FLAC", sampleRateHz = 44_100, bitsPerSample = 16, channelCount = 2, bitrate = 912_000),
        decoderName = "c2.android.flac.decoder",
        appOutput = AudioTrackFacts(AudioFormatFacts(codec = "PCM", sampleRateHz = 48_000, bitsPerSample = 32, channelCount = 2), AudioOutputMode.PCM),
    )

    private fun rows(local: LocalAudioFormatInfo? = null, playback: PlaybackAudioInfo? = observed, id: String? = "qq:1", live: Boolean = true) =
        audioFormatRows(local, playback, id, live).rows.toMap()

    @Test fun anObservedSongShowsSourceDecoderAndAppOutput() {
        val r = rows()
        assertEquals("FLAC · 44.1 kHz · 16 bit · 立体声 · 912 kbps", r["来源格式"])
        assertEquals("c2.android.flac.decoder", r["解码器"])
        assertEquals("PCM · 48 kHz · 32 bit · 立体声", r["应用输出"])
    }

    @Test fun anObservationForAnotherSongIsNotShown() {
        assertTrue(rows(id = "qq:2").isEmpty())
        assertTrue(rows(id = null).isEmpty())
    }

    @Test fun stoppedDropsTheOutputButKeepsTheSource() {
        val r = rows(live = false)
        assertEquals(null, r["应用输出"])
        assertTrue(r.containsKey("来源格式"))
    }

    @Test fun unknownValuesAreLeftOutNeverZero() {
        val sparse = observed.copy(source = AudioFormatFacts(codec = "AAC"), decoderName = null, appOutput = null)
        val r = rows(playback = sparse)
        assertEquals(mapOf("来源格式" to "AAC"), r)
        val nothing = observed.copy(source = AudioFormatFacts(), decoderName = null, appOutput = null)
        assertTrue(rows(playback = nothing).isEmpty())
    }

    @Test fun aLocalHeaderWinsOverThePlayersView() {
        val header = LocalAudioFormatInfo("a1", codec = "pcm_s24le", sampleRateHz = 96_000, bitsPerSample = 24, channelCount = 2)
        assertEquals("WAV · 96 kHz · 24 bit · 立体声", rows(local = header)["来源格式"])
    }

    @Test fun dsdNamesItsRateAndHidesTheOneBit() {
        val header = LocalAudioFormatInfo("a1", codec = "dsd", sampleRateHz = 2_822_400, bitsPerSample = 1, channelCount = 2)
        assertEquals("DSD · 2.8 MHz（DSD64） · 立体声", rows(local = header, playback = null, id = null)["来源格式"])
    }

    @Test fun offloadIsNamed() {
        val off = observed.copy(appOutput = AudioTrackFacts(AudioFormatFacts(sampleRateHz = 44_100), AudioOutputMode.OFFLOAD))
        assertEquals("硬件解码 · 44.1 kHz", rows(playback = off)["应用输出"])
    }

    @Test fun ratesAndChannelsReadAsListenersSayThem() {
        assertEquals("44.1 kHz", sampleRateText(44_100))
        assertEquals("192 kHz", sampleRateText(192_000))
        assertEquals("5.6 MHz（DSD128）", sampleRateText(5_644_800))
        assertEquals("单声道", channelText(1))
        assertEquals("6 声道", channelText(6))
    }
}
