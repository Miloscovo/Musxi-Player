package tech.musxi.playback

/** A single service-start restore may install only while its original timeline is still empty. */
internal class StartupQueueRestore {
    enum class Outcome { SUPERSEDED, FAILED, EMPTY }

    var pending = false
        private set

    fun begin(enabled: Boolean) { pending = enabled }

    fun complete(result: Result<LocalAudioPlaybackQueue?>, timelineUnchanged: Boolean,
        installPaused: (LocalAudioPlaybackQueue) -> Boolean): Outcome? {
        if (!pending) return Outcome.SUPERSEDED
        pending = false
        if (!timelineUnchanged) return Outcome.SUPERSEDED
        if (result.isFailure) return Outcome.FAILED
        val queue = result.getOrNull() ?: return Outcome.EMPTY
        return if (installPaused(queue)) null else Outcome.SUPERSEDED
    }
}
