package tech.musxi.player.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.musxi.core.playback.SourceSelectionPhase
import tech.musxi.core.settings.ThemeMode
import tech.musxi.player.MusxiApplication
import tech.musxi.player.R

/**
 * Shared AppWidgetProvider base connecting home-screen widget lifecycle events to
 * [PlaybackWidgetSync]. Unused widget types add zero polling or memory overhead.
 */
abstract class BaseMusxiWidgetProvider(
    internal val fixedSize: WidgetSizeKind? = null,
) : AppWidgetProvider() {

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        (context.applicationContext as? MusxiApplication)?.let(PlaybackWidgetSync::ensureStarted)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        val manager = AppWidgetManager.getInstance(context)
        if (manager == null || !PlaybackWidgetSync.hasAnyWidgets(context, manager)) {
            PlaybackWidgetSync.stop()
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val app = context.applicationContext as? MusxiApplication
        if (app != null) {
            PlaybackWidgetSync.ensureStarted(app)
            PlaybackWidgetSync.refreshNow(app)
        } else {
            val idle = PlaybackWidgetSnapshot(
                title = context.getString(R.string.widget_idle_title),
                subtitle = context.getString(R.string.widget_idle_subtitle),
                lyricLine = null,
                coverUrl = null,
                coverSeed = "Musxi",
                playing = false,
                active = false,
            )
            val appearance = WidgetAppearanceStore.load(context)
            val dark = resolveWidgetDark(context, ThemeMode.SYSTEM)
            when (fixedSize) {
                WidgetSizeKind.COMPACT_4X1 -> pushCardsForProvider(context, appWidgetManager, appWidgetIds, idle, null, forcedExpanded = false, appearance, dark)
                WidgetSizeKind.SQUARE_2X2 -> pushSquareForProvider(context, appWidgetManager, appWidgetIds, idle, null, appearance, dark)
                WidgetSizeKind.EXPANDED_4X2, null -> pushCardsForProvider(context, appWidgetManager, appWidgetIds, idle, null, forcedExpanded = null, appearance, dark)
            }
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        val app = context.applicationContext as? MusxiApplication ?: return
        PlaybackWidgetSync.ensureStarted(app)
        PlaybackWidgetSync.refreshNow(app)
    }
}

/** 4×2 lyric & playback widget (adapts cleanly down to 4×1 when resized shorter). */
class MusxiPlaybackWidgetProvider : BaseMusxiWidgetProvider(fixedSize = null)

/** Dedicated 4×1 compact playback bar widget. */
class MusxiCompactWidgetProvider : BaseMusxiWidgetProvider(fixedSize = WidgetSizeKind.COMPACT_4X1)

/** Dedicated 2×2 full-bleed vinyl cover & floating play control widget. */
class MusxiSquareWidgetProvider : BaseMusxiWidgetProvider(fixedSize = WidgetSizeKind.SQUARE_2X2)

/**
 * Lazy process-scoped observer bridging [MusxiApplication.playback], [MusxiApplication.lyrics],
 * and [WidgetAppearanceStore] to all active home-screen widgets (4×1, 4×2, 2×2).
 */
object PlaybackWidgetSync {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectorJob: Job? = null
    private var coverJob: Job? = null
    private var cachedCoverKey: String? = null
    private var cachedCoverBitmap: Bitmap? = null
    private var loadingCoverKey: String? = null
    private var retryAt = 0L
    private var latestInput: WidgetSyncFrame? = null

    internal data class WidgetSyncFrame(
        val snapshot: PlaybackWidgetSnapshot,
        val appearance: WidgetAppearanceConfig,
        val themeMode: ThemeMode,
    )

    fun hasAnyWidgets(context: Context, manager: AppWidgetManager): Boolean =
        cardIds(context, manager).isNotEmpty() ||
            compactIds(context, manager).isNotEmpty() ||
            squareIds(context, manager).isNotEmpty()

    fun ensureStarted(app: MusxiApplication) {
        val manager = AppWidgetManager.getInstance(app) ?: return
        if (!hasAnyWidgets(app, manager)) {
            stop()
            return
        }
        if (collectorJob?.isActive == true) return
        app.playbackJournal.accountChanged()
        app.localAudioPlayback.ensureJournalLoaded()
        val styleFlow = WidgetAppearanceStore.flow(app)
        val resumeFlow = combine(
            app.playbackJournal.state,
            app.localAudioPlayback.savedQueue,
            app.localAudio.state,
        ) { onlineJournals, localSaved, localState ->
            val localCandidate = localWidgetResumeOf(localSaved, localState) { item ->
                app.localAudio.displayArtworkFile(item)?.absolutePath
            }
            pickLatestWidgetResume(onlineJournals, localCandidate)
        }
        val stateAndStyleFlow = combine(
            app.playback.state,
            app.lyrics.state,
            app.sourceSelection.state,
            styleFlow,
            app.settings,
        ) { playback, lyrics, source, appearance, appSettings ->
            listOf<Any?>(playback, lyrics, source, appearance, appSettings.themeMode)
        }
        collectorJob = scope.launch {
            combine(
                stateAndStyleFlow,
                app.localAudio.artworkMode,
                resumeFlow,
            ) { coreList, _, resume ->
                val playback = coreList[0] as tech.musxi.playback.PlaybackState
                val lyrics = coreList[1] as tech.musxi.core.lyrics.LyricsState
                val source = coreList[2] as tech.musxi.core.playback.SourceSelectionState
                val appearance = coreList[3] as WidgetAppearanceConfig
                val themeMode = coreList[4] as ThemeMode
                val localArt = playback.localAudio?.let(app.localAudio::displayArtworkFile)?.absolutePath
                val snapshot = widgetSnapshotOf(
                    playback = playback,
                    lyrics = lyrics,
                    localArtworkPath = localArt,
                    sourceWaiting = source.phase.blocksWidgetLyrics(),
                    resume = resume,
                )
                WidgetSyncFrame(snapshot, appearance, themeMode)
            }.distinctUntilChanged().collect { frame ->
                if (!hasAnyWidgets(app, manager)) {
                    stop()
                    return@collect
                }
                applyFrame(app, manager, frame)
            }
        }
    }

    fun refreshNow(app: MusxiApplication) {
        val manager = AppWidgetManager.getInstance(app) ?: return
        if (!hasAnyWidgets(app, manager)) return
        app.playbackJournal.accountChanged()
        app.localAudioPlayback.ensureJournalLoaded()
        val playback = app.playback.state.value
        val localArt = playback.localAudio?.let(app.localAudio::displayArtworkFile)?.absolutePath
        val snapshot = widgetSnapshotOf(
            playback = playback,
            lyrics = app.lyrics.state.value,
            localArtworkPath = localArt,
            sourceWaiting = app.sourceSelection.state.value.phase.blocksWidgetLyrics(),
            resume = currentWidgetResumeCandidate(app),
        )
        val appearance = WidgetAppearanceStore.load(app)
        val themeMode = app.settings.value.themeMode
        applyFrame(app, manager, WidgetSyncFrame(snapshot, appearance, themeMode))
    }

    fun stop() {
        collectorJob?.cancel()
        collectorJob = null
        coverJob?.cancel()
        coverJob = null
        cachedCoverKey = null
        cachedCoverBitmap = null
        loadingCoverKey = null
        retryAt = 0L
        latestInput = null
    }

    private fun applyFrame(
        app: MusxiApplication,
        manager: AppWidgetManager,
        frame: WidgetSyncFrame,
    ) {
        val coverKey = frame.snapshot.coverUrl
        latestInput = frame
        if (loadingCoverKey != coverKey) {
            coverJob?.cancel()
            loadingCoverKey = null
            retryAt = 0L
        }
        val dark = resolveWidgetDark(app, frame.themeMode)
        if (coverKey == null) {
            cachedCoverKey = null
            cachedCoverBitmap = null
            pushAllProviders(app, manager, frame.snapshot, coverBitmap = null, frame.appearance, dark)
            return
        }
        if (coverKey == cachedCoverKey && cachedCoverBitmap != null) {
            pushAllProviders(app, manager, frame.snapshot, coverBitmap = cachedCoverBitmap, frame.appearance, dark)
            return
        }
        pushAllProviders(app, manager, frame.snapshot, coverBitmap = null, frame.appearance, dark)
        if (loadingCoverKey == coverKey && (coverJob?.isActive == true || SystemClock.elapsedRealtime() < retryAt)) return
        loadingCoverKey = coverKey
        coverJob = scope.launch {
            val decoded = withContext(Dispatchers.IO) {
                runCatching {
                    val req = ImageRequest.Builder(app)
                        .data(coverKey)
                        .size(220)
                        .allowHardware(false)
                        .build()
                    SingletonImageLoader.get(app).execute(req).image?.toBitmap()
                }.getOrNull()
            }
            val current = latestInput?.takeIf { it.snapshot.coverUrl == coverKey } ?: return@launch
            if (decoded != null) {
                cachedCoverKey = coverKey
                cachedCoverBitmap = decoded
                if (hasAnyWidgets(app, manager)) {
                    pushAllProviders(
                        app,
                        manager,
                        current.snapshot,
                        coverBitmap = decoded,
                        appearance = current.appearance,
                        dark = resolveWidgetDark(app, current.themeMode),
                    )
                }
            } else {
                retryAt = SystemClock.elapsedRealtime() + 15_000L
            }
        }
    }

    private fun cardIds(context: Context, manager: AppWidgetManager): IntArray =
        manager.getAppWidgetIds(ComponentName(context, MusxiPlaybackWidgetProvider::class.java))

    private fun compactIds(context: Context, manager: AppWidgetManager): IntArray =
        manager.getAppWidgetIds(ComponentName(context, MusxiCompactWidgetProvider::class.java))

    private fun squareIds(context: Context, manager: AppWidgetManager): IntArray =
        manager.getAppWidgetIds(ComponentName(context, MusxiSquareWidgetProvider::class.java))

    private fun pushAllProviders(
        context: Context,
        manager: AppWidgetManager,
        snapshot: PlaybackWidgetSnapshot,
        coverBitmap: Bitmap?,
        appearance: WidgetAppearanceConfig,
        dark: Boolean,
    ) {
        val responsiveIds = cardIds(context, manager)
        if (responsiveIds.isNotEmpty()) {
            pushCardsForProvider(context, manager, responsiveIds, snapshot, coverBitmap, forcedExpanded = null, appearance, dark)
        }
        val fixedCompact = compactIds(context, manager)
        if (fixedCompact.isNotEmpty()) {
            pushCardsForProvider(context, manager, fixedCompact, snapshot, coverBitmap, forcedExpanded = false, appearance, dark)
        }
        val fixedSquare = squareIds(context, manager)
        if (fixedSquare.isNotEmpty()) {
            pushSquareForProvider(context, manager, fixedSquare, snapshot, coverBitmap, appearance, dark)
        }
    }
}

internal fun currentWidgetResumeCandidate(app: MusxiApplication): WidgetResumeCandidate? {
    val localCandidate = localWidgetResumeOf(
        saved = app.localAudioPlayback.savedQueue.value,
        library = app.localAudio.state.value,
    ) { item -> app.localAudio.displayArtworkFile(item)?.absolutePath }
    return pickLatestWidgetResume(app.playbackJournal.state.value, localCandidate)
}

private fun SourceSelectionPhase.blocksWidgetLyrics() =
    this == SourceSelectionPhase.SEARCHING || this == SourceSelectionPhase.CHOOSING || this == SourceSelectionPhase.FAILED

internal fun pushSnapshotToWidgets(
    context: Context,
    manager: AppWidgetManager,
    ids: IntArray,
    snapshot: PlaybackWidgetSnapshot,
    coverBitmap: Bitmap?,
) {
    val appearance = WidgetAppearanceStore.load(context)
    val dark = resolveWidgetDark(context, ThemeMode.SYSTEM)
    pushCardsForProvider(context, manager, ids, snapshot, coverBitmap, forcedExpanded = null, appearance, dark)
}

private fun pushCardsForProvider(
    context: Context,
    manager: AppWidgetManager,
    ids: IntArray,
    snapshot: PlaybackWidgetSnapshot,
    coverBitmap: Bitmap?,
    forcedExpanded: Boolean?,
    appearance: WidgetAppearanceConfig,
    dark: Boolean,
) {
    val renderedCover = renderWidgetCoverBitmap(source = coverBitmap, seed = snapshot.coverSeed)
    var compactBackdrop: Bitmap? = null
    var expandedBackdrop: Bitmap? = null
    try {
        for (id in ids) {
            val expanded = forcedExpanded ?: run {
                val options = manager.getAppWidgetOptions(id)
                val minHeightDp = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0) ?: 0
                isExpandedWidgetHeight(minHeightDp)
            }
            val backdrop = if (expanded) {
                expandedBackdrop ?: renderWidgetBackdropBitmap(
                    config = appearance,
                    dark = dark,
                    source = coverBitmap,
                    seed = snapshot.coverSeed,
                    widthPx = 320,
                    heightPx = 160,
                    cornerRadiusPx = 42f,
                ).also { expandedBackdrop = it }
            } else {
                compactBackdrop ?: renderWidgetBackdropBitmap(
                    config = appearance,
                    dark = dark,
                    source = coverBitmap,
                    seed = snapshot.coverSeed,
                    widthPx = 320,
                    heightPx = 84,
                    cornerRadiusPx = 34f,
                ).also { compactBackdrop = it }
            }
            val views = buildWidgetRemoteViews(
                context = context,
                snapshot = snapshot,
                expanded = expanded,
                coverBitmap = renderedCover,
                appearance = appearance,
                backdropBitmap = backdrop,
                dark = dark,
            )
            manager.updateAppWidget(id, views)
        }
    } finally {
        renderedCover.recycle()
        compactBackdrop?.recycle()
        expandedBackdrop?.recycle()
    }
}

