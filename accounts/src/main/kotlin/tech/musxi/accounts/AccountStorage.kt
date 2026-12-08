package tech.musxi.accounts

import tech.musxi.core.account.Platform
import tech.musxi.core.library.*
import tech.musxi.core.lyrics.*
import java.io.File
import java.util.concurrent.Executors

/** One disk lane orders account-owned access and erasure. Network calls stay on other workers. */
internal class AccountStorage(
    noBackup: File,
    files: File,
    private val identity: (Platform) -> LibraryCacheIdentity?,
    private val deliver: (() -> Unit) -> Unit,
) {
    private val contentMetadataCache = ContentMetadataCache(noBackup)
    private val libraryCaches: Map<Platform, LibraryPageStore> = contentMetadataCache.libraryPages
    private val cacheQueue = Executors.newSingleThreadExecutor()
    private val lyricsCacheStore = contentMetadataCache.lyrics
    private val lyricsBindings = Platform.entries.associateWith {
        FileLyricsBindingStore(File(noBackup, "lyrics-bindings-${it.name.lowercase()}-v1"))
    }
    private val playbackJournals = Platform.entries.associateWith { platform ->
        tech.musxi.core.playback.FilePlaybackJournalStore(File(noBackup,
            "playback-journal-${platform.name.lowercase()}-v1"), platform)
    }
    // User arrangement preferences survive metadata-cache clearing and account logout.
    private val playlistOrders = Platform.entries.associateWith { platform ->
        FilePlaylistOrderStore(File(files, "playlist-order-${platform.name.lowercase()}-v1"), platform)
    }

    fun execute(task: () -> Unit) = cacheQueue.execute(task)

    fun library(platform: Platform, expected: LibraryCacheIdentity, action: (LibraryPageStore) -> Unit) {
        requireOwner(platform, expected, sameAttempt = true)
        action(libraryCaches.getValue(platform))
        requireOwner(platform, expected, sameAttempt = true)
    }

    fun recommendations(platform: Platform, expected: LibraryCacheIdentity,
        action: (tech.musxi.core.recommendation.RecommendationStore) -> Unit) {
        requireOwner(platform, expected)
        action(contentMetadataCache.recommendations.getValue(platform))
        requireOwner(platform, expected)
    }

    fun clearRecommendations() {
        var failed = false
        contentMetadataCache.recommendations.values.forEach { store ->
            try { store.clear() } catch (_: Exception) { failed = true }
        }
        check(!failed) { "Recommendation cache unavailable" }
    }

    private fun requireOwner(platform: Platform, expected: LibraryCacheIdentity, sameAttempt: Boolean = false) {
        val current = identity(platform)
        val matches = if (sameAttempt) expected.sameAttempt(current) else expected == current
        if (!matches) throw LibraryPageFailure("account_changed")
    }

    fun playlistOrder(platform: Platform, expected: LibraryCacheIdentity,
        change: ((List<MediaKey>) -> List<MediaKey>)?, result: (Result<List<MediaKey>>) -> Unit) {
        cacheQueue.execute {
            val response = runCatching {
                if (expected != identity(platform)) throw LibraryPageFailure("account_changed")
                val store = playlistOrders.getValue(platform)
                val saved = store.read(expected.owner)
                val next = change?.invoke(saved)?.toList() ?: saved
                if (expected != identity(platform)) throw LibraryPageFailure("account_changed")
                if (change != null) store.write(expected.owner, next)
                next
            }.recoverCatching { throw LibraryPageFailure((it as? LibraryPageFailure)?.category ?: "storage") }
            deliver {
                result(if (expected == identity(platform)) response
                    else Result.failure(LibraryPageFailure("account_changed")))
            }
        }
    }

    /** Only the account worker waits; cacheQueue never waits for the account worker or UI. */
    fun clearLibraryCache(platform: Platform) {
        val store = libraryCaches[platform] ?: return
        cacheQueue.submit {
            store.clear()
            contentMetadataCache.recommendations.getValue(platform).clear()
            playbackJournals.getValue(platform).clear()
            lyricsCacheStore.clearPlatform(platform)
            lyricsBindings.values.forEach { it.removePlatform(platform) }
        }.get()
    }

    /** Explicit lyrics-cache erasure preserves the user's manually saved bindings. */
    fun clearLyricsCache(result: (Result<Unit>) -> Unit = {}) {
        cacheQueue.execute {
            val response = runCatching { lyricsCacheStore.clear() }
            deliver { result(response) }
        }
    }

    /** Settings-page maintenance; deliberately separate from disconnect's destructive cleanup. */
    fun cachedContentBytes(kind: tech.musxi.core.cache.CacheKind, result: (Result<Long>) -> Unit) {
        cacheQueue.execute {
            val response = runCatching { contentMetadataCache.sizeBytes(kind) }
            deliver { result(response) }
        }
    }

    /** Clears only the selected metadata cache; does not touch accounts, bindings or journals. */
    fun clearCachedContent(kind: tech.musxi.core.cache.CacheKind, result: (Result<Unit>) -> Unit) {
        cacheQueue.execute {
            val response = runCatching { contentMetadataCache.clear(kind) }
            deliver { result(response) }
        }
    }

    fun lyricsCache(key: MediaKey, expected: LibraryCacheIdentity,
        write: ParsedLyrics? = null, result: (Result<LyricsCacheHit?>) -> Unit) {
        cacheQueue.execute {
            val response = runCatching {
                if (expected != identity(key.platform) || (write != null && !expected.verified))
                    throw LibraryPageFailure("account_changed")
                val store = lyricsCacheStore
                if (write != null) store.write(expected.owner, key, write)
                store.read(expected.owner, key)
            }
            deliver {
                result(if (expected == identity(key.platform)) response
                    else Result.failure(LibraryPageFailure("account_changed")))
            }
        }
    }

    fun lyricsBinding(key: MediaKey, expected: LibraryCacheIdentity,
        change: ((LyricsBinding?) -> LyricsBinding?)? = null,
        result: (Result<LyricsBinding?>) -> Unit) {
        cacheQueue.execute {
            val response = runCatching {
                if (expected != identity(key.platform) || (change != null && !expected.verified))
                    throw LibraryPageFailure("account_changed")
                val store = lyricsBindings.getValue(key.platform)
                val next = change?.invoke(store.read(expected.owner, key)) ?: if (change == null)
                    store.read(expected.owner, key) else null
                if (next != null) {
                    val candidate = identity(next.candidateKey.platform)
                    if (next.originalKey != key || candidate == null || candidate.owner != next.candidateOwner ||
                        (change != null && !candidate.verified) ||
                        (change != null && candidate.generation != next.candidateGeneration))
                        throw LibraryPageFailure("account_changed")
                }
                if (expected != identity(key.platform)) throw LibraryPageFailure("account_changed")
                if (change != null) {
                    if (next == null) store.remove(expected.owner, key) else store.write(expected.owner, next)
                }
                next
            }
            deliver {
                result(if (expected == identity(key.platform)) response
                    else Result.failure(LibraryPageFailure("account_changed")))
            }
        }
    }

    /** Search every retained metadata page, including pages after an eviction gap. No network request. */
    fun searchCachedPlaylist(playlist: MediaKey, query: String,
        result: (Result<CachedPlaylistSearchResult>) -> Unit) {
        if (query.length > 256 || query.any(Char::isISOControl)) {
            result(Result.failure(LibraryPageFailure("request"))); return
        }
        val expected = identity(playlist.platform)
            ?: return result(Result.failure(LibraryPageFailure("account_unavailable")))
        cacheQueue.execute {
            val response = runCatching {
                if (expected != identity(playlist.platform)) throw LibraryPageFailure("account_changed")
                CachedPlaylistSearch.search(libraryCaches.getValue(playlist.platform).readTrackPages(expected.owner, playlist), query)
            }.recoverCatching { throw LibraryPageFailure((it as? LibraryPageFailure)?.category ?: "storage") }
            deliver {
                result(if (expected == identity(playlist.platform)) response
                    else Result.failure(LibraryPageFailure("account_changed")))
            }
        }
    }

    /** Same disk queue as disconnect/identity cleanup: stale writes cannot resurrect erased data. */
    fun playbackJournal(platform: Platform, expected: LibraryCacheIdentity,
        change: ((tech.musxi.core.playback.PlaybackJournal) -> tech.musxi.core.playback.PlaybackJournal)? = null,
        result: (Result<tech.musxi.core.playback.PlaybackJournal>) -> Unit) {
        cacheQueue.execute {
            val response = runCatching {
                if (expected != identity(platform)) throw LibraryPageFailure("account_changed")
                val store = playbackJournals.getValue(platform)
                val previous = store.read(expected.owner)
                val next = change?.invoke(previous) ?: previous
                if (expected != identity(platform)) throw LibraryPageFailure("account_changed")
                if (change != null) store.write(expected.owner, next)
                next
            }.recoverCatching { error ->
                throw LibraryPageFailure(if (error is LibraryPageFailure) error.category else "storage")
            }
            deliver {
                result(if (expected == identity(platform)) response
                    else Result.failure(LibraryPageFailure("account_changed")))
            }
        }
    }
}
