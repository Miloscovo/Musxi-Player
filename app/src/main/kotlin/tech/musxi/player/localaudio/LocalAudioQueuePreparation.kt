package tech.musxi.player.localaudio

import tech.musxi.core.localaudio.*
import tech.musxi.playback.LocalAudioPlaybackQueue
import tech.musxi.playback.LocalAudioQueueEntry
import tech.musxi.playback.QueueSources
import tech.musxi.player.localaudio.AppLocalAudioRepository.Companion.sourceVersion

/** Builds metadata-only queues from a serialized library snapshot without opening documents. */
internal class LocalAudioQueuePreparation(private val store: LocalAudioStore) {
    fun prepare(folderId: String?, audioId: String?, fromStart: Boolean): LocalAudioPlaybackQueue {
        val snapshot = store.read()
        val folder = folderId?.let { id -> snapshot.folders.firstOrNull { it.id == id }
            ?: throw LocalAudioFailure(LocalAudioError.NOT_FOUND) }
        val ids = if (folder != null) snapshot.members.filter { it.folderId == folder.id }.sortedBy { it.position }.map { it.audioId }
            else listOf(audioId ?: throw LocalAudioFailure(LocalAudioError.NOT_FOUND))
        if (ids.isEmpty()) throw LocalAudioFailure(LocalAudioError.NOT_FOUND)
        if (ids.size > QueueSources.MAX_QUEUE_SIZE) throw LocalAudioFailure(LocalAudioError.LIMIT_REACHED)
        val resume = (folder?.continuePlayback ?: true) && !fromStart
        val progress = snapshot.progress.associateBy { it.audioId }
        val entries = ids.map { id ->
            val stored = store.source(id) ?: throw LocalAudioFailure(LocalAudioError.NOT_FOUND)
            val offset = (progress[id]?.takeUnless { it.completed }?.positionMs?.takeIf { resume } ?: 0)
                .coerceAtMost(stored.item.segment?.durationMs ?: LocalAudioLimits.MAX_POSITION_MS)
            LocalAudioQueueEntry(stored.item, sourceVersion(stored), offset)
        }
        val chosen = audioId ?: if (fromStart) ids.first() else snapshot.cursors.firstOrNull { it.folderId == folderId }?.audioId ?: ids.first()
        val index = ids.indexOf(chosen).takeIf { it >= 0 } ?: throw LocalAudioFailure(LocalAudioError.NOT_FOUND)
        return LocalAudioPlaybackQueue(folderId, entries, index, if (fromStart) 0 else entries[index].resumePositionMs, resume)
    }

    fun restore(saved: SavedLocalAudioQueue): LocalAudioPlaybackQueue {
        val snapshot = store.read()
        val progress = snapshot.progress.associateBy { it.audioId }
        // Library deletion removes only those slots; relinking is a different recording version.
        val surviving = saved.entries.mapIndexedNotNull { index, entry ->
            val stored = store.source(entry.audioId) ?: return@mapIndexedNotNull null
            if (sourceVersion(stored) != entry.sourceVersion) throw LocalAudioFailure(LocalAudioError.SOURCE_CHANGED)
            val previous = progress[entry.audioId]
            val position = (if (saved.continuePlayback) previous?.takeUnless { it.completed }?.positionMs ?: 0 else 0)
                .coerceAtMost(stored.item.segment?.durationMs ?: LocalAudioLimits.MAX_POSITION_MS)
            index to LocalAudioQueueEntry(stored.item, entry.sourceVersion, position)
        }
        if (surviving.isEmpty()) throw LocalAudioFailure(LocalAudioError.NOT_FOUND)
        val current = surviving.indexOfFirst { it.first == saved.index }.takeIf { it >= 0 }
            ?: surviving.indexOfFirst { it.first > saved.index }.takeIf { it >= 0 } ?: surviving.lastIndex
        val oldIndex = surviving[current].first
        val savedEntry = saved.entries[oldIndex]
        val latest = progress[savedEntry.audioId]
        val position = if (oldIndex == saved.index) {
            if (saved.useStoredProgress && latest != null) { if (latest.completed) 0 else latest.positionMs }
            else saved.positionMs
        } else surviving[current].second.resumePositionMs
        val remap = surviving.mapIndexed { new, pair -> pair.first to new }.toMap()
        val order = saved.shuffleOrder.mapNotNull(remap::get)
        return LocalAudioPlaybackQueue(saved.folderId?.takeIf { id -> snapshot.folders.any { it.id == id } },
            surviving.map { it.second }, current,
            position.coerceAtMost(surviving[current].second.audio.segment?.durationMs ?: LocalAudioLimits.MAX_POSITION_MS), saved.continuePlayback,
            saved.repeatMode, saved.shuffleEnabled, order, saved.useStoredProgress, restorePlaybackModes = true)
    }
}
