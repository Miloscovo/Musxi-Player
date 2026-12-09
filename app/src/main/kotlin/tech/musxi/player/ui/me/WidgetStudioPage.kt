package tech.musxi.player.ui.me

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import tech.musxi.player.MusxiApplication
import tech.musxi.player.ui.components.MusxiConfirmDialog
import tech.musxi.player.ui.components.SectionCard
import tech.musxi.player.ui.components.SegmentedTabs
import tech.musxi.player.ui.theme.ContinuousRoundedShape
import tech.musxi.player.ui.theme.Space
import tech.musxi.player.widget.PlaybackWidgetSnapshot
import tech.musxi.player.widget.PlaybackWidgetSync
import tech.musxi.player.widget.WidgetAppearanceConfig
import tech.musxi.player.widget.WidgetAppearanceStore
import tech.musxi.player.widget.WidgetPinFeedback
import tech.musxi.player.widget.WidgetSizeKind
import tech.musxi.player.widget.WidgetStyle
import tech.musxi.player.widget.WidgetTransparency
import tech.musxi.player.widget.musxiWidgetIds
import tech.musxi.player.widget.renderSquareWidgetArtworkBitmap
import tech.musxi.player.widget.renderWidgetBackdropBitmap
import tech.musxi.player.widget.renderWidgetCoverBitmap
import tech.musxi.player.widget.requestPinMusxiWidget
import tech.musxi.player.widget.widgetUsesLightInk

private val PreviewStageShape = ContinuousRoundedShape(24.dp)
private val StyleCardShape = ContinuousRoundedShape(16.dp)
private val WidgetCardShape = ContinuousRoundedShape(22.dp)

internal fun defaultWidgetStudioPreview(): PlaybackWidgetSnapshot = PlaybackWidgetSnapshot(
    title = "晴天",
    subtitle = "周杰伦",
    lyricLine = "故事的小黄花 · 从出生那年就飘着",
    coverUrl = null,
    coverSeed = "晴天",
    playing = true,
    active = true,
    playWhenReady = true,
    hasPrevious = true,
    hasNext = true,
)

/**
 * In-app studio for Musxi home-screen widgets: lets the user switch between 4×1 / 4×2 / 2×2
 * layouts, customize card material & transparency to match their wallpaper, preview live with the
 * active track, and pin directly to the launcher in one tap.
 */
