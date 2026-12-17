package tech.musxi.player.ui.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tech.musxi.core.localaudio.LocalAudioMetadata
import tech.musxi.core.localaudio.LocalAudioSource
import tech.musxi.core.localaudio.LocalImportMode
import tech.musxi.player.design.DesignTestApplication
import tech.musxi.player.localaudio.SqliteLocalAudioStore
import tech.musxi.player.ui.components.AcrylicLargeCover
import tech.musxi.player.ui.components.AcrylicThumbCover
import tech.musxi.player.ui.components.LocalCoverStyle
import tech.musxi.player.ui.components.localAcrylicHue
import tech.musxi.player.ui.localaudio.CoverCropContent
import tech.musxi.player.ui.localaudio.CoverCropFolderCheckboxTag
import tech.musxi.player.ui.localaudio.CropPreview
import tech.musxi.player.ui.localaudio.ListenState
import tech.musxi.player.ui.localaudio.LocalAudioRowUi
import tech.musxi.player.ui.localaudio.LocalBatchAction
import tech.musxi.player.ui.localaudio.LocalFolderPage
import tech.musxi.player.ui.localaudio.LocalFolderPageUi
import tech.musxi.player.ui.localaudio.LocalFolderUi
import tech.musxi.player.ui.localaudio.LocalSelectionBar
import tech.musxi.player.ui.theme.MusxiTheme
import tech.musxi.player.ui.theme.ThemeMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi", application = DesignTestApplication::class)
class LocalAcrylicCoverTest {
    @get:Rule val compose = createComposeRule()

    private fun Color.luminance(): Float = 0.2126f * red + 0.7152f * green + 0.0722f * blue

