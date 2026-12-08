package tech.musxi.player.ui.localaudio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import tech.musxi.player.ui.theme.ContinuousRoundedShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tech.musxi.core.localaudio.CueAssociationStatus
import tech.musxi.core.localaudio.CueAudioCandidate
import tech.musxi.core.localaudio.CueFileAssociation
import tech.musxi.core.localaudio.CueImportPreview
import tech.musxi.core.localaudio.CueIssue
import tech.musxi.core.localaudio.CueIssueCode
import tech.musxi.core.localaudio.CuePreviewError
import tech.musxi.core.localaudio.CuePreviewIssue
import tech.musxi.core.localaudio.CuePreviewIssueCode
import tech.musxi.core.localaudio.CuePreviewState
import tech.musxi.core.localaudio.LocalAudioError
import tech.musxi.core.localaudio.LocalAudioItem
import tech.musxi.core.localaudio.LocalImportMode
import tech.musxi.player.ui.components.MusxiDialog
import tech.musxi.player.ui.components.MusxiDialogButton
import tech.musxi.player.ui.components.DialogButtonTone
import tech.musxi.player.ui.components.ProgressArc
import tech.musxi.player.ui.model.formatDuration
import tech.musxi.player.ui.theme.isDarkSurface
import tech.musxi.player.ui.theme.tabular

internal const val MAX_CUE_AUDIO_CANDIDATES = 100

/**
 * Only a completed, error-free single-FLAC preview whose planner checks all passed may start
 * importing. Multi-file CUE sheets are explicitly blocked until multi-file import exists.
 */
internal fun canCommitCuePreview(state: CuePreviewState): Boolean {
    val preview = state.preview ?: return false
    return !state.running && state.completed && state.error == null && preview.canProceed && preview.files.size == 1
}

internal fun cuePreviewErrorText(error: CuePreviewError?): String = when (error) {
    null -> "预览没有完成，请重试"
    CuePreviewError.INVALID_ARGUMENT -> "所选文件组合无效，请重新选择"
    CuePreviewError.LIMIT_REACHED -> "最多只能选择 $MAX_CUE_AUDIO_CANDIDATES 个候选音频文件"
    CuePreviewError.PERMISSION_REQUIRED -> "没有读取所选文件的权限，请重新选择"
    CuePreviewError.NOT_FOUND -> "所选文件不存在或已被移动"
    CuePreviewError.READ_FAILED -> "无法读取所选文件，云端文件可能仍在加载"
    CuePreviewError.TOO_LARGE -> "文件过大，无法解析"
    CuePreviewError.UNSUPPORTED_AUDIO -> "仅支持 FLAC 整轨音频文件"
    CuePreviewError.INVALID_FLAC -> "FLAC 文件头损坏或不支持"
    CuePreviewError.INVALID_CUE -> "CUE 文件格式无效，请检查内容"
}

internal fun cueParseIssueText(issue: CueIssue): String {
    val reason = when (issue.code) {
        CueIssueCode.TOO_LARGE -> "CUE 文件过大"
        CueIssueCode.INVALID_ENCODING -> "CUE 文件编码无法识别（建议 UTF-8）"
        CueIssueCode.INVALID_SYNTAX -> "CUE 语法有误"
        CueIssueCode.NO_AUDIO_TRACKS -> "CUE 中没有可导入的音轨"
        CueIssueCode.LIMIT_REACHED -> "CUE 曲目或文件数量超出上限"
        CueIssueCode.UNSUPPORTED_MULTI_FILE -> "当前仅支持单文件整轨 CUE，不支持多文件分轨"
        CueIssueCode.UNSUPPORTED_FILE -> "CUE 引用的音频格式不受支持（仅支持 FLAC）"
        CueIssueCode.UNSAFE_REFERENCE -> "CUE 中的文件名引用不安全"
        CueIssueCode.UNSUPPORTED_GAP -> "暂不支持带有 PREGAP/POSTGAP 的分轨"
        CueIssueCode.UNSUPPORTED_TRACK -> "暂不支持的音轨类型（仅支持 AUDIO 音轨）"
        CueIssueCode.UNSUPPORTED_DIRECTIVE -> "包含暂不支持的 CUE 指令"
        CueIssueCode.INVALID_INDEX -> "分轨时间点格式无效"
        CueIssueCode.INVALID_ORDER -> "分轨编号或时间顺序有误"
        CueIssueCode.MISSING_INDEX -> "存在缺少 INDEX 01 起点的曲目"
    }
    return if (issue.line > 0) "第 ${issue.line} 行：$reason" else reason
}