@Composable
fun WidgetStudioPage(
    dark: Boolean,
    preview: PlaybackWidgetSnapshot = defaultWidgetStudioPreview(),
    onBack: () -> Unit,
    onNotice: (String) -> Unit = {},
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp,
) {
    val context = LocalContext.current
    val windowInfo = LocalWindowInfo.current
    val cs = MaterialTheme.colorScheme
    val app = context.applicationContext as? MusxiApplication
    val config by WidgetAppearanceStore.flow(context).collectAsState()
    var selectedSize by remember { mutableStateOf(WidgetSizeKind.EXPANDED_4X2) }
    var coverBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var pinCheckToken by remember { mutableIntStateOf(0) }
    var pinBaselineSeq by remember { mutableIntStateOf(0) }
    var pinBaselineIds by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var showPinHelp by remember { mutableStateOf(false) }

    LaunchedEffect(pinCheckToken) {
        if (pinCheckToken == 0) return@LaunchedEffect
        fun pinConfirmed(): Boolean =
            WidgetPinFeedback.pinnedCount.value > pinBaselineSeq ||
                (musxiWidgetIds(context, selectedSize) - pinBaselineIds).isNotEmpty()

        // OEM launchers (such as ColorOS) may launch and auto-dismiss AddItemActivity within
        // tens of milliseconds without actually pinning a widget. Wait for either the pinned
        // broadcast callback or an actual increase in bound widget IDs before treating it as done.
        val lostFocus = withTimeoutOrNull(900L) {
            snapshotFlow { windowInfo.isWindowFocused }.first { !it }
        }
        if (lostFocus != null) {
            withTimeoutOrNull(15_000L) {
                snapshotFlow { windowInfo.isWindowFocused }.first { it }
            }
            if (!pinConfirmed()) {
                withTimeoutOrNull(450L) {
                    snapshotFlow { WidgetPinFeedback.pinnedCount.value }.first { it > pinBaselineSeq }
                }
            }
        } else if (!pinConfirmed()) {
            withTimeoutOrNull(900L) {
                snapshotFlow { WidgetPinFeedback.pinnedCount.value }.first { it > pinBaselineSeq }
            }
        }
        if (pinConfirmed()) {
            onNotice("已将「${selectedSize.label}」添加到桌面")
        } else {
            showPinHelp = true
        }
    }

    LaunchedEffect(preview.coverUrl) {
        val url = preview.coverUrl
        if (url.isNullOrBlank()) {
            coverBitmap = null
            return@LaunchedEffect
        }
        coverBitmap = withContext(Dispatchers.IO) {
            runCatching {
                val req = ImageRequest.Builder(context)
                    .data(url)
                    .size(220)
                    .allowHardware(false)
                    .build()
                SingletonImageLoader.get(context).execute(req).image?.toBitmap()
            }.getOrNull()
        }
    }

    fun applyConfig(next: WidgetAppearanceConfig) {
        WidgetAppearanceStore.update(context, next)
        if (app != null) {
            PlaybackWidgetSync.ensureStarted(app)
            PlaybackWidgetSync.refreshNow(app)
        }
    }

    MeSubPageScaffold(title = "桌面微件", onBack = onBack, bottomInset = bottomInset, modifier = modifier) {
        // Wallpaper-inspired preview stage so frosted glass & cover glow differences are unmistakable.
        WidgetPreviewStage(
            size = selectedSize,
            config = config,
            dark = dark,
            preview = preview,
            sourceCover = coverBitmap,
        )

        Spacer(Modifier.height(Space.section))

        Text("尺寸形态", style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
        Spacer(Modifier.height(8.dp))
        val sizes = WidgetSizeKind.entries
        SegmentedTabs(
            labels = sizes.map { it.label },
            selectedIndex = sizes.indexOf(selectedSize).coerceAtLeast(0),
            onSelect = { idx -> selectedSize = sizes[idx] },
        )

        Spacer(Modifier.height(Space.section))

        Text("卡片质感", style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
        Spacer(Modifier.height(4.dp))
        Text(
            config.style.subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            WidgetStyle.entries.chunked(2).forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    row.forEach { style ->
                        val selected = config.style == style
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .clip(StyleCardShape)
                                .clickable { applyConfig(config.copy(style = style)) },
                            shape = StyleCardShape,
                            color = if (selected) cs.primary.copy(alpha = 0.12f) else cs.surfaceVariant.copy(alpha = 0.45f),
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) cs.primary else cs.outlineVariant.copy(alpha = 0.55f),
                            ),
                        ) {
                            Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                                Text(
                                    style.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (selected) cs.primary else cs.onSurface,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                )
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    when (style) {
                                        WidgetStyle.COVER_GLOW -> "随封面流光取色"
                                        WidgetStyle.FROSTED_GLASS -> "适配壁纸薄磨砂"
                                        WidgetStyle.COVER_MIST -> "封面柔焦雾化铺底"
                                        WidgetStyle.MINIMAL -> "纯净浅纸 / 深墨"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(Space.section))

        SectionCard {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                Text("背景通透度", style = MaterialTheme.typography.bodyMedium, color = cs.onSurface)
                Spacer(Modifier.height(10.dp))
                val levels = WidgetTransparency.entries
                SegmentedTabs(
                    labels = levels.map { it.label },
                    selectedIndex = levels.indexOf(config.transparency).coerceAtLeast(0),
                    onSelect = { idx -> applyConfig(config.copy(transparency = levels[idx])) },
                )
            }
            if (selectedSize == WidgetSizeKind.EXPANDED_4X2) {
                MeDivider()
                MeSwitchRow(
                    "显示实时歌词",
                    config.showLyrics,
                    onCheckedChange = { checked -> applyConfig(config.copy(showLyrics = checked)) },
                    subtitle = "在 4×2 氛围歌词卡中展示当前句歌词",
                )
            }
        }

        Spacer(Modifier.height(Space.section))

        Button(
            onClick = {
                val beforeIds = musxiWidgetIds(context, selectedSize)
                val beforeSeq = WidgetPinFeedback.pinnedCount.value
                val accepted = requestPinMusxiWidget(context, selectedSize)
                if (accepted) {
                    showPinHelp = false
                    pinBaselineIds = beforeIds
                    pinBaselineSeq = beforeSeq
                    pinCheckToken++
                } else {
                    showPinHelp = true
                }
            },
            shape = StyleCardShape,
            modifier = Modifier.fillMaxWidth().height(48.dp),
        ) {
            Text("添加「${selectedSize.label}」到桌面")
        }
    }

    MusxiConfirmDialog(
        visible = showPinHelp,
        title = "尚未添加到桌面",
        body = "系统桌面未完成本次一键添加（ColorOS 等系统桌面常会拦截或主动关闭应用内卡片确认框，也可能是开启了「锁定桌面布局」）。\n\n" +
            "从桌面手动添加：在桌面空白处双指捏合 → 底部「卡片」→ 最底部「插件」→ 找到 Musxi，即可将「${selectedSize.label}」拖入桌面。",
        note = "也可打开系统应用信息页，确认「创建桌面快捷方式」权限已允许。",
        confirmLabel = "打开应用信息",
        onDismiss = { showPinHelp = false },
        onConfirm = {
            showPinHelp = false
            val opened = runCatching {
                val intent = Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", context.packageName, null),
                )
                if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            }.isSuccess
            if (!opened) {
                onNotice("无法打开系统应用信息，请手动前往系统设置检查权限")
            }
        },
    )
}

