package tech.musxi.player.ui.player

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import tech.musxi.core.account.Platform
import tech.musxi.core.library.FavoritesState
import tech.musxi.core.library.SongSummary

/**
 * Owns the pending heart toggle intent and failure shake counter for the currently playing song.
 *
 * The backend confirms a write by re-reading the whole collection, so user taps live here as an
 * intent until [nextFavoriteStep] reports confirmation, submission, or failure.
 */
@Stable
internal class FavoriteIntentController(
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val generationFor: (Platform) -> Long? = { 0L },
) {
    var intent by mutableStateOf<FavoriteIntent?>(null)
    var failures by mutableIntStateOf(0)

    fun uiFor(favorites: Map<Platform, FavoritesState>, song: SongSummary?): FavoriteUi? =
        favoriteUiOf(favorites[song?.key?.platform], song, intent?.takeIf {
            it.accountGeneration == generationFor(it.song.key.platform)
        })?.copy(failures = failures)

    fun toggle(song: SongSummary?, ui: FavoriteUi?, onNotice: (String) -> Unit) {
        if (song == null || ui == null) return
        if (!ui.enabled) {
            onNotice("当前账号不能修改收藏")
            return
        }
        val generation = generationFor(song.key.platform)
        if (generation == null) {
            onNotice("账号需要重新验证，请到「我的」检查")
            return
        }
        val now = clock()
        val existing = intent
        // A second tap on the same song replaces the first: the user's last word wins, with a
        // fresh attempt budget and a fresh time limit.
        val own = existing?.takeIf { it.song.key == song.key && it.accountGeneration == generation }
        intent = FavoriteIntent(song, !(own?.liked ?: ui.liked), startedAtMs = now, accountGeneration = generation)
    }

    /**
     * Evaluates one step against [state]. Returns true when the caller should wait and re-check,
     * or false when this step submitted, settled, or failed.
     */
    fun step(
        state: FavoritesState,
        submit: (SongSummary, Boolean) -> Unit,
        onNotice: (String) -> Unit,
    ): Boolean {
        val current = intent ?: return false
        if (current.accountGeneration != generationFor(current.song.key.platform)) {
            intent = null
            return false
        }
        return when (val next = nextFavoriteStep(state, current, clock())) {
            FavoriteStep.Wait -> true
            is FavoriteStep.Submit -> {
                intent = next.intent
                submit(next.intent.song, next.intent.liked)
                false
            }
            FavoriteStep.Done -> {
                intent = null
                false
            }
            is FavoriteStep.Fail -> {
                intent = null
                failures++
                onNotice(next.message)
                false
            }
        }
    }

    suspend fun drive(
        readState: (Platform) -> FavoritesState?,
        submit: (SongSummary, Boolean) -> Unit,
        onNotice: (String) -> Unit,
        waitStep: suspend () -> Unit = { delay(1_000) },
    ) {
        while (true) {
            val current = intent ?: return
            val state = readState(current.song.key.platform) ?: return
            if (!step(state, submit, onNotice)) return
            waitStep()
        }
    }
}

/**
 * Triggers initial and post-failure favorites sync at most twice per (platform, account generation)
 * so a connected platform's heart becomes writable without looping when requests are rejected.
 */
@Composable
internal fun BindFavoriteResync(
    connectedGenerations: Map<Platform, Long?>,
    favorites: Map<Platform, FavoritesState>,
    readState: (Platform) -> FavoritesState?,
    onRefresh: (Platform) -> Unit,
) {
    val resyncCounts = remember { mutableMapOf<Pair<Platform, Long>, Int>() }
    LaunchedEffect(connectedGenerations, favorites) {
        connectedGenerations.forEach { (platform, generation) ->
            val state = readState(platform) ?: return@forEach
            if (state.synced) {
                resyncCounts.keys.removeAll { it.first == platform }
                return@forEach
            }
            if (generation == null || state.loading || state.pending != null) return@forEach
            val slot = platform to generation
            val used = resyncCounts[slot] ?: 0
            if (used < 2) {
                resyncCounts[slot] = used + 1
                onRefresh(platform)
            }
        }
    }
}
