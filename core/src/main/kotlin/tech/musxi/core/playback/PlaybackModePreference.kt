package tech.musxi.core.playback

/** User intent, independent of queue snapshots. Keep OFF for standard MediaSession clients. */
data class PlaybackModePreference(val repeatMode: String = "ALL", val shuffleEnabled: Boolean = false) {
    init { require(repeatMode in setOf("OFF", "ONE", "ALL")) }
}