@Composable
private fun WidgetPreviewStage(
    size: WidgetSizeKind,
    config: WidgetAppearanceConfig,
    dark: Boolean,
    preview: PlaybackWidgetSnapshot,
    sourceCover: Bitmap?,
) {
    val stageGradient = if (dark) {
        listOf(Color(0xFF1F2A38), Color(0xFF33293A), Color(0xFF171E29))
    } else {
        listOf(Color(0xFFD6E2EF), Color(0xFFEBD9DC), Color(0xFFC8D7E8))
    }
    val effectivePreview = if (preview.active) preview else defaultWidgetStudioPreview()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(PreviewStageShape)
            .background(Brush.linearGradient(stageGradient))
            .border(1.dp, Color.White.copy(alpha = if (dark) 0.14f else 0.45f), PreviewStageShape)
            .padding(horizontal = 18.dp, vertical = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        when (size) {
            WidgetSizeKind.COMPACT_4X1 -> WidgetCompactPreview(config, dark, effectivePreview, sourceCover)
            WidgetSizeKind.EXPANDED_4X2 -> WidgetExpandedPreview(config, dark, effectivePreview, sourceCover)
            WidgetSizeKind.SQUARE_2X2 -> WidgetSquarePreview(config, dark, effectivePreview, sourceCover)
        }
    }
}

