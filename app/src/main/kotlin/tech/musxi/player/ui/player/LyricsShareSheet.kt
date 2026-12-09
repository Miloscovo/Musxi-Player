package tech.musxi.player.ui.player

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import java.util.concurrent.atomic.AtomicInteger
import tech.musxi.player.ui.components.Cover
import tech.musxi.player.ui.components.MusxiSheet
import tech.musxi.player.ui.components.SheetDetent
import tech.musxi.player.ui.components.rememberLastNonNull
import tech.musxi.player.ui.theme.ContinuousRoundedShape
import tech.musxi.player.ui.theme.Haptic
import tech.musxi.player.ui.theme.Space
import tech.musxi.player.ui.theme.isDarkSurface
import tech.musxi.player.ui.theme.rememberHaptics

private val SharePreviewCardShape = ContinuousRoundedShape(20.dp)
private val ShareLineRowShape = ContinuousRoundedShape(12.dp)
private val ShareChipShape = ContinuousRoundedShape(14.dp)
private val ShareActionShape = ContinuousRoundedShape(20.dp)

internal const val LyricsSharePreviewTag = "lyrics-share-preview"

internal class LyricsShareCommitGate {
    private val state = AtomicInteger(WORKSPACE)

    fun beginCommit(): Boolean = state.compareAndSet(WORKSPACE, COMMITTING)

    /** True means dismissal won and the caller may cancel the unfinished job. */
    fun dismiss(): Boolean = state.compareAndSet(WORKSPACE, DISMISSED)

    private companion object {
        const val WORKSPACE = 0
        const val COMMITTING = 1
        const val DISMISSED = 2
    }
}

internal data class LyricsShareSheetInput(
    val title: String,
    val artist: String,
    val coverSeed: String,
    val coverUrl: String?,
    val lines: List<LyricsShareLine>,
    val initialSelectedIndex: Int?,
    val initialShowTranslation: Boolean,
    val coverTopColor: Color,
    val coverBottomColor: Color,
    val accentColor: Color,
)

/**
 * Interactive lyric share card studio hosted inside [MusxiSheet].
 *
 * Lets the user select up to [MaxShareLyricLines] lyric lines, preview the poster live across
 * three restrained Musxi styles, and either save to the gallery (MediaStore, API 29+) or open the
 * system share chooser via [androidx.core.content.FileProvider].
 */
@Composable
internal fun LyricsShareSheet(
    visible: Boolean,
    input: LyricsShareSheetInput?,
    onDismiss: () -> Unit,
    onNotice: (String, Haptic?) -> Unit,
) {
    val shown = rememberLastNonNull(if (visible) input else null)
    var exportJob by remember { mutableStateOf<Job?>(null) }
    var exportGate by remember { mutableStateOf<LyricsShareCommitGate?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            if (exportGate?.dismiss() != false) exportJob?.cancel()
        }
    }
    val dismiss = {
        if (exportGate?.dismiss() != false) {
            exportJob?.cancel()
            onDismiss()
        }
    }
    MusxiSheet(
        visible = visible,
        onDismiss = dismiss,
        initialDetent = SheetDetent.FULL,
    ) {
        val data = shown ?: return@MusxiSheet
        LyricsShareSheetBody(
            data = data,
            onDismiss = onDismiss,
            onNotice = onNotice,
            onExportJob = { exportJob = it },
            onExportGate = { exportGate = it },
        )
    }
}

