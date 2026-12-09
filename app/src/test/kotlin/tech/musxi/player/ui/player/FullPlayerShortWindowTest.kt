package tech.musxi.player.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tech.musxi.player.design.DesignTestApplication
import tech.musxi.player.ui.design.lyricsBilingual
import tech.musxi.player.ui.design.playerNormal
import tech.musxi.player.ui.design.sampleMiniPlaying
import tech.musxi.player.ui.theme.Accent
import tech.musxi.player.ui.theme.MusxiTheme
import tech.musxi.player.ui.theme.ThemeMode

/**
 * Short-window, split-screen, and landscape phone adaptation for [FullPlayer].
 *
 * Portrait keeps the 296dp square cover; split-screen shrinks the square cover proportionately;
 * extremely short landscape windows switch to the 56dp inline cover tile beside the title block.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi", application = DesignTestApplication::class)
class FullPlayerShortWindowTest {
    @get:Rule val compose = createComposeRule()

    private fun showFullPlayer(fontScale: Float = 1f, onFindSources: (() -> Unit)? = null) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                MusxiTheme(accent = Accent.MIST, mode = ThemeMode.LIGHT) {
                    FullPlayer(
                        ui = playerNormal().let { if (onFindSources == null) it else it.copy(status = PlayerStatus.FAILED) },
                        dark = false,
                        favorite = FavoriteUi(liked = false),
                        onFindSources = onFindSources,
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun standardPortraitKeeps296DpSquareCoverAndNoOverlap() {
        showFullPlayer()

        compose.onNodeWithTag(PlayerCompactCoverTag).assertDoesNotExist()
        val topBar = compose.onNodeWithTag(PlayerTopBarTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val cover = compose.onNodeWithTag(PlayerCoverTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val title = compose.onNodeWithTag(PlayerTitleBlockTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val progress = compose.onNodeWithTag(PlayerProgressBlockTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val transport = compose.onNodeWithTag(PlayerTransportRowTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val toolRow = compose.onNodeWithTag(PlayerToolRowTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val root = compose.onRoot().getUnclippedBoundsInRoot()

        assertEquals(296f, cover.width.value, 0.5f)
        assertEquals(296f, cover.height.value, 0.5f)
        assertTrue("topBar above root top", topBar.top >= root.top - 0.5.dp)
        assertTrue("cover overlaps topBar", cover.top >= topBar.bottom - 0.5.dp)
        assertTrue("title overlaps cover", title.top >= cover.bottom - 0.5.dp)
        assertTrue("progress overlaps title", progress.top >= title.bottom - 0.5.dp)
        assertTrue("transport overlaps progress", transport.top >= progress.bottom - 0.5.dp)
        assertTrue("toolRow overlaps transport", toolRow.top >= transport.bottom - 0.5.dp)
        assertTrue("toolRow clipped below root", toolRow.bottom <= root.bottom + 0.5.dp)
    }

    @Test
    @Config(qualifiers = "w360dp-h480dp-xhdpi")
    fun splitScreenShrinksSquareCoverAndAvoidsOverlap() {
        showFullPlayer()

        compose.onNodeWithTag(PlayerCompactCoverTag).assertDoesNotExist()
        val topBar = compose.onNodeWithTag(PlayerTopBarTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val cover = compose.onNodeWithTag(PlayerCoverTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val title = compose.onNodeWithTag(PlayerTitleBlockTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val progress = compose.onNodeWithTag(PlayerProgressBlockTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val transport = compose.onNodeWithTag(PlayerTransportRowTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val toolRow = compose.onNodeWithTag(PlayerToolRowTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val root = compose.onRoot().getUnclippedBoundsInRoot()

        assertEquals("cover should stay square", cover.width.value, cover.height.value, 0.5f)
        assertTrue("cover shrunk below 88dp (${cover.width})", cover.width >= 88.dp)
        assertTrue("cover did not shrink below 296dp (${cover.width})", cover.width < 296.dp)
        assertTrue("cover overlaps topBar", cover.top >= topBar.bottom - 0.5.dp)
        assertTrue("title overlaps cover", title.top >= cover.bottom - 0.5.dp)
        assertTrue("progress overlaps title", progress.top >= title.bottom - 0.5.dp)
        assertTrue("transport overlaps progress", transport.top >= progress.bottom - 0.5.dp)
        assertTrue("toolRow overlaps transport", toolRow.top >= transport.bottom - 0.5.dp)
        assertTrue("toolRow clipped below root", toolRow.bottom <= root.bottom + 0.5.dp)
    }

    @Test
    @Config(qualifiers = "w800dp-h360dp-land-xhdpi")
    fun landscapePhoneSwitchesToCompactInlineCoverAndAvoidsOverlap() {
        showFullPlayer()

        compose.onNodeWithTag(PlayerCoverTag).assertDoesNotExist()
        val topBar = compose.onNodeWithTag(PlayerTopBarTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val compactCover = compose.onNodeWithTag(PlayerCompactCoverTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val title = compose.onNodeWithTag(PlayerTitleBlockTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val progress = compose.onNodeWithTag(PlayerProgressBlockTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val transport = compose.onNodeWithTag(PlayerTransportRowTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val toolRow = compose.onNodeWithTag(PlayerToolRowTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val root = compose.onRoot().getUnclippedBoundsInRoot()

        assertEquals(56f, compactCover.width.value, 0.5f)
        assertEquals(56f, compactCover.height.value, 0.5f)
        assertTrue("compact cover should sit beside title", compactCover.right <= title.left + 0.5.dp)
        assertTrue("compact cover overlaps topBar", compactCover.top >= topBar.bottom - 0.5.dp)
        assertTrue("title overlaps topBar", title.top >= topBar.bottom - 0.5.dp)
        val headerBottom = maxOf(compactCover.bottom, title.bottom)
        assertTrue("progress overlaps header row", progress.top >= headerBottom - 0.5.dp)
        assertTrue("transport overlaps progress", transport.top >= progress.bottom - 0.5.dp)
        assertTrue("toolRow overlaps transport", toolRow.top >= transport.bottom - 0.5.dp)
        assertTrue("toolRow clipped below root", toolRow.bottom <= root.bottom + 0.5.dp)
    }

    @Test
    @Config(qualifiers = "w360dp-h480dp-xhdpi")
    fun splitScreenLargeFontNeverOverlapsTopBar() {
        var sourceRequests = 0
        showFullPlayer(fontScale = 2f, onFindSources = { sourceRequests++ })

        val topBar = compose.onNodeWithTag(PlayerTopBarTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val cover = compose.onNodeWithTag(PlayerCompactCoverTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val title = compose.onNodeWithTag(PlayerTitleBlockTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val progress = compose.onNodeWithTag(PlayerProgressBlockTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val findSources = compose.onNodeWithText("切换音源").assertIsDisplayed()

        assertTrue("cover overlapped topBar at 200% font scale", cover.top >= topBar.bottom - 0.5.dp)
        assertTrue("title overlapped topBar at 200% font scale", title.top >= topBar.bottom - 0.5.dp)
        assertTrue("source action overlaps the progress control", findSources.getUnclippedBoundsInRoot().bottom <= progress.top)
        findSources.performClick()
        assertEquals(1, sourceRequests)
    }

    @Test
    @Config(qualifiers = "w360dp-h480dp-xhdpi")
    fun splitScreenLyricsFillsSurfaceAndAvoidsOverlap() {
        val ui = playerNormal()
        val lyrics = lyricsBilingual()
        compose.setContent {
            MusxiTheme(accent = Accent.MIST, mode = ThemeMode.DARK) {
                FullPlayer(
                    ui = ui,
                    dark = true,
                    favorite = FavoriteUi(liked = false),
                    lyrics = lyrics,
                )
            }
        }
        compose.waitForIdle()

        val root = compose.onRoot().getUnclippedBoundsInRoot()
        val topBar = compose.onNodeWithTag(PlayerTopBarTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val viewport = compose.onNodeWithTag("lyrics-viewport").assertIsDisplayed().getUnclippedBoundsInRoot()
        val progress = compose.onNodeWithTag(PlayerProgressBlockTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val transport = compose.onNodeWithTag(PlayerTransportRowTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val toolRow = compose.onNodeWithTag(PlayerToolRowTag).assertIsDisplayed().getUnclippedBoundsInRoot()

        assertTrue("lyrics viewport has zero height", viewport.height > 40.dp)
        assertTrue("lyrics viewport overlaps topBar", viewport.top >= topBar.bottom - 0.5.dp)
        assertTrue("progress overlaps lyrics viewport", progress.top >= viewport.bottom - 0.5.dp)
        assertTrue("transport overlaps progress", transport.top >= progress.bottom - 0.5.dp)
        assertTrue("toolRow overlaps transport", toolRow.top >= transport.bottom - 0.5.dp)
        assertTrue("toolRow clipped below root", toolRow.bottom <= root.bottom + 0.5.dp)
    }

    @Test
    @Config(qualifiers = "w360dp-h480dp-xhdpi")
    fun splitScreenPlayerSurfaceLyricsFillsRootWithoutTopGap() {
        val ui = playerNormal()
        val lyrics = lyricsBilingual()
        compose.setContent {
            MusxiTheme(accent = Accent.MIST, mode = ThemeMode.DARK) {
                Box(Modifier.fillMaxSize()) {
                    val progress = rememberPlayerProgress(expanded = true, onExpandedChange = {}, initialProgress = 1f)
                    PlayerSurface(
                        progress = progress,
                        mini = sampleMiniPlaying(),
                        ui = ui,
                        dark = true,
                        miniRect = null,
                        nowPlaying = null,
                        previous = null,
                        next = null,
                        coverShown = false,
                        lyricsShown = true,
                        onPlayPause = {},
                        onPrevious = {},
                        onNext = {},
                    ) { surface ->
                        FullPlayer(
                            ui = ui,
                            dark = true,
                            favorite = FavoriteUi(liked = false),
                            lyrics = lyrics,
                            surface = surface,
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        val root = compose.onRoot().getUnclippedBoundsInRoot()
        val surface = compose.onNodeWithTag("player-surface").assertIsDisplayed().getUnclippedBoundsInRoot()
        val topBar = compose.onNodeWithTag(PlayerTopBarTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val viewport = compose.onNodeWithTag("lyrics-viewport").assertIsDisplayed().getUnclippedBoundsInRoot()
        val progress = compose.onNodeWithTag(PlayerProgressBlockTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val toolRow = compose.onNodeWithTag(PlayerToolRowTag).assertIsDisplayed().getUnclippedBoundsInRoot()

        assertEquals(root.top.value, surface.top.value, 0.5f)
        assertEquals(root.bottom.value, surface.bottom.value, 0.5f)
        assertEquals(root.width.value, surface.width.value, 0.5f)
        assertTrue("topBar above surface top", topBar.top >= surface.top - 0.5.dp)
        assertTrue("lyrics viewport has insufficient height (${viewport.height})", viewport.height > 40.dp)
        assertTrue("progress overlaps lyrics viewport", progress.top >= viewport.bottom - 0.5.dp)
        assertTrue("toolRow clipped below surface", toolRow.bottom <= surface.bottom + 0.5.dp)
    }

    @Test
    @Config(qualifiers = "w360dp-h280dp-xhdpi")
    fun ultraShortSplitScreenCoverNeverOverlaps() {
        showFullPlayer()

        compose.onNodeWithTag(PlayerCoverTag).assertDoesNotExist()
        val root = compose.onRoot().getUnclippedBoundsInRoot()
        val topBar = compose.onNodeWithTag(PlayerTopBarTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val compactCover = compose.onNodeWithTag(PlayerCompactCoverTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val title = compose.onNodeWithTag(PlayerTitleBlockTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val progress = compose.onNodeWithTag(PlayerProgressBlockTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val transport = compose.onNodeWithTag(PlayerTransportRowTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val toolRow = compose.onNodeWithTag(PlayerToolRowTag).assertIsDisplayed().getUnclippedBoundsInRoot()

        assertTrue("compact cover overlaps topBar", compactCover.top >= topBar.bottom - 0.5.dp)
        assertTrue("title overlaps topBar", title.top >= topBar.bottom - 0.5.dp)
        assertTrue("progress overlaps header row", progress.top >= maxOf(compactCover.bottom, title.bottom) - 0.5.dp)
        assertTrue("transport overlaps progress", transport.top >= progress.bottom - 0.5.dp)
        assertTrue("toolRow overlaps transport", toolRow.top >= transport.bottom - 0.5.dp)
        assertTrue("toolRow clipped below root", toolRow.bottom <= root.bottom + 0.5.dp)
    }

    @Test
    @Config(qualifiers = "w360dp-h280dp-xhdpi")
    fun ultraShortSplitScreenLyricsKeepsLyricsVisibleWithoutOverlap() {
        val ui = playerNormal()
        val lyrics = lyricsBilingual()
        compose.setContent {
            MusxiTheme(accent = Accent.MIST, mode = ThemeMode.DARK) {
                FullPlayer(
                    ui = ui,
                    dark = true,
                    favorite = FavoriteUi(liked = false),
                    lyrics = lyrics,
                )
            }
        }
        compose.waitForIdle()

        val root = compose.onRoot().getUnclippedBoundsInRoot()
        val topBar = compose.onNodeWithTag(PlayerTopBarTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val viewport = compose.onNodeWithTag("lyrics-viewport").assertIsDisplayed().getUnclippedBoundsInRoot()
        val progress = compose.onNodeWithTag(PlayerProgressBlockTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val transport = compose.onNodeWithTag(PlayerTransportRowTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val toolRow = compose.onNodeWithTag(PlayerToolRowTag).assertIsDisplayed().getUnclippedBoundsInRoot()

        assertTrue("lyrics viewport too short (${viewport.height})", viewport.height > 40.dp)
        assertTrue("lyrics viewport overlaps topBar", viewport.top >= topBar.bottom - 0.5.dp)
        assertTrue("progress overlaps lyrics viewport", progress.top >= viewport.bottom - 0.5.dp)
        assertTrue("transport overlaps progress", transport.top >= progress.bottom - 0.5.dp)
        assertTrue("toolRow overlaps transport", toolRow.top >= transport.bottom - 0.5.dp)
        assertTrue("toolRow clipped below root", toolRow.bottom <= root.bottom + 0.5.dp)
    }

    @Test
    @Config(qualifiers = "w800dp-h360dp-land-xhdpi")
    fun landscapeWidePlayerShowsTwoPaneCoverAndLyrics() {
        val ui = playerNormal()
        val lyrics = lyricsBilingual()
        compose.setContent {
            MusxiTheme(accent = Accent.MIST, mode = ThemeMode.LIGHT) {
                FullPlayer(
                    ui = ui,
                    dark = false,
                    favorite = FavoriteUi(liked = false),
                    lyrics = lyrics,
                )
            }
        }
        compose.waitForIdle()

        val root = compose.onRoot().getUnclippedBoundsInRoot()
        val topBar = compose.onNodeWithTag(PlayerTopBarTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val cover = compose.onNodeWithTag(PlayerCompactCoverTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val title = compose.onNodeWithTag(PlayerTitleBlockTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val progress = compose.onNodeWithTag(PlayerProgressBlockTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val transport = compose.onNodeWithTag(PlayerTransportRowTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val toolRow = compose.onNodeWithTag(PlayerToolRowTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val viewport = compose.onNodeWithTag("lyrics-viewport").assertIsDisplayed().getUnclippedBoundsInRoot()

        assertTrue("lyrics should occupy right pane beside progress", viewport.left >= progress.right - 0.5.dp)
        assertTrue("lyrics viewport should have tall vertical room (${viewport.height})", viewport.height >= 200.dp)
        assertTrue("lyrics overlaps topBar", viewport.top >= topBar.bottom - 0.5.dp)
        assertTrue("left header overlaps topBar", minOf(cover.top, title.top) >= topBar.bottom - 0.5.dp)
        assertTrue("progress overlaps left header", progress.top >= maxOf(cover.bottom, title.bottom) - 0.5.dp)
        assertTrue("transport overlaps progress", transport.top >= progress.bottom - 0.5.dp)
        assertTrue("toolRow overlaps transport", toolRow.top >= transport.bottom - 0.5.dp)
        assertTrue("toolRow clipped below root", toolRow.bottom <= root.bottom + 0.5.dp)
    }

    @Test
    fun dynamicSplitScreenHeightResizeNeverOverlaps() {
        val ui = playerNormal()
        val lyrics = lyricsBilingual()
        var windowHeight by mutableStateOf(600.dp)
        compose.setContent {
            MusxiTheme(accent = Accent.MIST, mode = ThemeMode.DARK) {
                Box(Modifier.width(360.dp).height(windowHeight)) {
                    val progress = rememberPlayerProgress(expanded = true, onExpandedChange = {}, initialProgress = 1f)
                    PlayerSurface(
                        progress = progress,
                        mini = sampleMiniPlaying(),
                        ui = ui,
                        dark = true,
                        miniRect = null,
                        nowPlaying = null,
                        previous = null,
                        next = null,
                        coverShown = false,
                        lyricsShown = true,
                        onPlayPause = {},
                        onPrevious = {},
                        onNext = {},
                    ) { surface ->
                        FullPlayer(
                            ui = ui,
                            dark = true,
                            favorite = FavoriteUi(liked = false),
                            lyrics = lyrics,
                            surface = surface,
                        )
                    }
                }
            }
        }
        for (h in listOf(600.dp, 420.dp, 280.dp, 480.dp)) {
            windowHeight = h
            compose.waitForIdle()
            val surface = compose.onNodeWithTag("player-surface").assertIsDisplayed().getUnclippedBoundsInRoot()
            val topBar = compose.onNodeWithTag(PlayerTopBarTag).assertIsDisplayed().getUnclippedBoundsInRoot()
            val viewport = compose.onNodeWithTag("lyrics-viewport").assertIsDisplayed().getUnclippedBoundsInRoot()
            val progress = compose.onNodeWithTag(PlayerProgressBlockTag).assertIsDisplayed().getUnclippedBoundsInRoot()
            val transport = compose.onNodeWithTag(PlayerTransportRowTag).assertIsDisplayed().getUnclippedBoundsInRoot()
            val toolRow = compose.onNodeWithTag(PlayerToolRowTag).assertIsDisplayed().getUnclippedBoundsInRoot()

            assertTrue("h=$h surface height mismatch (${surface.height})", surface.height <= h + 0.5.dp)
            assertTrue("h=$h lyrics overlaps topBar", viewport.top >= topBar.bottom - 0.5.dp)
            assertTrue("h=$h lyrics collapsed (${viewport.height})", viewport.height > 40.dp)
            assertTrue("h=$h progress overlaps lyrics", progress.top >= viewport.bottom - 0.5.dp)
            assertTrue("h=$h transport overlaps progress", transport.top >= progress.bottom - 0.5.dp)
            assertTrue("h=$h toolRow overlaps transport", toolRow.top >= transport.bottom - 0.5.dp)
            assertTrue("h=$h toolRow clipped below surface", toolRow.bottom <= surface.bottom + 0.5.dp)
        }
    }
}
