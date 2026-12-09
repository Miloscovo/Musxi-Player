package tech.musxi.player.widget

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tech.musxi.core.lyrics.LyricLine
import tech.musxi.core.lyrics.LyricsState
import tech.musxi.core.lyrics.LyricsStatus
import tech.musxi.core.account.Platform
import tech.musxi.core.library.MediaKey
import tech.musxi.core.library.SongSummary
import tech.musxi.core.localaudio.LocalAudioItem
import tech.musxi.core.localaudio.LocalAudioLibraryState
import tech.musxi.core.localaudio.LocalAudioMetadata
import tech.musxi.core.localaudio.LocalAudioProgress
import tech.musxi.core.localaudio.LocalImportMode
import tech.musxi.core.localaudio.SavedLocalAudioEntry
import tech.musxi.core.localaudio.SavedLocalAudioQueue
import tech.musxi.core.playback.PlaybackJournalState
import tech.musxi.core.playback.SavedPlaybackQueue
import tech.musxi.playback.PlaybackState
import tech.musxi.player.R
import tech.musxi.player.design.DesignTestApplication

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = DesignTestApplication::class)
class PlaybackWidgetTest {
    private val queueKey = MediaKey(Platform.QQ, "123")
    private val sourceKey = MediaKey(Platform.NETEASE, "source-123")

    @Test
    fun idlePlaybackMapsToCalmPlaceholderSnapshot() {
        val snapshot = widgetSnapshotOf(PlaybackState(), LyricsState())
        assertFalse(snapshot.active)
        assertFalse(snapshot.playing)
        assertFalse(snapshot.playWhenReady)
        assertFalse(snapshot.hasPrevious)
        assertFalse(snapshot.hasNext)
        assertEquals("Musxi", snapshot.title)
        assertEquals("点按打开播放器", snapshot.subtitle)
        assertNull(snapshot.lyricLine)
        assertNull(snapshot.mediaId)
    }

    @Test
    fun activePlaybackProjectsCurrentTimedLyricAndSkipsBlankInterludes() {
        val lyrics = LyricsState(
            queueKey = queueKey,
            sourceKey = sourceKey,
            status = LyricsStatus.TIMED,
            lines = listOf(
                LyricLine(0L, "   "),
                LyricLine(5_000L, "故事的小黄花"),
                LyricLine(12_000L, "从出生那年就飘着"),
            ),
            activeIndex = 1,
        )
        val playing = PlaybackState(
            connected = true,
            mediaId = queueKey.stableId,
            title = "晴天",
            artist = "周杰伦",
            positionMs = 13_500L,
            playing = true,
            buffering = false,
            playWhenReady = true,
            hasPrevious = true,
            hasNext = true,
            coverUrl = "https://example.com/cover.jpg",
            sourceKey = sourceKey,
        )
        val snapshot = widgetSnapshotOf(playing, lyrics)
        assertTrue(snapshot.active)
        assertTrue(snapshot.playing)
        assertTrue(snapshot.playWhenReady)
        assertTrue(snapshot.hasPrevious)
        assertTrue(snapshot.hasNext)
        assertEquals(queueKey.stableId, snapshot.mediaId)
        assertEquals("晴天", snapshot.title)
        assertEquals("周杰伦", snapshot.subtitle)
        assertEquals("从出生那年就飘着", snapshot.lyricLine)
        assertEquals("https://example.com/cover.jpg", snapshot.coverUrl)

        val duringInterlude = widgetSnapshotOf(playing.copy(positionMs = 2_000L), lyrics)
        assertNull(duringInterlude.lyricLine)
    }