internal fun cuePreviewIssueText(issue: CuePreviewIssue): String = when (issue.code) {
    CuePreviewIssueCode.PARSE_ERROR -> "CUE 解析未通过，请先修正文件"
    CuePreviewIssueCode.MISSING_AUDIO -> "尚未关联到对应的 FLAC 音频文件"
    CuePreviewIssueCode.AMBIGUOUS_AUDIO -> "有多个同名候选文件，请在下方手动指定"
    CuePreviewIssueCode.INVALID_AUDIO -> "所选音频不可用于当前 CUE"
    CuePreviewIssueCode.INDEX_OUT_OF_RANGE ->
        issue.trackNumber?.let { "第 $it 首的时间点超出了音频总时长" } ?: "部分曲目的时间点超出了音频总时长"
}

internal fun cueAssociationStatusText(status: CueAssociationStatus): String = when (status) {
    CueAssociationStatus.MATCHED -> "已自动匹配"
    CueAssociationStatus.MANUAL -> "已手动关联"
    CueAssociationStatus.MISSING -> "未找到对应文件"
    CueAssociationStatus.AMBIGUOUS -> "需手动选择"
    CueAssociationStatus.INVALID_AUDIO -> "文件不可用"
}

internal fun cueCandidateDetailText(candidate: CueAudioCandidate): String {
    if (candidate.error != null) return cuePreviewErrorText(candidate.error)
    val parts = buildList {
        candidate.sampleRate?.let { add(if (it % 1000 == 0) "${it / 1000} kHz" else "${"%.1f".format(it / 1000f)} kHz") }
        candidate.bitsPerSample?.let { add("${it} bit") }
        candidate.channels?.let { add(if (it == 2) "立体声" else "${it} 声道") }
        candidate.durationUs?.let { add(formatDuration(it / 1_000L)) }
    }
    return if (parts.isEmpty()) "可用 FLAC" else parts.joinToString(" · ")
}

internal fun cueImportResultNotice(
    result: Result<List<LocalAudioItem>>,
    mode: LocalImportMode,
    busy: Boolean = false,
): String {
    if (result.isSuccess) {
        val count = result.getOrThrow().size
        val modeNote = if (mode == LocalImportMode.COPY) "已复制到应用内" else "已按原文件引用"
        return "已导入 $count 首 CUE 分轨（$modeNote）"
    }
    return when (val error = result.localError()) {
        LocalAudioError.STALE_STATE -> "预览已过期或曲库刚有变化，已为你刷新预览，请重新确认"
        LocalAudioError.SOURCE_CHANGED -> "所选 CUE 或 FLAC 文件已变化，请重新选择"
        LocalAudioError.UNSUPPORTED_AUDIO -> "当前仅支持单 FLAC 整轨 CUE 分轨"
        LocalAudioError.LIMIT_REACHED -> if (busy) localErrorText(error, busy = true) else "曲库或单次分轨数量已达上限"
        else -> localImportErrorText(error ?: LocalAudioError.STORAGE_FAILED, mode, result.localRecovery())
    }
}

