package tech.musxi.core.settings

import tech.musxi.core.playback.PreferredAudioQuality

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

enum class LyricsFontSize {
    SMALL,
    MEDIUM,
    LARGE,
}

enum class LyricsColorMode {
    COVER,
    FIXED,
}

enum class LyricsTranslationPreference {
    AUTO,
    SHOW,
    HIDE,
}

enum class LyricsAlignment { CENTER, START }

enum class LockScreenLyricsMode { OFF, CARD, PAGE }

enum class LockScreenLyricsLayout { IMMERSIVE_MULTILINE, TOP_HEADER_STAGE }

/**
 * Non-credential preferences shared by the app. Values represent user intent only;
 * account identities and platform credentials do not belong in this model.
 */
data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val autoSwitchSource: Boolean = true,
    val relaxSourceDuration: Boolean = false,
    val transparencyEnabled: Boolean = true,
    val defaultQuality: PreferredAudioQuality = PreferredAudioQuality.STANDARD,
    val lyricsFontSize: LyricsFontSize = LyricsFontSize.MEDIUM,
    val lyricsColorMode: LyricsColorMode = LyricsColorMode.COVER,
    val lyricsTranslationPreference: LyricsTranslationPreference = LyricsTranslationPreference.AUTO,
    /**
     * Stored accent name, kept as text so core stays independent of the UI palette.
     * Unknown names are preserved; the UI is responsible for falling back to the default.
     */
    val accent: String = DEFAULT_ACCENT,
    /** Opt-in platform title lyrics; the original song title remains in the card's subtitle. */
    val mediaCardLyrics: Boolean = false,
    /**
     * Local artwork policy, stored by name like [accent]. Only [LOCAL_ARTWORK_MODE_AUTO] and
     * [LOCAL_ARTWORK_MODE_OFF] are valid; OFF hides artwork without deleting existing files.
     */
    val localArtworkMode: String = LOCAL_ARTWORK_MODE_AUTO,
    /** Master switch; the recommendation backend fences requests and erases its list caches. */
    val recommendationsEnabled: Boolean = true,
    /** Null retains source compatibility with old constructors and copy(mediaCardLyrics = ...). */
    val lockScreenLyricsMode: LockScreenLyricsMode? = null,
    /** Null means no explicit choice yet; legacy queue restoration may still supply its modes. */
    val playbackMode: tech.musxi.core.playback.PlaybackModePreference? = null,
    val lyricsMainFontWeight: Int = 500,
    val lyricsTranslationFontWeight: Int = 400,
    val lyricsAlignment: LyricsAlignment = LyricsAlignment.CENTER,
    val lyricsInactiveBlur: Boolean = false,
    val lockScreenLyricsLayout: LockScreenLyricsLayout = LockScreenLyricsLayout.IMMERSIVE_MULTILINE,
    /** Opt-in external lyrics bridge, independent of the lock screen presentation mode. */
    val statusBarLyricsEnabled: Boolean = false,
) {
    init {
        require(isValidLyricsFontWeight(lyricsMainFontWeight)) {
            "Invalid main lyrics font weight: $lyricsMainFontWeight"
        }
        require(isValidLyricsFontWeight(lyricsTranslationFontWeight)) {
            "Invalid translation lyrics font weight: $lyricsTranslationFontWeight"
        }
    }

    /** One authoritative effective mode. PAGE never enables the card-title publisher. */
    val effectiveLockScreenLyricsMode: LockScreenLyricsMode
        get() = lockScreenLyricsMode ?: if (mediaCardLyrics) LockScreenLyricsMode.CARD else LockScreenLyricsMode.OFF

    /** OFF/CARD keep the legacy data-class shape; PAGE has an explicit new value. */
    internal fun canonicalLockScreenLyrics(): AppSettings = when (effectiveLockScreenLyricsMode) {
        LockScreenLyricsMode.PAGE -> copy(mediaCardLyrics = false, lockScreenLyricsMode = LockScreenLyricsMode.PAGE)
        LockScreenLyricsMode.CARD -> copy(mediaCardLyrics = true, lockScreenLyricsMode = null)
        LockScreenLyricsMode.OFF -> copy(mediaCardLyrics = false, lockScreenLyricsMode = null)
    }

    companion object {
        const val DEFAULT_ACCENT = "MIST"
        const val LOCAL_ARTWORK_MODE_AUTO = "AUTO"
        const val LOCAL_ARTWORK_MODE_OFF = "OFF"
        const val MIN_LYRICS_FONT_WEIGHT = 100
        const val MAX_LYRICS_FONT_WEIGHT = 900
        const val LYRICS_FONT_WEIGHT_STEP = 100

        /** The complete set of accepted local artwork modes. */
        val LOCAL_ARTWORK_MODES: Set<String> =
            setOf(LOCAL_ARTWORK_MODE_AUTO, LOCAL_ARTWORK_MODE_OFF)

        internal fun isValidLyricsFontWeight(value: Int): Boolean =
            value in MIN_LYRICS_FONT_WEIGHT..MAX_LYRICS_FONT_WEIGHT && value % LYRICS_FONT_WEIGHT_STEP == 0
    }
}
