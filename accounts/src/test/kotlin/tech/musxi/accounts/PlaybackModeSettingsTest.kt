package tech.musxi.accounts

import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import tech.musxi.core.playback.PlaybackModePreference
import tech.musxi.core.settings.AppSettingsPersistenceFormat
import tech.musxi.core.settings.ThemeMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class PlaybackModeSettingsTest {
    @Test fun allModeCombinationsSurviveRecreationAndUnrelatedSettingsWrites() {
        val context = RuntimeEnvironment.getApplication() as Context
        val name = "play-mode-test"
        context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        fun repository() = AppSettingsRepository(context, name, "$name-legacy")
        assertNull(repository().settings.value.playbackMode)
        for (repeat in listOf("OFF", "ONE", "ALL")) for (shuffle in listOf(false, true)) {
            val mode = PlaybackModePreference(repeat, shuffle)
            repository().setPlaybackMode(mode)
            repository().setThemeMode(ThemeMode.DARK)
            assertEquals(mode, repository().settings.value.playbackMode)
        }
    }

    @Test fun malformedOrWrongTypedPreferenceDoesNotInventAnExplicitChoice() {
        val context = RuntimeEnvironment.getApplication() as Context
        val name = "bad-play-mode-test"
        val preferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        for (value in listOf("", "ONE", "ALL:yes", "SHUFFLE:true", "OFF:false:extra")) {
            preferences.edit().clear().putString(AppSettingsPersistenceFormat.PLAYBACK_MODE, value).commit()
            assertNull(AppSettingsRepository(context, name, "$name-legacy").settings.value.playbackMode)
        }
        preferences.edit().putInt(AppSettingsPersistenceFormat.PLAYBACK_MODE, 1).commit()
        assertNull(AppSettingsRepository(context, name, "$name-legacy").settings.value.playbackMode)
    }
}
