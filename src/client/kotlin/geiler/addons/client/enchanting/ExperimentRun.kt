package geiler.addons.client.enchanting

/**
 * One press of the Start button on the Experimentation Table: open each add-on, pick its stake, let Auto Experiments
 * play it, claim, then open Superpairs. It only reacts to the menu that is open, so the order the server sends menus
 * in does not matter. Free of Minecraft types; all text is expected without color codes.
 */
class ExperimentRun(wanted: Set<ExperimentType>, private val stakes: Map<ExperimentType, String>) {
    data class Item(val slot: Int, val name: String, val lore: List<String>)

    enum class Action { WAIT, CLICK, REOPEN, STOP }

    /** [ends]: this click was the last one. */
    data class Step(val action: Action, val slot: Int = -1, val note: String = "", val ends: Boolean = false)

    private val remaining = LinkedHashSet(wanted)
    private var current: ExperimentType? = null
    private var finished = false
    /** The next missing menu is the run's own doing (board closed, rewards claimed), so the table gets reopened. */
    private var expectClose = false
    private var menu: Any? = null
    private var since = 0L
    private var clickedAt = -1L
    private var closedSince = -1L
    private var reopens = 0

    /** Auto Experiments closed the board because the bonus clicks are reached. */
    fun boardFinished() {
        finished = true
        expectClose = true
    }

    /** [key] identifies the open menu; null means no screen is open. */
    @JvmOverloads
    fun tick(now: Long, key: Any?, title: String, items: List<Item>, delayTicks: Long = 10): Step {
        if (key == null) return closed(now)
        closedSince = -1
        if (key !== menu) {
            menu = key
            since = now
            clickedAt = -1
            reopens = 0
            expectClose = false
        }
        ExperimentType.fromTitle(title).orElse(null)?.let { board ->
            return if (board == current) WAIT else stop("unexpected $title board")
        }
        if (clickedAt >= 0) return if (now - clickedAt > TIMEOUT_TICKS) stop("nothing happened after a click") else WAIT
        if (now - since < delayTicks) return WAIT
        val step = decide(title.trim(), items)
        if (step.action == Action.CLICK) clickedAt = now
        if (step.action == Action.WAIT && now - since > TIMEOUT_TICKS) return stop("$title never showed what was expected")
        return step
    }

    private fun closed(now: Long): Step {
        menu = null
        if (closedSince < 0) closedSince = now
        if (now - closedSince < REOPEN_TICKS) return WAIT
        if (!expectClose) return stop("the menu was closed")
        if (reopens >= MAX_REOPENS) return stop("the Experimentation Table did not open again")
        reopens++
        closedSince = now
        return Step(Action.REOPEN)
    }

    private fun decide(title: String, items: List<Item>): Step = when {
        title.equals("Experimentation Table", ignoreCase = true) -> table(items)
        title.equals("Experiment Over", ignoreCase = true) -> claim(items)
        title.endsWith("Stakes") -> stake(title, items)
        else -> stop("unexpected menu $title")
    }

    private fun table(items: List<Item>): Step {
        if (finished) return stop("the table opened without offering the rewards")
        for (type in listOf(ExperimentType.CHRONOMATRON, ExperimentType.ULTRASEQUENCER)) {
            if (type !in remaining) continue
            val item = items.firstOrNull { it.name == type.displayName() } ?: return WAIT
            if (!playable(item.lore)) continue
            current = type
            return Step(Action.CLICK, item.slot, "open ${type.displayName()}")
        }
        val superpairs = items.firstOrNull { it.name == ExperimentType.SUPERPAIRS.displayName() } ?: return WAIT
        return Step(Action.CLICK, superpairs.slot, "open Superpairs", ends = true)
    }

    private fun stake(title: String, items: List<Item>): Step {
        val type = current?.takeIf { title.startsWith(it.displayName()) } ?: return stop("unexpected menu $title")
        val offered = items.mapNotNull { item ->
            if (!item.name.endsWith(" Experiment")) return@mapNotNull null
            ExperimentTier.fromName(item.name.removeSuffix(" Experiment")).orElse(null)?.let { it to item }
        }
        if (offered.isEmpty()) return WAIT
        val wanted = stakes[type] ?: HIGHEST
        val pick = offered.filter { (tier, item) -> playable(item.lore) && (wanted == HIGHEST || tier.displayName() == wanted) }
            .maxByOrNull { it.first }
            ?: return stop("the $wanted stake is not available for ${type.displayName()}")
        return Step(Action.CLICK, pick.second.slot, "${type.displayName()} ${pick.first.displayName()}")
    }

    private fun claim(items: List<Item>): Step {
        val type = current
        if (type == null || !finished) {
            return stop("the game ended before the bonus clicks; claim or decline it yourself")
        }
        val reward = items.firstOrNull { item ->
            item.name == type.displayName() && item.lore.any { it.trim() == "Click to claim rewards!" }
        } ?: return WAIT
        remaining.remove(type)
        current = null
        finished = false
        expectClose = true
        return Step(Action.CLICK, reward.slot, "claim ${type.displayName()}")
    }

    private fun stop(reason: String) = Step(Action.STOP, note = reason)

    companion object {
        const val HIGHEST = "Highest unlocked"

        @JvmField
        val STAKE_CHOICES: Array<String> =
            arrayOf(HIGHEST, "Metaphysical", "Transcendent", "Supreme", "Grand", "High")

        private const val REOPEN_TICKS = 20L
        private const val TIMEOUT_TICKS = 200L
        private const val MAX_REOPENS = 3
        private val WAIT = Step(Action.WAIT)
        // shortcut: no capture shows a finished add-on on the table; tighten once one does.
        private val PAID = Regex("(?i)\\bcosts?\\b|XP levels?")

        @JvmStatic
        fun playable(lore: List<String>): Boolean =
            lore.any { it.trim() == "Click to play!" } && lore.none { PAID.containsMatchIn(it) }
    }
}
