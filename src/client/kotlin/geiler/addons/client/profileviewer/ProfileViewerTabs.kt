package geiler.addons.client.profileviewer

import java.util.Collections

/** Pure rules for the Profile Viewer tab order: the saved order is a comma list of tab ids. */
object ProfileViewerTabs {
    /** [saved] with unknown and repeated ids dropped, and tabs it does not list appended in their default place. */
    @JvmStatic
    fun ordered(saved: String, all: List<String>): List<String> {
        val known = all.toHashSet()
        val result = LinkedHashSet<String>()
        for (part in saved.split(',')) {
            val id = part.trim()
            if (id in known) result.add(id)
        }
        result.addAll(all)
        return result.toList()
    }

    /** The tabs to show: [order] minus switched-off tabs; every tab off still shows them all, never an empty bar. */
    @JvmStatic
    fun shown(order: List<String>, enabled: (String) -> Boolean): List<String> =
        order.filter(enabled).ifEmpty { order }

    /** [order] with [id] swapped with its neighbour among the shown tabs ([delta] -1 left, +1 right). */
    @JvmStatic
    fun moved(order: List<String>, id: String, delta: Int, isShown: (String) -> Boolean): List<String> {
        val visible = order.filter(isShown).toMutableList()
        val from = visible.indexOf(id)
        val to = from + delta
        if (from < 0 || to !in visible.indices) return order
        Collections.swap(visible, from, to)
        var next = 0
        return order.map { if (isShown(it)) visible[next++] else it }
    }
}
