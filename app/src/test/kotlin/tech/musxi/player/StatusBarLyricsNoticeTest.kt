package tech.musxi.player

import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import tech.musxi.player.design.DesignTestApplication

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = DesignTestApplication::class)
class StatusBarLyricsNoticeTest {
    @Test fun lyriconAttributionAndApacheLicenseArePackaged() {
        val license = RuntimeEnvironment.getApplication().assets.open("licenses/Lyricon-Apache-2.0.txt")
            .bufferedReader().use { it.readText() }
        assertTrue(license.contains("Lyricon Provider and Lyric Model 0.1.70"))
        assertTrue(license.contains("Copyright 2026 Proify, Tomakino"))
        assertTrue(license.contains("Version 2.0, January 2004") && license.contains("END OF TERMS AND CONDITIONS"))
    }
}
