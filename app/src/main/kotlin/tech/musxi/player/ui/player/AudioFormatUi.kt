package tech.musxi.player.ui.player

import java.util.Locale
import tech.musxi.core.localaudio.LocalAudioFormatInfo
import tech.musxi.playback.AudioFormatFacts
import tech.musxi.playback.AudioOutputMode
import tech.musxi.playback.PlaybackAudioInfo

/**
 * The "音频格式" rows of the song / audio info sheet (backend contract:
 * docs/backend-audio-format-info-20261114.md).
 *
 * Two boundaries, never mixed: what the source declares (a local file's header, or the track the
 * player picked), and what this app hands to Android (the AudioTrack it created). Neither is what
 * reaches the ear: Android may resample, and Bluetooth or a USB DAC converts again. So the output
 * row says "应用输出", not "输出", and nothing here claims a physical format.
 *
 * Unknown stays unknown: a null sample rate or bit depth is left out of the line rather than shown
 * as 0 kHz or filled with a usual value, and a value with nothing known is not a row at all.
 */
internal data class AudioFormatRows(val rows: List<Pair<String, String>>) {
    val isEmpty: Boolean get() = rows.isEmpty()
}

/**
 * [local] is the header of the local file playing, when there is one. [playback] is the service's
 * observation; it is used only when its media id is the one playing ([currentMediaId]), so a value
 * left over from the previous song never describes this one. [outputLive] false (stopped, ended,
 * disconnected; a pause still counts as live) drops the output row: an AudioTrack configured
 * earlier is not "being output" now.
 */
internal fun audioFormatRows(
    local: LocalAudioFormatInfo?,
    playback: PlaybackAudioInfo?,
    currentMediaId: String?,
    outputLive: Boolean,
): AudioFormatRows {
    val observed = playback?.takeIf { currentMediaId != null && it.mediaId == currentMediaId }
    val source = local?.let { localFormatLine(it) } ?: observed?.source?.let { formatLine(it, includeBitrate = true) }
    val output = observed?.appOutput?.takeIf { outputLive }?.let { out ->
        val line = formatLine(out.format, includeBitrate = false)
        val mode = outputModeText(out.mode)
        listOfNotNull(mode, line).joinToString(" · ").ifBlank { null }
    }
    return AudioFormatRows(
        listOfNotNull(
            source?.let { "来源格式" to it },
            observed?.decoderName?.let { "解码器" to it },
            output?.let { "应用输出" to it },
        ),
    )
}

private fun localFormatLine(info: LocalAudioFormatInfo): String? = joinParts(
    localCodecName(info.codec),
    info.sampleRateHz?.let(::sampleRateText),
    // A DSD file reports one bit; "1 bit" next to "2.8 MHz" is right but reads as an error to most
    // listeners, so the multiplier (DSD64) carries that fact instead.
    info.bitsPerSample?.takeIf { info.codec != "dsd" }?.let { "$it bit" },
    info.channelCount?.let(::channelText),
)

private fun formatLine(facts: AudioFormatFacts, includeBitrate: Boolean): String? = joinParts(
    facts.codec,
    facts.sampleRateHz?.let(::sampleRateText),
    facts.bitsPerSample?.let { "$it bit" },
    facts.channelCount?.let(::channelText),
    facts.bitrate?.takeIf { includeBitrate }?.let(::bitrateText),
)

private fun joinParts(vararg parts: String?): String? =
    parts.filterNotNull().filter { it.isNotBlank() }.joinToString(" · ").ifBlank { null }

/** The inspector's codec ids ("pcm_s24le", "dsd") as a listener reads them. */
internal fun localCodecName(codec: String?): String? = when {
    codec == null -> null
    codec == "flac" -> "FLAC"
    codec == "dsd" -> "DSD"
    codec.startsWith("pcm_f") -> "WAV（浮点）"
    codec.startsWith("pcm_") -> "WAV"
    else -> codec.uppercase(Locale.ROOT)
}

/** "44.1 kHz", "96 kHz"; DSD rates in MHz with the usual name: "2.8 MHz (DSD64)". */
internal fun sampleRateText(hz: Int): String {
    if (hz >= 2_822_400 && hz % 44_100 == 0) {
        val multiple = hz / 44_100
        val mhz = String.format(Locale.ROOT, "%.1f", hz / 1_000_000.0)
        return "$mhz MHz（DSD$multiple）"
    }
    val khz = hz / 1000.0
    val text = if (hz % 1000 == 0) khz.toInt().toString() else String.format(Locale.ROOT, "%.1f", khz)
    return "$text kHz"
}

internal fun channelText(count: Int): String = when (count) {
    1 -> "单声道"
    2 -> "立体声"
    else -> "$count 声道"
}

private fun bitrateText(bitsPerSecond: Int): String = "${(bitsPerSecond + 500) / 1000} kbps"

private fun outputModeText(mode: AudioOutputMode): String? = when (mode) {
    // The common case says nothing extra; the line is already PCM with its rate and depth.
    AudioOutputMode.PCM -> null
    AudioOutputMode.OFFLOAD -> "硬件解码"
    AudioOutputMode.ENCODED -> "直通"
    AudioOutputMode.TUNNELING -> "隧道"
}

/** Under the rows: what the numbers are not. Shown whenever there is at least one row. */
internal const val AudioFormatNote = "来源格式取自文件或平台音轨；应用输出是 Musxi 交给系统的格式，系统、蓝牙或外接解码器可能再转换。"