    @Test
    fun staleQueueOrSourceLyricsNeverLeakIntoWidget() {
        val lyrics = LyricsState(
            queueKey = queueKey,
            sourceKey = sourceKey,
            status = LyricsStatus.TIMED,
            lines = listOf(LyricLine(0L, "旧歌词")),
            offsetMs = 0L,
        )
        val playback = PlaybackState(
            connected = true,
            mediaId = queueKey.stableId,
            title = "晴天",
            positionMs = 5_000L,
            playing = true,
            playWhenReady = true,
            sourceKey = sourceKey,
        )

        assertNull(widgetSnapshotOf(
            playback.copy(mediaId = MediaKey(Platform.QQ, "next").stableId),
            lyrics,
        ).lyricLine)
        assertNull(widgetSnapshotOf(
            playback.copy(sourceKey = MediaKey(Platform.KUGOU, "other-source")),
            lyrics,
        ).lyricLine)
        assertNull(widgetSnapshotOf(playback, lyrics.copy(queueKey = null)).lyricLine)
    }

    @Test
    fun widgetLyricsUseSharedOffsetAndHideBeforeFirstLine() {
        val lyrics = LyricsState(
            queueKey = queueKey,
            sourceKey = sourceKey,
            status = LyricsStatus.TIMED,
            lines = listOf(
                LyricLine(3_000L, "第一行"),
                LyricLine(5_000L, "第二行"),
            ),
            offsetMs = 2_000L,
        )
        val playback = PlaybackState(
            connected = true,
            mediaId = queueKey.stableId,
            title = "晴天",
            positionMs = 2_999L,
            playing = true,
            playWhenReady = true,
            sourceKey = sourceKey,
        )

        assertNull(widgetSnapshotOf(playback, lyrics).lyricLine)
        assertEquals("第一行", widgetSnapshotOf(playback.copy(positionMs = 5_000L), lyrics).lyricLine)
    }

    @Test
    fun bufferingKeepsPlayWhenReadyForTheWidgetAction() {
        val snapshot = widgetSnapshotOf(
            PlaybackState(
                connected = true,
                mediaId = queueKey.stableId,
                title = "晴天",
                playing = false,
                buffering = true,
                playWhenReady = true,
                sourceKey = sourceKey,
            ),
            LyricsState(),
        )

        assertFalse(snapshot.playing)
        assertTrue(snapshot.playWhenReady)
    }

    @Test
    fun localPlaybackDoesNotFallBackToRemoteCoverWhenArtworkIsOff() {
        val local = LocalAudioItem(
            id = "2f0d8f4e-1a9b-4c3d-8e7f-0a1b2c3d4e5f",
            metadata = LocalAudioMetadata(fileName = "晴天.flac", title = "晴天"),
            mode = LocalImportMode.COPY,
            addedAtMs = 0L,
        )
        val playback = PlaybackState(
            mediaId = "local:${local.id}",
            localAudio = local,
            title = "晴天",
            coverUrl = "https://example.com/stale-cover.jpg",
        )

        assertNull(widgetSnapshotOf(playback, LyricsState()).coverUrl)
    }

    @Test
    fun widgetHeightThresholdSwitchesCompactAndExpandedCleanly() {
        assertFalse(isExpandedWidgetHeight(56))
        assertFalse(isExpandedWidgetHeight(137))
        assertTrue(isExpandedWidgetHeight(138))
        assertTrue(isExpandedWidgetHeight(160))
    }

    @Test
    fun renderWidgetCoverBitmapHandlesSourceAndPlaceholder() {
        val src = Bitmap.createBitmap(80, 60, Bitmap.Config.ARGB_8888)
        try {
            val fromSource = renderWidgetCoverBitmap(src, "晴天", sizePx = 128)
            val fromPlaceholder = renderWidgetCoverBitmap(null, "晴天", sizePx = 128)
            try {
                assertEquals(128, fromSource.width)
                assertEquals(128, fromSource.height)
                assertEquals(128, fromPlaceholder.width)
                assertEquals(128, fromPlaceholder.height)
            } finally {
                fromSource.recycle()
                fromPlaceholder.recycle()
            }
        } finally {
            src.recycle()
        }
    }

