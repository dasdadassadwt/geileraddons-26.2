package geiler.addons.client.tree

import java.util.EnumMap

/** The gift counts saved before the shared profit panel, for all three tree types: loaded, saved and imported once. */
class TreeTracker {
    private val treeStats = EnumMap<TreeType, TreeStats>(TreeType::class.java)

    init {
        for (type in TreeType.values()) treeStats[type] = TreeStats()
    }

    fun stats(type: TreeType): TreeStats = treeStats.getValue(type)

    /** Closes out whatever session was loaded from disk. */
    fun rollOverLoadedSession() {
        for (value in treeStats.values) value.rollOver()
    }
}
