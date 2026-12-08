package tech.musxi.player.ui.player

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.musxi.core.account.Platform
import tech.musxi.core.library.FavoritesState
import tech.musxi.core.library.MediaKey
import tech.musxi.core.library.SongSummary

class FavoriteIntentControllerTest {

    @Test fun unsentIntentCannotBecomeAWriteOnANewAccount() = runBlocking {
        var generation = 10L
        var writes = 0
        val controller = FavoriteIntentController(clock = { 1L }, generationFor = { generation })
        controller.toggle(song(), FavoriteUi(liked = false, enabled = true)) {}
        controller.drive(
            readState = { FavoritesState(synced = generation == 11L, canWrite = true) },
            submit = { _, _ -> writes++ },
            onNotice = {},
            waitStep = { generation = 11L },
        )
        assertEquals(0, writes)
        assertNull(controller.intent)
    }

    private fun song(id: String = "100") = SongSummary(
        key = MediaKey(Platform.NETEASE, id),
        title = "晴天",
        artists = listOf("周杰伦"),
        album = "叶惠美",
        durationMs = 269_000L,
    )

    @Test
    fun toggleShowsNoticeWhenReadOnlyAndReplacesExistingIntentOnSameSong() {
        var now = 1_000L
        val controller = FavoriteIntentController(clock = { now })
        val track = song()
        val notices = mutableListOf<String>()

        controller.toggle(track, FavoriteUi(liked = false, enabled = false), notices::add)
        assertNull(controller.intent)
        assertEquals(listOf("当前账号不能修改收藏"), notices)

        // First tap wants liked = true.
        controller.toggle(track, FavoriteUi(liked = false, enabled = true), notices::add)
        assertEquals(true, controller.intent?.liked)
        assertEquals(1_000L, controller.intent?.startedAtMs)

        // Simulate one failed/in-flight attempt then quick user reversal.
        controller.intent = controller.intent?.copy(attempts = 2, submitted = true)
        now = 2_500L
        val shownUi = controller.uiFor(
            mapOf(Platform.NETEASE to FavoritesState(synced = true, canWrite = true)),
            track,
        )
        assertTrue(shownUi!!.liked)
        assertTrue(shownUi.syncing)

        controller.toggle(track, shownUi, notices::add)
        assertEquals(false, controller.intent?.liked)
        assertEquals(0, controller.intent?.attempts)
        assertEquals(2_500L, controller.intent?.startedAtMs)
    }

    @Test
    fun driveWaitsThenSubmitsAndHandlesConfirmationAndFailure() = runBlocking {
        var now = 1_000L
        val controller = FavoriteIntentController(clock = { now })
        val track = song()
        val notices = mutableListOf<String>()
        val submitted = mutableListOf<Pair<MediaKey, Boolean>>()
        val states = ArrayDeque(
            listOf(
                // Loading on first check -> Wait
                FavoritesState(synced = false, loading = true, canWrite = true),
                // Ready on second check -> Submit
                FavoritesState(synced = true, loading = false, canWrite = true),
            ),
        )

        controller.toggle(track, FavoriteUi(liked = false, enabled = true), notices::add)
        var waits = 0
        controller.drive(
            readState = { states.removeFirstOrNull() ?: FavoritesState(synced = true, canWrite = true) },
            submit = { s, liked -> submitted += s.key to liked },
            onNotice = notices::add,
            waitStep = {
                waits++
                now += 1_000L
            },
        )
        assertEquals(1, waits)
        assertEquals(listOf(track.key to true), submitted)
        assertTrue(controller.intent?.submitted == true)

        // Confirmation clears intent without increment in failures.
        assertFalse(
            controller.step(
                FavoritesState(synced = true, canWrite = true, keys = setOf(track.key)),
                submit = { _, _ -> },
                onNotice = notices::add,
            ),
        )
        assertNull(controller.intent)
        assertEquals(0, controller.failures)

        // Timeout triggers Fail notice and increments failures counter.
        controller.toggle(track, FavoriteUi(liked = true, enabled = true), notices::add)
        now += FAVORITE_TIMEOUT_MS + 1L
        assertFalse(
            controller.step(
                FavoritesState(synced = true, canWrite = true),
                submit = { _, _ -> },
                onNotice = notices::add,
            ),
        )
        assertNull(controller.intent)
        assertEquals(1, controller.failures)
        assertEquals(listOf("收藏同步超时，请稍后重试"), notices)
    }
}