    @Test
    fun buildWidgetRemoteViewsRendersCompactAndExpandedLayoutsWithLyricsVisibility() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cover = renderWidgetCoverBitmap(null, "晴天", sizePx = 128)
        try {
            val withLyric = PlaybackWidgetSnapshot(
                title = "晴天",
                subtitle = "周杰伦",
                lyricLine = "故事的小黄花",
                coverUrl = null,
                coverSeed = "晴天",
                playing = true,
                active = true,
            )
            val expandedViews = buildWidgetRemoteViews(context, withLyric, expanded = true, coverBitmap = cover)
            val expandedRoot = expandedViews.apply(context, FrameLayout(context))
            assertEquals("晴天", expandedRoot.findViewById<TextView>(R.id.widget_title).text.toString())
            assertEquals("周杰伦", expandedRoot.findViewById<TextView>(R.id.widget_subtitle).text.toString())
            val lyricView = expandedRoot.findViewById<TextView>(R.id.widget_lyric)
            assertEquals(View.VISIBLE, lyricView.visibility)
            assertEquals("故事的小黄花", lyricView.text.toString())

            val withoutLyric = withLyric.copy(lyricLine = null)
            val hiddenLyricRoot = buildWidgetRemoteViews(context, withoutLyric, expanded = true, coverBitmap = cover)
                .apply(context, FrameLayout(context))
            assertEquals(View.GONE, hiddenLyricRoot.findViewById<TextView>(R.id.widget_lyric).visibility)

            val compactRoot = buildWidgetRemoteViews(context, withLyric, expanded = false, coverBitmap = cover)
                .apply(context, FrameLayout(context))
            assertEquals("晴天", compactRoot.findViewById<TextView>(R.id.widget_title).text.toString())
            assertNull(compactRoot.findViewById(R.id.widget_lyric))
        } finally {
            cover.recycle()
        }
    }

    @Test
    fun shellLaunchActionRoundTripsAndPublishesFourDynamicShortcuts() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        for (action in ShellLaunchAction.entries) {
            val intent = createShellLaunchIntent(context, action)
            assertEquals(action, parseShellLaunchAction(intent))
        }
        assertNull(parseShellLaunchAction(Intent()))
        assertNull(parseShellLaunchAction(Intent().putExtra(ShellLaunchAction.EXTRA_LAUNCH_ACTION, "unknown")))

        MusxiShortcuts.publish(context)
        val manager = requireNotNull(context.getSystemService(ShortcutManager::class.java))
        val ordered = manager.dynamicShortcuts.sortedBy { it.rank }
        assertEquals(
            listOf(
                "musxi_shortcut_resume",
                "musxi_shortcut_search",
                "musxi_shortcut_local",
                "musxi_shortcut_scan_pc",
            ),
            ordered.map { it.id },
        )
        assertEquals(
            listOf(
                ShellLaunchAction.RESUME_PLAYER,
                ShellLaunchAction.OPEN_SEARCH,
                ShellLaunchAction.OPEN_LOCAL_AUDIO,
                ShellLaunchAction.SCAN_PC_LOGIN,
            ),
            ordered.map { parseShellLaunchAction(it.intent) },
        )
    }

    @Test
    fun widgetAppearanceStorePersistsAndRendersAllFourStylesAndThreeSizes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        WidgetAppearanceStore.resetForTest()
        val initial = WidgetAppearanceStore.load(context)
        assertEquals(WidgetStyle.COVER_GLOW, initial.style)

        val updated = WidgetAppearanceConfig(
            style = WidgetStyle.FROSTED_GLASS,
            transparency = WidgetTransparency.SHEER,
            showLyrics = false,
        )
        WidgetAppearanceStore.update(context, updated)
        WidgetAppearanceStore.resetForTest()
        assertEquals(updated, WidgetAppearanceStore.load(context))

        val src = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
        try {
            for (style in WidgetStyle.entries) {
                for (dark in listOf(false, true)) {
                    val cfg = updated.copy(style = style)
                    val backdrop = renderWidgetBackdropBitmap(cfg, dark = dark, source = src, seed = "晴天")
                    val square = renderSquareWidgetArtworkBitmap(cfg, dark = dark, source = src, seed = "晴天")
                    try {
                        assertEquals(320, backdrop.width)
                        assertEquals(160, backdrop.height)
                        assertEquals(220, square.width)
                        assertEquals(220, square.height)
                    } finally {
                        backdrop.recycle()
                        square.recycle()
                    }
                }
            }

            val snapshot = PlaybackWidgetSnapshot(
                title = "晴天",
                subtitle = "周杰伦",
                lyricLine = "故事的小黄花",
                coverUrl = null,
                coverSeed = "晴天",
                playing = true,
                active = true,
                playWhenReady = true,
                hasPrevious = true,
                hasNext = true,
                mediaId = queueKey.stableId,
            )
            val squareBitmap = renderSquareWidgetArtworkBitmap(updated, dark = false, source = null, seed = "晴天")
            try {
                val squareRoot = buildSquareWidgetRemoteViews(context, snapshot, squareBitmap)
                    .apply(context, FrameLayout(context))
                assertEquals("晴天", squareRoot.findViewById<TextView>(R.id.widget_title).text.toString())
                assertEquals("周杰伦", squareRoot.findViewById<TextView>(R.id.widget_subtitle).text.toString())
                assertNotNull(squareRoot.findViewById<ImageView>(R.id.widget_cover))
                assertNull(squareRoot.findViewById(R.id.widget_btn_prev))
            } finally {
                squareBitmap.recycle()
            }
        } finally {
            src.recycle()
            WidgetAppearanceStore.update(context, WidgetAppearanceConfig())
        }
    }

    @Test
    fun requestPinMusxiWidgetHandlesAllSizesSafelyUnderRobolectric() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        for (size in WidgetSizeKind.entries) {
            assertFalse(requestPinMusxiWidget(context, size))
        }
        WidgetPinFeedback.resetForTest()
        assertEquals(0, WidgetPinFeedback.pinnedCount.value)
        WidgetPinFeedback.notifyPinned()
        assertEquals(1, WidgetPinFeedback.pinnedCount.value)
        WidgetPinFeedback.resetForTest()
    }

    @Test
    fun idlePlaybackInheritsNewestResumeStateAcrossOnlineAndLocalWithFormatting() {
        val onlineSong = SongSummary(
            key = MediaKey(Platform.NETEASE, "n-1"),
            title = "晴天",
            artists = listOf("周杰伦"),
            album = "叶惠美",
            durationMs = 269_000L,
            coverUrl = "https://example.com/qingtian.jpg",
        )
        val onlineSaved = SavedPlaybackQueue(
            songs = listOf(onlineSong),
            index = 0,
            positionMs = 88_000L,
            repeatMode = "ALL",
            shuffleEnabled = false,
            savedAtEpochMs = 2_000L,
        )
        val localId = "11111111-1111-1111-1111-111111111111"
        val localItem = LocalAudioItem(
            id = localId,
            metadata = LocalAudioMetadata(fileName = "rain.flac", title = "夜雨声", creator = "本地精选"),
            mode = LocalImportMode.REFERENCE,
            addedAtMs = 1_000L,
        )
        val localQueueNewer = SavedLocalAudioQueue(
            folderId = null,
            entries = listOf(
                SavedLocalAudioEntry(
                    audioId = localId,
                    sourceVersion = "0".repeat(64),
                    positionMs = 3_725_000L,
                )
            ),
            index = 0,
            positionMs = 3_725_000L,
            repeatMode = "ALL",
            shuffleEnabled = false,
            shuffleOrder = listOf(0),
            continuePlayback = true,
            savedAtEpochMs = 5_000L,
        )
        val journals = mapOf(
            Platform.NETEASE to PlaybackJournalState(queue = onlineSaved, accountVerified = true),
            Platform.KUGOU to PlaybackJournalState(),
            Platform.QQ to PlaybackJournalState(),
        )
        val library = LocalAudioLibraryState(items = listOf(localItem))
        val olderLocal = localWidgetResumeOf(localQueueNewer.copy(savedAtEpochMs = 1_000L), library) { "/tmp/art.png" }
        val pickedOnline = pickLatestWidgetResume(journals, olderLocal)
        assertNotNull(pickedOnline)
        assertEquals("晴天", pickedOnline!!.title)
        assertEquals(WidgetResumeSource.Online(Platform.NETEASE), pickedOnline.source)

        val savedLocal = localQueueNewer.copy(savedAtEpochMs = 1_000L)
        val latestProgress = LocalAudioProgress(localId, 119_000L, false, 3_000L)
        val latestLibrary = library.copy(progress = listOf(latestProgress))
        val updatedLocal = localWidgetResumeOf(savedLocal, latestLibrary) { null }
        assertEquals(119_000L, updatedLocal?.positionMs)
        assertEquals(3_000L, updatedLocal?.savedAtEpochMs)
        val latestResume = pickLatestWidgetResume(journals, updatedLocal)
        assertEquals(WidgetResumeSource.Local, latestResume?.source)
        assertEquals("上次听到 01:59", widgetSnapshotOf(PlaybackState(), LyricsState(), resume = latestResume).resumeHint)
        val completedLocal = localWidgetResumeOf(savedLocal, library.copy(progress = listOf(latestProgress.copy(completed = true)))) { null }
        assertEquals(0L, completedLocal?.positionMs)
        val untouched = localWidgetResumeOf(savedLocal.copy(useStoredProgress = false), latestLibrary) { null }
        assertEquals(savedLocal.positionMs, untouched?.positionMs)

        val newerLocal = localWidgetResumeOf(localQueueNewer, library) { "/tmp/local-art.png" }
        val pickedLocal = pickLatestWidgetResume(journals, newerLocal)
        assertNotNull(pickedLocal)
        assertEquals("夜雨声", pickedLocal!!.title)
        assertEquals(WidgetResumeSource.Local, pickedLocal.source)
        assertEquals("/tmp/local-art.png", pickedLocal.coverUrl)

        val idleSnapshot = widgetSnapshotOf(PlaybackState(), LyricsState(), resume = pickedOnline)
        assertTrue(idleSnapshot.active)
        assertFalse(idleSnapshot.playing)
        assertNull(idleSnapshot.mediaId)
        assertEquals("上次听到 01:28", idleSnapshot.lyricLine)
        assertEquals("上次听到 01:28", idleSnapshot.resumeHint)
        assertEquals("1:02:05", formatWidgetPosition(3_725_000L))

        val context = ApplicationProvider.getApplicationContext<Context>()
        val cover = renderWidgetCoverBitmap(source = null, seed = idleSnapshot.coverSeed)
        val squareArtwork = renderSquareWidgetArtworkBitmap(WidgetAppearanceConfig(), dark = false, source = null, seed = idleSnapshot.coverSeed)
        try {
            val compact = buildWidgetRemoteViews(
                context,
                idleSnapshot,
                expanded = false,
                coverBitmap = cover,
                appearance = WidgetAppearanceConfig(showLyrics = false),
            ).apply(context, FrameLayout(context))
            assertEquals("周杰伦 · 上次听到 01:28", compact.findViewById<TextView>(R.id.widget_subtitle).text.toString())

            val expanded = buildWidgetRemoteViews(
                context,
                idleSnapshot,
                expanded = true,
                coverBitmap = cover,
                appearance = WidgetAppearanceConfig(showLyrics = false),
            ).apply(context, FrameLayout(context))
            val lyricView = expanded.findViewById<TextView>(R.id.widget_lyric)
            assertEquals(View.VISIBLE, lyricView.visibility)
            assertEquals("上次听到 01:28", lyricView.text.toString())

            val square = buildSquareWidgetRemoteViews(context, idleSnapshot, squareArtwork)
                .apply(context, FrameLayout(context))
            assertEquals("上次听到 01:28", square.findViewById<TextView>(R.id.widget_subtitle).text.toString())
        } finally {
            cover.recycle()
            squareArtwork.recycle()
        }
    }
}
