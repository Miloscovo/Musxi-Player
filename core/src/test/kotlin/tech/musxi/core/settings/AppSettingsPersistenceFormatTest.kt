package tech.musxi.core.settings

import org.junit.Assert.assertEquals
import org.junit.Test
import tech.musxi.core.playback.PreferredAudioQuality

class AppSettingsPersistenceFormatTest {
    @Test fun statusBarLyricsRoundTripsIndependentlyAndFallsBackOff() {
        val format = AppSettingsPersistenceFormat
        val key = format.STATUS_BAR_LYRICS_ENABLED
        for (mode in LockScreenLyricsMode.entries) {
            val settings = AppSettings(lockScreenLyricsMode = mode, statusBarLyricsEnabled = true)
            val saved = format.encode(settings)
            assertEquals(true, format.decode(saved).statusBarLyricsEnabled)
            assertEquals(mode, format.decode(saved).effectiveLockScreenLyricsMode)
            assertEquals(false, format.decode(saved - key).statusBarLyricsEnabled)
            val damaged = format.decode(saved + (key to "broken"))
            assertEquals(false, damaged.statusBarLyricsEnabled)
            assertEquals(mode, damaged.effectiveLockScreenLyricsMode)
        }
    }

    @Test
    fun defaultsMatchProductPolicy() {
        val settings = AppSettingsPersistenceFormat.decode(emptyMap())

        assertEquals(AppSettings(), settings)
        assertEquals(ThemeMode.SYSTEM, settings.themeMode)
        assertEquals(true, settings.autoSwitchSource)
        assertEquals(false, settings.relaxSourceDuration)
        assertEquals(true, settings.transparencyEnabled)
        assertEquals(PreferredAudioQuality.STANDARD, settings.defaultQuality)
        assertEquals(LyricsFontSize.MEDIUM, settings.lyricsFontSize)
        assertEquals(LyricsColorMode.COVER, settings.lyricsColorMode)
        assertEquals(LyricsTranslationPreference.AUTO, settings.lyricsTranslationPreference)
        assertEquals(500, settings.lyricsMainFontWeight)
        assertEquals(400, settings.lyricsTranslationFontWeight)
        assertEquals(LyricsAlignment.CENTER, settings.lyricsAlignment)
        assertEquals(false, settings.lyricsInactiveBlur)
        assertEquals(LockScreenLyricsLayout.IMMERSIVE_MULTILINE, settings.lockScreenLyricsLayout)
        assertEquals("MIST", settings.accent)
    }

    @Test
    fun completeSnapshotRoundTrips() {
        val expected = AppSettings(
            themeMode = ThemeMode.DARK,
            autoSwitchSource = false,
            relaxSourceDuration = true,
            transparencyEnabled = false,
            defaultQuality = PreferredAudioQuality.LOSSLESS,
            lyricsFontSize = LyricsFontSize.LARGE,
            lyricsColorMode = LyricsColorMode.FIXED,
            lyricsTranslationPreference = LyricsTranslationPreference.HIDE,
            lyricsMainFontWeight = 100,
            lyricsTranslationFontWeight = 900,
            lyricsAlignment = LyricsAlignment.START,
            lyricsInactiveBlur = true,
            lockScreenLyricsLayout = LockScreenLyricsLayout.TOP_HEADER_STAGE,
            accent = "TEAL",
        )

        val encoded = AppSettingsPersistenceFormat.encode(expected)

        assertEquals(expected, AppSettingsPersistenceFormat.decode(encoded))
        assertEquals(AppSettingsPersistenceFormat.keys, encoded.keys)
    }

    @Test
    fun legacyLyricsSnapshotKeepsExistingPreferencesAndGetsAppearanceDefaults() {
        val legacy = mapOf(
            "settings.lyrics-font-size" to "LARGE",
            "settings.lyrics-color-mode" to "FIXED",
            "settings.lyrics-translation-preference" to "SHOW",
            "settings.media-card-lyrics" to "true",
        )

        assertEquals(
            AppSettings(
                lyricsFontSize = LyricsFontSize.LARGE,
                lyricsColorMode = LyricsColorMode.FIXED,
                lyricsTranslationPreference = LyricsTranslationPreference.SHOW,
                mediaCardLyrics = true,
            ),
            AppSettingsPersistenceFormat.decode(legacy),
        )
    }

    @Test
    fun malformedLyricsAppearanceFieldsFallBackWithoutDroppingOtherPreferences() {
        for (weight in listOf("", "heavy", "0", "450", "1000", "2147483648")) {
            val decoded = AppSettingsPersistenceFormat.decode(
                mapOf(
                    AppSettingsPersistenceFormat.LYRICS_MAIN_FONT_WEIGHT to weight,
                    AppSettingsPersistenceFormat.LYRICS_TRANSLATION_FONT_WEIGHT to weight,
                    AppSettingsPersistenceFormat.LYRICS_ALIGNMENT to "JUSTIFY",
                    AppSettingsPersistenceFormat.LYRICS_INACTIVE_BLUR to "auto",
                    AppSettingsPersistenceFormat.LOCK_SCREEN_LYRICS_LAYOUT to "unknown",
                    AppSettingsPersistenceFormat.LOCK_SCREEN_LYRICS_MODE to "PAGE",
                ),
            )

            assertEquals(AppSettings(lockScreenLyricsMode = LockScreenLyricsMode.PAGE), decoded)
        }
    }

    @Test
    fun missingAccentKeyFallsBackToDefault() {
        val legacy = AppSettingsPersistenceFormat.encode(AppSettings()) -
            AppSettingsPersistenceFormat.ACCENT

        val decoded = AppSettingsPersistenceFormat.decode(legacy)

        assertEquals("MIST", decoded.accent)
        assertEquals(AppSettings(), decoded)
    }

    @Test
    fun unknownAccentNameIsPreservedVerbatim() {
        val decoded = AppSettingsPersistenceFormat.decode(
            mapOf(AppSettingsPersistenceFormat.ACCENT to "VIOLET_2027"),
        )

        assertEquals("VIOLET_2027", decoded.accent)
        val reEncoded = AppSettingsPersistenceFormat.encode(decoded)
        assertEquals("VIOLET_2027", reEncoded[AppSettingsPersistenceFormat.ACCENT])
    }

    @Test
    fun malformedFieldsFallBackIndependentlyAndLegacyQualityIsReadable() {
        val decoded = AppSettingsPersistenceFormat.decode(
            values = mapOf(
                AppSettingsPersistenceFormat.THEME_MODE to "sepia",
                AppSettingsPersistenceFormat.AUTO_SWITCH_SOURCE to "not-a-boolean",
                AppSettingsPersistenceFormat.RELAX_SOURCE_DURATION to "TRUE",
                AppSettingsPersistenceFormat.TRANSPARENCY_ENABLED to "false",
                AppSettingsPersistenceFormat.LYRICS_FONT_SIZE to "huge",
                AppSettingsPersistenceFormat.DEFAULT_QUALITY to "unknown",
            ),
            legacyDefaultQuality = "best",
        )

        assertEquals(ThemeMode.SYSTEM, decoded.themeMode)
        assertEquals(true, decoded.autoSwitchSource)
        assertEquals(true, decoded.relaxSourceDuration)
        assertEquals(false, decoded.transparencyEnabled)
        assertEquals(PreferredAudioQuality.BEST, decoded.defaultQuality)
        assertEquals(LyricsFontSize.MEDIUM, decoded.lyricsFontSize)
        assertEquals("MIST", decoded.accent)
    }
}