@Composable
private fun WidgetCompactPreview(
    config: WidgetAppearanceConfig,
    dark: Boolean,
    snapshot: PlaybackWidgetSnapshot,
    sourceCover: Bitmap?,
) {
    val backdrop = remember(config, dark, sourceCover, snapshot.coverSeed) {
        renderWidgetBackdropBitmap(config, dark, sourceCover, snapshot.coverSeed, widthPx = 320, heightPx = 84, cornerRadiusPx = 34f)
            .asImageBitmap()
    }
    val cover = remember(sourceCover, snapshot.coverSeed) {
        renderWidgetCoverBitmap(sourceCover, snapshot.coverSeed, sizePx = 128, cornerRadiusPx = 22f).asImageBitmap()
    }
    val lightInk = widgetUsesLightInk(config.style, dark)
    val titleColor = if (lightInk) Color(0xFFF5F7FA) else Color(0xFF17191C)
    val subColor = if (lightInk) Color(0xC6E2E8F0) else Color(0xFF626870)
    val pillBg = if (lightInk) Color(0xFFF5F7FA) else Color(0xFF17191C)
    val pillIcon = if (lightInk) Color(0xFF16181D) else Color.White

    Box(
        modifier = Modifier.fillMaxWidth().widthIn(max = 340.dp).height(64.dp).clip(WidgetCardShape),
    ) {
        Image(backdrop, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(cover, contentDescription = null, modifier = Modifier.size(44.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                val compactSubtitle = if (snapshot.resumeHint != null && snapshot.subtitle.isNotBlank()) {
                    "${snapshot.subtitle} · ${snapshot.resumeHint}"
                } else {
                    snapshot.subtitle
                }
                Text(snapshot.title, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = titleColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(compactSubtitle, fontSize = 12.sp, color = subColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Outlined.SkipPrevious, contentDescription = null, tint = titleColor.copy(alpha = 0.9f), modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(6.dp))
            Box(Modifier.size(34.dp).clip(CircleShape).background(pillBg), contentAlignment = Alignment.Center) {
                Icon(
                    if (snapshot.playWhenReady) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = pillIcon,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(6.dp))
            Icon(Icons.Outlined.SkipNext, contentDescription = null, tint = titleColor.copy(alpha = 0.9f), modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
private fun WidgetExpandedPreview(
    config: WidgetAppearanceConfig,
    dark: Boolean,
    snapshot: PlaybackWidgetSnapshot,
    sourceCover: Bitmap?,
) {
    val backdrop = remember(config, dark, sourceCover, snapshot.coverSeed) {
        renderWidgetBackdropBitmap(config, dark, sourceCover, snapshot.coverSeed, widthPx = 320, heightPx = 160, cornerRadiusPx = 42f)
            .asImageBitmap()
    }
    val cover = remember(sourceCover, snapshot.coverSeed) {
        renderWidgetCoverBitmap(sourceCover, snapshot.coverSeed, sizePx = 160, cornerRadiusPx = 28f).asImageBitmap()
    }
    val lightInk = widgetUsesLightInk(config.style, dark)
    val titleColor = if (lightInk) Color(0xFFF5F7FA) else Color(0xFF17191C)
    val subColor = if (lightInk) Color(0xC6E2E8F0) else Color(0xFF626870)
    val lyricColor = if (lightInk) Color(0xE4D6E6F8) else Color(0xFF3B5F8A)
    val pillBg = if (lightInk) Color(0xFFF5F7FA) else Color(0xFF17191C)
    val pillIcon = if (lightInk) Color(0xFF16181D) else Color.White

    Box(
        modifier = Modifier.fillMaxWidth().widthIn(max = 340.dp).height(148.dp).clip(WidgetCardShape),
    ) {
        Image(backdrop, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(cover, contentDescription = null, modifier = Modifier.size(60.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(snapshot.title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = titleColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(snapshot.subtitle, fontSize = 12.sp, color = subColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!snapshot.lyricLine.isNullOrBlank() && (config.showLyrics || snapshot.resumeHint != null)) {
                        Spacer(Modifier.height(3.dp))
                        Text(snapshot.lyricLine, fontSize = 11.sp, color = lyricColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.SkipPrevious, contentDescription = null, tint = titleColor.copy(alpha = 0.9f), modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(24.dp))
                Box(Modifier.size(42.dp).clip(CircleShape).background(pillBg), contentAlignment = Alignment.Center) {
                    Icon(
                        if (snapshot.playWhenReady) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = pillIcon,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Spacer(Modifier.width(24.dp))
                Icon(Icons.Outlined.SkipNext, contentDescription = null, tint = titleColor.copy(alpha = 0.9f), modifier = Modifier.size(24.dp))
            }
        }
    }
}

@Composable
private fun WidgetSquarePreview(
    config: WidgetAppearanceConfig,
    dark: Boolean,
    snapshot: PlaybackWidgetSnapshot,
    sourceCover: Bitmap?,
) {
    val squareArtwork = remember(config, dark, sourceCover, snapshot.coverSeed) {
        renderSquareWidgetArtworkBitmap(config, dark, sourceCover, snapshot.coverSeed).asImageBitmap()
    }
    Box(
        modifier = Modifier.width(164.dp).aspectRatio(1f).clip(WidgetCardShape),
    ) {
        Image(squareArtwork, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
        Row(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 12.dp, end = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(snapshot.title, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color(0xFFF7F8FA), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(snapshot.resumeHint ?: snapshot.subtitle, fontSize = 11.sp, color = Color(0xD9EEF2F6), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            Box(Modifier.size(38.dp).clip(CircleShape).background(Color(0xE8F8FAFC)), contentAlignment = Alignment.Center) {
                Icon(
                    if (snapshot.playWhenReady) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = Color(0xFF14161C),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
