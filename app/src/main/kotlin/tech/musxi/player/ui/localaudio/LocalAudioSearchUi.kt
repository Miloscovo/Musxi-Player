package tech.musxi.player.ui.localaudio

import tech.musxi.core.localaudio.LocalAudioLimits
import tech.musxi.core.localaudio.LocalAudioProgressFilter
import tech.musxi.core.localaudio.LocalAudioQuery
import tech.musxi.core.localaudio.LocalAudioQueryToken
import tech.musxi.core.localaudio.LocalAudioSort
import tech.musxi.core.localaudio.LocalAudioSortResult

internal const val LOCAL_SEARCH_PAGE_SIZE = 100
internal const val LOCAL_SEARCH_DEBOUNCE_MS = 250L
private const val LOCAL_SEARCH_MAX_TEXT = 256

/** Search & filter criteria inside a folder or the 未归入文件夹 list. */
data class LocalSearchFilter(
    val query: String = "",
    val progress: LocalAudioProgressFilter = LocalAudioProgressFilter.ANY,
    val bookmarkedOnly: Boolean = false,
) {
    val hasCriteria: Boolean
        get() = query.isNotBlank() || progress != LocalAudioProgressFilter.ANY || bookmarkedOnly
}

/** UI state for searching & filtering inside [LocalFolderPage]. */
data class LocalFolderSearchUi(
    val open: Boolean = false,
    val filter: LocalSearchFilter = LocalSearchFilter(),
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val rows: List<LocalAudioRowUi> = emptyList(),
    val total: Int = 0,
    val hasMore: Boolean = false,
    val stale: Boolean = false,
    val errorText: String? = null,
    val loadMoreError: String? = null,
    val answered: Boolean = false,
)

/** Strips non-whitespace ISO control characters and clamps to [LOCAL_SEARCH_MAX_TEXT] so [LocalAudioQuery] never throws. */
internal fun sanitizeLocalSearchText(raw: String): String {
    val clean = buildString(minOf(raw.length, LOCAL_SEARCH_MAX_TEXT)) {
        for (ch in raw) {
            if (!ch.isISOControl() || ch.isWhitespace()) {
                append(ch)
                if (length >= LOCAL_SEARCH_MAX_TEXT) break
            }
        }
    }
    return clean
}

/** Builds a bounded [LocalAudioQuery] for one folder (or [unfiledOnly] when [folderId] is null). */
internal fun buildLocalSearchQuery(
    filter: LocalSearchFilter,
    folderId: String?,
    unfiledOnly: Boolean,
    offset: Int = 0,
    limit: Int = LOCAL_SEARCH_PAGE_SIZE,
    expectedToken: LocalAudioQueryToken? = null,
): LocalAudioQuery {
    val text = sanitizeLocalSearchText(filter.query).trim()
    val clampedOffset = offset.coerceIn(0, LocalAudioLimits.MAX_ITEMS)
    val clampedLimit = limit.coerceIn(1, 200)
    return LocalAudioQuery(
        text = text,
        folderId = folderId,
        unfiledOnly = folderId == null && unfiledOnly,
        progress = filter.progress,
        bookmarkedOnly = filter.bookmarkedOnly,
        offset = clampedOffset,
        limit = clampedLimit,
        expectedToken = expectedToken,
    )
}

/** The quiet status line under the search & filter bar, or null when nothing extra needs saying. */
internal fun localSearchNote(ui: LocalFolderSearchUi): String? = when {
    !ui.open || !ui.filter.hasCriteria -> null
    ui.errorText != null -> ui.errorText
    ui.stale -> "列表已变化，结果可能不是最新"
    !ui.answered -> null
    // The centered list empty state already displays the "没有找到" message.
    ui.rows.isEmpty() -> null
    else -> "找到 ${ui.total} 条"
}

/** Rule-based sort options for a local folder. [LocalAudioSort.MANUAL] is intentionally omitted. */
enum class LocalRuleSortOption(
    val label: String,
    val shortLabel: String,
    val sort: LocalAudioSort,
    val descending: Boolean,
    val dependsOnProgress: Boolean,
) {
    TITLE_ASC("按标题（A → Z）", "标题", LocalAudioSort.TITLE, descending = false, dependsOnProgress = false),
    TITLE_DESC("按标题（Z → A）", "标题", LocalAudioSort.TITLE, descending = true, dependsOnProgress = false),
    FILE_NAME_ASC("按文件名（A → Z）", "文件名", LocalAudioSort.FILE_NAME, descending = false, dependsOnProgress = false),
    ADDED_DESC("按添加时间（最新优先）", "添加时间", LocalAudioSort.ADDED_AT, descending = true, dependsOnProgress = false),
    ADDED_ASC("按添加时间（最早优先）", "添加时间", LocalAudioSort.ADDED_AT, descending = false, dependsOnProgress = false),
    DURATION_DESC("按时长（从长到短）", "时长", LocalAudioSort.DURATION, descending = true, dependsOnProgress = false),
    DURATION_ASC("按时长（从短到长）", "时长", LocalAudioSort.DURATION, descending = false, dependsOnProgress = false),
    LAST_PROGRESS_DESC("按最近播放（最新优先）", "最近播放", LocalAudioSort.LAST_PROGRESS, descending = true, dependsOnProgress = true),
}

internal fun sortFolderNotice(option: LocalRuleSortOption, result: LocalAudioSortResult): String =
    if (!result.changed) "顺序没有变化" else "已按${option.shortLabel}排序"