    private fun angularDistanceDeg(a: Float, b: Float): Float {
        val diff = abs((a - b + 540f) % 360f - 180f)
        return diff
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun capture(name: String) =
        captureScreenRoboImage("build/design/$name.png", RoborazziOptions(taskType = RoborazziTaskType.Record))

    @Test
    fun cueFolderTracksSharePrimaryHueWithTenDegreeGentleDrift() {
        val base = localAcrylicHue("测试2-cue", "测试2-cue")
        val hues = (1..24).map { trackNo ->
            localAcrylicHue(groupSeed = "测试2-cue", trackSeed = "Track $trackNo", trackNumber = trackNo)
        }
        hues.forEach { hue ->
            assertTrue("Hue $hue drifted > 10° from $base", angularDistanceDeg(hue, base) <= 10.01f)
        }
        // Adjacent tracks still vary slightly so consecutive thumbnails are alive rather than flat clones
        assertTrue(hues.toSet().size > 1)
    }

    @Test
    fun localAcrylicPaletteKeepsDarkDeepAndLightCrispAcrossAllHues() {
        for (h in 0 until 360 step 30) {
            val darkPal = localAcrylicPalette(h.toFloat(), dark = true)
            assertTrue("dark top luma at $h", darkPal.backdropTop.luminance() < 0.25f)
            assertTrue("dark bottom luma at $h", darkPal.backdropBottom.luminance() < 0.25f)

            val lightPal = localAcrylicPalette(h.toFloat(), dark = false)
            assertTrue("light top luma at $h", lightPal.backdropTop.luminance() > 0.85f)
            assertTrue("light bottom luma at $h", lightPal.backdropBottom.luminance() > 0.85f)
        }
    }

    @Test
    fun acrylicCoversAvoidRepeatingTitleOrDurationAndSurvive200PercentFontScale() {
        val cueStyle = LocalCoverStyle(
            groupSeed = "测试2-cue",
            trackSeed = "夜明けの海",
            trackNumber = 4,
            trackTotal = 24,
            formatBadge = "CUE · FLAC",
        )
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                MusxiTheme(mode = ThemeMode.LIGHT) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(localAcrylicPalette(localAcrylicHue(cueStyle), dark = false).backdropTop)
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            AcrylicLargeCover(
                                style = cueStyle,
                                dark = false,
                                modifier = Modifier.size(280.dp),
                            )
                            AcrylicThumbCover(
                                style = cueStyle,
                                dark = false,
                                modifier = Modifier.padding(top = 16.dp).size(40.dp),
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("CUE · FLAC").assertIsDisplayed()
        compose.onNodeWithText("04 / 24").assertIsDisplayed()
        compose.onNodeWithText("夜明けの海").assertDoesNotExist()
        compose.onNodeWithText("04:28").assertDoesNotExist()
        capture("acrylic_cue_light_font200")
    }

    @Test
    fun acrylicSingleDsdTrackRendersDarkSmokedSleeveCleanly() {
        val dsdStyle = LocalCoverStyle(
            groupSeed = "测试-DSF",
            trackSeed = "星灯",
            trackNumber = 1,
            trackTotal = 1,
            formatBadge = "DSD64",
        )
        compose.setContent {
            MusxiTheme(mode = ThemeMode.DARK) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(localAcrylicPalette(localAcrylicHue(dsdStyle), dark = true).backdropTop)
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    AcrylicLargeCover(
                        style = dsdStyle,
                        dark = true,
                        modifier = Modifier.size(296.dp),
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("DSD64").assertIsDisplayed()
        compose.onNodeWithText("星灯").assertDoesNotExist()
        capture("acrylic_dsd_dark")
    }

    @Test
    fun coverCropFolderCheckboxTogglesCleanly() {
        val bmp = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawColor(0xFF557799.toInt())
        val preview = CropPreview.Ready(bmp.asImageBitmap(), 400, 300)
        var latestApply = false
        compose.setContent {
            var apply by remember { mutableStateOf(false) }
            MusxiTheme {
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                    CoverCropContent(
                        preview = preview,
                        saving = false,
                        onDismiss = {},
                        onConfirm = {},
                        folderScopeLabel = "测试2-cue · 24 条",
                        applyToFolder = apply,
                        onApplyToFolderChange = {
                            apply = it
                            latestApply = it
                        },
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(CoverCropFolderCheckboxTag).assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertTrue(latestApply)
    }

    @Test
    fun sqliteStoreAppliesAndClearsFolderBatchCustomArtwork() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = SqliteLocalAudioStore(context, dbName = null)
        try {
            val folder = store.createFolder("测试2-cue")
            val item1 = store.importAudio(
                folderId = folder.id,
                metadata = LocalAudioMetadata(fileName = "01.flac", title = "Track 1"),
                source = LocalAudioSource(LocalImportMode.COPY, "a".repeat(64), "id-1"),
            )
            val item2 = store.importAudio(
                folderId = folder.id,
                metadata = LocalAudioMetadata(fileName = "02.flac", title = "Track 2"),
                source = LocalAudioSource(LocalImportMode.COPY, "b".repeat(64), "id-2"),
            )
            val sharedKey = "f".repeat(64)
            store.setCustomArtworkBatch(listOf(item1.id, item2.id), sharedKey)

            val afterSet = store.read()
            assertEquals(sharedKey, afterSet.items.first { it.id == item1.id }.customArtworkKey)
            assertEquals(sharedKey, afterSet.items.first { it.id == item2.id }.customArtworkKey)
            assertTrue(sharedKey in store.retainedArtworkKeys())

            store.setCustomArtworkBatch(listOf(item1.id, item2.id), null)
            val afterClear = store.read()
            assertNull(afterClear.items.first { it.id == item1.id }.customArtworkKey)
            assertNull(afterClear.items.first { it.id == item2.id }.customArtworkKey)
        } finally {
            store.close()
        }
    }

    @Test
    fun playingDefaultAcrylicThumbHidesTrackDigitsWhileSiblingRowsKeepThem() {
        val page = LocalFolderPageUi(
            folder = LocalFolderUi("f1", "测试2-cue", 3, "共 3 条", continuePlayback = true, linkedDirectories = 0, unavailable = 0),
            rows = listOf(
                LocalAudioRowUi("1", "Track 1", "03:10", ListenState.Unplayed, unavailable = false, durationMs = 190_000, bookmarks = 0, canRelink = false),
                LocalAudioRowUi("2", "Track 2", "03:20", ListenState.Unplayed, unavailable = false, durationMs = 200_000, bookmarks = 0, canRelink = false),
                LocalAudioRowUi("3", "Track 3", "03:30", ListenState.InProgress(60_000, 210_000), unavailable = false, durationMs = 210_000, bookmarks = 0, canRelink = false),
            ),
            resumeLine = "第 3 条 · 01:00",
            playingId = "3",
        )
        compose.setContent {
            MusxiTheme(mode = ThemeMode.DARK) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    LocalFolderPage(page, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("01").assertIsDisplayed()
        compose.onNodeWithText("02").assertIsDisplayed()
        compose.onNodeWithText("03").assertDoesNotExist()
    }

    @Test
    fun localSelectionBarShowsArtworkActionAt200PercentFontScale() {
        val pickedActions = mutableListOf<LocalBatchAction>()
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                MusxiTheme {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                        LocalSelectionBar(
                            count = 3,
                            inFolder = true,
                            onAction = { pickedActions += it },
                            modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("封面").assertIsDisplayed().performClick()
        assertEquals(listOf(LocalBatchAction.ARTWORK), pickedActions)
    }

    @Test
    fun coverActionsMenuSupportsPropagatingExistingCoverAndFolderRestore() {
        var appliedToFolder = false
        var restoredFolder = false
        compose.setContent {
            MusxiTheme {
                Box(Modifier.fillMaxSize()) {
                    CoverActionsMenu(
                        expanded = true,
                        actions = CoverActions(
                            custom = true,
                            onChange = {},
                            onRestore = {},
                            folderName = "测试2-cue",
                            folderHasCustom = true,
                            onChangeFolder = {},
                            onApplyCurrentToFolder = { appliedToFolder = true },
                            onRestoreFolder = { restoredFolder = true },
                        ),
                        onDismiss = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("将此封面应用到整个文件夹").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertTrue(appliedToFolder)
        assertFalse(restoredFolder)
    }
}