private fun pushSquareForProvider(
    context: Context,
    manager: AppWidgetManager,
    ids: IntArray,
    snapshot: PlaybackWidgetSnapshot,
    coverBitmap: Bitmap?,
    appearance: WidgetAppearanceConfig,
    dark: Boolean,
) {
    val squareArtwork = renderSquareWidgetArtworkBitmap(
        config = appearance,
        dark = dark,
        source = coverBitmap,
        seed = snapshot.coverSeed,
    )
    try {
        val views = buildSquareWidgetRemoteViews(context, snapshot, squareArtwork)
        for (id in ids) {
            manager.updateAppWidget(id, views)
        }
    } finally {
        squareArtwork.recycle()
    }
}

internal fun buildWidgetRemoteViews(
    context: Context,
    snapshot: PlaybackWidgetSnapshot,
    expanded: Boolean,
    coverBitmap: Bitmap,
    appearance: WidgetAppearanceConfig = WidgetAppearanceConfig(),
    backdropBitmap: Bitmap? = null,
    dark: Boolean = false,
): RemoteViews {
    val layoutId = if (expanded) R.layout.widget_playback_expanded else R.layout.widget_playback_compact
    val lightInk = widgetUsesLightInk(appearance.style, dark)
    val primaryColor = if (lightInk) Color.rgb(245, 247, 250) else Color.rgb(23, 25, 28)
    val secondaryColor = if (lightInk) Color.argb(198, 226, 232, 240) else Color.rgb(98, 104, 112)
    val lyricColor = if (lightInk) Color.argb(228, 214, 230, 248) else Color.rgb(59, 95, 138)
    val controlTint = if (lightInk) Color.rgb(236, 240, 246) else Color.rgb(44, 49, 56)
    val playPillBg = if (lightInk) Color.rgb(245, 247, 250) else Color.rgb(23, 25, 28)
    val playIconTint = if (lightInk) Color.rgb(22, 24, 29) else Color.WHITE

    val compactSubtitle = if (!expanded && snapshot.resumeHint != null && snapshot.subtitle.isNotBlank()) {
        "${snapshot.subtitle} · ${snapshot.resumeHint}"
    } else {
        snapshot.subtitle
    }
    val showExpandedNote = !snapshot.lyricLine.isNullOrBlank() && (appearance.showLyrics || snapshot.resumeHint != null)

    return RemoteViews(context.packageName, layoutId).apply {
        if (backdropBitmap != null) {
            setImageViewBitmap(R.id.widget_bg, backdropBitmap)
        }
        setTextViewText(R.id.widget_title, snapshot.title)
        setTextViewText(R.id.widget_subtitle, compactSubtitle)
        setTextColor(R.id.widget_title, primaryColor)
        setTextColor(R.id.widget_subtitle, secondaryColor)
        setImageViewBitmap(R.id.widget_cover, coverBitmap)
        setInt(R.id.widget_play_pill, "setColorFilter", playPillBg)
        setInt(R.id.widget_btn_play_pause, "setColorFilter", playIconTint)
        setInt(R.id.widget_btn_prev, "setColorFilter", controlTint)
        setInt(R.id.widget_btn_next, "setColorFilter", controlTint)
        setImageViewResource(
            R.id.widget_btn_play_pause,
            if (snapshot.playWhenReady) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
        )
        if (expanded) {
            if (showExpandedNote) {
                setViewVisibility(R.id.widget_lyric, View.VISIBLE)
                setTextViewText(R.id.widget_lyric, snapshot.lyricLine)
                setTextColor(R.id.widget_lyric, lyricColor)
            } else {
                setViewVisibility(R.id.widget_lyric, View.GONE)
            }
        }
        bindCommonWidgetActions(context, snapshot, hasPrevNext = true)
    }
}

