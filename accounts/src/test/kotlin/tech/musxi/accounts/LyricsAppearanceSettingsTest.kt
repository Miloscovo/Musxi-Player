package tech.musxi.accounts

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import tech.musxi.core.settings.AppSettings
import tech.musxi.core.settings.AppSettingsPersistenceFormat as Format
import tech.musxi.core.settings.LockScreenLyricsLayout
import tech.musxi.core.settings.LockScreenLyricsMode
import tech.musxi.core.settings.LyricsAlignment

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class LyricsAppearanceSettingsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val preferences get() = context.getSharedPreferences("lyrics-appearance-test", Context.MODE_PRIVATE)
    private fun repository() = AppSettingsRepository(context, "lyrics-appearance-test", "lyrics-legacy-test")

    @Test fun statusBarLyricsIsOffForWrongStoredTypeAndSurvivesChangingLockScreenMode() {
        preferences.edit().putBoolean(Format.STATUS_BAR_LYRICS_ENABLED, true)
            .putString(Format.MEDIA_CARD_LYRICS, "true").commit()
        val repo = repository()
        assertEquals(false, repo.settings.value.statusBarLyricsEnabled)
        assertEquals(LockScreenLyricsMode.CARD, repo.setStatusBarLyricsEnabled(true).effectiveLockScreenLyricsMode)
        repo.setLockScreenLyricsMode(LockScreenLyricsMode.PAGE)
        assertEquals(true, repository().settings.value.statusBarLyricsEnabled)
        assertEquals(LockScreenLyricsMode.PAGE, repo.setStatusBarLyricsEnabled(false).effectiveLockScreenLyricsMode)
        assertEquals(false, repository().settings.value.statusBarLyricsEnabled)
    }

    @Test
    fun settersWriteAndReloadAllFivePreferencesWithoutChangingPageMode() {
        preferences.edit().putString(Format.LOCK_SCREEN_LYRICS_MODE, "PAGE").commit()
        val repository = repository()
        val initial = AppSettings(lockScreenLyricsMode = LockScreenLyricsMode.PAGE)
        assertEquals(initial, repository.settings.value)

        repository.setLyricsMainFontWeight(800)
        repository.setLyricsTranslationFontWeight(200)
        repository.setLyricsAlignment(LyricsAlignment.START)
        repository.setLyricsInactiveBlur(true)
        repository.setLockScreenLyricsLayout(LockScreenLyricsLayout.TOP_HEADER_STAGE)

        val expected = initial.copy(
            lyricsMainFontWeight = 800,
            lyricsTranslationFontWeight = 200,
            lyricsAlignment = LyricsAlignment.START,
            lyricsInactiveBlur = true,
            lockScreenLyricsLayout = LockScreenLyricsLayout.TOP_HEADER_STAGE,
        )
        assertEquals(expected, repository.settings.value)
        assertEquals(expected, repository().settings.value)
        assertEquals("800", preferences.getString(Format.LYRICS_MAIN_FONT_WEIGHT, null))
        assertEquals("200", preferences.getString(Format.LYRICS_TRANSLATION_FONT_WEIGHT, null))
        assertEquals("START", preferences.getString(Format.LYRICS_ALIGNMENT, null))
        assertEquals("true", preferences.getString(Format.LYRICS_INACTIVE_BLUR, null))
        assertEquals("TOP_HEADER_STAGE", preferences.getString(Format.LOCK_SCREEN_LYRICS_LAYOUT, null))
    }

    @Test
    fun malformedStoredPreferencesFallBackAndInvalidSettersLeaveSnapshotIntact() {
        preferences.edit()
            .putInt(Format.LYRICS_MAIN_FONT_WEIGHT, 900)
            .putString(Format.LYRICS_TRANSLATION_FONT_WEIGHT, "450")
            .putString(Format.LYRICS_ALIGNMENT, "JUSTIFY")
            .putString(Format.LYRICS_INACTIVE_BLUR, "sometimes")
            .putString(Format.LOCK_SCREEN_LYRICS_LAYOUT, "unknown")
            .putString(Format.MEDIA_CARD_LYRICS, "true")
            .commit()
        val repository = repository()
        val expected = AppSettings(mediaCardLyrics = true)
        assertEquals(expected, repository.settings.value)

        repository.setAccent("TEAL")
        val saved = preferences.all.toMap()
        assertThrows(IllegalArgumentException::class.java) { repository.setLyricsMainFontWeight(150) }
        assertThrows(IllegalArgumentException::class.java) { repository.setLyricsTranslationFontWeight(1_000) }

        assertEquals(Format.encode(expected.copy(accent = "TEAL")), saved)
        assertEquals(saved, preferences.all)
        assertEquals(expected.copy(accent = "TEAL"), repository.settings.value)
    }
}
