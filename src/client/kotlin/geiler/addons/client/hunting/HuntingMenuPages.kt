package geiler.addons.client.hunting

/**
 * Tracks visited pages of a paginated Hypixel SkyBlock chest menu (e.g. `(2/3) Hunting Box`,
 * `(1/3) Attribute Menu`) so totals and rankings span all visited pages without double-counting
 * items that move between pages. Pure so it can be checked offline.
 */
class HuntingMenuPages<T>(private val keyOf: (T) -> String) {
    data class PageInfo private constructor(val page: Int, val total: Int?) {
        companion object {
            @JvmStatic
            fun of(page: Int, total: Int?): PageInfo =
                PageInfo(page.coerceAtLeast(1), total?.coerceAtLeast(1))
        }
    }

    private val pages = LinkedHashMap<Int, List<T>>()
    var currentPage: Int = 1
        private set
    var knownTotal: Int = 1
        private set

    fun update(title: String, items: List<T>) {
        val info = parseTitle(title)
        currentPage = info.page
        if (info.total != null) {
            knownTotal = info.total
            pages.keys.removeAll { it > info.total }
        } else {
            knownTotal = maxOf(knownTotal, info.page, pages.keys.maxOrNull() ?: 1)
        }
        pages[info.page] = items
    }

    fun currentItems(): List<T> = pages[currentPage].orEmpty()

    /** All items across visited pages, deduplicated by [keyOf] with the currently open page winning. */
    fun allItems(): List<T> {
        val byKey = LinkedHashMap<String, T>()
        for (item in pages[currentPage].orEmpty()) {
            byKey[keyOf(item)] = item
        }
        for (page in pages.keys.sorted()) {
            if (page == currentPage) continue
            for (item in pages[page].orEmpty()) {
                byKey.putIfAbsent(keyOf(item), item)
            }
        }
        return byKey.values.toList()
    }

    fun visitedCount(): Int = pages.size

    fun hasAllPages(): Boolean = pages.size >= knownTotal && knownTotal >= 1

    fun clear() {
        pages.clear()
        currentPage = 1
        knownTotal = 1
    }

    companion object {
        private val PAGE_PREFIX = Regex("""^\((\d+)/(\d+)\)\s+""")

        @JvmStatic
        fun parseTitle(title: String): PageInfo {
            val match = PAGE_PREFIX.find(title.trim())
            val page = match?.groupValues?.get(1)?.toIntOrNull() ?: 1
            val total = match?.groupValues?.get(2)?.toIntOrNull()
            return PageInfo.of(page, total)
        }
    }
}