internal fun buildSquareWidgetRemoteViews(
    context: Context,
    snapshot: PlaybackWidgetSnapshot,
    squareArtworkBitmap: Bitmap,
): RemoteViews = RemoteViews(context.packageName, R.layout.widget_playback_square).apply {
    setImageViewBitmap(R.id.widget_cover, squareArtworkBitmap)
    setTextViewText(R.id.widget_title, snapshot.title)
    setTextViewText(R.id.widget_subtitle, snapshot.resumeHint ?: snapshot.subtitle)
    setInt(R.id.widget_play_pill, "setColorFilter", Color.argb(232, 248, 250, 252))
    setInt(R.id.widget_btn_play_pause, "setColorFilter", Color.rgb(20, 22, 28))
    setImageViewResource(
        R.id.widget_btn_play_pause,
        if (snapshot.playWhenReady) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
    )
    bindCommonWidgetActions(context, snapshot, hasPrevNext = false)
}

private fun RemoteViews.bindCommonWidgetActions(
    context: Context,
    snapshot: PlaybackWidgetSnapshot,
    hasPrevNext: Boolean,
) {
    val openAppIntent = PendingIntent.getActivity(
        context,
        100,
        createShellLaunchIntent(context, ShellLaunchAction.OPEN_PLAYER),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    val resumeAppIntent = PendingIntent.getActivity(
        context,
        101,
        createShellLaunchIntent(context, ShellLaunchAction.RESUME_PLAYER),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    setOnClickPendingIntent(R.id.widget_root, openAppIntent)
    setOnClickPendingIntent(R.id.widget_cover, openAppIntent)
    val mediaId = snapshot.mediaId
    val canPlay = mediaId != null
    setContentDescription(
        R.id.widget_btn_play_pause,
        context.getString(if (snapshot.playWhenReady) R.string.widget_action_pause else R.string.widget_action_play),
    )
    setOnClickPendingIntent(
        R.id.widget_btn_play_pause,
        when {
            mediaId != null -> controlPendingIntent(
                context,
                if (snapshot.playWhenReady) DesktopPlaybackReceiver.ACTION_PAUSE else DesktopPlaybackReceiver.ACTION_PLAY,
                mediaId,
            )
            snapshot.resumeSource != null -> resumeAppIntent
            else -> openAppIntent
        },
    )
    if (hasPrevNext) {
        val canPrevious = canPlay && snapshot.hasPrevious
        val canNext = canPlay && snapshot.hasNext
        setBoolean(R.id.widget_btn_prev, "setEnabled", canPrevious)
        setBoolean(R.id.widget_btn_next, "setEnabled", canNext)
        setInt(R.id.widget_btn_prev, "setImageAlpha", if (canPrevious) 242 else 92)
        setInt(R.id.widget_btn_next, "setImageAlpha", if (canNext) 242 else 92)
        setOnClickPendingIntent(
            R.id.widget_btn_prev,
            if (canPrevious) controlPendingIntent(context, DesktopPlaybackReceiver.ACTION_PREVIOUS, requireNotNull(mediaId)) else null,
        )
        setOnClickPendingIntent(
            R.id.widget_btn_next,
            if (canNext) controlPendingIntent(context, DesktopPlaybackReceiver.ACTION_NEXT, requireNotNull(mediaId)) else null,
        )
    }
}

private fun controlPendingIntent(context: Context, action: String, mediaId: String): PendingIntent {
    val intent = Intent(context, DesktopPlaybackReceiver::class.java).apply {
        this.action = action
        data = Uri.Builder().scheme("musxi-widget").authority(context.packageName).appendPath(mediaId).build()
    }
    return PendingIntent.getBroadcast(
        context,
        0,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}
