package geiler.addons.client.dungeon.helpers

/**
 * Lever bookkeeping of one locked Water Board route, with Skyblocker's recovery rules (LGPL-3.0, behavior only):
 * a wrong lever before the water starts must be clicked again, and levers already flipped when the route locks either
 * count as their first route click (when that click comes before the water) or must be flipped back.
 */
class DungeonWaterBoardRecovery(route: List<DungeonWaterBoardCatalog.Click>, activeLevers: Set<String>) {
    enum class Outcome { ROUTE, WRONG_NEEDS_UNDO, UNDO_DONE, EXTRA }

    private val route = route.toList()
    private val clicks = HashMap<String, Int>()
    private val undo = LinkedHashMap<String, Int>()
    private var waterStarted = false

    init {
        for (lever in activeLevers) {
            if (lever == WATER) continue
            if (this.route.firstOrNull { it.leverId == lever }?.seconds == 0.0) clicks[lever] = 1 else undo[lever] = 1
        }
    }

    fun waterStarted(): Boolean = waterStarted

    fun undoLevers(): Set<String> = undo.filterValues { it > 0 }.keys.toSet()

    fun clicked(lever: String): Outcome {
        if (lever != WATER && !waterStarted) {
            val pendingUndo = undo[lever] ?: 0
            if (pendingUndo > 0) {
                if (pendingUndo == 1) undo.remove(lever) else undo[lever] = pendingUndo - 1
                return Outcome.UNDO_DONE
            }
            if (nextFor(lever)?.seconds != 0.0) {
                undo[lever] = 1
                return Outcome.WRONG_NEEDS_UNDO
            }
        }
        if (lever == WATER) waterStarted = true
        val next = nextFor(lever)
        clicks[lever] = (clicks[lever] ?: 0) + 1
        return if (next != null) Outcome.ROUTE else Outcome.EXTRA
    }

    /** Undo clicks first (at 0 s), then the route clicks not made yet, in route order. */
    fun pending(): List<DungeonWaterBoardCatalog.Click> {
        val pending = ArrayList<DungeonWaterBoardCatalog.Click>()
        for (lever in undoLevers()) pending.add(DungeonWaterBoardCatalog.Click(lever, 0.0))
        pending.addAll(routePending())
        return pending.toList()
    }

    /** Route clicks not made yet; undo clicks are not part of the route. */
    fun routePending(): List<DungeonWaterBoardCatalog.Click> {
        val seen = HashMap<String, Int>()
        val pending = ArrayList<DungeonWaterBoardCatalog.Click>()
        for (click in route) {
            val leverId = click.leverId ?: continue
            val index = seen.getOrDefault(leverId, 0)
            seen[leverId] = index + 1
            if (index >= (clicks[leverId] ?: 0)) pending.add(click)
        }
        return pending.toList()
    }

    fun clickCount(lever: String): Int = clicks[lever] ?: 0

    private fun nextFor(lever: String): DungeonWaterBoardCatalog.Click? = routePending().firstOrNull { it.leverId == lever }

    companion object {
        const val WATER = "water"
    }
}
