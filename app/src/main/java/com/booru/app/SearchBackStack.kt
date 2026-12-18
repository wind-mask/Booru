package com.booru.app

/**
 * 用于校验缓存的搜索快照是否仍然适用于当前筛选与来源禁用状态。
 */
data class SearchFilterFingerprint(
    val safeMode: Boolean,
    val excludeSafe: Boolean,
    val noAi: Boolean,
    val noFurry: Boolean,
    val sortOrder: SortOrder,
    val contentTypes: Set<ContentType>,
    val disabledSources: Set<String>
)

/**
 * 保存在搜索导航返回栈中的单次搜索快照。
 */
data class SearchBackEntry(
    val source: String,
    val query: String,
    val results: List<RemoteMedia>,
    val currentPage: Int,
    val hasMore: Boolean,
    val activeTagCount: Int,
    val recTagPages: Map<String, Int>,
    val filterFingerprint: SearchFilterFingerprint,
    val scrollIndex: Int,
    val scrollOffset: Int
)

/**
 * 恢复搜索结果后用于还原列表滚动位置的请求。
 */
data class ScrollRestoreRequest(
    val id: Long,
    val index: Int,
    val offset: Int
)

/**
 * 探索页搜索导航返回栈：支持按搜索路径逐级回退并恢复之前的搜索快照。
 */
class SearchBackStack(private val maxSize: Int = 20) {
    private val entries = mutableListOf<SearchBackEntry>()

    val canGoBack: Boolean
        get() = entries.isNotEmpty()

    val size: Int
        get() = entries.size

    fun peek(): SearchBackEntry? = entries.lastOrNull()

    fun clear() {
        entries.clear()
    }

    /**
     * 压入新的搜索快照；若栈顶与新快照具有相同来源与关键词（忽略前后空白与大小写），
     * 则就地更新栈顶快照以避免连续重复条目。
     */
    fun push(entry: SearchBackEntry) {
        if (maxSize <= 0) return
        val top = entries.lastOrNull()
        if (top != null && isSameSearch(top, entry)) {
            entries[entries.lastIndex] = entry
            return
        }
        entries.add(entry)
        while (entries.size > maxSize) {
            entries.removeAt(0)
        }
    }

    /**
     * 弹出并返回最近一次搜索快照；栈为空时返回 null。
     */
    fun pop(): SearchBackEntry? =
        if (entries.isEmpty()) null else entries.removeAt(entries.lastIndex)

    /**
     * 判断指定快照是否可直接恢复内存结果；若结果为 empty、筛选条件变化或来源已不可用，则应重新请求。
     */
    fun canRestoreSnapshot(
        entry: SearchBackEntry,
        currentFingerprint: SearchFilterFingerprint,
        isSourceAvailable: (String) -> Boolean
    ): Boolean {
        return entry.results.isNotEmpty() &&
            entry.filterFingerprint == currentFingerprint &&
            isSourceAvailable(entry.source)
    }

    private fun isSameSearch(a: SearchBackEntry, b: SearchBackEntry): Boolean {
        return a.source.equals(b.source, ignoreCase = true) &&
            a.query.trim().equals(b.query.trim(), ignoreCase = true)
    }
}
