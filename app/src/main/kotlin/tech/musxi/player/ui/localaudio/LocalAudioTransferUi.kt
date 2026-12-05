package tech.musxi.player.ui.localaudio

import tech.musxi.core.localaudio.LocalAudioBackupResult
import tech.musxi.core.localaudio.LocalAudioError
import tech.musxi.core.localaudio.LocalAudioExportResult
import tech.musxi.core.localaudio.LocalAudioItem
import tech.musxi.core.localaudio.LocalAudioLimits
import tech.musxi.core.localaudio.LocalAudioRestorePreview
import tech.musxi.core.localaudio.LocalAudioRestoreResult
import tech.musxi.core.localaudio.LocalAudioTransferKind
import tech.musxi.core.localaudio.LocalAudioTransferState

private const val FALLBACK_EXPORT_NAME = "audio.bin"
private const val CLEANUP_FAILED_SUFFIX = "；目标位置可能留有未完成文件，请前往检查"

/**
 * Only available standalone items can be exported. CUE segment tracks share one source file, so
 * exporting the container would produce the whole album instead of one track.
 */
internal fun canExportLocalItem(item: LocalAudioItem, unavailable: Boolean): Boolean =
    !unavailable && item.segment == null

/** Builds a picker-safe file name (no path separators or control chars) and keeps the source MIME type. */
internal fun suggestedExportTarget(item: LocalAudioItem): Pair<String, String> {
    val raw = item.metadata.fileName
    val stripped = buildString(raw.length) {
        for (ch in raw) {
            if (ch != '/' && ch != '\\' && !ch.isISOControl()) append(ch)
        }
    }.trim()
    val bounded = when {
        stripped.isEmpty() -> FALLBACK_EXPORT_NAME
        stripped.length <= LocalAudioLimits.MAX_NAME -> stripped
        else -> {
            val ext = stripped.substringAfterLast('.', "")
            val suffix = if (ext.isNotEmpty() && ext.length < 16) ".$ext" else ""
            val prefixLimit = (LocalAudioLimits.MAX_NAME - suffix.length).coerceAtLeast(1)
            (stripped.take(prefixLimit) + suffix).trim()
        }
    }
    val fileName = if (
        bounded.none { it == '/' || it == '\\' } &&
        runCatching { LocalAudioLimits.requireName(bounded) }.isSuccess
    ) {
        bounded
    } else {
        FALLBACK_EXPORT_NAME
    }
    return fileName to item.metadata.suggestedExportMimeType
}

/** Progress text shown in [TransferringRow] while a transfer is running. */
internal fun transferProgressText(state: LocalAudioTransferState): String {
    if (!state.running) return ""
    val label = when (state.kind) {
        LocalAudioTransferKind.AUDIO_EXPORT -> "正在导出音频…"
        LocalAudioTransferKind.ORGANIZATION_BACKUP -> "正在备份整理记录…"
        LocalAudioTransferKind.ORGANIZATION_PREVIEW -> "正在读取备份…"
        LocalAudioTransferKind.ORGANIZATION_RESTORE -> "正在恢复整理记录…"
        null -> "正在处理…"
    }
    val expected = state.expectedBytes?.takeIf { it > 0 }?.let(::sizeText) ?: return label
    val completed = if (state.completedBytes <= 0) "0 B" else sizeText(state.completedBytes) ?: "0 B"
    return "$label $completed / $expected"
}

/** Notice shown after an audio export finishes, cancels, or fails. */
internal fun exportResultNotice(
    result: Result<LocalAudioExportResult>,
    cancelled: Boolean,
    cleanupFailed: Boolean,
): String {
    val base = when {
        result.isSuccess -> {
            val bytes = result.getOrThrow().bytes
            sizeText(bytes)?.let { "已导出音频（$it）" } ?: "已导出音频"
        }
        cancelled -> "已取消导出"
        result.localError() == LocalAudioError.LIMIT_REACHED -> localErrorText(LocalAudioError.LIMIT_REACHED, busy = true)
        else -> localErrorText(result.localError())
    }
    return if (cleanupFailed) "$base$CLEANUP_FAILED_SUFFIX" else base
}

/** Notice shown after an organization backup finishes, cancels, or fails. */
internal fun backupResultNotice(
    result: Result<LocalAudioBackupResult>,
    cancelled: Boolean,
    cleanupFailed: Boolean,
): String {
    val base = when {
        result.isSuccess -> {
            val value = result.getOrThrow()
            "已备份 ${value.folders} 个文件夹、${value.items} 条记录（备份仅含整理记录，音频文件需另行保存）"
        }
        cancelled -> "已取消备份"
        result.localError() == LocalAudioError.LIMIT_REACHED -> localErrorText(LocalAudioError.LIMIT_REACHED, busy = true)
        else -> localErrorText(result.localError())
    }
    return if (cleanupFailed) "$base$CLEANUP_FAILED_SUFFIX" else base
}

