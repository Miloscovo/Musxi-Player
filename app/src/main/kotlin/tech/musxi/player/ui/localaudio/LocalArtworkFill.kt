package tech.musxi.player.ui.localaudio

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import tech.musxi.core.localaudio.LocalAudioError
import tech.musxi.core.localaudio.LocalAudioFailure
import tech.musxi.core.localaudio.LocalAudioLimits
import tech.musxi.player.localaudio.LocalAudioArtworkState

/** "补取中 12/40" while a batch runs, "补取中…" between batches, null when idle. */
internal fun localArtworkFillText(state: LocalAudioArtworkState, active: Boolean): String? = when {
    state.running && state.total > 0 -> "补取中 ${state.processed}/${state.total}"
    state.running || active -> "补取中…"
    else -> null
}

/**
 * Fills in covers for local recordings that have none, in batches the backend accepts (at most
 * [LocalAudioLimits.MAX_BATCH]), each with the newest organization revision. One STALE_STATE
 * per batch is retried; a second ends the run. Recordings
 * with a picked cover are skipped, as the backend would skip them anyway.
 */
@Stable
internal class LocalArtworkFillRunner(
    private val controller: LocalAudioController,
) {
    var active by mutableStateOf(false)
        private set

    fun fillMissing(onNotice: (String) -> Unit) {
        if (active || controller.artworkFill.value.running) return
        val missing = controller.library.value.items
            .filter {
                !it.artworkCustom &&
                    (it.metadata.artworkKey == null || controller.artworkFile(it.metadata.artworkKey!!) == null)
            }
            .map { it.id }
        if (missing.isEmpty()) {
            onNotice("已导入的本地音频均已有封面")
            return
        }
        active = true
        val batches = missing.chunked(LocalAudioLimits.MAX_BATCH)
        var found = 0
        fun finish(text: String) {
            active = false
            onNotice(text)
        }
        fun run(index: Int, retried: Boolean) {
            if (index >= batches.size) {
                finish(if (found == 0) "未找到新的封面" else "已补取 $found 张封面")
                return
            }
            // Only ids still in the library: a recording deleted meanwhile would fail the whole batch.
            val present = controller.library.value.items.mapTo(HashSet()) { it.id }
            val batch = batches[index].filter { it in present }
            if (batch.isEmpty()) {
                run(index + 1, false)
                return
            }
            controller.fillArtwork(batch, controller.library.value.organizationRevision) { result ->
                val error = (result.exceptionOrNull() as? LocalAudioFailure)?.error
                when {
                    result.isSuccess -> {
                        found += result.getOrThrow().count { it.error == null && it.artworkKey != null }
                        run(index + 1, false)
                    }
                    error == LocalAudioError.STALE_STATE && !retried -> run(index, true)
                    error == LocalAudioError.INVALID_TARGET -> finish("读取本地封面已关闭，补取已停止")
                    else -> finish(if (found == 0) "封面补取未能完成，请稍后重试" else "已补取 $found 张封面，其余未能完成")
                }
            }
        }
        run(0, false)
    }
}

/** Local work that continues across Activity recreation reports to the current shell. */
internal class LocalTaskViewModel(controller: LocalAudioController) : ViewModel() {
    private val runner = LocalArtworkFillRunner(controller)
    private val messages = Channel<String>(Channel.CONFLATED)
    val notices = messages.receiveAsFlow()
    val active: Boolean get() = runner.active

    fun fillMissing() = runner.fillMissing(::showNotice)

    fun showNotice(message: String) { messages.trySend(message) }

    override fun onCleared() {
        messages.close()
    }
}