@Composable
internal fun LyricsShareSheetBody(
    data: LyricsShareSheetInput,
    onDismiss: () -> Unit,
    onNotice: (String, Haptic?) -> Unit,
    onExportJob: (Job?) -> Unit = {},
    onExportGate: (LyricsShareCommitGate?) -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val dark = cs.background.isDarkSurface()
    val context = LocalContext.current
    val haptic = rememberHaptics()
    val scope = rememberCoroutineScope()

    val hasAnyTranslation = remember(data.lines) { data.lines.any { !it.translation.isNullOrBlank() } }
    var selectedIndices by remember(data.lines, data.initialSelectedIndex) {
        val fallback = data.lines.firstOrNull()?.index
        val picked = data.initialSelectedIndex?.takeIf { idx -> data.lines.any { it.index == idx } } ?: fallback
        mutableStateOf(if (picked != null) listOf(picked) else emptyList())
    }
    var theme by remember { mutableStateOf(if (dark) LyricsCardTheme.INK else LyricsCardTheme.PAPER) }
    var showTranslation by remember(data.initialShowTranslation, hasAnyTranslation) {
        mutableStateOf(data.initialShowTranslation && hasAnyTranslation)
    }
    var busy by remember { mutableStateOf(false) }

    // One software cover snapshot feeds both the preview and export.
    var coverBitmap by remember(data.coverUrl) { mutableStateOf<Bitmap?>(null) }
    var coverDecoded by remember(data.coverUrl) { mutableStateOf(data.coverUrl.isNullOrBlank()) }
    LaunchedEffect(data.coverUrl) {
        val url = data.coverUrl?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        val decoded = withContext(Dispatchers.IO) {
            runCatching {
                SingletonImageLoader.get(context).execute(
                    ImageRequest.Builder(context)
                        .data(url)
                        .size(256)
                        .allowHardware(false)
                        .build(),
                ).image?.toBitmap()
            }.getOrNull()
        }
        coverBitmap = decoded
        coverDecoded = true
    }

    val chosenLines = remember(data.lines, selectedIndices) {
        val chosen = selectedIndices.toSet()
        data.lines.filter { it.index in chosen }
    }
    val spec = remember(data, chosenLines, showTranslation, theme) {
        LyricsShareCardSpec(
            title = data.title,
            artist = data.artist,
            lines = chosenLines,
            showTranslation = showTranslation,
            theme = theme,
            coverTopColor = data.coverTopColor,
            coverBottomColor = data.coverBottomColor,
            accentColor = data.accentColor,
        )
    }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Space.page),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp, bottom = Space.sibling),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "歌词分享卡片",
                style = MaterialTheme.typography.titleMedium,
                color = cs.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                "已选 ${selectedIndices.size} / $MaxShareLyricLines 句",
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
        }

        LyricsShareCardPreview(
            spec = spec,
            coverSeed = data.coverSeed,
            coverUrl = data.coverUrl,
            coverBitmap = coverBitmap,
            coverDecoded = coverDecoded,
            modifier = Modifier.fillMaxWidth().testTag(LyricsSharePreviewTag),
        )

        Spacer(Modifier.height(Space.sibling))

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LyricsCardTheme.entries.forEach { candidate ->
                val active = theme == candidate
                ShareOptionChip(
                    label = candidate.label,
                    selected = active,
                    onClick = {
                        haptic(Haptic.TICK)
                        theme = candidate
                    },
                )
            }
            if (hasAnyTranslation) {
                Spacer(Modifier.weight(1f))
                ShareOptionChip(
                    label = "含译文",
                    selected = showTranslation,
                    onClick = {
                        haptic(Haptic.TICK)
                        showTranslation = !showTranslation
                    },
                )
            }
        }

        Spacer(Modifier.height(Space.sibling))

        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = 120.dp, max = 260.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(bottom = Space.sibling),
        ) {
            items(data.lines, key = { it.index }) { line ->
                val isSelected = line.index in selectedIndices
                val rowBg = when {
                    isSelected -> cs.primary.copy(alpha = if (dark) 0.18f else 0.10f)
                    else -> cs.onSurface.copy(alpha = if (dark) 0.06f else 0.035f)
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(ShareLineRowShape)
                        .background(rowBg)
                        .then(
                            if (isSelected) Modifier.border(1.dp, cs.primary.copy(alpha = 0.55f), ShareLineRowShape)
                            else Modifier,
                        )
                        .clickable(role = Role.Checkbox) {
                            val next = toggleShareLineSelection(selectedIndices, line.index)
                            if (next != selectedIndices) {
                                haptic(Haptic.TICK)
                                selectedIndices = next
                            } else {
                                haptic(Haptic.REJECT)
                                onNotice("最多选择 $MaxShareLyricLines 句歌词", null)
                            }
                        }
                        .semantics { selected = isSelected }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            line.text,
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurface,
                            maxLines = MaxShareOriginalLines,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (showTranslation && !line.translation.isNullOrBlank()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                line.translation,
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                maxLines = MaxShareTranslationLines,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Box(
                        Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(if (isSelected) cs.primary else Color.Transparent)
                            .border(
                                1.5.dp,
                                if (isSelected) cs.primary else cs.onSurfaceVariant.copy(alpha = 0.4f),
                                CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isSelected) {
                            Icon(
                                Icons.Outlined.Check,
                                contentDescription = null,
                                tint = cs.onPrimary,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }
                }
            }
        }

        val canExport = chosenLines.isNotEmpty() && coverDecoded && !busy
        Row(
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(top = 8.dp, bottom = Space.inner),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Button(
                    onClick = {
                        if (!canExport) return@Button
                        val gate = LyricsShareCommitGate()
                        onExportGate(gate)
                        busy = true
                        onExportJob(scope.launch {
                            try {
                                withContext(Dispatchers.Default) {
                                    val bmp = renderLyricsCardBitmap(spec, coverBitmap)
                                    try {
                                        coroutineContext.ensureActive()
                                        withContext(Dispatchers.IO) {
                                            saveLyricsCardToGallery(context, bmp, spec.title) {
                                                if (!gate.beginCommit()) throw CancellationException()
                                            }
                                        }.getOrThrow()
                                    } finally {
                                        bmp.recycle()
                                    }
                                }
                                coroutineContext.ensureActive()
                                onNotice("已保存至相册 Pictures/Musxi", Haptic.CONFIRM)
                                onDismiss()
                            } catch (_: CancellationException) {
                                // Dismissal before the commit gate is an intentional cancellation.
                            } catch (t: Throwable) {
                                onNotice(t.message ?: "未能保存图片，请稍后重试", null)
                            } finally {
                                busy = false
                                onExportJob(null)
                                onExportGate(null)
                            }
                        })
                    },
                    enabled = canExport,
                    shape = ShareActionShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = cs.surfaceContainerHigh,
                        contentColor = cs.onSurface,
                    ),
                    modifier = Modifier.weight(1f).height(44.dp),
                ) {
                    Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("保存图片", style = MaterialTheme.typography.labelLarge)
                }
            }
            Button(
                onClick = {
                    if (!canExport) return@Button
                    val gate = LyricsShareCommitGate()
                    onExportGate(gate)
                    busy = true
                    onExportJob(scope.launch {
                        var export: LyricsCardShareExport? = null
                        var writtenFile: java.io.File? = null
                        try {
                            val result = withContext(Dispatchers.Default) {
                                val bmp = renderLyricsCardBitmap(spec, coverBitmap)
                                try {
                                    coroutineContext.ensureActive()
                                    withContext(NonCancellable + Dispatchers.IO) {
                                        writeLyricsCardShareFile(context, bmp)
                                    }.getOrThrow().also { writtenFile = it }
                                } finally {
                                    bmp.recycle()
                                }
                            }
                            coroutineContext.ensureActive()
                            if (!gate.beginCommit()) throw CancellationException()
                            val created = createLyricsCardShareIntent(context, result, spec.title)
                            export = created
                            writtenFile = null
                            val launched = runCatching { context.startActivity(created.intent) }.isSuccess
                            if (launched) {
                                haptic(Haptic.CONFIRM)
                                onDismiss()
                            } else {
                                discardLyricsCardShare(created)
                                export = null
                                onNotice("未能打开系统分享，请稍后重试", null)
                            }
                        } catch (t: CancellationException) {
                            export?.let(::discardLyricsCardShare)
                            writtenFile?.delete()
                            throw t
                        } catch (_: Throwable) {
                            onNotice("未能生成分享卡片，请稍后重试", null)
                        } finally {
                            busy = false
                            onExportJob(null)
                            onExportGate(null)
                        }
                    })
                },
                enabled = canExport,
                shape = ShareActionShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = cs.onSurface,
                    contentColor = cs.surface,
                ),
                modifier = Modifier.weight(1f).height(44.dp),
            ) {
                Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (busy) "生成中…" else "分享卡片", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun LyricsShareCardPreview(
    spec: LyricsShareCardSpec,
    coverSeed: String,
    coverUrl: String?,
    coverBitmap: Bitmap?,
    coverDecoded: Boolean,
    modifier: Modifier = Modifier,
) {
    val palette = lyricsCardPalette(spec)
    val bgBrush = Brush.verticalGradient(listOf(Color(palette.topBg), Color(palette.bottomBg)))
    val primaryText = Color(palette.primaryText)
    val secondaryText = Color(palette.secondaryText)
    val borderColor = Color(palette.border)
    val dividerColor = Color(palette.divider)
    val brandColor = Color(palette.brandTint)

    Column(
        modifier
            .clip(SharePreviewCardShape)
            .background(bgBrush)
            .border(1.dp, borderColor, SharePreviewCardShape)
            .padding(horizontal = 20.dp, vertical = 18.dp),
    ) {
        Text(
            "“",
            fontSize = 26.sp,
            lineHeight = 26.sp,
            color = Color(palette.quoteTint),
            fontWeight = FontWeight.Bold,
        )
        if (spec.lines.isEmpty()) {
            Text(
                "请在下方点选 1～$MaxShareLyricLines 句歌词",
                style = MaterialTheme.typography.bodyMedium,
                color = secondaryText,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        } else {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 2.dp, bottom = 14.dp),
            ) {
                spec.lines.forEach { line ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            line.text,
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontWeight = FontWeight.SemiBold,
                                lineHeight = 22.sp,
                            ),
                            color = primaryText,
                            maxLines = MaxShareOriginalLines,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (spec.showTranslation && !line.translation.isNullOrBlank()) {
                            Text(
                                line.translation,
                                style = MaterialTheme.typography.bodySmall,
                                color = secondaryText,
                                maxLines = MaxShareTranslationLines,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(dividerColor))
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (coverBitmap != null && !coverBitmap.isRecycled) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(Brush.verticalGradient(listOf(spec.coverTopColor, spec.accentColor))),
                ) {
                    androidx.compose.foundation.Image(
                        bitmap = coverBitmap.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            } else {
                Cover(
                    seed = coverSeed,
                    modifier = Modifier.size(36.dp),
                    shape = MaterialTheme.shapes.small,
                    url = if (coverDecoded) coverUrl else null,
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    spec.title.ifBlank { "未知歌曲" },
                    style = MaterialTheme.typography.labelLarge,
                    color = primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (spec.artist.isNotBlank()) {
                    Text(
                        spec.artist,
                        style = MaterialTheme.typography.labelSmall,
                        color = secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                "Musxi",
                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp),
                color = brandColor,
            )
        }
    }
}

@Composable
private fun ShareOptionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val dark = cs.background.isDarkSurface()
    val bg = if (selected) cs.primaryContainer else cs.onSurface.copy(alpha = if (dark) 0.08f else 0.05f)
    val fg = if (selected) cs.onPrimaryContainer else cs.onSurfaceVariant
    Text(
        label,
        style = MaterialTheme.typography.labelMedium,
        color = fg,
        modifier = Modifier
            .clip(ShareChipShape)
            .background(bg)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 12.dp, vertical = 7.dp),
    )
}