/** Body copy for [RestorePreviewDialog] before confirming a merge restore. */
internal fun restorePreviewBody(preview: LocalAudioRestorePreview): String =
    "可匹配当前音频 ${preview.matchedItems} 条，未在本机找到 ${preview.unmatchedItems} 条\n" +
        "将恢复 ${preview.folders} 个文件夹、${preview.bookmarks} 个书签\n\n" +
        "合并文件夹、归类、排序和书签，并补齐缺失的别名、播放进度与续播位置。已有记录优先，音频需另行保存。"

/** One consumer above the library routes so leaving the initiating page doesn't lose cancellation. */
@androidx.compose.runtime.Composable
internal fun LocalTransferCancellationNotice(controller: LocalAudioController, onNotice: (String) -> Unit) {
    val latestNotice = androidx.compose.runtime.rememberUpdatedState(onNotice)
    androidx.compose.runtime.LaunchedEffect(controller) {
        controller.transfers.collect { state ->
            if (!state.running && state.cancelled && controller.transfers.value == state) {
                latestNotice.value(transferCancelledNotice(state.kind, state.cleanupFailed))
                controller.clearTransfer(state.runId)
            }
        }
    }
}

/** Notice shown after an organization restore finishes, cancels, or fails. */
internal fun restoreResultNotice(
    result: Result<LocalAudioRestoreResult>,
    cancelled: Boolean,
): String = when {
    result.isSuccess -> {
        val value = result.getOrThrow()
        buildString {
            append("已恢复 ${value.addedFolders} 个文件夹、${value.addedMemberships} 条归类、${value.addedBookmarks} 个书签")
            if (value.unmatchedItems > 0) {
                append("，${value.unmatchedItems} 条音频未在本机找到")
            }
        }
    }
    cancelled -> "已取消恢复"
    result.localError() == LocalAudioError.STALE_STATE -> "曲库刚刚更新，请重新选择备份文件预览后再恢复"
    else -> localErrorText(result.localError())
}

/** Notice shown when reading a backup file for preview fails or is cancelled. */
internal fun previewFailureNotice(
    result: Result<LocalAudioRestorePreview>,
    cancelled: Boolean,
    busy: Boolean,
): String = when {
    cancelled -> "已取消读取备份"
    else -> localErrorText(result.localError(), busy = busy)
}

/** Notice shown when an active transfer is cancelled before its completion callback runs. */
internal fun transferCancelledNotice(kind: LocalAudioTransferKind?, cleanupFailed: Boolean): String {
    val base = when (kind) {
        LocalAudioTransferKind.AUDIO_EXPORT -> "已取消导出"
        LocalAudioTransferKind.ORGANIZATION_BACKUP -> "已取消备份"
        LocalAudioTransferKind.ORGANIZATION_PREVIEW -> "已取消读取备份"
        LocalAudioTransferKind.ORGANIZATION_RESTORE -> "已取消恢复"
        null -> "已取消操作"
    }
    return if (cleanupFailed) "$base$CLEANUP_FAILED_SUFFIX" else base
}

/**
 * Extracts `(cancelled, cleanupFailed)` only when [state] matches [runId] and is terminal, so a
 * rejected launch or a previous/newer run's state can never leak into this run's notice.
 */
internal fun transferFlagsForRun(
    state: LocalAudioTransferState,
    runId: Long,
): Pair<Boolean, Boolean> {
    if (runId <= 0L || state.runId != runId || state.running) return false to false
    return state.cancelled to state.cleanupFailed
}

/**
 * Runs one transfer operation and binds its completion callback strictly to the `runId` published by
 * [start]. Clears the terminal state only if [LocalAudioController.transfers] still belongs to that
 * `runId`. Returns the captured `runId` (or `0L` if the transfer was not accepted or already
 * finished synchronously).
 */
internal fun <T> runTrackedTransfer(
    controller: LocalAudioController,
    start: ((Result<T>) -> Unit) -> Unit,
    onFinish: (result: Result<T>, cancelled: Boolean, cleanupFailed: Boolean) -> Unit,
): Long {
    val previousRunId = controller.transfers.value.runId
    var startReturned = false
    var capturedRunId = 0L
    var pendingResult: Result<T>? = null
    var completed = false

    fun complete(result: Result<T>, runId: Long) {
        if (completed) return
        completed = true
        val (cancelled, cleanupFailed) = transferFlagsForRun(controller.transfers.value, runId)
        onFinish(result, cancelled, cleanupFailed)
        if (runId > 0L && controller.transfers.value.runId == runId) {
            controller.clearTransfer(runId)
        }
    }

    start { result ->
        if (startReturned) {
            complete(result, capturedRunId)
        } else {
            pendingResult = result
        }
    }
    val afterRunId = controller.transfers.value.runId
    capturedRunId = if (afterRunId != previousRunId) afterRunId else 0L
    startReturned = true
    pendingResult?.let { result ->
        complete(result, capturedRunId)
    }
    return if (completed) 0L else capturedRunId
}