@Composable
internal fun LocalCueImportDialog(
    visible: Boolean,
    previewState: CuePreviewState,
    hasAudioSelection: Boolean,
    audioCount: Int,
    mode: LocalImportMode,
    importing: Boolean,
    onPickCue: () -> Unit,
    onPickAudio: () -> Unit,
    onBindFile: (fileIndex: Int, candidateIndex: Int) -> Unit,
    onToggleMode: () -> Unit,
    onRefreshPreview: () -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    onCancelImport: () -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val dark = cs.background.isDarkSurface()
    val preview = previewState.preview
    val cardBg = cs.onSurface.copy(alpha = if (dark) 0.08f else 0.045f)
    val tileShape = CueTileShape
    val title = preview?.title?.takeIf { it.isNotBlank() } ?: "导入 CUE 分轨"
    val canCommit = canCommitCuePreview(previewState) && !importing
    val canEdit = visible && !importing
    val noteText = if (mode == LocalImportMode.REFERENCE) {
        "使用原文件需要保持对所选 FLAC 的持久读取授权；复制模式会把整轨复制到应用私有目录。"
    } else null

    MusxiDialog(
        visible = visible,
        onDismiss = { if (!importing) onDismiss() },
        dismissible = !importing,
        title = title,
        eyebrow = "本地音频 · CUE 分轨",
        note = noteText,
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CueStepPill(
                        label = "更换 CUE",
                        enabled = canEdit,
                        modifier = Modifier.weight(1f),
                        onClick = onPickCue,
                    )
                    CueStepPill(
                        label = if (hasAudioSelection) "更换 FLAC（$audioCount）" else "选择 FLAC 文件",
                        enabled = canEdit,
                        emphasized = !hasAudioSelection,
                        modifier = Modifier.weight(1f),
                        onClick = onPickAudio,
                    )
                }

                // Save mode row inside dialog
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(tileShape)
                        .background(cardBg)
                        .clickable(enabled = canEdit, role = Role.Button, onClick = onToggleMode)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("保存方式", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f))
                    Text(importModeLabel(mode), style = MaterialTheme.typography.bodySmall, color = cs.onSurface, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Outlined.SwapHoriz, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(16.dp))
                }

                when {
                    previewState.running -> {
                        Row(
                            Modifier.fillMaxWidth().clip(tileShape).background(cardBg).padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ProgressArc(color = cs.primary, size = 18.dp, strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text("正在解析 CUE 与音频文件…", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                    }
                    previewState.error != null -> {
                        Column(
                            Modifier.fillMaxWidth().clip(tileShape).background(cs.errorContainer.copy(alpha = 0.55f)).padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(cuePreviewErrorText(previewState.error), style = MaterialTheme.typography.bodySmall, color = cs.onErrorContainer)
                            if (hasAudioSelection && canEdit) {
                                Text(
                                    "重新解析",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = cs.primary,
                                    modifier = Modifier.clickable(role = Role.Button, onClick = onRefreshPreview),
                                )
                            }
                        }
                    }
                    preview != null -> CuePreviewBody(
                        preview = preview,
                        hasAudioSelection = hasAudioSelection,
                        cardBg = cardBg,
                        tileShape = tileShape,
                        enabled = canEdit,
                        onPickAudio = onPickAudio,
                        onBindFile = onBindFile,
                    )
                }
            }
        },
        actions = {
            MusxiDialogButton(
                label = "取消",
                onClick = if (importing) onCancelImport else onDismiss,
                interactive = visible,
                modifier = Modifier.dialogActionWidth(),
            )
            MusxiDialogButton(
                label = when {
                    importing -> "正在导入…"
                    preview != null && preview.tracks.isNotEmpty() -> "导入（${preview.tracks.size} 首）"
                    else -> "开始导入"
                },
                onClick = onConfirm,
                tone = DialogButtonTone.PRIMARY,
                enabled = canCommit,
                interactive = visible,
                busy = importing,
                modifier = Modifier.dialogActionWidth(),
            )
        },
    )
}

private val CueTileShape = ContinuousRoundedShape(12.dp)
private val CueCandidateShape = ContinuousRoundedShape(10.dp)

