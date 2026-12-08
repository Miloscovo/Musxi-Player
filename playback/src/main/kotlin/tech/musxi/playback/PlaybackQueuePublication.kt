package tech.musxi.playback

import androidx.media3.common.Player
import tech.musxi.core.library.SongSummary
import java.util.Collections.unmodifiableList
import java.util.UUID

/** Main-thread queue identity, playlist-batch deduplication, and controller snapshots. */
@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
internal class PlaybackQueuePublication {
    var epoch = UUID.randomUUID().toString()
        private set
    private val appliedBatches = object : LinkedHashMap<String, Unit>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>?): Boolean = size > QueueSources.MAX_QUEUE_SIZE
    }

    fun advance() {
        epoch = UUID.randomUUID().toString()
        appliedBatches.clear()
    }

    fun hasBatch(batchId: String): Boolean = appliedBatches[batchId] != null
    fun recordBatch(batchId: String) { appliedBatches[batchId] = Unit }

    fun publish(player: Player?, songs: List<SongSummary>, localEntries: List<LocalAudioQueueEntry>,
        localFolderId: String?, force: Boolean) {
        val oldLocal = localQueueSnapshot.value
        val localItems = localEntries.map { it.audio }
        val localIndex = if (localEntries.isEmpty()) -1 else player?.currentMediaItemIndex ?: -1
        val localUpcoming = if (localEntries.isEmpty()) emptyList() else upcoming(player, localIndex, localEntries.indices)
        if (force || oldLocal.items != localItems || oldLocal.currentIndex != localIndex ||
            oldLocal.folderId != localFolderId || oldLocal.upcoming != localUpcoming) {
            localQueueSnapshot.value = LocalAudioQueueState(oldLocal.revision + 1, localFolderId,
                unmodifiableList(localItems), localIndex, unmodifiableList(localUpcoming))
        }
        val previous = queueSnapshot.value
        val currentIndex = if (songs.isEmpty()) -1 else player?.currentMediaItemIndex ?: -1
        val upcoming = upcoming(player, currentIndex, songs.indices)
        if (force || previous.songs != songs || previous.queueEpoch != epoch ||
            previous.currentIndex != currentIndex || previous.upcoming != upcoming) {
            queueSnapshot.value = PlaybackQueueState(previous.revision + 1,
                unmodifiableList(songs.map { it.copy(artists = unmodifiableList(it.artists.toList())) }),
                epoch, currentIndex, unmodifiableList(upcoming))
        }
    }

    fun clear() {
        advance()
        queueSnapshot.value = PlaybackQueueState(queueSnapshot.value.revision + 1, queueEpoch = epoch)
        localQueueSnapshot.value = LocalAudioQueueState(localQueueSnapshot.value.revision + 1)
    }

    private fun upcoming(player: Player?, index: Int, indices: IntRange): List<Int> =
        if (player == null) emptyList() else upcomingWindowIndices(player.currentTimeline,
            index, player.shuffleModeEnabled, player.repeatMode).filter { it in indices }
}
