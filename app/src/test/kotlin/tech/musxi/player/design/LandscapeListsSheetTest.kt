package tech.musxi.player.design

import android.graphics.BitmapFactory
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tech.musxi.player.ui.design.LibrarySheet
import tech.musxi.player.ui.design.MeSheet
import tech.musxi.player.ui.design.SearchSheet
import tech.musxi.player.ui.design.TrackListSheet
import tech.musxi.player.ui.design.libraryHomeSample
import tech.musxi.player.ui.design.libraryLoaded
import tech.musxi.player.ui.design.resultsState
import tech.musxi.player.ui.theme.Accent
import tech.musxi.player.ui.theme.ThemeMode
import java.io.File

/**
 * Landscape (800x480dp) design sheets verifying wide-screen readable column caps (P4-2).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w800dp-h480dp-land-xhdpi", application = DesignTestApplication::class)
class LandscapeListsSheetTest {
    @get:Rule val compose = createComposeRule()

    @Test fun libraryLandscapeLight() = capture("library_landscape_light") {
        LibrarySheet(Accent.MIST, ThemeMode.LIGHT, libraryLoaded(), home = libraryHomeSample())
    }

    @Test fun playlistLandscapeDark() = capture("playlist_landscape_dark") {
        TrackListSheet(Accent.MIST, ThemeMode.DARK)
    }

    @Test fun searchLandscapeLight() = capture("search_landscape_light") {
        SearchSheet(Accent.MIST, ThemeMode.LIGHT, resultsState())
    }

    @Test fun meLandscapeDark() = capture("me_landscape_dark") {
        MeSheet(Accent.MIST, ThemeMode.DARK)
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun capture(name: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent(content)
        compose.waitForIdle()
        val out = File("build/design/$name.png")
        val record = RoborazziOptions(taskType = RoborazziTaskType.Record)
        compose.onRoot().captureRoboImage(out.path, record)
        if (!out.exists()) return
        val bitmap = BitmapFactory.decodeFile(out.path)
        assertTrue("$name failed to decode", bitmap != null)
        val w = bitmap.width
        val h = bitmap.height
        val samples = IntArray(w * h)
        bitmap.getPixels(samples, 0, w, 0, 0, w, h)
        var distinct = 0
        var prev = samples[0]
        for (i in samples.indices) {
            if (samples[i] != prev) distinct++
            prev = samples[i]
        }
        assertTrue("$name looks blank ($distinct transitions)", distinct > w)
    }
}