@Composable
private fun CueStepPill(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val dark = cs.background.isDarkSurface()
    val bg = if (emphasized) cs.primaryContainer else cs.onSurface.copy(alpha = if (dark) 0.10f else 0.06f)
    val fg = if (emphasized) cs.onPrimaryContainer else cs.onSurface
    Box(
        modifier
            .heightIn(min = 48.dp)
            .clip(CueTileShape)
            .background(bg)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CuePreviewBody(
    preview: CueImportPreview,
    hasAudioSelection: Boolean,
    cardBg: androidx.compose.ui.graphics.Color,
    tileShape: ContinuousRoundedShape,
    enabled: Boolean,
    onPickAudio: () -> Unit,
    onBindFile: (Int, Int) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    if (preview.files.size > 1) {
        Text(
            "当前仅支持单 FLAC 整轨 CUE，检测到 ${preview.files.size} 个音频引用",
            style = MaterialTheme.typography.bodySmall,
            color = cs.error,
        )
    }

    val awaitingAudioPick = !hasAudioSelection &&
        preview.parseIssues.isEmpty() &&
        preview.files.size <= 1 &&
        preview.issues.isNotEmpty() &&
        preview.issues.all { it.code == CuePreviewIssueCode.MISSING_AUDIO }
    val issueMessages = buildList {
        preview.parseIssues.forEach { add(cueParseIssueText(it)) }
        preview.issues.forEach { add(cuePreviewIssueText(it)) }
    }
    if (awaitingAudioPick) {
        Box(
            Modifier.fillMaxWidth().clip(tileShape).background(cs.primaryContainer.copy(alpha = 0.45f)).padding(10.dp),
        ) {
            Text(
                "第 2 步：点击上方「选择 FLAC 文件」或下方列表，选择同目录对应的整轨 FLAC 文件",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onPrimaryContainer,
            )
        }
    } else if (issueMessages.isNotEmpty()) {
        Column(
            Modifier.fillMaxWidth().clip(tileShape).background(cs.errorContainer.copy(alpha = 0.45f)).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            issueMessages.take(4).forEach { msg ->
                Text("· $msg", style = MaterialTheme.typography.bodySmall, color = cs.onErrorContainer)
            }
            if (issueMessages.size > 4) {
                Text("另有 ${issueMessages.size - 4} 项问题", style = MaterialTheme.typography.labelSmall, color = cs.onErrorContainer)
            }
        }
    }

    preview.files.forEach { file ->
        CueFileAssociationBlock(
            file = file,
            hasAudioSelection = hasAudioSelection,
            candidates = preview.candidates,
            cardBg = cardBg,
            tileShape = tileShape,
            enabled = enabled,
            onPickAudio = onPickAudio,
            onSelectCandidate = { candidateIndex -> onBindFile(file.fileIndex, candidateIndex) },
        )
    }

    if (preview.tracks.isNotEmpty()) {
        Column(
            Modifier.fillMaxWidth().clip(tileShape).background(cardBg).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                "共 ${preview.tracks.size} 首曲目 · ${preview.encoding}",
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
            preview.tracks.take(8).forEach { track ->
                val dur = track.durationUs?.let { formatDuration(it / 1_000L) } ?: "--:--"
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${track.number.toString().padStart(2, '0')}. ${track.title}",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(dur, style = MaterialTheme.typography.labelSmall.tabular, color = cs.onSurfaceVariant)
                }
            }
            if (preview.tracks.size > 8) {
                Text(
                    "其余 ${preview.tracks.size - 8} 首曲目",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun CueFileAssociationBlock(
    file: CueFileAssociation,
    hasAudioSelection: Boolean,
    candidates: List<CueAudioCandidate>,
    cardBg: androidx.compose.ui.graphics.Color,
    tileShape: ContinuousRoundedShape,
    enabled: Boolean,
    onPickAudio: () -> Unit,
    onSelectCandidate: (Int) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val awaitingInitialPick = file.status == CueAssociationStatus.MISSING && !hasAudioSelection
    val needsChoice = file.status != CueAssociationStatus.MATCHED || candidates.size > 1
    Column(
        Modifier.fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(tileShape)
            .background(cardBg)
            .then(
                if (awaitingInitialPick) Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onPickAudio)
                else Modifier,
            )
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                file.name,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (awaitingInitialPick) "待选择 FLAC" else cueAssociationStatusText(file.status),
                style = MaterialTheme.typography.labelSmall,
                color = when {
                    awaitingInitialPick -> cs.primary
                    file.status == CueAssociationStatus.MATCHED || file.status == CueAssociationStatus.MANUAL -> cs.primary
                    else -> cs.error
                },
            )
        }
        if (needsChoice && candidates.isNotEmpty()) {
            candidates.forEach { candidate ->
                val usable = candidate.error == null
                val chosen = file.candidateIndex == candidate.index
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(CueCandidateShape)
                        .background(if (chosen) cs.primary.copy(alpha = 0.14f) else cs.surface.copy(alpha = 0.45f))
                        .then(
                            if (chosen) Modifier.border(1.dp, cs.primary, CueCandidateShape) else Modifier,
                        )
                        .clickable(enabled = enabled && usable, role = Role.Button) {
                            onSelectCandidate(candidate.index)
                        }
                        .semantics { selected = chosen }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            candidate.name,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (usable) cs.onSurface else cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            cueCandidateDetailText(candidate),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (usable) cs.onSurfaceVariant else cs.error,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (chosen) {
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.Outlined.CheckCircle, contentDescription = "已选", tint = cs.primary, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}
